package com.utaloom.platform

import com.utaloom.data.SpotifyRow
import com.utaloom.data.Stores
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.swing.Swing
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.cef.CefClient
import org.cef.browser.CefBrowser
import org.cef.browser.CefFrame
import org.cef.browser.CefMessageRouter
import org.cef.callback.CefQueryCallback
import org.cef.handler.CefMessageRouterHandlerAdapter
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.GraphicsEnvironment
import java.net.URI
import javax.swing.JFrame
import javax.swing.SwingUtilities

private const val PLAYER = "https://open.spotify.com"
private val libraryPages = setOf("", "/collection", "/collection/playlists", "/collection/tracks")
private val spotifyId = Regex("[A-Za-z0-9]{22}")
private val localePrefix = Regex("^/intl-[a-zA-Z-]+/")
private val spotifyImage = Regex("https://i\\.scdn\\.co/image/[a-zA-Z0-9]+")
private val reader by lazy {
    checkNotNull(SpotifyWebSession::class.java.getResourceAsStream("/spotify/library.js")).bufferedReader().use { it.readText() }
}

internal fun spotifyWebPath(url: String): String? {
    val uri = runCatching { URI(url) }.getOrNull() ?: return null
    if (uri.scheme != "https" || uri.rawAuthority != "open.spotify.com") return null
    return uri.rawPath.replaceFirst(localePrefix, "/").trimEnd('/')
}

internal fun spotifyCollectionPath(playlist: String?): String = when (playlist) {
    null -> "/collection/playlists"
    "liked" -> "/collection/tracks"
    else -> { require(spotifyId.matches(playlist)); "/playlist/$playlist" }
}

@Serializable
internal data class SpotifyWebItem(
    val id: String, val name: String, val subtitle: String = "", val image: String? = null,
    val seconds: Int = 0, val index: Int = 0,
)

@Serializable
private data class Viewport(val request: Long, val state: String, val rows: List<SpotifyWebItem>, val end: Boolean)

/** The web player recycles rows as it scrolls. Row numbers preserve duplicates in playlists. */
internal class SpotifyWebRows(private val playlists: Boolean) {
    private val seen = mutableSetOf<String>()
    val items = mutableListOf<SpotifyRow>()

    fun append(rows: List<SpotifyWebItem>): Boolean {
        val before = items.size
        for (row in rows) {
            if (!spotifyId.matches(row.id) || row.name.isBlank() || row.name.length > 512 || row.subtitle.length > 1024) continue
            val key = if (playlists || row.index <= 0) row.id else row.index.toString()
            if (!seen.add(key)) continue
            items += SpotifyRow(row.id, row.name, row.subtitle, row.image?.takeIf(spotifyImage::matches),
                row.seconds.coerceIn(0, 86_400))
        }
        return items.size != before
    }
}

internal class SpotifyLoginExpired : IllegalStateException()

/**
 * The same in-app Chromium profile used for Spotify sign-in opens the requested
 * Web Player view. Only rendered collection labels pass through the message router.
 */
internal class SpotifyWebSession private constructor(private val client: CefClient) : AutoCloseable {
    private val replies = Channel<Pair<String, String>>(Channel.CONFLATED)
    private val router = CefMessageRouter.create(
        CefMessageRouter.CefMessageRouterConfig("utaloomLibrary", "utaloomCancelLibrary"),
        object : CefMessageRouterHandlerAdapter() {
            override fun onQuery(browser: CefBrowser, frame: CefFrame, id: Long, request: String, persistent: Boolean,
                callback: CefQueryCallback): Boolean {
                if (browser.isPopup || !frame.isMain || persistent || request.length > 512_000) return false
                val path = spotifyWebPath(frame.url) ?: return false
                replies.trySend(path to request)
                callback.success("")
                return true
            }
        }
    )
    private val browser: CefBrowser
    private val frame = JFrame("Spotify Library")
    private var counter = 0L
    @Volatile private var closed = false

    init {
        client.addMessageRouter(router)
        browser = client.createBrowser("about:blank", false, false)
        // Give Chromium a real viewport for Spotify's virtualized lists.
        frame.add(browser.uiComponent, BorderLayout.CENTER)
        val bounds = GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
        frame.preferredSize = Dimension(minOf(bounds.width, 1080), minOf(bounds.height, 800))
        frame.pack()
        browser.createImmediately()
    }

    private suspend fun snapshot(collection: String?, mode: String): Viewport? {
        if (closed || Stores.settings.value.offlineMode) return null
        val path = withContext(Dispatchers.Swing) {
            val url = if (closed) "" else browser.url.orEmpty()
            if (url.startsWith("https://accounts.spotify.com/")) throw SpotifyLoginExpired()
            spotifyWebPath(url)
        } ?: return null
        // Some versions of the web player redirect the collection index to Home
        // and render playlists in the sidebar. Track pages must match exactly.
        if (collection == null) {
            if (path !in libraryPages) return null
        } else if (path != collection) return null
        val serial = ++counter
        val script = "if (location.origin === '$PLAYER') { ($reader)($serial,'$mode') }"
        withContext(Dispatchers.Swing) {
            if (!closed) browser.executeJavaScript(script, PLAYER + path, 0)
        }
        return withTimeoutOrNull(1500) {
            val (sender, message) = replies.receiveCatching().getOrNull() ?: return@withTimeoutOrNull null
            if (sender != path) return@withTimeoutOrNull null
            runCatching { Json.decodeFromString<Viewport>(message) }.getOrNull()?.takeIf { it.request == serial }
        }
    }

    private suspend fun read(playlist: String?, onPage: (List<SpotifyRow>) -> Unit) {
        val path = spotifyCollectionPath(playlist)
        val results = SpotifyWebRows(playlist == null)
        withContext(Dispatchers.Swing) {
            check(!closed && !Stores.settings.value.offlineMode)
            browser.loadURL(PLAYER + path)
        }
        var idle = 0
        var settled = 0
        var guestFrames = 0
        while (!closed && !Stores.settings.value.offlineMode && results.items.size < 100_000) {
            delay(350)
            val page = snapshot(path.takeIf { playlist != null }, if (playlist == null) "playlists" else "tracks")
            // A login button can be painted briefly before Spotify restores the account.
            guestFrames = if (page?.state == "guest") guestFrames + 1 else 0
            if (guestFrames >= 8) throw SpotifyLoginExpired()
            if (page?.state == "ready" && results.append(page.rows)) {
                onPage(results.items.toList())
                idle = 0
                settled = 0
            } else idle++
            // Wait for lazy loading to settle before accepting the end or an empty library.
            if (page?.end == true && (page.state == "ready" || page.state == "empty")) {
                if (++settled >= (if (results.items.isEmpty()) 8 else 4)) break
            } else settled = 0
            check(idle < 55) { "Spotify did not finish loading the collection" }
        }
    }

    override fun close() {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater { close() }
            return
        }
        if (closed) return
        closed = true
        replies.close()
        client.removeMessageRouter(router)
        browser.close(true)
        frame.dispose()
        router.dispose()
        client.dispose()
    }

    companion object {
        suspend fun readCollection(playlist: String?, onPage: (List<SpotifyRow>) -> Unit) {
            var client: CefClient? = null
            var view: SpotifyWebSession? = null
            try {
                withContext(Dispatchers.IO) { client = WebLogin.newBrowserClient() }
                withContext(Dispatchers.Swing) { view = SpotifyWebSession(checkNotNull(client)) }
                checkNotNull(view).read(playlist, onPage)
            } finally {
                withContext(NonCancellable + Dispatchers.Swing) { view?.close() ?: client?.dispose() }
            }
        }
    }
}
