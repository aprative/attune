package app.attune.audio

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Build
import android.system.Os
import android.system.OsConstants
import java.io.File
import java.io.FileDescriptor
import java.io.RandomAccessFile
import java.nio.ByteOrder

/**
 * Where the plaintext M4A lives while a clip is being recorded. On Android 11+ this is an anonymous in-memory
 * file (memfd), so unencrypted audio never touches storage. Android 10 has no memfd API, so it falls back to a
 * private temp file that is deleted as soon as the clip is read back for encryption.
 */
internal class PlainOutput private constructor(
    val fd: FileDescriptor,
    private val raf: RandomAccessFile?,
    private val file: File?,
) {
    fun readAllAndDispose(): ByteArray {
        try {
            val size = Os.fstat(fd).st_size.toInt()
            val out = ByteArray(size)
            Os.lseek(fd, 0, OsConstants.SEEK_SET)
            var read = 0
            while (read < size) {
                val n = Os.read(fd, out, read, size - read)
                if (n <= 0) break
                read += n
            }
            return if (read == size) out else out.copyOf(read)
        } finally {
            dispose()
        }
    }

    fun dispose() {
        runCatching { if (raf != null) raf.close() else Os.close(fd) }
        file?.delete()
    }

    companion object {
        fun create(tmpDir: File): PlainOutput =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                PlainOutput(Os.memfd_create("attune-clip", 0), null, null)
            } else {
                tmpDir.mkdirs()
                val file = File.createTempFile("clip", ".m4a", tmpDir)
                val raf = RandomAccessFile(file, "rw")
                PlainOutput(raf.fd, raf, file)
            }
    }
}

/** Streams 16 kHz mono PCM16 into AAC-LC (24 kbps) inside an M4A container. */
class AacEncoder(tmpDir: File) {
    private val output = PlainOutput.create(tmpDir)
    private val codec: MediaCodec
    private val muxer: MediaMuxer
    private val info = MediaCodec.BufferInfo()
    private var track = -1
    private var muxerStarted = false
    private var samplesQueued = 0L
    private var finished = false

    init {
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, SAMPLE_RATE, 1).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, BIT_RATE)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16 * 1024)
        }
        try {
            codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            muxer = MediaMuxer(output.fd, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        } catch (e: Exception) {
            output.dispose()
            throw e
        }
    }

    val durationMs: Long get() = samplesQueued * 1000 / SAMPLE_RATE

    fun write(pcm: ShortArray) {
        var pos = 0
        while (pos < pcm.size) {
            val index = codec.dequeueInputBuffer(10_000)
            if (index >= 0) {
                val buf = codec.getInputBuffer(index)!!
                buf.clear()
                val n = minOf(pcm.size - pos, buf.remaining() / 2)
                buf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(pcm, pos, n)
                codec.queueInputBuffer(index, 0, n * 2, presentationUs(), 0)
                samplesQueued += n
                pos += n
            }
            drain(endOfStream = false)
        }
    }

    /** Flushes the encoder and returns the complete M4A bytes. The in-memory/temp plaintext is released. */
    fun finish(): ByteArray {
        check(!finished)
        finished = true
        try {
            var queuedEos = false
            while (!queuedEos) {
                val index = codec.dequeueInputBuffer(10_000)
                if (index >= 0) {
                    codec.queueInputBuffer(index, 0, 0, presentationUs(), MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    queuedEos = true
                } else {
                    drain(endOfStream = false)
                }
            }
            drain(endOfStream = true)
            muxer.stop()
        } finally {
            release()
        }
        return output.readAllAndDispose()
    }

    /** Throws the clip away without producing anything. */
    fun abort() {
        if (finished) return
        finished = true
        release()
        output.dispose()
    }

    private fun release() {
        runCatching { codec.stop() }
        runCatching { codec.release() }
        runCatching { muxer.release() }
    }

    private fun presentationUs(): Long = samplesQueued * 1_000_000 / SAMPLE_RATE

    private fun drain(endOfStream: Boolean) {
        while (true) {
            val index = codec.dequeueOutputBuffer(info, if (endOfStream) 10_000 else 0)
            when {
                index == MediaCodec.INFO_TRY_AGAIN_LATER -> if (!endOfStream) return
                index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    track = muxer.addTrack(codec.outputFormat)
                    muxer.start()
                    muxerStarted = true
                }
                index >= 0 -> {
                    val buf = codec.getOutputBuffer(index)!!
                    val isConfig = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                    if (!isConfig && info.size > 0 && muxerStarted) {
                        buf.position(info.offset)
                        buf.limit(info.offset + info.size)
                        muxer.writeSampleData(track, buf, info)
                    }
                    codec.releaseOutputBuffer(index, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
            }
        }
    }

    companion object {
        const val SAMPLE_RATE = 16_000
        const val BIT_RATE = 24_000
    }
}
