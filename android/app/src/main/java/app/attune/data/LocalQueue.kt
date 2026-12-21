package app.attune.data

import kotlinx.serialization.json.JsonObject
import java.io.File
import java.util.UUID

/**
 * On-disk upload queue in app-private storage. Holds only ciphertext and metadata:
 * `clips/<clipId>.bin` (encrypted audio) + `clips/<clipId>.json` (meta), and `events/<time>-<eventId>.json`.
 * Files are written to a temp name and renamed, and a clip's meta is written last, so the uploader never sees
 * a half-written clip.
 */
class LocalQueue(root: File) {
    private val clipsDir = File(root, "clips").apply { mkdirs() }
    private val eventsDir = File(root, "events").apply { mkdirs() }

    class QueuedClip(val clipId: String, val metaJson: String, val body: File)

    class QueuedEvent(val file: File, val event: DeviceEvent)

    @Synchronized
    fun putClip(meta: ClipMeta, ciphertext: ByteArray) {
        writeAtomically(File(clipsDir, "${meta.clipId}.bin"), ciphertext)
        writeAtomically(File(clipsDir, "${meta.clipId}.json"), AttuneJson.encodeToString(ClipMeta.serializer(), meta).toByteArray())
    }

    @Synchronized
    fun pendingClips(): List<QueuedClip> =
        (clipsDir.listFiles { f -> f.name.endsWith(".json") } ?: emptyArray())
            .sortedBy { it.lastModified() }
            .mapNotNull { metaFile ->
                val id = metaFile.name.removeSuffix(".json")
                val body = File(clipsDir, "$id.bin")
                if (body.exists()) QueuedClip(id, metaFile.readText(), body) else null
            }

    @Synchronized
    fun deleteClip(clipId: String) {
        File(clipsDir, "$clipId.json").delete()
        File(clipsDir, "$clipId.bin").delete()
    }

    @Synchronized
    fun putEvent(kind: String, startMs: Long, endMs: Long, detail: JsonObject = JsonObject(emptyMap())) {
        val event = DeviceEvent(UUID.randomUUID().toString(), kind, Iso.format(startMs), Iso.format(endMs), detail)
        val name = "%013d-%s.json".format(startMs, event.eventId)
        writeAtomically(File(eventsDir, name), AttuneJson.encodeToString(DeviceEvent.serializer(), event).toByteArray())
    }

    @Synchronized
    fun pendingEvents(): List<QueuedEvent> =
        (eventsDir.listFiles { f -> f.name.endsWith(".json") } ?: emptyArray())
            .sortedBy { it.name }
            .mapNotNull { f ->
                runCatching { QueuedEvent(f, AttuneJson.decodeFromString(DeviceEvent.serializer(), f.readText())) }
                    .getOrElse {
                        f.delete() // unreadable leftovers from a crash mid-write cannot be sent anyway
                        null
                    }
            }

    @Synchronized
    fun deleteEvents(events: List<QueuedEvent>) = events.forEach { it.file.delete() }

    fun pendingClipCount(): Int = clipsDir.listFiles { f -> f.name.endsWith(".json") }?.size ?: 0

    fun pendingEventCount(): Int = eventsDir.listFiles { f -> f.name.endsWith(".json") }?.size ?: 0

    private fun writeAtomically(target: File, bytes: ByteArray) {
        val tmp = File(target.parentFile, target.name + ".tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(target)) {
            tmp.delete()
            throw java.io.IOException("could not write ${target.name}")
        }
    }
}
