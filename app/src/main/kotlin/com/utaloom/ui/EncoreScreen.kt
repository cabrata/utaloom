package com.utaloom.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.utaloom.data.*
import com.utaloom.playback.Player
import com.utaloom.playback.previewEncore
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import com.utaloom.together.ListenTogether
import com.utaloom.together.Role
import java.awt.Font
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import javax.imageio.ImageIO
import javax.swing.JFileChooser
import javax.swing.JOptionPane
import javax.swing.filechooser.FileNameExtensionFilter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withContext

// Android Encore's plum stage and coral numerals identify the recap; app typography keeps desktop text readable.
private val EncorePlum = Color(0xFF4A1F2E)
private val EncorePaper = Color(0xFFFFF4EC)
private val EncoreCoral = Color(0xFFF47757)
private val EncoreInk = Color(0xFF1E1412)
private val encorePanels = listOf("Your year", "Listening time", "Top tracks", "Top artists", "Listening days", "Summary")

@Composable
internal fun Modifier.encoreControl(enabled: Boolean = true): Modifier {
    var focused by remember { mutableStateOf(false) }
    return heightIn(min = 44.dp).onFocusChanged { focused = it.hasFocus }
        .border(2.dp, if (focused) MaterialTheme.colorScheme.primary else Color.Transparent, RoundedCornerShape(12.dp)).padding(3.dp)
        .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon(java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.DEFAULT_CURSOR)))
}

