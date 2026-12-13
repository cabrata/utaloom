package com.utaloom.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.Text
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.graphics.asComposeCanvas
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.platform.FrameRecomposer
import androidx.compose.ui.platform.PlatformContext
import androidx.compose.ui.scene.CanvasLayersComposeScene
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsOwner
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.Dispatchers
import org.jetbrains.skia.Surface
import org.junit.Assert.*
import org.junit.Test
import com.utaloom.recognition.MicrophoneStatus
import com.utaloom.recognition.RecognitionPhase
import com.utaloom.recognition.RecognitionResult
import com.utaloom.recognition.RecognitionState

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class RecognitionScreenTest {
    @Test fun `empty view explains consent and disables record until agreed`() {
        Scene(IntSize(480, 760)) { RecognitionContent(it, false, false, {}, {}, {}, {}, {}, {}) }.use { ui ->
            ui.requireText("Identify a song")
            ui.requireText("Only the fingerprint is sent, not raw audio. Audio stays in memory for this attempt and is not saved. The last 20 matches are saved on this device until you clear them.")
            ui.requireText("Microphone: not checked. Access is used only after you click Record and identify.")
            assertTrue(ui.nodeWithText("Record and identify").config.contains(SemanticsProperties.Disabled))
        }
    }

    @Test fun `record consent cancel error and offline states show actionable labels`() {
        var starts = 0
        var cancels = 0
        Scene(IntSize(520, 800)) { state ->
            RecognitionContent(state, false, true, {}, { starts++ }, { cancels++ }, {}, {}, {})
        }.use { ui ->
            ui.clickText("Record and identify")
            assertEquals(1, starts)
        }
        val loading = RecognitionState(phase = RecognitionPhase.SENDING, microphone = MicrophoneStatus.CLOSED)
        Scene(IntSize(480, 760)) { state ->
            RecognitionContent(loading, false, true, {}, {}, { cancels++ }, {}, {}, {})
        }.use { ui ->
            ui.requireText("Microphone closed. Identifying with Shazam...")
            ui.clickText("Cancel recognition")
        }
        assertEquals(1, cancels)
        val error = RecognitionState(phase = RecognitionPhase.ERROR, microphone = MicrophoneStatus.UNAVAILABLE, message = "Microphone is unavailable or in use by another app.")
        Scene(IntSize(480, 760)) { RecognitionContent(error, true, false, {}, {}, {}, {}, {}, {}) }.use { ui ->
            ui.requireText("Offline mode is on. Recording and recognition are disabled.")
            ui.requireText("Microphone: unavailable. Check your system input device.")
            ui.requireText("Microphone is unavailable or in use by another app.")
            assertTrue(ui.nodeWithText("Record again").config.contains(SemanticsProperties.Disabled))
        }
    }

    @Test fun `result exposes service metadata and wires search and Shazam links`() {
        val result = RecognitionResult("123", "Returned title", "Returned artist", shazamUrl = "https://www.shazam.com/track/123")
        var searched: RecognitionResult? = null
        var opened: String? = null
        Scene(IntSize(480, 800)) { state ->
            RecognitionContent(state.copy(phase = RecognitionPhase.MATCH, result = result, history = listOf(result)), false, true, {}, {}, {}, {}, { searched = it }, { opened = it })
        }.use { ui ->
            ui.requireText("Returned title")
            ui.requireText("Returned artist")
            ui.requireText("Recognition history")
            ui.clickText("Search YouTube Music")
            ui.clickText("Open in Shazam")
        }
        assertEquals(result, searched)
        assertEquals(result.shazamUrl, opened)
    }

    private class Scene(private val size: IntSize, content: @androidx.compose.runtime.Composable (RecognitionState) -> Unit) : AutoCloseable {
        private val recomposer = FrameRecomposer(Dispatchers.Unconfined)
        private val owners = mutableListOf<SemanticsOwner>()
        private val context = object : PlatformContext by PlatformContext.Empty() {
            override val semanticsOwnerListener = object : PlatformContext.SemanticsOwnerListener {
                override fun onSemanticsOwnerAppended(semanticsOwner: SemanticsOwner) { owners += semanticsOwner }
                override fun onSemanticsOwnerRemoved(semanticsOwner: SemanticsOwner) { owners -= semanticsOwner }
                override fun onSemanticsChange(semanticsOwner: SemanticsOwner) {}
                override fun onLayoutChange(semanticsOwner: SemanticsOwner, semanticsNodeId: Int) {}
            }
        }
        private val scene = CanvasLayersComposeScene(recomposer, size = size, density = Density(1f), platformContext = context)
        private val surface = Surface.makeRasterN32Premul(size.width, size.height)
        private var time = 0L

        init {
            scene.setContent { MaterialTheme(colorScheme = lightColorScheme()) { content(RecognitionState()) } }
            frame()
        }

        private fun frame() {
            repeat(20) {
                time += 16_000_000
                recomposer.performFrame(time)
                scene.measureAndLayout()
                scene.draw(surface.canvas.asComposeCanvas())
            }
        }

        private fun descendants(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::descendants)
        private fun nodes() = owners.asReversed().flatMap { descendants(it.rootSemanticsNode) }
        private fun hasText(node: SemanticsNode, text: String) = node.config.getOrElse(SemanticsProperties.Text) { emptyList() }.any { it.text == text }
        fun nodeWithText(text: String) = nodes().firstOrNull { hasText(it, text) } ?: error("Missing text: $text")
        fun requireText(text: String) {
            val bounds = nodeWithText(text).boundsInWindow
            check(bounds.width > 0 && bounds.height > 0 && bounds.left >= 0 && bounds.top >= 0 && bounds.right <= size.width && bounds.bottom <= size.height) {
                "Text outside $size: $text ($bounds)"
            }
        }
        fun clickText(text: String) = click(nodes().first { node -> node.config.contains(SemanticsActions.OnClick) && descendants(node).any { hasText(it, text) } })
        private fun click(node: SemanticsNode) {
            val at = node.boundsInWindow.center
            scene.sendPointerEvent(PointerEventType.Move, at, timeMillis = time / 1_000_000)
            scene.sendPointerEvent(PointerEventType.Press, at, timeMillis = time / 1_000_000, buttons = PointerButtons(isPrimaryPressed = true))
            frame()
            scene.sendPointerEvent(PointerEventType.Release, at, timeMillis = time / 1_000_000, buttons = PointerButtons())
            frame()
        }
        override fun close() { scene.close(); recomposer.close(); surface.close() }
    }
}
