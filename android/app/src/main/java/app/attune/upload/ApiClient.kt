package app.attune.upload

import app.attune.data.AttuneJson
import app.attune.data.EventsBody
import app.attune.data.PairingPayload
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File

sealed interface SyncOutcome {
    data class Requested(val runRequestedAt: String?) : SyncOutcome
    data class TooSoon(val retryAfterSec: Long?) : SyncOutcome
    data class Failed(val code: Int) : SyncOutcome
}

/** Device side of the web API in docs/CONTRACTS.md. Calls are blocking; run them off the main thread. */
class ApiClient(private val pairing: PairingPayload, private val http: OkHttpClient) {

    /** `POST /api/clips`. Returns the HTTP status. */
    fun postClip(metaJson: String, body: File): Int {
        val multipart = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("meta", metaJson)
            .addFormDataPart("file", body.name, body.asRequestBody(OCTET))
            .build()
        return execute(request("/api/clips").post(multipart).build())
    }

    /** `POST /api/events`. Returns the HTTP status. */
    fun postEvents(body: EventsBody): Int {
        val json = AttuneJson.encodeToString(EventsBody.serializer(), body)
        return execute(request("/api/events").post(json.toRequestBody(JSON)).build())
    }

    /** `POST /api/sync`: 202 `{runRequestedAt}` or 429 `{retryAfterSec}`. */
    fun requestSync(): SyncOutcome {
        http.newCall(request("/api/sync").post("{}".toRequestBody(JSON)).build()).execute().use { resp ->
            val json = runCatching { AttuneJson.parseToJsonElement(resp.body?.string().orEmpty()) as JsonObject }.getOrNull()
            return when (resp.code) {
                202, 200 -> SyncOutcome.Requested(json?.get("runRequestedAt")?.jsonPrimitive?.content)
                429 -> SyncOutcome.TooSoon(
                    json?.get("retryAfterSec")?.jsonPrimitive?.longOrNull ?: resp.header("Retry-After")?.toLongOrNull(),
                )
                else -> SyncOutcome.Failed(resp.code)
            }
        }
    }

    private fun request(path: String) =
        Request.Builder().url(pairing.apiRoot + path).header("Authorization", "Bearer ${pairing.deviceToken}")

    private fun execute(request: Request): Int = http.newCall(request).execute().use { it.code }

    private companion object {
        val OCTET = "application/octet-stream".toMediaType()
        val JSON = "application/json".toMediaType()
    }
}