@Composable
fun EncoreScreen() {
    val library by Stores.library.state.collectAsState()
    val settings by Stores.settings.state.collectAsState()
    val together by ListenTogether.state.collectAsState()
    val years = remember(library.listeningDays, library.listeningByDay) { encoreYears(library) }
    var selectedYear by remember { mutableStateOf<Int?>(null) }
    val year = selectedYear?.takeIf { it in years } ?: years.firstOrNull()
    var panel by remember(year, settings.hideExplicit) { mutableIntStateOf(0) }
    var recap by remember(year, settings.hideExplicit) { mutableStateOf<EncoreRecap?>(null) }
    var error by remember(year, settings.hideExplicit) { mutableStateOf<String?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    var yearMenu by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var feedback by remember(year, settings.hideExplicit) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val focus = remember { FocusRequester() }
    val scroll = rememberScrollState()
    LaunchedEffect(Unit) { focus.requestFocus() }
    LaunchedEffect(year, panel) { scroll.scrollTo(0) }
    LaunchedEffect(library, year, settings.hideExplicit, retry) {
        error = null
        if (year != null) try {
            val loaded = withContext(Dispatchers.Default) { encoreRecap(library, year, settings.hideExplicit) }
            if (loaded.overflowed) error = "Recorded counters exceed the supported range. No recap can be shown safely."
            else recap = loaded
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { error = "Could not read this year's listening records. Retry, or choose another recorded year." }
    }
    Column(Modifier.fillMaxSize().onPreviewKeyEvent { event ->
        if (event.type != KeyEventType.KeyDown) false
        else if (event.key == Key.Escape) {
            if (yearMenu) yearMenu = false else Nav.back()
            true
        } else if (yearMenu || event.isAltPressed || event.isCtrlPressed || event.isMetaPressed) false
        else when (event.key) {
            Key.DirectionLeft, Key.PageUp -> { panel = (panel - 1).coerceAtLeast(0); true }
            Key.DirectionRight, Key.PageDown -> { panel = (panel + 1).coerceAtMost(encorePanels.lastIndex); true }
            else -> false
        }
    }.focusRequester(focus).focusable().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton({ Nav.back() }, modifier = Modifier.encoreControl()) { Text(tr("Close Encore")) }
            Text("Encore", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.align(Alignment.CenterVertically))
            if (year != null) Box {
                OutlinedButton({ yearMenu = true }, modifier = Modifier.encoreControl()) { Text(tr("Recorded year: $year")) }
                DropdownMenu(yearMenu, { yearMenu = false }) {
                    years.forEach { recordedYear -> DropdownMenuItem(text = { Text("$recordedYear") }, modifier = Modifier.encoreControl(),
                        onClick = { selectedYear = recordedYear; yearMenu = false; feedback = null }) }
                }
            }
        }
        if (settings.pauseHistory) Text(tr("Listening history is paused. Encore uses saved records only; no new listening time is recorded."), style = MaterialTheme.typography.bodyMedium)
        if (year == null) {
            EmptyBox("No recorded years yet. Play music with listening history enabled. Encore needs dated, measured playback; lifetime play counts cannot recreate past years.")
            return@Column
        }
        val current = recap
        if (error != null) {
            ErrorBox(error!!, retry = { retry++ })
            return@Column
        }
        if (current == null) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator()
                    Text(tr("Reading measured listening records for {0}…", year))
                }
            }
            return@Column
        }
        if (current.totalMs <= 0) {
            EmptyBox("No eligible listening records for $year. Hide explicit includes only known, non-explicit tracks; older daily totals and tracks without metadata cannot pass this filter.")
            return@Column
        }
        Text("${panel + 1} / ${encorePanels.size} · ${tr(encorePanels[panel])}", style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.semantics { liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite })
        var playing by remember(year) { mutableStateOf(false) }
        var muted by remember { mutableStateOf(false) }
        val candidates = current.tracks.mapNotNull { it.song }
        val soundtrack = playing && !muted && together.role == Role.NONE && candidates.isNotEmpty()
        val track = if (soundtrack) candidates[panel % candidates.size] else null
        if (soundtrack) DisposableEffect(year) {
            val initial = Player.state.value
            if (initial.isPlaying) Player.pause()
            onDispose {
                val state = Player.state.value
                if (initial.isPlaying && state.current?.id == initial.current?.id && !state.isPlaying &&
                    !state.isBuffering && !Player.remoteControlled && Player.hooks == null) Player.play()
            }
        }
        LaunchedEffect(playing, panel, track?.id, settings.offlineMode) {
            if (!playing) return@LaunchedEffect
            val start = System.nanoTime()
            if (track != null) {
                try { withTimeoutOrNull(16_000) { previewEncore(track, settings.offlineMode) } }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { /* Continue the story if a clip is unavailable. */ }
            }
            delay((10_000L - (System.nanoTime() - start) / 1_000_000L).coerceAtLeast(0))
            if (panel == encorePanels.lastIndex) playing = false else panel++
        }
        MaterialTheme(colorScheme = MaterialTheme.colorScheme.copy(
            primary = EncoreCoral, onPrimary = EncoreInk, surface = EncorePlum, onSurface = EncorePaper,
            onSurfaceVariant = EncorePaper, outline = EncoreCoral, secondaryContainer = EncoreInk, onSecondaryContainer = EncorePaper,
        )) {
            Surface(Modifier.weight(1f).fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = EncorePlum, contentColor = EncorePaper) {
                VScrollBox(Modifier.fillMaxSize(), state = scroll) {
                    Column(Modifier.fillMaxWidth().padding(28.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                        EncoreStory(current, panel)
                        if (panel == 2 && current.tracks.any { it.song != null }) {
                            val canPlay = together.role != Role.GUEST
                            Button({ playing = false; Player.playQueue(current.tracks.mapNotNull { it.song }, title = "Encore $year") }, enabled = canPlay,
                                modifier = Modifier.encoreControl(canPlay)) { Text(tr("Play recorded top tracks")) }
                            if (!canPlay) Text(tr("Listen Together host controls playback."), style = MaterialTheme.typography.bodySmall)
                        }
                        if (panel == encorePanels.lastIndex) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton({
                                    try { clipboard.setText(AnnotatedString(encoreSummaryText(current))); feedback = "Summary copied. Paste it into the app you want to share with." }
                                    catch (_: Exception) { feedback = "Could not copy summary. Try again." }
                                }, modifier = Modifier.encoreControl()) { Text(tr("Copy summary")) }
                                Button({
                                    saving = true
                                    feedback = null
                                    scope.launch {
                                        try { feedback = saveEncoreSummary(current)?.let { "Summary saved to $it" } ?: "Save cancelled." }
                                        catch (cancelled: CancellationException) { throw cancelled }
                                        catch (_: Exception) { feedback = "Could not save summary PNG. Check folder permissions and try again. Existing files were not changed." }
                                        finally { saving = false }
                                    }
                                }, enabled = !saving, modifier = Modifier.encoreControl(!saving)) { Text(tr(if (saving) "Saving summary…" else "Save summary PNG")) }
                            }
                            Text(tr("Export stays local. Share the saved PNG or copied text using an app you choose."), style = MaterialTheme.typography.bodySmall)
                            feedback?.let { Text(tr(it), style = MaterialTheme.typography.bodyMedium) }
                        }
                    }
                }
            }
        }
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ panel = (panel - 1).coerceAtLeast(0) }, enabled = panel > 0, modifier = Modifier.encoreControl(panel > 0)) { Text(tr("Previous story")) }
            Button({ panel = (panel + 1).coerceAtMost(encorePanels.lastIndex) }, enabled = panel < encorePanels.lastIndex, modifier = Modifier.encoreControl(panel < encorePanels.lastIndex)) { Text(tr("Next story")) }
            FilledTonalButton({
                if (!playing && panel == encorePanels.lastIndex) panel = 0
                playing = !playing
            }, modifier = Modifier.encoreControl()) { Text(tr(if (playing) "Pause stories" else "Play stories")) }
            if (candidates.isNotEmpty() && together.role == Role.NONE) {
                TextButton({ muted = !muted }, modifier = Modifier.encoreControl()) { Text(tr(if (muted) "Enable clips" else "Mute clips")) }
            }
        }
    }
}

