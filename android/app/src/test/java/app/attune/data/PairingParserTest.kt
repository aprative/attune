package app.attune.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PairingParserTest {
    // Keys and fingerprint from contracts/test-vectors.json.
    private fun payload(fingerprint: String = "3a5b97a94f09064ce7b5c785f6157fdc", apiBase: String = "https://attune.example.com/") = """
        { "v": 1, "apiBase": "$apiBase", "deviceId": "3f6c1f0e-8a52-4c1e-9a4b-2f7d7a1c0b11", "deviceToken": "tok",
          "userPublicKey": "eKy3aUlgx7I7srcE/LfsQ4aFArDj1IYRxIUCLImz0hk=",
          "processorPublicKey": "PUsOvgeHsNXozUOf654fLXVZEgDQPRPqcWAis8ot2SE=",
          "processorKeyFingerprint": "$fingerprint" }
    """.trimIndent()

    @Test
    fun acceptsValidPayload() {
        val r = PairingParser.parse(payload())
        assertTrue(r is PairingParseResult.Ok)
        r as PairingParseResult.Ok
        assertEquals("3a5b97a94f09064ce7b5c785f6157fdc", r.fingerprint)
        assertEquals("https://attune.example.com", r.payload.apiRoot)
    }

    @Test
    fun rejectsFingerprintMismatch() {
        assertTrue(PairingParser.parse(payload(fingerprint = "00".repeat(16))) is PairingParseResult.Invalid)
    }

    @Test
    fun rejectsPlainHttpAndGarbage() {
        assertTrue(PairingParser.parse(payload(apiBase = "http://attune.example.com")) is PairingParseResult.Invalid)
        assertTrue(PairingParser.parse("not json") is PairingParseResult.Invalid)
    }
}
