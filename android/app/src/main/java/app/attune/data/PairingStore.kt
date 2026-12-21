package app.attune.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Stores the pairing payload (it holds the device token) encrypted with an AES-256-GCM key that lives in the
 * Android Keystore and never leaves it. File layout: [ivLength][iv][ciphertext].
 */
class PairingStore(context: Context) {
    private val file = File(context.noBackupFilesDir, "pairing.bin")

    @Volatile
    private var cached: PairingPayload? = null

    @Synchronized
    fun load(): PairingPayload? {
        cached?.let { return it }
        if (!file.exists()) return null
        return try {
            val bytes = file.readBytes()
            val ivLen = bytes[0].toInt()
            val iv = bytes.copyOfRange(1, 1 + ivLen)
            val ct = bytes.copyOfRange(1 + ivLen, bytes.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
            val json = String(cipher.doFinal(ct), Charsets.UTF_8)
            AttuneJson.decodeFromString(PairingPayload.serializer(), json).also { cached = it }
        } catch (e: Exception) {
            // Keystore key lost (e.g. device restored) or file damaged: the owner has to pair again.
            null
        }
    }

    @Synchronized
    fun save(payload: PairingPayload) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val ct = cipher.doFinal(AttuneJson.encodeToString(PairingPayload.serializer(), payload).toByteArray(Charsets.UTF_8))
        val iv = cipher.iv
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeBytes(byteArrayOf(iv.size.toByte()) + iv + ct)
        if (!tmp.renameTo(file)) throw java.io.IOException("could not save pairing")
        cached = payload
    }

    @Synchronized
    fun clear() {
        file.delete()
        cached = null
    }

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val ALIAS = "attune.pairing"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
