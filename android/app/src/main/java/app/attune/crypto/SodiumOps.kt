package app.attune.crypto

import com.goterl.lazysodium.Sodium

/**
 * The libsodium primitives envelope v1 needs. An interface so the envelope code is plain Kotlin and runs
 * both on the phone (lazysodium-android) and in JVM unit tests (lazysodium-java).
 */
interface SodiumOps {
    fun randomBytes(size: Int): ByteArray
    fun aeadEncrypt(plaintext: ByteArray, aad: ByteArray, nonce: ByteArray, key: ByteArray): ByteArray
    fun aeadDecrypt(ciphertext: ByteArray, aad: ByteArray, nonce: ByteArray, key: ByteArray): ByteArray
    fun boxSeal(message: ByteArray, recipientPublicKey: ByteArray): ByteArray
    fun boxSealOpen(sealed: ByteArray, publicKey: ByteArray, secretKey: ByteArray): ByteArray
}

class SodiumException(message: String) : Exception(message)

/** Works with any lazysodium native binding: `SodiumAndroid()` on the phone, `SodiumJava()` in tests. */
class LazySodiumOps(private val sodium: Sodium) : SodiumOps {

    init {
        if (sodium.sodium_init() < 0) throw SodiumException("libsodium failed to initialise")
    }

    override fun randomBytes(size: Int): ByteArray = ByteArray(size).also { sodium.randombytes_buf(it, size) }

    override fun aeadEncrypt(plaintext: ByteArray, aad: ByteArray, nonce: ByteArray, key: ByteArray): ByteArray {
        require(nonce.size == NONCE_BYTES) { "nonce must be $NONCE_BYTES bytes" }
        require(key.size == KEY_BYTES) { "key must be $KEY_BYTES bytes" }
        val out = ByteArray(plaintext.size + AEAD_TAG_BYTES)
        val outLen = LongArray(1)
        val rc = sodium.crypto_aead_xchacha20poly1305_ietf_encrypt(
            out, outLen, plaintext, plaintext.size.toLong(), aad, aad.size.toLong(), null, nonce, key,
        )
        if (rc != 0) throw SodiumException("AEAD encryption failed")
        return out.copyOf(outLen[0].toInt())
    }

    override fun aeadDecrypt(ciphertext: ByteArray, aad: ByteArray, nonce: ByteArray, key: ByteArray): ByteArray {
        if (ciphertext.size < AEAD_TAG_BYTES) throw SodiumException("ciphertext too short")
        val out = ByteArray(ciphertext.size - AEAD_TAG_BYTES)
        val outLen = LongArray(1)
        val rc = sodium.crypto_aead_xchacha20poly1305_ietf_decrypt(
            out, outLen, null, ciphertext, ciphertext.size.toLong(), aad, aad.size.toLong(), nonce, key,
        )
        if (rc != 0) throw SodiumException("AEAD decryption failed (wrong key, aad or corrupted data)")
        return out.copyOf(outLen[0].toInt())
    }

    override fun boxSeal(message: ByteArray, recipientPublicKey: ByteArray): ByteArray {
        require(recipientPublicKey.size == KEY_BYTES) { "public key must be $KEY_BYTES bytes" }
        val out = ByteArray(message.size + SEAL_BYTES)
        if (sodium.crypto_box_seal(out, message, message.size.toLong(), recipientPublicKey) != 0) {
            throw SodiumException("crypto_box_seal failed")
        }
        return out
    }

    override fun boxSealOpen(sealed: ByteArray, publicKey: ByteArray, secretKey: ByteArray): ByteArray {
        if (sealed.size < SEAL_BYTES) throw SodiumException("sealed box too short")
        val out = ByteArray(sealed.size - SEAL_BYTES)
        if (sodium.crypto_box_seal_open(out, sealed, sealed.size.toLong(), publicKey, secretKey) != 0) {
            throw SodiumException("crypto_box_seal_open failed (not sealed to this key pair)")
        }
        return out
    }

    companion object {
        const val KEY_BYTES = 32
        const val NONCE_BYTES = 24
        const val AEAD_TAG_BYTES = 16
        const val SEAL_BYTES = 48
    }
}
