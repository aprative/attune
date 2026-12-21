package app.attune.crypto

import kotlinx.serialization.Serializable
import java.security.MessageDigest
import java.util.Base64

/** Envelope v1 from docs/CONTRACTS.md. `ct` is present only for JSON payloads (transcripts, voiceprints). */
@Serializable
data class Envelope(
    val v: Int = 1,
    val alg: String = ALG,
    val nonce: String,
    val keys: Map<String, String>,
    val ct: String? = null,
) {
    companion object {
        const val ALG = "xc20p1305+sealedbox"
    }
}

object Roles {
    const val PROCESSOR = "processor"
    const val USER = "user"
}

object B64 {
    fun encode(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)
    fun decode(text: String): ByteArray = Base64.getDecoder().decode(text)
}

object Fingerprint {
    /** Lowercase hex of the first 16 bytes of sha256(publicKeyRaw). */
    fun of(publicKey: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(publicKey).copyOf(16).joinToString("") { "%02x".format(it) }
}

class EnvelopeCrypto(private val sodium: SodiumOps) {

    class Sealed(val envelope: Envelope, val ciphertext: ByteArray)

    /** Binary payloads (audio clips): the returned ciphertext is the file body, the envelope is metadata. */
    fun encrypt(plaintext: ByteArray, aad: String, recipients: Map<String, ByteArray>): Sealed {
        require(recipients.isNotEmpty()) { "at least one recipient required" }
        val fileKey = sodium.randomBytes(LazySodiumOps.KEY_BYTES)
        try {
            val nonce = sodium.randomBytes(LazySodiumOps.NONCE_BYTES)
            val ct = sodium.aeadEncrypt(plaintext, aad.toByteArray(Charsets.UTF_8), nonce, fileKey)
            val keys = LinkedHashMap<String, String>()
            for ((role, pk) in recipients) keys[role] = B64.encode(sodium.boxSeal(fileKey, pk))
            return Sealed(Envelope(nonce = B64.encode(nonce), keys = keys), ct)
        } finally {
            fileKey.fill(0)
        }
    }

    /** JSON payloads: the ciphertext travels inside the envelope as `ct`. */
    fun encryptWithCt(plaintext: ByteArray, aad: String, recipients: Map<String, ByteArray>): Envelope {
        val sealed = encrypt(plaintext, aad, recipients)
        return sealed.envelope.copy(ct = B64.encode(sealed.ciphertext))
    }

    fun decrypt(
        envelope: Envelope,
        ciphertext: ByteArray,
        aad: String,
        role: String,
        publicKey: ByteArray,
        secretKey: ByteArray,
    ): ByteArray {
        if (envelope.v != 1 || envelope.alg != Envelope.ALG) throw SodiumException("unsupported envelope ${envelope.v}/${envelope.alg}")
        val wrapped = envelope.keys[role] ?: throw SodiumException("envelope has no key for role '$role'")
        val fileKey = sodium.boxSealOpen(B64.decode(wrapped), publicKey, secretKey)
        try {
            return sodium.aeadDecrypt(ciphertext, aad.toByteArray(Charsets.UTF_8), B64.decode(envelope.nonce), fileKey)
        } finally {
            fileKey.fill(0)
        }
    }

    fun decryptCt(envelope: Envelope, aad: String, role: String, publicKey: ByteArray, secretKey: ByteArray): ByteArray {
        val ct = envelope.ct ?: throw SodiumException("envelope has no ct field")
        return decrypt(envelope, B64.decode(ct), aad, role, publicKey, secretKey)
    }
}
