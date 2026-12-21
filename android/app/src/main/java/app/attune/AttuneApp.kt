package app.attune

import android.app.Application
import android.content.Context
import app.attune.capture.GapTracker
import app.attune.capture.Notifications
import app.attune.crypto.EnvelopeCrypto
import app.attune.crypto.LazySodiumOps
import app.attune.data.ClipSealer
import app.attune.data.LocalQueue
import app.attune.data.PairingStore
import app.attune.data.StatusStore
import app.attune.upload.UploadWorker
import com.goterl.lazysodium.SodiumAndroid
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class AttuneApp : Application() {
    lateinit var pairing: PairingStore
        private set
    lateinit var status: StatusStore
        private set
    lateinit var queue: LocalQueue
        private set
    lateinit var gaps: GapTracker
        private set

    val crypto: EnvelopeCrypto by lazy { EnvelopeCrypto(LazySodiumOps(SodiumAndroid())) }
    val sealer: ClipSealer by lazy { ClipSealer(crypto, queue, pairing, status) }

    /** Encryption and queueing run here so the recording thread never waits on it. */
    val sealExecutor: ExecutorService = Executors.newSingleThreadExecutor { Thread(it, "attune-seal") }
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(120, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    /** Scratch space for the Android 10 plaintext fallback; see PlainOutput. */
    val plainTmpDir: File get() = File(noBackupFilesDir, "tmp")

    override fun onCreate() {
        super.onCreate()
        pairing = PairingStore(this)
        status = StatusStore(this)
        queue = LocalQueue(File(noBackupFilesDir, "queue"))
        gaps = GapTracker(status, queue)
        plainTmpDir.listFiles()?.forEach { it.delete() } // leftovers from a crash mid-clip
        Notifications.createChannels(this)
        UploadWorker.schedule(this)
    }

    companion object {
        fun from(context: Context): AttuneApp = context.applicationContext as AttuneApp
    }
}
