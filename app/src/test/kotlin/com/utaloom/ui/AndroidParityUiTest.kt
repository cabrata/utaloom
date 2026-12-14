@file:Suppress("DEPRECATION", "INVISIBLE_REFERENCE", "INVISIBLE_MEMBER")

package com.utaloom.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.KeyEvent as ComposeKeyEvent
import androidx.compose.ui.input.key.toComposeEvent
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.FrameRecomposer
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.PlatformContext
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.scene.CanvasLayersComposeScene
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsOwner
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.utaloom.data.LibraryState
import com.utaloom.data.LocalPlaylist
import com.utaloom.data.Paths
import com.utaloom.data.Settings
import com.utaloom.data.Song
import com.utaloom.data.Stores
import com.utaloom.innertube.YouTube
import com.utaloom.playback.AudioOutputDevice
import com.utaloom.playback.AudioOutputState
import com.utaloom.playback.AudioQualityInfo
import com.utaloom.playback.PlayedAudio
import com.utaloom.playback.Player
import com.utaloom.playback.PlayerState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.json.Json
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Surface as RasterSurface
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.awt.Canvas
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.io.File

/** Real scene input, not SemanticsActions.OnClick/SetText shortcuts. No audio engine or network needed. */
// ponytail: pinned scene API avoids a test dependency; migrate to compose-ui-test when upgrading Compose.
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class AndroidParityUiTest {
    private var previousLanguage: String? = null
    @org.junit.After
    fun restoreLanguage() {
        previousLanguage?.let { language ->
            Stores.settings.update { it.copy(interfaceLanguage = language) }
            Stores.settings.flush()
        }
    }

    @Before
    fun storesMustUseBuildTestData() {
        val os = System.getProperty("os.name").lowercase()
        val base = if ("win" in os) System.getenv("APPDATA") else System.getenv("XDG_DATA_HOME")
        assumeTrue("Requires isolated Stores environment under build, never a real profile",
            "mac" !in os && base != null && File(base).canonicalFile.toPath().startsWith(File("build").canonicalFile.toPath()))
        previousLanguage = Stores.settings.value.interfaceLanguage
        Stores.settings.update { it.copy(interfaceLanguage = "en") }
        configureImageLoader()
    }

    @Test
    fun glassSyncedLyricsKeepOtherLinesReadableInDarkAndLight() {
        val settings = Stores.settings.value
        val state = Player::class.java.getDeclaredField("_state").apply { isAccessible = true }.get(Player)
            as kotlinx.coroutines.flow.MutableStateFlow<PlayerState>
        val previous = state.value
        val track = Song("glasslyric1", "Glass lyric fixture", listOf("Utaloom"), duration = 30)
        val first = "Soft light on the water"
        val second = "The city wakes again"
        val third = "Footsteps fade into the blue"
        val fixture = com.utaloom.shared.Lyrics("Fixture", true, listOf(
            com.utaloom.shared.LyricLine(1_000L, first),
            com.utaloom.shared.LyricLine(6_000L, second),
            com.utaloom.shared.LyricLine(11_000L, third),
        ), listOf(first, second, third).joinToString("\n"))
        try {
            kotlinx.coroutines.runBlocking {
                com.utaloom.lyrics.LyricsRepository.cached(track.id, settings.lyricsProviders) { fixture }
            }
            for ((mode, width) in listOf("dark" to 620, "light" to 380)) {
                Stores.settings.update { settings.copy(appStyle = "glass", darkMode = mode, offlineMode = true,
                    lyricsRomanize = false) }
                state.value = PlayerState(queue = listOf(track), index = 0, durationMs = 30_000, positionMs = 3_000)
                Scene(width, 570) { LyricsPanel(compact = width < 400) }.use { ui ->
                    ui.await("Synced lyric fixture") { ui.find(third) != null }
                    ui.frame(42)
                    ui.assertFits(first)
                    ui.assertFits(second)
                    ui.assertFits(third)
                    assertTrue(ui.enabled(second))
                    ui.capture("synced-glass-$mode-first")
                    ui.hover(second)
                    ui.frame(42)
                    ui.capture("synced-glass-$mode-hover")
                    // Advance the cached track without starting playback or accessing the network.
                    state.value = state.value.copy(positionMs = 7_000)
                    ui.hoverAt(Offset(0f, 0f))
                    ui.frame(48)
                    ui.assertFits(second)
                    assertTrue(ui.enabled(third))
                    ui.capture("synced-glass-$mode-second")
                }
            }
        } finally {
            state.value = previous
            Stores.settings.update { settings }
            com.utaloom.lyrics.LyricsRepository.invalidate(track.id)
        }
    }

    @Test
    fun switchInterfaceLanguageAndScheduleSleepWithoutChangingCatalog() {
        val original = Stores.settings.value
        try {
            Stores.settings.update { Settings(offlineMode = true, contentLanguage = "en") }
            Scene(1100, 860) { SettingsScreen(isMobile = false) }.use { ui ->
                ui.click("Appearance")
                ui.click("Interface language: English")
                ui.click("Bahasa Indonesia")
                ui.requireText("Bahasa antarmuka")
                ui.requireText("Gaya aplikasi")
                assertEquals("id", Stores.settings.value.interfaceLanguage)
                assertEquals("en", Stores.settings.value.contentLanguage)
                ui.capture("appearance-indonesia")
                ui.click("Bahasa antarmuka: Bahasa Indonesia")
                ui.click("English")
                ui.requireText("App style")
            }
            Scene(900, 950) { AudioSettings() }.use { ui ->
                ui.requireText("Automatic sleep timer")
                ui.click("Schedule sleep timer")
                assertTrue(Stores.settings.value.autoSleepEnabled)
                ui.requireText("From: 22:00")
                ui.requireText("Until: 05:00")
                ui.requireText("Sleep after: 30 min")
            }
        } finally { Stores.settings.update { original } }
    }

    @Test
    fun spotifyLoginIncludesCanvasAndLibraryWithoutDeveloperControls() {
        val settings = Stores.settings.value
        var attempts = 0
        try {
            Stores.settings.update { Settings(offlineMode = false, interfaceLanguage = "id") }
            Scene(400, 800) {
                SpotifyScreen(null, "Spotify Library") {
                    attempts++
                    kotlinx.coroutines.awaitCancellation()
                }
            }.use { ui ->
                ui.assertFits("Masuk ke Spotify")
                assertTrue(ui.find("Spotify Client ID") == null)
                ui.click("Masuk ke Spotify")
                assertEquals(1, attempts)
                ui.requireText("Selesaikan proses masuk di jendela Spotify.")
                ui.click("Batal")
                ui.requireText("Masuk sekali untuk Canvas, playlist, dan Lagu yang Disukai.")
                assertTrue(ui.find("Spotify Client ID") == null)
                assertTrue(ui.find("Opsi lanjutan") == null)
                ui.capture("spotify-sign-in-indonesia")
            }
        } finally { Stores.settings.update { settings } }
    }

    @Test
    fun pinnedSongCanBeRemovedFromHomeAndSpotifyHasAnOfflineState() {
        val original = Stores.library.value
        val settings = Stores.settings.value
        val song = Song("pinSong0001", "Home", listOf("Utaloom"))
        val pin = com.utaloom.data.HomePin("song", com.utaloom.data.SavedRef(song.id, song.title), song)
        try {
            Stores.library.update { it.copy(speedDial = listOf(pin)) }
            Stores.settings.update { it.copy(offlineMode = true, interfaceLanguage = "id") }
            Scene(800, 600) { SpeedDial(Stores.library.value, false) }.use { ui ->
                ui.requireText("Home")
                ui.click("Lepas dari Speed Dial")
                assertTrue(Stores.library.value.speedDial.isEmpty())
            }
            Scene(800, 600) { SpotifyScreen(null, "Spotify Library") }.use { ui ->
                ui.requireText("Pustaka Spotify")
                ui.requireText("Aktifkan mode online untuk mengakses Spotify.")
            }
        } finally {
            Stores.settings.update { settings }
            Stores.library.update { original }
        }
    }

    @Test
    fun narrowSettingsCategorySearchAndAppearanceChoicesPersist() {
        val original = Stores.settings.value
        try {
            Stores.settings.update { Settings(offlineMode = true, darkMode = "light", dynamicColor = false) }
            Scene(360, 800) { SettingsScreen(isMobile = true) }.use { ui ->
                ui.click("Appearance")
                ui.click("App style: Material")
                ui.click("Utaloom Glass")
                assertEquals("glass", Stores.settings.value.appStyle)
                for ((value, label) in listOf("black" to "Black", "dark" to "Dark", "light" to "Light", "system" to "System")) {
                    ui.clickDescriptionPrefix("Theme:")
                    ui.click(label)
                    assertEquals(value, Stores.settings.value.darkMode)
                    ui.assertFits("App style: Utaloom Glass")
                    ui.assertFits("Theme: $label")
                    ui.capture("settings-glass-$value-360")
                }
                ui.click("App style: Utaloom Glass")
                ui.click("Material")
                assertEquals("material", Stores.settings.value.appStyle)
                ui.click("App style: Material")
                ui.click("Utaloom Glass")
                ui.search("romanization")
                ui.click("Lyrics")
                ui.requireText("Lyrics providers")
                ui.search("term-with-no-settings-match")
                ui.requireText("No settings match. Try another term, such as theme, equalizer or downloads.")
                ui.click("Clear settings search")
                ui.requireText("Lyrics providers")
                Stores.settings.flush()
                val saved = Json { ignoreUnknownKeys = true }.decodeFromString(Settings.serializer(), Paths.dir.resolve("settings.json").readText())
                assertEquals("glass", saved.appStyle)
                assertEquals("system", saved.darkMode)
            }
            Scene(360, 800) { SettingsScreen(isMobile = true) }.use { ui ->
                ui.search("glass")
                ui.click("Appearance")
                ui.requireText("App style: Utaloom Glass")
                ui.requireText("Theme: System")
            }
        } finally { Stores.settings.update { original }; Stores.settings.flush() }
    }

    @Test
    fun desktopSettingsSearchOpensEveryCategoryAndOfflineControlsStayDisabled() {
        val original = Stores.settings.value
        try {
            Stores.settings.update { Settings(offlineMode = true, dynamicIslandEnabled = false) }
            Scene(1200, 900) { SettingsScreen(isMobile = false) }.use { ui ->
                for ((query, category, content) in listOf(
                    Triple("glass", "Appearance", "App style: Material"),
                    Triple("equalizer", "Player & audio", "Audio quality: Automatic"),
                    Triple("streaming primary", "Music sources", "No add-ons configured. Add a server when online to request alternate formats."),
                    Triple("romanization", "Lyrics", "Lyrics providers"),
                    Triple("websocket", "Listen Together", "WebSocket URL"),
                    Triple("explicit", "Content", "Content locale"),
                    Triple("privacy", "Privacy", "Pause listening history"),
                    Triple("alarm", "Music alarms", "Add music alarm"),
                    Triple("offline", "Downloads & storage", "Offline mode"),
                    Triple("restore", "Backup & restore", "Export backup"),
                    Triple("tray", "Advanced", "Minimize to tray"),
                    Triple("github", "About", "Check for updates"),
                    Triple("cookie", "Accounts & integrations", "Paste cookie"),
                )) {
                    ui.search(query)
                    ui.click(category)
                    ui.requireText(content)
                    if (category == "Music alarms") {
                        ui.click("Add music alarm")
                        ui.click("Save alarm")
                        ui.requireText("Choose a local playlist.")
                        ui.click("Cancel")
                    }
                    if (category == "Content") {
                        ui.click("Hide video songs")
                        assertTrue(Stores.settings.value.hideVideoSongs)
                        ui.click("Hide YouTube Shorts")
                        assertTrue(Stores.settings.value.hideYoutubeShorts)
                    }
                }
                assertFalse(ui.enabled("Sign in with browser"))
                assertFalse(ui.enabled("Paste cookie"))
                ui.search("github")
                ui.click("About")
                assertFalse(ui.enabled("Check for updates"))
                ui.search("offline")
                ui.click("Downloads & storage")
                ui.click("Offline mode")
                assertFalse(Stores.settings.value.offlineMode)
                ui.click("Download quality: High")
                ui.click("Hi-Res FLAC")
                assertEquals("HI_RES", Stores.settings.value.downloadQuality)
                ui.click("Download quality: Hi-Res FLAC")
                ui.click("Low")
                assertEquals("LOW", Stores.settings.value.downloadQuality)
                ui.click("Offline mode")
                assertTrue(Stores.settings.value.offlineMode)
                ui.capture("settings-offline-1200")
            }
        } finally { Stores.settings.update { original }; Stores.settings.flush() }
    }

    @Test
    fun bothStylesRenderLightDarkAndBlackAtNarrowAndWideSizes() {
        val original = Stores.settings.value
        try {
            for (style in listOf("material", "glass")) for (mode in listOf("light", "dark", "black")) {
                Stores.settings.update { Settings(appStyle = style, darkMode = mode, offlineMode = true, dynamicColor = false) }
                for (width in listOf(360, 1200)) Scene(width, 800) { SettingsScreen(isMobile = true) }.use { ui ->
                    ui.search("theme")
                    ui.click("Appearance")
                    ui.assertFits("Search settings")
                    ui.assertFits("App style: ${if (style == "glass") "Utaloom Glass" else "Material"}")
                    ui.assertFits("Theme: ${mode.replaceFirstChar(Char::uppercase)}")
                    val expected = appColorScheme(DefaultSeed, mode != "light", style, mode == "black").background
                    assertEquals("Rendered page must use $style/$mode, not only saved settings", expected.toArgb(), ui.pixel(2, 2).toArgb())
                    ui.capture("appearance-$style-$mode-$width")
                }
            }
        } finally { Stores.settings.update { original } }
    }

    @Test
    fun offlineAppShellAndLocalLibraryNavigateAtNarrowAndWideSizes() {
        assumeTrue("Shell fixture needs an uninitialized engine", !Player.available)
        val settings = Stores.settings.value
        val library = Stores.library.value
        val navigation = Nav.stack.toList()
        val offline = YouTube.offlineMode
        val player = Player.state.value
        val playlist = LocalPlaylist("parity-local", "Local shelf fixture", listOf(Song("parity-local-song", "Local fixture track", listOf("Fixture artist"))))
        try {
            Stores.library.update { LibraryState(playlists = listOf(playlist)) }
            for (style in listOf("glass", "material")) for ((width, height) in listOf(1200 to 820, 360 to 800)) {
                Stores.settings.update { Settings(appStyle = style, darkMode = "light", offlineMode = true, dynamicColor = false, dynamicIslandEnabled = false) }
                Nav.root(Screen.Library)
                Scene(width, height) { UtaloomApp(fullscreen = false, onFullscreenChange = {}) }.use { ui ->
                    ui.requireText("Your library")
                    ui.assertFits("Library")
                    ui.assertFits("Account and settings")
                    ui.capture("shell-library-$style-$width")
                    ui.scrollTo(playlist.name)
                    ui.capture("library-local-shelf-$style-$width")
                    ui.click(playlist.name)
                    assertEquals(Screen.LocalPlaylist(playlist.id), Nav.current)
                    ui.scrollTo(playlist.songs.single().title)
                    ui.requireText(playlist.songs.single().title)
                    ui.assertFits("Back")
                    // Back removes its own toolbar. Avoid a synthetic hover/press animation
                    // on a detached graphics layer in the offscreen Compose scene.
                    assertTrue(ui.enabled("Back"))
                    assertTrue(ui.control("Back").config[SemanticsActions.OnClick].action!!.invoke())
                    ui.frame(24)
                    assertEquals(Screen.Library, Nav.current)
                    ui.requireText("Your library")
                    ui.click("Account and settings")
                    assertEquals(Screen.Settings, Nav.current)
                    ui.requireText("Search settings")
                    ui.capture("shell-settings-$style-$width")
                    ui.click("Search")
                    assertEquals(Screen.Search(""), Nav.current)
                    ui.requireText("Search downloaded music using the field above.")
                    ui.click("Home")
                    assertEquals(Screen.Home, Nav.current)
                    ui.requireText("Home")
                    ui.click("Together")
                    assertEquals(Screen.Together, Nav.current)
                    ui.click("Library")
                    assertEquals(Screen.Library, Nav.current)
                    assertEquals("Navigation must preserve paused playback", player, Player.state.value)
                }
            }
        } finally {
            Stores.library.update { library }
            Stores.settings.update { settings }
            YouTube.offlineMode = offline
            Nav.stack.clear(); Nav.stack.addAll(navigation)
        }
    }

    private fun withDragQueue(style: String, test: (Scene, List<Song>) -> Unit) {
        assumeTrue("Queue fixture needs an uninitialized engine", !Player.available)
        val settings = Stores.settings.value
        val persisted = Stores.queue.value
        val previous = Player.state.value
        val songs = List(24) { Song("drag-$it", "Track $it", listOf("Fixture artist")) }
            .toMutableList().apply { this[2] = first() }
        try {
            Stores.settings.update { Settings(appStyle = style, offlineMode = true, persistentQueue = false) }
            Player.playQueue(songs, play = false)
            Scene(420, 490) { QueuePanel(compact = true) }.use { ui ->
                ui.frame(30)
                test(ui, songs)
            }
        } finally {
            Player.stop()
            if (previous.queue.isNotEmpty()) Player.playQueue(previous.queue, previous.index, previous.queueTitle, play = false)
            Stores.queue.update { persisted }
            Stores.settings.update { settings }
        }
    }

    @Test
    fun queueDragPreviewsTheMoveAndKeepsThePlayingOccurrence() = withDragQueue("material") { ui, songs ->
        val handle = ui.dragHandle("Track 0")
        val step = ui.control("Track 1").boundsInRoot.center.y - handle.y
        val at = handle + Offset(0f, step * 3.25f)
        ui.dragTo(handle, at)
        ui.frame(24)
        // The first of two identical tracks travels with the pointer, not its old slot.
        assertEquals(at.y, ui.requireText("Now playing").boundsInRoot.center.y, 3f)
        assertEquals(handle.y, ui.control("Track 1").boundsInRoot.center.y, 1f)
        assertEquals(songs, Player.state.value.queue)
        assertEquals(0, Player.state.value.index)
        ui.capture("queue-drag-preview")
        ui.pointer(PointerEventType.Release, at, false)
        ui.frame(32)
        assertEquals(songs.toMutableList().apply { add(3, removeAt(0)) }, Player.state.value.queue)
        assertEquals(3, Player.state.value.index)
        assertEquals(handle.y + step * 3, ui.requireText("Now playing").boundsInRoot.center.y, 1f)
        ui.capture("queue-drag-dropped")
    }

    @Test
    fun queueDragScrollsWhileHeldAtTheEdge() = withDragQueue("glass") { ui, songs ->
        val handle = ui.dragHandle("Track 1")
        val edge = handle.copy(y = 470f)
        ui.dragTo(handle, edge)
        ui.frame(60)
        ui.capture("queue-drag-edge")
        assertEquals(songs, Player.state.value.queue)
        assertTrue(ui.requireText("Track 1").boundsInRoot.center.y > 435f)
        ui.pointer(PointerEventType.Release, edge, false)
        ui.frame(32)
        val after = Player.state.value
        val dropped = after.queue.indexOf(songs[1])
        assertTrue("Should scroll past the initial viewport, got $dropped", dropped > 7)
        assertEquals(songs.toMutableList().apply { add(dropped, removeAt(1)) }, after.queue)
        assertEquals(0, after.index)
    }

    @Test
    fun queueDragDiscardsPreviewIfTheQueueChanges() = withDragQueue("material") { ui, songs ->
        val handle = ui.dragHandle("Track 4")
        val target = ui.dragHandle("Track 1")
        ui.dragTo(handle, target)
        ui.frame(24)
        assertEquals(target.y, ui.control("Track 4").boundsInRoot.center.y, 3f)
        Player.removeFromQueue(3)
        ui.frame(12)
        ui.pointer(PointerEventType.Release, target, false)
        ui.frame(24)
        assertEquals(songs.toMutableList().apply { removeAt(3) }, Player.state.value.queue)
        assertEquals(handle.y, ui.control("Track 5").boundsInRoot.center.y, 1f)
    }

    @Test
    fun queueSaveRejectsBlankThenSavesTrimmedNameAndDisplayedOrderWithoutPlayback() {
        assumeTrue("Queue fixture needs an uninitialized engine", !Player.available)
        val settings = Stores.settings.value
        val library = Stores.library.value
        val persisted = Stores.queue.value
        val previous = Player.state.value
        val navigation = Nav.stack.toList()
        val first = Song("parity-first", "First test track", listOf("Fixture artist"))
        val second = Song("parity-second", "Second test track", listOf("Fixture artist"))
        try {
            Stores.settings.update { Settings(offlineMode = true, persistentQueue = false) }
            Stores.library.update { LibraryState() }
            Player.playQueue(listOf(first, second, first), play = false)
            val paused = Player.state.value
            Scene(360, 720) { QueuePanel(compact = true) }.use { ui ->
                ui.click("Save")
                ui.requireText("Save queue as playlist")
                ui.requireText("Enter a playlist name")
                assertFalse(ui.enabled("Save playlist"))
                ui.click("Save playlist", allowDisabled = true)
                assertTrue(Stores.library.value.playlists.isEmpty())
                ui.replaceField("Playlist name", "   ")
                assertFalse(ui.enabled("Save playlist"))
                ui.replaceField("Playlist name", "  Queue fixture  ")
                assertTrue(ui.enabled("Save playlist"))
                ui.capture("queue-save-name-360")
                ui.click("Save playlist")
                val saved = Stores.library.value.playlists.single()
                assertEquals("Queue fixture", saved.name)
                assertEquals(listOf(first, second), saved.songs)
                assertEquals(Screen.LocalPlaylist(saved.id), Nav.current)
                assertEquals(paused, Player.state.value)
                assertNull(ui.find("Save queue as playlist"))
            }
        } finally {
            Player.stop()
            if (previous.queue.isNotEmpty()) Player.playQueue(previous.queue, previous.index, previous.queueTitle, play = false)
            Stores.queue.update { persisted }
            Stores.library.update { library }
            Stores.settings.update { settings }
            Nav.stack.clear(); Nav.stack.addAll(navigation)
        }
    }

    @Test
    fun materialPhonePlayerMatchesAndroidCompositionAtTallAndShortHeights() {
        assumeTrue("Player fixture needs an uninitialized engine", !Player.available)
        val settings = Stores.settings.value
        val queue = Stores.queue.value
        val previous = Player.state.value
        val navigation = Nav.stack.toList()
        val track = Song("android-parity-player", "Yellow", listOf("Coldplay"), duration = 266)
        try {
            Stores.settings.update { Settings(appStyle = "material", darkMode = "dark", offlineMode = true, dynamicColor = false, persistentQueue = false) }
            // Fixture only: set UI state without starting a decoder, resolver, or network request.
            val state = Player::class.java.getDeclaredField("_state").apply { isAccessible = true }.get(Player)
            (state as kotlinx.coroutines.flow.MutableStateFlow<PlayerState>).value = PlayerState(
                queue = listOf(track), index = 0, durationMs = 266_000L, queueTitle = "Yellow Mix",
                volume = previous.volume, audioOutput = previous.audioOutput,
            )
            for ((width, height) in listOf(360 to 800, 360 to 500)) {
                Scene(width, height) { FullPlayer(onClose = {}, fullscreen = false, onToggleFullscreen = {}, compact = true) }.use { ui ->
                    assertNull("The player header no longer repeats the view name", ui.find("Now Playing"))
                    assertNull("The player header no longer shows the queue name", ui.find("Yellow Mix"))
                    ui.assertFits("Close player")
                    ui.requireText("Yellow")
                    ui.requireText("Coldplay")
                    val artwork = ui.requireText("Now playing artwork").boundsInRoot
                    val minimumArt = if (height >= 620) width * 0.72f else 180f
                    check(artwork.width >= minimumArt && artwork.height >= minimumArt) { "Artwork must fit tall and short portrait players: $artwork" }
                    ui.scrollTo("Playback position")
                    ui.assertFits("Playback position")
                    val play = ui.control("Play")
                    check(play.boundsInRoot.width >= 44f && play.boundsInRoot.height >= 44f)
                    check(play.boundsInRoot.top > artwork.top) { "Transport must follow artwork in reading order" }
                    ui.scrollTo("More options")
                    for (label in listOf("Queue", "Sleep timer", "Shuffle", "Lyrics", "Repeat: off", "More options")) ui.assertFits(label)
                    ui.capture("android-player-material-$width-$height")
                    val referenceCover = File(System.getenv("UTALOOM_PARITY_ARTWORK").orEmpty())
                    if (referenceCover.isFile) {
                        val state = Player::class.java.getDeclaredField("_state").apply { isAccessible = true }.get(Player) as kotlinx.coroutines.flow.MutableStateFlow<PlayerState>
                        kotlinx.coroutines.runBlocking {
                            val loaded = coil3.SingletonImageLoader.get(coil3.PlatformContext.INSTANCE).execute(coil3.request.ImageRequest.Builder(coil3.PlatformContext.INSTANCE).data(referenceCover).build())
                            check(loaded is coil3.request.SuccessResult) { "Reference artwork failed: $loaded" }
                        }
                        state.value = state.value.copy(queue = listOf(track.copy(thumbnail = referenceCover.absolutePath)))
                        ui.await("reference sleeve") {
                            ui.capture("android-player-reference-$width-$height")
                            val cover = ui.requireText("Now playing artwork").boundsInRoot
                            ui.pixel(width / 2, (cover.top + cover.height * 0.5f).toInt().coerceIn(0, height - 1)).let { it.red > it.blue + 0.05f }
                        }
                        state.value = state.value.copy(queue = listOf(track))
                        ui.frame()
                    }
                    ui.click("Share song")
                    ui.click("Copy song")
                    assertTrue(ui.copiedText.orEmpty().contains("Yellow"))
                    ui.key(KeyEvent.VK_ESCAPE)
                    ui.click("Lyrics")
                    ui.requireText("Lyrics")
                    ui.click("Now playing")
                    ui.scrollTo("Queue")
                    ui.click("Queue")
                    ui.requireText("1 songs")
                    ui.click("Now playing")
                    ui.requireText("Yellow")
                }
            }
            Stores.settings.update { it.copy(appStyle = "glass") }
            Scene(960, 600) { FullPlayer(onClose = {}, fullscreen = true, onToggleFullscreen = {}, compact = false) }.use { ui ->
                assertNull(ui.find("Now Playing"))
                assertNull(ui.find("Yellow Mix"))
                ui.assertFits("Close player")
                ui.assertFits("Exit full screen (Esc)")
                ui.requireText("Yellow")
                ui.capture("glass-player-without-header")
            }
            assertEquals("UI fixture must not mutate the persistent queue", queue, Stores.queue.value)
            // This fixture has no network artwork. The player must retain its honest local fallback.
            assertNull(track.thumbnail)
        } finally {
            (Player::class.java.getDeclaredField("_state").apply { isAccessible = true }.get(Player) as kotlinx.coroutines.flow.MutableStateFlow<PlayerState>).value = previous
            Stores.queue.update { queue }
            Stores.settings.update { settings }
            Nav.stack.clear(); Nav.stack.addAll(navigation)
        }
    }

    @Test
    fun homeKeepsFourQuickPickRowsAndThreeArtworkColumns() {
        val settings = Stores.settings.value
        val library = Stores.library.value
        val navigation = Nav.stack.toList()
        val songs = (1..8).map { index -> Song("home-fixture-$index", "Test track $index", listOf("Test artist")) }
        val endpoint = com.utaloom.innertube.models.BrowseEndpoint("test-mood")
        val page = com.utaloom.innertube.pages.HomePage(
            chips = listOf(com.utaloom.innertube.pages.HomePage.Chip("Relax", endpoint, null)),
            sections = listOf(
                com.utaloom.innertube.pages.HomePage.Section("Quick picks", null, null, null, songs.map { it.toSongItem() }),
                com.utaloom.innertube.pages.HomePage.Section("Keep listening", null, null, null, songs.take(3).map { it.toSongItem().copy(id = "keep-${it.id}") }),
            ),
        )
        try {
            Stores.library.update { LibraryState() }
            for (style in listOf("material", "glass")) for (width in listOf(360, 1200)) {
                Stores.settings.update { Settings(appStyle = style, darkMode = "dark", offlineMode = true, dynamicColor = false) }
                Nav.root(Screen.Home)
                Scene(width, 900) { HomeScreen(preview = page) }.use { ui ->
                    ui.await("Home fixture") { ui.find("Quick picks") != null }
                    ui.requireText("Relax")
                    ui.requireText("Play all")
                    for (index in 1..4) ui.assertFits("Test track $index")
                    val rows = (1..4).map { ui.requireText("Test track $it").boundsInRoot }
                    check(rows.zipWithNext().all { (a, b) -> a.top < b.top })
                    ui.capture("home-$style-$width")
                    ui.scrollTo("Play Test track 3")
                    val covers = (1..3).map { ui.control("Play Test track $it").boundsInRoot }
                    check(covers.zipWithNext().all { (a, b) -> a.left < b.left && kotlin.math.abs(a.top - b.top) < 1f })
                    ui.scrollTo("Refresh recommendations")
                    ui.click("Refresh recommendations")
                    ui.requireText("Keep listening")
                }
            }
        } finally {
            Stores.settings.update { settings }
            Stores.library.update { library }
            Nav.stack.clear(); Nav.stack.addAll(navigation)
        }
    }

    @Test
    fun outputDialogLoadsSwitchesRejectsErrorsRefreshesAndClosesWithEscape() {
        val ready = CompletableDeferred<Unit>()
        val headphones = AudioOutputDevice("fixture-headphones", "Fixture headphones")
        var current = AudioOutputDevice.DEFAULT
        var reject = false
        var failRead = false
        val selected = mutableListOf<String?>()
        val open = mutableStateOf(true)
        Scene(400, 800) {
            if (open.value) AudioOutputDialog(readOutputs = {
                ready.await()
                check(!failRead) { "Fixture enumeration failure" }
                AudioOutputState(listOf(AudioOutputDevice.DEFAULT, headphones), current)
            }, selectDevice = { id ->
                selected += id
                if (!reject) current = if (id == null) AudioOutputDevice.DEFAULT else headphones
                !reject
            }, onDismiss = { open.value = false })
        }.use { ui ->
            ui.requireText("Reading audio devices...")
            assertFalse(ui.enabled("Refresh"))
            ready.complete(Unit)
            ui.await("enumerated devices") { ui.find("Fixture headphones") != null }
            ui.click("Fixture headphones")
            assertEquals(listOf(headphones.id), selected)
            assertTrue(ui.control("Fixture headphones").config[SemanticsProperties.Selected])
            reject = true
            ui.click("System default")
            ui.requireText("VLC has not confirmed this output. Refresh to check, or choose System default.")
            assertTrue(ui.control("Fixture headphones").config[SemanticsProperties.Selected])
            failRead = true
            ui.click("Refresh")
            ui.requireText("Could not read or change audio output. Refresh to try again.")
            ui.capture("audio-output-error-400")
            failRead = false
            reject = false
            ui.click("Refresh")
            ui.click("System default")
            assertTrue(ui.control("System default").config[SemanticsProperties.Selected])
            assertEquals(null, selected.last())
            ui.key(KeyEvent.VK_TAB)
            assertTrue("Tab must focus an actual dialog control", ui.hasFocusedControl())
            ui.key(KeyEvent.VK_ESCAPE)
            assertFalse(open.value)
            assertNull(ui.find("Audio output"))
        }
    }

    @Test
    fun outputDialogEmptyAndReadFailureKeepRefreshAndCloseAvailable() {
        for (failure in listOf(false, true)) {
            val open = mutableStateOf(true)
            Scene(360, 640) {
                if (open.value) AudioOutputDialog(readOutputs = {
                    if (failure) error("Fixture read failure") else AudioOutputState()
                }, selectDevice = { error("An empty output list must not select a device") }, onDismiss = { open.value = false })
            }.use { ui ->
                ui.requireText(if (failure) "Could not read or change audio output. Refresh to try again."
                    else "VLC reports no selectable devices. Start playback, then refresh.")
                assertTrue(ui.enabled("Refresh"))
                ui.assertFits("Close")
                ui.click("Refresh")
                ui.click("Close")
                assertFalse(open.value)
            }
        }
    }

    @Test
    fun changeAudioQualityAndAtmosFromThePlayer() {
        val original = Stores.settings.value
        try {
            Stores.settings.update { Settings(offlineMode = true, preferDolbyAtmos = false) }
            val info = AudioQualityInfo(AudioQualityInfo.Tier.HI_RES, "FLAC", "Fixture",
                reported = PlayedAudio(24, 96_000, mimeType = "flac"))
            Scene(420, 800) { AudioQualityButton(PlayerState(audioQuality = info)) }.use { ui ->
                ui.click("Hi-Res · reported")
                ui.requireText("Streaming preferences")
                ui.click("Audio quality: Automatic")
                ui.click("Hi-Res lossless")
                assertEquals("HI_RES", Stores.settings.value.audioQuality)
                ui.scrollTo("Prefer Dolby Atmos")
                ui.click("Prefer Dolby Atmos")
                assertTrue(Stores.settings.value.preferDolbyAtmos)
                assertNull(ui.find("Reload track"))
                ui.capture("audio-preferences-420")
                ui.click("Close")
                ui.requireText("Hi-Res · reported")
            }
        } finally { Stores.settings.update { original } }
    }

    @Test
    fun pipelineCanRestoreOriginalLevelForTheCurrentTrack() {
        val enabled = mutableStateOf(true)
        val info = com.utaloom.playback.audioQualityOf(reported = PlayedAudio(mimeType = "opus"), loudnessDb = 6.0)
        Scene(400, 760) {
            AudioPipelineDialog(info, {}, normalization = if (enabled.value) com.utaloom.playback.LoudnessLevel.AGGRESSIVE else null,
                onNormalize = { enabled.value = it })
        }.use { ui ->
            ui.assertFits("Volume normalization")
            ui.requireText("-6.0 dB · Turn off for original level")
            ui.click("Volume normalization")
            ui.requireText("Off · Original track level")
            ui.click("Volume normalization")
            ui.requireText("-6.0 dB · Turn off for original level")
            ui.capture("audio-level-400")
        }
    }

    @Test
    fun pipelineShowsEmptyLoadingErrorAndSeparatesReportedFormatFromMeasurements() {
        val info = mutableStateOf<AudioQualityInfo?>(null)
        val loading = mutableStateOf(false)
        val error = mutableStateOf<String?>(null)
        val upgrading = mutableStateOf(false)
        val open = mutableStateOf(true)
        Scene(400, 900) {
            if (open.value) AudioPipelineDialog(info.value, { open.value = false }, loading.value, error.value,
                outputName = "Fixture headphones", speed = 1.25f, pitch = -2, equalizerEnabled = true, upgrading = upgrading.value)
        }.use { ui ->
            ui.requireText("No audio loaded. Play a track to view its format.")
            ui.requireText("Speed: 1.25×")
            ui.requireText("Pitch: -2 semitones")
            ui.requireText("Equalizer: Enabled")
            loading.value = true
            ui.frame()
            ui.requireText("Loading audio details…")
            error.value = "Fixture audio details failed"
            ui.frame()
            ui.requireText("Fixture audio details failed")
            error.value = null
            loading.value = false
            info.value = AudioQualityInfo(AudioQualityInfo.Tier.HI_RES, "FLAC", "Fixture provider",
                reported = PlayedAudio(24, 96_000, null, "audio/flac"))
            ui.frame()
            upgrading.value = true
            ui.frame()
            ui.requireText("Checking for a better matching stream. Current audio keeps playing.")
            ui.requireText("Source-reported format")
            ui.requireText("Sample rate: 96 kHz")
            ui.requireText("Track metadata not available yet.")
            info.value = info.value!!.copy(measured = PlayedAudio(mimeType = "audio/flac"))
            ui.frame()
            ui.requireText("Sample rate: Unknown")
            ui.requireText("Bit depth: Unknown")
            ui.scrollTo("Selected device: Fixture headphones")
            ui.requireText("Selected device: Fixture headphones")
            ui.requireText("Output rate, PCM depth, system mixer, bit-perfect playback and Atmos rendering are not measured.")
            ui.capture("audio-pipeline-400")
            ui.assertFits("Close")
            ui.key(KeyEvent.VK_TAB)
            ui.key(KeyEvent.VK_ESCAPE)
            assertFalse(open.value)
        }
    }

    @Test
    fun encoreFixtureYearMenuAndPointerAndKeyboardStoriesStayInBounds() {
        val settings = Stores.settings.value
        val library = Stores.library.value
        val navigation = Nav.stack.toList()
        val song = Song("parity-encore", "Encore fixture track", listOf("Fixture artist"))
        try {
            Stores.settings.update { Settings(offlineMode = true, pauseHistory = true) }
            Stores.library.update { LibraryState(songCatalog = mapOf(song.id to song), listeningDays = mapOf(
                "2024-01-02" to mapOf(song.id to 61_000L), "2023-12-31" to mapOf(song.id to 120_000L))) }
            for (width in listOf(360, 1200)) {
                Nav.root(Screen.Stats); Nav.go(Screen.Encore)
                Scene(width, 900) { EncoreScreen() }.use { ui ->
                    ui.await("Encore fixture") { ui.find("1 / 6 · Your year") != null }
                    ui.requireText("Recorded year: 2024")
                    ui.requireText("Your 2024, on record.")
                    assertFalse(ui.enabled("Previous story"))
                    ui.assertFits("Next story")
                    ui.assertFits("Previous story")
                    ui.click("Next story")
                    ui.requireText("2 / 6 · Listening time")
                    ui.requireText("1 min 1 sec")
                    ui.key(KeyEvent.VK_RIGHT)
                    ui.requireText("3 / 6 · Top tracks")
                    ui.requireText("Encore fixture track")
                    ui.key(KeyEvent.VK_LEFT)
                    ui.requireText("2 / 6 · Listening time")
                    ui.click("Previous story")
                    ui.requireText("1 / 6 · Your year")
                    ui.click("Recorded year: 2024")
                    ui.click("2023")
                    ui.await("selected year") { ui.find("Your 2023, on record.") != null }
                    for (step in 2..6) {
                        ui.click("Next story")
                        ui.requireText("$step / 6 · ${listOf("Your year", "Listening time", "Top tracks", "Top artists", "Listening days", "Summary")[step - 1]}")
                    }
                    assertFalse(ui.enabled("Next story"))
                    ui.scrollTo("Copy summary")
                    ui.click("Copy summary")
                    assertTrue(ui.copiedText.orEmpty().contains("2023"))
                    ui.capture("encore-summary-$width")
                    ui.key(KeyEvent.VK_ESCAPE)
                    assertEquals(Screen.Stats, Nav.current)
                }
            }
            Stores.library.update { LibraryState() }
            Scene(360, 800) { EncoreScreen() }.use { ui ->
                ui.requireText("No recorded years yet. Play music with listening history enabled. Encore needs dated, measured playback; lifetime play counts cannot recreate past years.")
                assertNull(ui.find("Next story"))
            }
        } finally {
            Stores.library.update { library }
            Stores.settings.update { settings }
            Nav.stack.clear(); Nav.stack.addAll(navigation)
        }
    }

    @Test
    @Suppress("UNCHECKED_CAST")
    fun resizeHomePlayerAndPanelsWithoutResettingTheTrack() {
        assumeTrue("Uses a local fixture without starting playback", !Player.available)
        val state = Player::class.java.getDeclaredField("_state").apply { isAccessible = true }.get(Player)
            as kotlinx.coroutines.flow.MutableStateFlow<PlayerState>
        val previous = state.value
        val original = Stores.settings.value
        val library = Stores.library.value
        val navigation = Nav.stack.toList()
        val offline = YouTube.offlineMode
        val cover = File(System.getenv("UTALOOM_TEST_COVER") ?: "src/main/resources/icon.png").absolutePath
        val songs = (1..24).map { index ->
            Song("resize-$index", "A long title that should fit on any screen $index",
                listOf("Utaloom"), duration = 256, thumbnail = cover)
        }
        val page = com.utaloom.innertube.pages.HomePage(
            chips = emptyList(),
            sections = listOf(
                com.utaloom.innertube.pages.HomePage.Section("Quick picks", null, null, null, songs.map { it.toSongItem() }),
                com.utaloom.innertube.pages.HomePage.Section("Keep listening", null, null, null, songs.take(12).map { it.toSongItem() }),
            ),
        )
        try {
            Stores.library.update { LibraryState() }
            val paused = PlayerState(queue = songs, index = 0, durationMs = 256000, positionMs = 39000, queueTitle = "Library mix")
            state.value = paused
            Nav.root(Screen.Home)
            for ((style, mode) in listOf("material" to "dark", "glass" to "dark", "glass" to "light")) {
                Stores.settings.update { Settings(appStyle = style, darkMode = mode, offlineMode = true,
                    dynamicColor = false, dynamicIslandEnabled = false, lyricsDisabled = it.lyricsProviderOrder.toSet()) }
                val fullscreen = mutableStateOf(false)
                Scene(380, 660) {
                    UtaloomApp(fullscreen = fullscreen.value, onFullscreenChange = { fullscreen.value = it },
                        screenContent = { HomeScreen(preview = page) })
                }.use { ui ->
                    ui.await("Loaded recommendations") { ui.find("Quick picks") != null }
                    var normalSeekWidth = 0f
                    for ((width, height) in listOf(380 to 660, 620 to 480, 840 to 530, 1040 to 640, 1280 to 820, 1468 to 800, 1920 to 1080)) {
                        ui.resize(width, height)
                        listOf("Open player", "Full screen (F11)", "Play", "Next", "Library", "Play all").forEach(ui::assertFits)
                        val full = ui.control("Full screen (F11)").boundsInRoot
                        check(full.right > width - 90 && full.width >= 44) { "Fullscreen control at $width: $full" }
                        if (width >= 600) {
                            val seek = ui.requireText("Playback position").boundsInRoot
                            check(seek.width > 70f && seek.right < full.left) { "Seek at $width: $seek" }
                            if (width == 1280) normalSeekWidth = seek.width
                            if (width == 1920) {
                                check(seek.width > normalSeekWidth * 1.2f) { "Timeline did not grow: $seek" }
                                check(ui.control("Play all").boundsInRoot.right > width * 0.9f)
                                val rightColumn = if (style == "glass") 12 else 16
                                check(ui.requireText(songs[rightColumn].title).boundsInRoot.left > width * 0.65f)
                            }
                        }
                        if (style == "glass" && width >= 1180) {
                            val destination = ui.control("Library").boundsInRoot
                            check(destination.width >= 160f) { "Wide Glass navigation must show readable text: $destination" }
                        }
                        ui.key(KeyEvent.VK_TAB)
                        assertTrue("Keyboard focus missing at $width ($style/$mode)", ui.hasFocusedControl())
                        ui.capture("responsive-$style-${if (mode == "light") "light-" else ""}$width")
                    }
                    ui.clickDescriptionPrefix("Audio quality:")
                    ui.requireText("Audio pipeline")
                    ui.click("Close")
                    ui.click("Queue")
                    ui.requireText("24 songs")
                    ui.click("Queue")
                    ui.click("Lyrics")
                    ui.await("Empty lyric panel") { ui.find("No lyrics found") != null }
                    ui.click("Lyrics")
                    ui.click("Library")
                    assertEquals(Screen.Library, Nav.current)
                    ui.click("Home")
                    assertEquals(Screen.Home, Nav.current)
                    ui.click("Full screen (F11)")
                    ui.requireText("Exit full screen (Esc)")
                    assertNull(ui.find("Now Playing"))
                    assertNull(ui.find("Library mix"))
                    for ((width, height) in listOf(1504 to 1003, 960 to 540, 720 to 460, 600 to 430, 360 to 640)) {
                        ui.resize(width, height)
                        for (action in listOf("Play", "Lyrics", "Queue", "More options", "Exit full screen (Esc)")) {
                            ui.assertFits(action)
                            check(ui.control(action).boundsInRoot.height >= 44f) { "$action clipped at $width" }
                        }
                        ui.capture("fullscreen-$style-${if (mode == "light") "light-" else ""}$width")
                    }
                    ui.resize(1200, 720)
                    val play = ui.control("Play").boundsInRoot
                    ui.click("Share song")
                    ui.click("Copy song")
                    assertTrue(ui.copiedText.orEmpty().contains(songs.first().title))
                    ui.click("Close")
                    ui.click("Sleep timer")
                    ui.requireText("Finish current song")
                    ui.click("Close")
                    ui.click("More options")
                    ui.requireText("Configure music sources")
                    ui.key(KeyEvent.VK_ESCAPE)
                    ui.click("Lyrics")
                    ui.assertFits("Expand lyrics")
                    assertEquals(play, ui.control("Play").boundsInRoot)
                    ui.click("Expand lyrics")
                    ui.click("Restore player controls")
                    ui.click("Queue")
                    ui.assertFits("24 songs")
                    assertEquals(play, ui.control("Play").boundsInRoot)
                    ui.capture("queue-$style-$mode")
                    ui.click("Now playing")
                    ui.click("Exit full screen (Esc)")
                    ui.await("Return to Home") { ui.find("Quick picks") != null }
                    ui.resize(380, 660)
                    ui.assertFits("Full screen (F11)")
                    assertEquals(paused, state.value)
                }
            }
        } finally {
            state.value = previous
            Stores.settings.update { original }
            Stores.library.update { library }
            Nav.stack.clear(); Nav.stack.addAll(navigation)
            YouTube.offlineMode = offline
        }
    }

    private class Scene(private var width: Int, private var height: Int, content: @Composable () -> Unit) : AutoCloseable {
        private val uiThread = TestSceneDispatcher()
        private val recomposer = FrameRecomposer(uiThread)
        private val owners = mutableListOf<SemanticsOwner>()
        var copiedText: String? = null
            private set
        private val clipboard = object : ClipboardManager {
            override fun getText() = copiedText?.let(::AnnotatedString)
            override fun setText(annotatedString: AnnotatedString) { copiedText = annotatedString.text }
        }
        private val context = object : PlatformContext by PlatformContext.Empty() {
            override val windowInfo = object : WindowInfo {
                override val isWindowFocused = true
                override val containerSize get() = IntSize(width, height)
                override val containerDpSize get() = DpSize(width.dp, height.dp)
            }
            override val inputModeManager = object : InputModeManager {
                override var inputMode = InputMode.Keyboard
                override fun requestInputMode(inputMode: InputMode): Boolean { this.inputMode = inputMode; return true }
            }
            override val semanticsOwnerListener = object : PlatformContext.SemanticsOwnerListener {
                override fun onSemanticsOwnerAppended(semanticsOwner: SemanticsOwner) { owners += semanticsOwner }
                override fun onSemanticsOwnerRemoved(semanticsOwner: SemanticsOwner) { owners -= semanticsOwner }
                override fun onSemanticsChange(semanticsOwner: SemanticsOwner) {}
                override fun onLayoutChange(semanticsOwner: SemanticsOwner, semanticsNodeId: Int) {}
            }
        }
        // Desktop mediator adds this input after scene key handling; lifecycle/navigation types are runtime-only dependencies.
        private val backInput = Class.forName("androidx.compose.ui.navigationevent.BackNavigationEventInput").getConstructor().newInstance()
        private val backKey = backInput.javaClass.methods.single { it.name.startsWith("onKeyEvent-") }
        private val dispatcher = context.architectureComponentsOwner.javaClass.getMethod("getNavigationEventDispatcher").invoke(context.architectureComponentsOwner)
        private fun dispatchInput(method: String) = dispatcher.javaClass.methods.single { it.name == method && it.parameterCount == 1 }.invoke(dispatcher, backInput)
        private val scene = CanvasLayersComposeScene(recomposer, size = IntSize(width, height), platformContext = context)
        private var surface = RasterSurface.makeRasterN32Premul(width, height)
        fun resize(w: Int, h: Int) {
            width = w
            height = h
            scene.size = IntSize(w, h)
            surface.close()
            surface = RasterSurface.makeRasterN32Premul(w, h)
            frame()
        }
        private val keyboard = Canvas()
        private var time = 0L
        init {
            configureImageLoader()
            dispatchInput("addInput")
            scene.setContent {
                val settings by Stores.settings.state.collectAsState()
                CompositionLocalProvider(LocalClipboardManager provides clipboard) {
                    UtaloomTheme(DefaultSeed, settings.darkMode != "light") { Surface(Modifier.fillMaxSize()) { content() } }
                }
            }
            frame(8)
        }
        fun frame(count: Int = 8) {
            repeat(count) {
                uiThread.drain()
                time += 16_000_000
                recomposer.performFrame(time)
                scene.measureAndLayout()
                scene.draw(surface.canvas.asComposeCanvas())
            }
        }
        private fun descendants(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::descendants)
        private fun nodes() = owners.asReversed().flatMap { descendants(it.rootSemanticsNode) }
        private fun labels(node: SemanticsNode): List<String> =
            node.config.getOrElse(SemanticsProperties.Text) { emptyList() }.map { it.text } +
                node.config.getOrElse(SemanticsProperties.ContentDescription) { emptyList() }
        fun find(label: String): SemanticsNode? = nodes().filter { label in labels(it) }.minByOrNull { descendants(it).size }
        fun dragHandle(title: String): Offset {
            val row = control(title)
            val unmerged = owners.flatMap { descendants(it.unmergedRootSemanticsNode) }.first { it.id == row.id }
            return descendants(unmerged).first { "Drag to reorder" in labels(it) }.boundsInRoot.center
        }
        fun requireText(label: String) = checkNotNull(find(label)) { "Missing '$label'. Present: ${nodes().flatMap(::labels)}" }
        fun control(label: String): SemanticsNode = checkNotNull(nodes().filter { node ->
            node.config.contains(SemanticsActions.OnClick) && descendants(node).any { label in labels(it) }
        }.minByOrNull { descendants(it).size }) { "Missing control '$label'. Present: ${nodes().flatMap(::labels)}" }
        fun enabled(label: String) = !control(label).config.contains(SemanticsProperties.Disabled)
        fun hasFocusedControl() = nodes().any { it.config.getOrElse(SemanticsProperties.Focused) { false } }
        fun assertFits(label: String) {
            val node = nodes().firstOrNull { it.config.contains(SemanticsActions.OnClick) && label in labels(it) } ?: requireText(label)
            val bounds = node.boundsInRoot
            check(bounds.width > 0 && bounds.height > 0 && bounds.left >= 0 && bounds.top >= 0 && bounds.right <= width && bounds.bottom <= height) {
                "'$label' outside ${width}x$height: $bounds"
            }
        }
        fun pointer(event: PointerEventType, at: Offset, pressed: Boolean) {
            scene.sendPointerEvent(event, at, timeMillis = time / 1_000_000, type = PointerType.Mouse, buttons = PointerButtons(isPrimaryPressed = pressed))
            frame(2)
        }
        fun dragTo(from: Offset, to: Offset) {
            hoverAt(from)
            pointer(PointerEventType.Press, from, true)
            for (i in 1..16) pointer(PointerEventType.Move, from + (to - from) * (i / 16f), true)
        }
        fun hover(label: String) = hoverAt(control(label).boundsInRoot.center)
        fun hoverAt(at: Offset) = pointer(PointerEventType.Move, at, false)
        private fun clickNode(node: SemanticsNode) {
            val at = node.boundsInRoot.center
            check(at.x in 0f..width.toFloat() && at.y in 0f..height.toFloat()) { "Control outside scene: ${node.boundsInRoot}" }
            pointer(PointerEventType.Move, at, false)
            pointer(PointerEventType.Press, at, true)
            pointer(PointerEventType.Release, at, false)
            frame(24)
        }
        fun click(label: String, allowDisabled: Boolean = false) {
            if (!allowDisabled) check(enabled(label)) { "'$label' is disabled" }
            clickNode(control(label))
        }
        fun clickDescriptionPrefix(prefix: String) = clickNode(checkNotNull(nodes().firstOrNull {
            it.config.contains(SemanticsActions.OnClick) && labels(it).any { label -> label.startsWith(prefix) }
        }) { "Missing clickable $prefix in ${nodes().flatMap(::labels)}" })
        fun key(code: Int, modifiers: Int = 0) {
            for (type in listOf(KeyEvent.KEY_PRESSED, KeyEvent.KEY_RELEASED)) {
                val event = KeyEvent(keyboard, type, time / 1_000_000, modifiers, code, KeyEvent.CHAR_UNDEFINED).toComposeEvent()
                // Match ComposeSceneMediator: desktop Back input receives only keys the scene did not consume.
                if (!scene.sendKeyEvent(event)) backKey.invoke(backInput, ComposeKeyEvent::class.java.getDeclaredMethod("unbox-impl").invoke(event))
                frame(2)
            }
            frame()
        }
        fun replaceField(label: String, value: String) {
            val field = checkNotNull(nodes().firstOrNull { node ->
                node.config.contains(SemanticsActions.SetText) && descendants(node).any { label in labels(it) }
            }) { "Missing field '$label'" }
            clickNode(field)
            key(KeyEvent.VK_A, InputEvent.CTRL_DOWN_MASK)
            key(KeyEvent.VK_BACK_SPACE)
            for (char in value) {
                scene.sendKeyEvent(KeyEvent(keyboard, KeyEvent.KEY_TYPED, time / 1_000_000, 0, KeyEvent.VK_UNDEFINED, char).toComposeEvent())
                frame(2)
            }
            frame()
            val edited = checkNotNull(nodes().firstOrNull { node ->
                node.config.contains(SemanticsActions.SetText) && descendants(node).any { label in labels(it) }
            })
            assertEquals("Keyboard must edit '$label' through the input pipeline", value, edited.config[SemanticsProperties.EditableText].text)
        }
        fun search(query: String) = replaceField("Search settings", query)
        fun scrollTo(label: String) {
            repeat(20) {
                val node = find(label)
                if (node != null && node.boundsInRoot.height >= node.size.height - 1f && node.boundsInRoot.height > 0 && node.boundsInRoot.top >= 0 && node.boundsInRoot.bottom <= height) return
                scene.sendPointerEvent(PointerEventType.Scroll, Offset(width / 2f, height / 2f), scrollDelta = Offset(0f, 3f), timeMillis = time / 1_000_000)
                frame(40)
            }
            assertFits(label)
        }
        fun await(message: String, condition: () -> Boolean) {
            val end = System.nanoTime() + 5_000_000_000
            while (System.nanoTime() < end) {
                frame()
                if (condition()) return
                Thread.sleep(10)
            }
            check(condition()) { "Timed out: $message" }
        }
        fun pixel(x: Int, y: Int): Color = surface.makeImageSnapshot().use { image ->
            val bitmap = org.jetbrains.skia.Bitmap.makeFromImage(image)
            try { Color(bitmap.getColor(x, y)) } finally { bitmap.close() }
        }
        fun capture(name: String) {
            frame()
            val file = File("build/android-parity-ui/$name.png").apply { parentFile.mkdirs() }
            surface.makeImageSnapshot().use { image -> image.encodeToData(EncodedImageFormat.PNG)?.use { file.writeBytes(it.bytes) } }
        }
        override fun close() {
            scene.close(); recomposer.close(); surface.close()
            dispatchInput("removeInput")
        }
    }
}
