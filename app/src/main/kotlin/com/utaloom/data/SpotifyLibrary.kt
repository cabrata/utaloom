package com.utaloom.data

import com.sun.net.httpserver.HttpServer
import com.utaloom.innertube.YouTube
import com.utaloom.innertube.models.SongItem
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.*
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.awt.Desktop
import java.net.InetSocketAddress
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.TimeUnit

internal data class SpotifyRow(val id: String, val name: String, val subtitle: String, val image: String?, val seconds: Int = 0)
internal data class SpotifyPage(val items: List<SpotifyRow>, val next: Int?)

private fun JsonObject.string(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull
private fun JsonObject.cover() = ((get("images") as? JsonArray)?.firstOrNull() as? JsonObject)?.string("url")
    ?.takeIf { it.startsWith("https://") }

internal fun spotifyPage(page: JsonObject, offset: Int, playlists: Boolean): SpotifyPage {
    val raw = page.getValue("items").jsonArray
    val rows = raw.mapNotNull { entry ->
        val item = entry as? JsonObject ?: return@mapNotNull null
        val obj = if (playlists) item else (item["item"] as? JsonObject ?: item["track"] as? JsonObject) ?: return@mapNotNull null
        if (!playlists && obj.string("type") != "track") return@mapNotNull null
        val id = obj.string("id")?.takeIf { it.matches(Regex("[a-zA-Z0-9]{22}")) } ?: return@mapNotNull null
        val name = obj.string("name") ?: return@mapNotNull null
        if (playlists) SpotifyRow(id, name, (obj["owner"] as? JsonObject)?.string("display_name").orEmpty(), obj.cover())
        else SpotifyRow(id, name, (obj["artists"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.string("name") }.joinToString(),
            (obj["album"] as? JsonObject)?.cover(), (obj.string("duration_ms")?.toIntOrNull() ?: 0) / 1000)
    }
    return SpotifyPage(rows, (offset + raw.size).takeIf { raw.isNotEmpty() && !page.string("next").isNullOrEmpty() })
}

/** A public desktop client. Authorization is read-only and lives in memory until disconnect or exit. */
internal object SpotifyLibrary {
    const val REDIRECT = "http://127.0.0.1:43817/callback"
    private const val accounts = "https://accounts.spotify.com"
    private val http = OkHttpClient.Builder().callTimeout(20, TimeUnit.SECONDS).followRedirects(false).build()
    private val connectedState = MutableStateFlow(false)
    val connected = connectedState.asStateFlow()
    @Volatile private var token: String? = null
    private fun random() = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(48).also { SecureRandom().nextBytes(it) })

    fun disconnect() {
        token = null
        connectedState.value = false
    }

    suspend fun connect(client: String) = withContext(Dispatchers.IO) {
        require(client.matches(Regex("[a-zA-Z0-9]{32}")))
        check(!Stores.settings.value.offlineMode)
        val state = random()
        val verifier = random()
        val challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))
        val answer = CompletableDeferred<String>()
        val redirect = URI(REDIRECT)
        val server = HttpServer.create(InetSocketAddress(redirect.host, redirect.port), 0)
        try {
            server.createContext(redirect.path) { exchange ->
                exchange.use {
                    val params = exchange.requestURI.rawQuery.orEmpty().split("&").associate {
                        it.substringBefore("=") to URLDecoder.decode(it.substringAfter("=", ""), Charsets.UTF_8)
                    }
                    val valid = exchange.requestMethod == "GET" && exchange.requestURI.path == redirect.path && params["state"] == state
                    val code = params["code"]?.takeIf { valid && it.isNotBlank() }
                    val message = if (code != null) "Return to Utaloom." else "Spotify authorization was not completed."
                    val bytes = message.toByteArray()
                    exchange.sendResponseHeaders(if (code != null) 200 else 400, bytes.size.toLong())
                    exchange.responseBody.use { it.write(bytes) }
                    if (valid) answer.complete(code.orEmpty())
                }
            }
            server.start()
            val uri = "$accounts/authorize?response_type=code&client_id=$client&state=$state" +
                "&redirect_uri=" + URLEncoder.encode(REDIRECT, Charsets.UTF_8) +
                "&code_challenge_method=S256&code_challenge=$challenge&scope=user-library-read%20playlist-read-private%20playlist-read-collaborative"
            Desktop.getDesktop().browse(URI(uri))
            val code = withTimeoutOrNull(120_000) { answer.await() }
            check(!code.isNullOrBlank())
            val body = FormBody.Builder().add("grant_type", "authorization_code").add("client_id", client)
                .add("code", code).add("redirect_uri", REDIRECT).add("code_verifier", verifier).build()
            val access = request(Request.Builder().url("$accounts/api/token").post(body).build()).string("access_token")
            ensureActive()
            token = requireNotNull(access)
            connectedState.value = true
        } finally { server.stop(0) }
    }

    private fun request(request: Request): JsonObject {
        check(!Stores.settings.value.offlineMode)
        return http.newCall(request).execute().use {
            if (it.code == 401) disconnect()
            check(it.isSuccessful)
            Json.parseToJsonElement(it.body.string()).jsonObject
        }
    }

    suspend fun page(playlist: String?, offset: Int): SpotifyPage = runInterruptible(Dispatchers.IO) {
        val endpoint = when (playlist) {
            null -> "me/playlists"
            "liked" -> "me/tracks"
            else -> {
                require(playlist.matches(Regex("[a-zA-Z0-9]{22}")))
                "playlists/$playlist/items"
            }
        }
        val request = Request.Builder().url("https://api.spotify.com/v1/$endpoint?limit=50&offset=$offset")
            .header("Authorization", "Bearer ${requireNotNull(token)}").build()
        spotifyPage(request(request), offset, playlist == null)
    }

    suspend fun match(row: SpotifyRow): Song? {
        if (Stores.settings.value.offlineMode) return null
        val hits = YouTube.search("${row.name} ${row.subtitle}", YouTube.SearchFilter.FILTER_SONG)
            .getOrNull()?.items?.filterIsInstance<SongItem>() ?: return null
        val settings = Stores.settings.value
        return bestMatch(hits.filter { (!settings.hideExplicit || !it.explicit) && it.title.contains(row.name, true) },
            row.seconds, row.subtitle)?.toSong()
    }
}
