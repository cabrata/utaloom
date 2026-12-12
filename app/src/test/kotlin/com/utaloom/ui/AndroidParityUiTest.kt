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
import kotlinx.coroutines.Dispatchers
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
    @Before
    fun storesMustUseBuildTestData() {
        val os = System.getProperty("os.name").lowercase()
        val base = if ("win" in os) System.getenv("APPDATA") else System.getenv("XDG_DATA_HOME")
        assumeTrue("Requires isolated Stores environment under build, never a real profile",
            "mac" !in os && base != null && File(base).canonicalFile.toPath().startsWith(File("build").canonicalFile.toPath()))
        configureImageLoader()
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
                    ui.click("Back")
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
                    ui.requireText("Now Playing")
                    ui.requireText("Yellow Mix")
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
    fun pipelineShowsEmptyLoadingErrorAndSeparatesReportedFormatFromMeasurements() {
        val info = mutableStateOf<AudioQualityInfo?>(null)
        val loading = mutableStateOf(false)
        val error = mutableStateOf<String?>(null)
        val open = mutableStateOf(true)
        Scene(400, 900) {
            if (open.value) AudioPipelineDialog(info.value, { open.value = false }, loading.value, error.value,
                outputName = "Fixture headphones", speed = 1.25f, pitch = -2, equalizerEnabled = true)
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

    private class Scene(private val width: Int, private val height: Int, content: @Composable () -> Unit) : AutoCloseable {
        private val recomposer = FrameRecomposer(Dispatchers.Unconfined)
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
                override val containerSize = IntSize(width, height)
                override val containerDpSize = DpSize(width.dp, height.dp)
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
        private val surface = RasterSurface.makeRasterN32Premul(width, height)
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
        private fun pointer(event: PointerEventType, at: Offset, pressed: Boolean) {
            scene.sendPointerEvent(event, at, timeMillis = time / 1_000_000, type = PointerType.Mouse, buttons = PointerButtons(isPrimaryPressed = pressed))
            frame(2)
        }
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
        }))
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
