package app.attune.crypto

import app.attune.data.AttuneJson
import app.attune.data.ClipMeta
import app.attune.data.SoundMeta
import com.goterl.lazysodium.SodiumJava
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest

/** Decrypts contracts/test-vectors.json (made by PyNaCl) and round-trips our own envelopes. */
class EnvelopeInteropTest {

    private val vectors: JsonObject = AttuneJson.parseToJsonElement(
        javaClass.classLoader!!.getResource("test-vectors.json")!!.readText(),
    ).jsonObject

    private val crypto = EnvelopeCrypto(LazySodiumOps(SodiumJava()))

    private fun key(party: String, field: String) = B64.decode(vectors[party]!!.jsonObject[field]!!.jsonPrimitive.content)
    private fun str(obj: JsonObject, field: String) = obj[field]!!.jsonPrimitive.content
    private fun envelope(obj: JsonObject) = AttuneJson.decodeFromJsonElement(Envelope.serializer(), obj["envelope"]!!)

    private val userPk = key("user", "publicKey")
    private val userSk = key("user", "secretKey")
    private val processorPk = key("processor", "publicKey")
    private val processorSk = key("processor", "secretKey")

    @Test
    fun decryptsClipVectorWithUserKey() {
        val clip = vectors["clip"]!!.jsonObject
        val env = envelope(clip)
        val ct = B64.decode(str(clip, "ciphertext"))
        val plain = crypto.decrypt(env, ct, str(clip, "aad"), Roles.USER, userPk, userSk)
        assertEquals(str(clip, "plaintextSha256"), sha256Hex(plain))

        val viaProcessor = crypto.decrypt(env, ct, str(clip, "aad"), Roles.PROCESSOR, processorPk, processorSk)
        assertArrayEquals(plain, viaProcessor)
    }

    @Test
    fun clipVectorRejectsWrongAad() {
        val clip = vectors["clip"]!!.jsonObject
        assertThrows(SodiumException::class.java) {
            crypto.decrypt(envelope(clip), B64.decode(str(clip, "ciphertext")), "wrong-id", Roles.USER, userPk, userSk)
        }
    }

    @Test
    fun decryptsTranscriptVector() {
        val t = vectors["transcript"]!!.jsonObject
        val plain = crypto.decryptCt(envelope(t), str(t, "aad"), Roles.USER, userPk, userSk)
        assertEquals(str(t, "plaintext"), String(plain, Charsets.UTF_8))
    }

    @Test
    fun fingerprintMatchesVector() {
        assertEquals(str(vectors["processor"]!!.jsonObject, "fingerprint"), Fingerprint.of(processorPk))
    }

    @Test
    fun roundTripsBinaryEnvelopeForBothRecipients() {
        val clipId = "0b7f3c1e-2d4a-4f6b-8c9d-1e2f3a4b5c6d"
        val plaintext = ByteArray(5000) { (it * 31).toByte() }
        val sealed = crypto.encrypt(plaintext, clipId, linkedMapOf(Roles.PROCESSOR to processorPk, Roles.USER to userPk))

        assertEquals(1, sealed.envelope.v)
        assertEquals("xc20p1305+sealedbox", sealed.envelope.alg)
        assertEquals(24, B64.decode(sealed.envelope.nonce).size)
        assertEquals(plaintext.size + 16, sealed.ciphertext.size)
        assertEquals(32 + 48, B64.decode(sealed.envelope.keys.getValue(Roles.USER)).size)
        assertNull(sealed.envelope.ct)

        assertArrayEquals(plaintext, crypto.decrypt(sealed.envelope, sealed.ciphertext, clipId, Roles.USER, userPk, userSk))
        assertArrayEquals(
            plaintext,
            crypto.decrypt(sealed.envelope, sealed.ciphertext, clipId, Roles.PROCESSOR, processorPk, processorSk),
        )
    }

    @Test
    fun roundTripsJsonEnvelopeThroughSerialization() {
        val id = "9d2a6b7e-1c3f-4e5a-8b9c-0d1e2f3a4b5c"
        val text = """{"v":1,"hello":"world"}"""
        val env = crypto.encryptWithCt(text.toByteArray(), id, linkedMapOf(Roles.PROCESSOR to processorPk, Roles.USER to userPk))
        val wire = AttuneJson.encodeToString(Envelope.serializer(), env)
        val parsed = AttuneJson.decodeFromString(Envelope.serializer(), wire)
        assertEquals(text, String(crypto.decryptCt(parsed, id, Roles.USER, userPk, userSk)))
    }

    @Test
    fun clipMetaMatchesContractShape() {
        val sealed = crypto.encrypt(byteArrayOf(1, 2, 3), "c1", linkedMapOf(Roles.PROCESSOR to processorPk, Roles.USER to userPk))
        val meta = ClipMeta(
            clipId = "c1", kind = ClipMeta.KIND_SPEECH, startedAt = "2026-12-20T18:04:05.123Z",
            endedAt = "2026-12-20T18:05:06.357Z", durationMs = 61234,
            sound = SoundMeta(0.82, 0.1, 0.0, false), envelope = sealed.envelope,
        )
        val json = AttuneJson.parseToJsonElement(AttuneJson.encodeToString(ClipMeta.serializer(), meta)).jsonObject
        assertEquals(
            setOf("clipId", "kind", "startedAt", "endedAt", "durationMs", "codec", "sampleRate", "sound", "envelope"),
            json.keys,
        )
        assertEquals("aac-lc/m4a", json["codec"]!!.jsonPrimitive.content)
        assertEquals(16000, json["sampleRate"]!!.jsonPrimitive.int)
        val envJson = json["envelope"]!!.jsonObject
        assertEquals(setOf("v", "alg", "nonce", "keys"), envJson.keys)
        assertEquals(setOf("processor", "user"), envJson["keys"]!!.jsonObject.keys)
        assertFalse(json.containsKey("personLabel"))

        val enrollment = AttuneJson.encodeToString(ClipMeta.serializer(), meta.copy(kind = ClipMeta.KIND_ENROLLMENT, personLabel = "me"))
        assertTrue(enrollment.contains("\"personLabel\":\"me\""))
    }

    private fun sha256Hex(bytes: ByteArray) =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
