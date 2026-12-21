package app.attune.data

import app.attune.crypto.B64
import app.attune.crypto.Envelope
import app.attune.crypto.Fingerprint
import app.attune.crypto.Roles
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

val AttuneJson = Json {
    encodeDefaults = true
    explicitNulls = false
    ignoreUnknownKeys = true
}

object Iso {
    private val formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC)
    fun format(epochMs: Long): String = formatter.format(Instant.ofEpochMilli(epochMs))
}

@Serializable
data class PairingPayload(
    val v: Int,
    val apiBase: String,
    val deviceId: String,
    val deviceToken: String,
    val userPublicKey: String,
    val processorPublicKey: String,
    val processorKeyFingerprint: String,
) {
    val apiRoot: String get() = apiBase.trimEnd('/')

    fun recipients(): Map<String, ByteArray> = linkedMapOf(
        Roles.PROCESSOR to B64.decode(processorPublicKey),
        Roles.USER to B64.decode(userPublicKey),
    )
}

@Serializable
data class SoundMeta(
    val speechRatio: Double,
    val musicRatio: Double,
    val singingRatio: Double,
    val mediaPlaying: Boolean,
)

@Serializable
data class ClipMeta(
    val clipId: String,
    val kind: String,
    val personLabel: String? = null,
    val startedAt: String,
    val endedAt: String,
    val durationMs: Long,
    val codec: String = "aac-lc/m4a",
    val sampleRate: Int = 16000,
    val sound: SoundMeta,
    val envelope: Envelope,
) {
    companion object {
        const val KIND_SPEECH = "speech"
        const val KIND_ENROLLMENT = "enrollment"
    }
}

@Serializable
data class DeviceEvent(
    val eventId: String,
    val kind: String,
    val startedAt: String,
    val endedAt: String,
    val detail: JsonObject = JsonObject(emptyMap()),
) {
    companion object {
        const val KIND_SINGING = "singing"
        const val KIND_MUSIC_DROPPED = "music_dropped"
        const val KIND_GAP = "gap"
    }
}

@Serializable
data class EventsBody(val events: List<DeviceEvent>)

sealed interface PairingParseResult {
    data class Ok(val payload: PairingPayload, val fingerprint: String) : PairingParseResult
    data class Invalid(val reason: String) : PairingParseResult
}

object PairingParser {
    private val uuid = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")

    fun parse(text: String): PairingParseResult {
        val payload = try {
            AttuneJson.decodeFromString(PairingPayload.serializer(), text.trim())
        } catch (e: SerializationException) {
            return PairingParseResult.Invalid("This is not a valid Attune pairing code.")
        } catch (e: IllegalArgumentException) {
            return PairingParseResult.Invalid("This is not a valid Attune pairing code.")
        }
        if (payload.v != 1) return PairingParseResult.Invalid("Unsupported pairing code version ${payload.v}.")
        if (!payload.apiBase.startsWith("https://")) return PairingParseResult.Invalid("The server address must start with https://")
        if (!uuid.matches(payload.deviceId)) return PairingParseResult.Invalid("The device id is not a valid UUID.")
        if (payload.deviceToken.isBlank()) return PairingParseResult.Invalid("The device token is missing.")
        val userPk = decodeKey(payload.userPublicKey) ?: return PairingParseResult.Invalid("The user public key is not a 32-byte key.")
        val processorPk = decodeKey(payload.processorPublicKey)
            ?: return PairingParseResult.Invalid("The processor public key is not a 32-byte key.")
        if (userPk.contentEquals(processorPk)) return PairingParseResult.Invalid("The user and processor keys must differ.")
        val fingerprint = Fingerprint.of(processorPk)
        if (!fingerprint.equals(payload.processorKeyFingerprint.trim(), ignoreCase = true)) {
            return PairingParseResult.Invalid("The processor key does not match its fingerprint. Do not use this code.")
        }
        return PairingParseResult.Ok(payload, fingerprint)
    }

    private fun decodeKey(b64: String): ByteArray? =
        try {
            B64.decode(b64).takeIf { it.size == 32 }
        } catch (e: IllegalArgumentException) {
            null
        }
}
