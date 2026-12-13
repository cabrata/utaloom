// SPDX-License-Identifier: GPL-3.0-only
// Adapted from Utaloom Android 3d5f33a, shazamkit/Shazam.kt and models/ShazamModels.kt. See NOTICE.md.
package com.utaloom.recognition

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.preparePost
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import java.net.URI
import java.util.UUID

/** Only service-returned metadata, never microphone samples or fingerprints. */
@kotlinx.serialization.Serializable
data class RecognitionResult(
    val trackId: String,
    val title: String,
    val artist: String,
    val coverArtUrl: String? = null,
    val shazamUrl: String? = null,
) {
    val searchQuery get() = "$title $artist".trim()
}

internal class NoRecognitionMatch : Exception("No match found. Move closer to the music and try again.")
internal class InvalidRecognitionResponse : Exception("Shazam returned an invalid response. Try again later.")
internal class ShazamServiceFailure(message: String) : Exception(message)

/** One consented attempt, one bounded request. No retries, cookies, location lookup or audio upload. */
internal class ShazamClient : AutoCloseable {
    private val client = HttpClient(OkHttp) {
        expectSuccess = false
        followRedirects = false
        install(HttpTimeout) {
            requestTimeoutMillis = 15_000
            connectTimeoutMillis = 5_000
            socketTimeoutMillis = 10_000
        }
        engine { config { retryOnConnectionFailure(false) } }
    }

    suspend fun recognize(signature: String, durationMs: Long, checkAllowed: () -> Unit): RecognitionResult {
        val body = requestBody(signature, durationMs)
        currentCoroutineContext().ensureActive()
        checkAllowed()
        val id = UUID.randomUUID().toString().uppercase()
        val requestId = UUID.randomUUID().toString()
        return client.preparePost("https://amp.shazam.com/discovery/v5/en/US/android/-/tag/$id/$requestId") {
            parameter("sync", "true")
            parameter("webv3", "true")
            parameter("sampling", "true")
            parameter("connected", "")
            parameter("shazamapiversion", "v3")
            parameter("sharehub", "true")
            parameter("video", "v3")
            // Protocol compatibility value preserved from the Android reference.
            header("User-Agent", "Dalvik/2.1.0 (Linux; U; Android 5.0.2; VS980 4G Build/LRX22G)")
            header("Content-Language", "en_US")
            contentType(ContentType.Application.Json)
            setBody(body)
        }.execute { response ->
            checkAllowed()
            if (!response.status.isSuccess()) throw when (response.status.value) {
                404 -> NoRecognitionMatch()
                429 -> ShazamServiceFailure("Shazam rate limit reached. Wait before trying again.")
                in 500..599 -> ShazamServiceFailure("Shazam is temporarily unavailable. Try again later.")
                else -> ShazamServiceFailure("Shazam recognition failed (HTTP ${response.status.value}).")
            }
            val channel = response.bodyAsChannel()
            val output = ByteArrayOutputStream()
            val chunk = ByteArray(8192)
            try {
                while (true) {
                    currentCoroutineContext().ensureActive()
                    checkAllowed()
                    val count = channel.readAvailable(chunk)
                    if (count == -1) break
                    if (output.size() + count > MAX_RESPONSE_BYTES) throw InvalidRecognitionResponse()
                    output.write(chunk, 0, count)
                }
                parseResponse(output.toString(Charsets.UTF_8))
            } finally {
                channel.cancel(null)
            }
        }
    }

    override fun close() = client.close()

    companion object {
        internal const val MAX_RESPONSE_BYTES = 512 * 1024
        private val json = Json { ignoreUnknownKeys = true }

        internal fun requestBody(signature: String, durationMs: Long, timestamp: Long = System.currentTimeMillis() / 1000): String {
            require(signature.startsWith("data:audio/vnd.shazam.sig;base64,") && signature.length in 40..131_072) {
                "Invalid audio fingerprint"
            }
            require(durationMs in 1..VibraSignature.MAX_SECONDS * 1000L) { "Invalid sample duration" }
            return buildJsonObject {
                // Neutral protocol fields, not the user's location. No geolocation permission or lookup.
                put("geolocation", buildJsonObject { put("altitude", 0); put("latitude", 0); put("longitude", 0) })
                put("signature", buildJsonObject {
                    put("samplems", durationMs)
                    put("timestamp", timestamp)
                    put("uri", signature)
                })
                put("timestamp", timestamp)
                put("timezone", "UTC")
            }.toString()
        }

        internal fun parseResponse(body: String): RecognitionResult {
            if (body.length > MAX_RESPONSE_BYTES) throw InvalidRecognitionResponse()
            try {
                val root = json.parseToJsonElement(body) as? JsonObject ?: throw InvalidRecognitionResponse()
                val trackValue = root["track"]
                if (trackValue == null || trackValue == JsonNull) throw NoRecognitionMatch()
                val track = trackValue as? JsonObject ?: throw InvalidRecognitionResponse()
                fun text(obj: JsonObject, key: String): String? {
                    val value = obj[key] ?: return null
                    if (value == JsonNull) return null
                    if (value !is JsonPrimitive || !value.isString) throw InvalidRecognitionResponse()
                    if (value.content.length > 2048) throw InvalidRecognitionResponse()
                    return value.content.trim().takeIf { it.isNotEmpty() }
                }
                val images = when (val value = track["images"]) {
                    null, JsonNull -> null
                    is JsonObject -> value
                    else -> throw InvalidRecognitionResponse()
                }
                return RecognitionResult(
                    trackId = text(track, "key") ?: text(root, "tagid").orEmpty(),
                    title = text(track, "title") ?: throw InvalidRecognitionResponse(),
                    artist = text(track, "subtitle") ?: throw InvalidRecognitionResponse(),
                    coverArtUrl = images?.let { safeHttps(text(it, "coverarthq") ?: text(it, "coverart")) },
                    shazamUrl = safeHttps(text(track, "url"), shazamOnly = true),
                )
            } catch (_: SerializationException) {
                throw InvalidRecognitionResponse()
            } catch (_: IllegalArgumentException) {
                throw InvalidRecognitionResponse()
            }
        }

        private fun safeHttps(value: String?, shazamOnly: Boolean = false): String? = value?.takeIf {
            runCatching {
                val uri = URI(it)
                uri.scheme.equals("https", true) && !uri.host.isNullOrBlank() && uri.userInfo == null &&
                    (!shazamOnly || uri.host.equals("shazam.com", true) || uri.host.endsWith(".shazam.com", true))
            }.getOrDefault(false)
        }
    }
}