@Composable
private fun EncoreHeading(text: String) = Text(tr(text), style = MaterialTheme.typography.headlineLarge,
    fontWeight = FontWeight.Black, modifier = Modifier.semantics { heading() })

@Composable
private fun EncoreStory(recap: EncoreRecap, panel: Int) {
    when (panel) {
        0 -> {
            Text("Utaloom", color = EncoreCoral, style = MaterialTheme.typography.titleLarge)
            EncoreHeading(tr("Your {0}, on record.", recap.year))
            Text("Encore", style = MaterialTheme.typography.displayLarge, fontWeight = FontWeight.Black)
            Text(tr("The tracks, artists and days you spent listening. Every number comes from measured playback in this calendar year."), style = MaterialTheme.typography.titleMedium)
            Text(encoreSourceNote(recap), style = MaterialTheme.typography.bodyMedium)
        }
        1 -> {
            EncoreHeading("Time with your music")
            Text(encoreDuration(recap.totalMs), style = MaterialTheme.typography.displayMedium, fontWeight = FontWeight.Black, color = EncoreCoral)
            Text(tr("Across {0} recorded listening days in {1}.", recap.days.size, recap.year), style = MaterialTheme.typography.titleLarge)
            Text(tr("Active playback only, not track duration multiplied by play count. Days without records stay out of the totals."))
            Text(encoreSourceNote(recap), style = MaterialTheme.typography.bodyMedium)
        }
        2 -> {
            EncoreHeading("Tracks you stayed with")
            recap.tracks.firstOrNull()?.let { top ->
                top.song?.let { Thumb(it.thumbnail, 160.dp) }
                Text(top.song?.title ?: "Unknown song (${top.id})", style = MaterialTheme.typography.headlineMedium, color = EncoreCoral)
            }
            if (recap.tracks.isEmpty()) Text(tr("Track rankings unavailable. This year has daily totals only, not dated per-track records."))
            recap.tracks.take(5).forEachIndexed { index, track ->
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(tr("${index + 1}. ${track.song?.title ?: "Unknown song (${track.id})"}"), style = MaterialTheme.typography.titleLarge)
                    track.song?.artistText?.takeIf { it.isNotBlank() }?.let { Text(it) }
                    Text(encoreDuration(track.listenedMs), color = EncoreCoral)
                }
            }
            Text(tr("Ranked only by dated, measured track time. Missing song metadata remains unknown; older daily-only time cannot affect this ranking."), style = MaterialTheme.typography.bodySmall)
        }
        3 -> {
            EncoreHeading("Artists in your year")
            if (recap.artists.isEmpty()) Text(tr("Artist rankings unavailable. Dated track records with credited artists are needed; daily totals cannot identify artists."))
            recap.artists.take(5).forEachIndexed { index, artist ->
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("${index + 1}. ${artist.name}", style = if (index == 0) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.titleLarge,
                        color = if (index == 0) EncoreCoral else EncorePaper)
                    Text(encoreDuration(artist.listenedMs))
                }
            }
            Text(tr("Each credited artist receives the track's full measured time. Artist totals overlap, so do not add them together."), style = MaterialTheme.typography.bodySmall)
        }
        4 -> {
            EncoreHeading("Days filled with music")
            recap.days.firstOrNull()?.let { top ->
                Text(top.date.toString(), style = MaterialTheme.typography.headlineMedium, color = EncoreCoral)
                Text(tr("Your most listened day, {0} measured.", encoreDuration(top.listenedMs)), style = MaterialTheme.typography.titleLarge)
            }
            recap.days.take(5).forEachIndexed { index, day -> Text("${index + 1}. ${day.date} · ${encoreDuration(day.listenedMs)}", style = MaterialTheme.typography.titleMedium) }
            Text(tr("Calendar dates as recorded on this device. Equal totals sort by date. No hourly habits or streaks are inferred."), style = MaterialTheme.typography.bodySmall)
        }
        else -> {
            Text("Utaloom", color = EncoreCoral, style = MaterialTheme.typography.titleLarge)
            EncoreHeading("Encore ${recap.year}")
            Text(encoreDuration(recap.totalMs), color = EncoreCoral, style = MaterialTheme.typography.displayMedium, fontWeight = FontWeight.Black)
            Text(tr("{0} recorded days · {1} tracks with dated time", recap.days.size, recap.tracks.size), style = MaterialTheme.typography.titleMedium)
            Text(tr("Top tracks"), style = MaterialTheme.typography.titleLarge)
            if (recap.tracks.isEmpty()) Text(tr("Unavailable: only daily totals recorded."))
            recap.tracks.take(5).forEachIndexed { index, track -> Text(tr("${index + 1}. ${track.song?.title ?: "Unknown song (${track.id})"} · ${encoreDuration(track.listenedMs)}")) }
            Text(tr("Top artists"), style = MaterialTheme.typography.titleLarge)
            if (recap.artists.isEmpty()) Text(tr("Unavailable: no credited artists in dated track records."))
            recap.artists.take(5).forEachIndexed { index, artist -> Text("${index + 1}. ${artist.name} · ${encoreDuration(artist.listenedMs)}") }
            Text(encoreSourceNote(recap), style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** Text-only artwork needs no new assets, network fetches or image dependencies. */
internal fun encoreSummaryImage(recap: EncoreRecap): BufferedImage {
    require(!recap.overflowed) { "Recorded counters exceed the supported range" }
    val image = BufferedImage(1080, 1520, BufferedImage.TYPE_INT_RGB)
    val g = image.createGraphics()
    try {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        val paper = java.awt.Color(0xFFF4EC)
        val coral = java.awt.Color(0xF47757)
        g.color = java.awt.Color(0x4A1F2E)
        g.fillRect(0, 0, image.width, image.height)
        fun text(value: String, x: Int, y: Int, size: Int, width: Int = 936, color: java.awt.Color = paper) {
            g.font = Font(Font.SANS_SERIF, Font.BOLD, size)
            g.color = color
            val clean = value.replace(Regex("\\s+"), " ").take(500).trimEnd { it.isHighSurrogate() }
            var end = clean.length
            while (end > 0 && g.fontMetrics.stringWidth(clean.substring(0, end) + if (end < clean.length) "…" else "") > width) {
                end = clean.offsetByCodePoints(end, -1)
            }
            g.drawString(clean.substring(0, end) + if (end < clean.length) "…" else "", x, y)
        }
        text("Utaloom", 72, 100, 32, color = coral)
        text("Encore ${recap.year}", 72, 208, 82)
        text(encoreDuration(recap.totalMs), 72, 316, 64, color = coral)
        text("Measured active listening", 72, 358, 26)
        text("${recap.days.size} recorded days · ${recap.tracks.size} tracks with dated time", 72, 410, 24)
        text("Top tracks", 72, 502, 32)
        text("Top artists", 568, 502, 32)
        recap.tracks.take(5).forEachIndexed { index, track ->
            text("${index + 1}. ${track.song?.title ?: "Unknown song (${track.id})"}", 72, 558 + index * 90, 25, 432)
            text(encoreDuration(track.listenedMs), 72, 590 + index * 90, 22, 432, coral)
        }
        recap.artists.take(5).forEachIndexed { index, artist ->
            text("${index + 1}. ${artist.name}", 568, 558 + index * 90, 25, 440)
            text(encoreDuration(artist.listenedMs), 568, 590 + index * 90, 22, 440, coral)
        }
        if (recap.tracks.isEmpty()) text("Unavailable: daily totals only", 72, 558, 22, 432)
        if (recap.artists.isEmpty()) text("Unavailable: no artist records", 568, 558, 22, 440)
        recap.days.firstOrNull()?.let { text("Most listened day: ${it.date} · ${encoreDuration(it.listenedMs)}", 72, 1100, 26) }
        g.font = Font(Font.SANS_SERIF, Font.PLAIN, 22)
        g.color = paper
        var line = ""
        var y = 1190
        encoreSourceNote(recap).split(' ').forEach { word ->
            if (g.fontMetrics.stringWidth("$line $word") > 936 && line.isNotEmpty()) {
                g.drawString(line, 72, y); y += 30; line = word
            } else line = if (line.isEmpty()) word else "$line $word"
        }
        if (line.isNotEmpty()) g.drawString(line, 72, y)
    } finally { g.dispose() }
    return image
}

private suspend fun saveEncoreSummary(recap: EncoreRecap): String? {
    val file = withContext(Dispatchers.Swing) {
        val chooser = JFileChooser().apply {
            dialogTitle = "Save Encore ${recap.year} summary"
            isAcceptAllFileFilterUsed = false
            fileFilter = FileNameExtensionFilter("PNG image", "png")
            selectedFile = File("utaloom-encore-${recap.year}.png")
        }
        if (chooser.showSaveDialog(null) != JFileChooser.APPROVE_OPTION) null else {
            val selected = chooser.selectedFile
            val target = if (selected.name.endsWith(".png", true)) selected else File(selected.path + ".png")
            if (target.exists() && JOptionPane.showConfirmDialog(null, "Replace ${target.name}?", "Confirm overwrite", JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) null else target
        }
    } ?: return null
    withContext(Dispatchers.IO) {
        val target = file.toPath().toAbsolutePath()
        val temp = Files.createTempFile(target.parent, ".utaloom-encore-", ".png")
        try {
            runCatching { Files.setPosixFilePermissions(temp, java.nio.file.attribute.PosixFilePermissions.fromString("rw-------")) }
            check(ImageIO.write(encoreSummaryImage(recap), "png", temp.toFile())) { "PNG encoder unavailable" }
            FileChannel.open(temp, StandardOpenOption.WRITE).use { it.force(true) }
            currentCoroutineContext().ensureActive()
            // No non-atomic fallback: a failed save must leave the previous destination intact.
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally { Files.deleteIfExists(temp) }
    }
    return file.absolutePath
}
