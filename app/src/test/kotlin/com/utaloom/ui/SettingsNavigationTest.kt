package com.utaloom.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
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
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import org.jetbrains.skia.Surface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class SettingsNavigationTest {
    @Test
    fun everyDesktopCategoryHasDestinationAndAboutIsLast() {
        val categories = settingsCategories(isMobile = false)
        assertEquals(SettingsCategory.entries.toList(), categories)
        assertEquals(SettingsCategory.ABOUT, categories.last())
        assertEquals(categories.size, categories.map { it.title }.distinct().size)
    }

    @Test
    fun mobileOmitsDesktopDestinations() {
        val categories = settingsCategories(isMobile = true)
        assertFalse(categories.any { it.desktopOnly })
        assertFalse(categories.contains(SettingsCategory.BACKUP))
        assertFalse(categories.contains(SettingsCategory.DESKTOP))
        assertTrue(categories.containsAll(listOf(SettingsCategory.ACCOUNTS, SettingsCategory.CONTENT, SettingsCategory.LYRICS,
            SettingsCategory.PRIVACY, SettingsCategory.DOWNLOADS)))
        assertEquals(SettingsCategory.ABOUT, categories.last())
    }

    @Test
    fun wideGroupedIndexAndSearchOpenMatchingDetails() {
        Scene(IntSize(1100, 1000)).use { ui ->
            ui.requireText("Settings")
            ui.requireText("Account")
            ui.requireText("User interface")
            settingsCategories(false).forEach { category ->
                ui.scrollTo(category.title)
                ui.clickText(category.title)
                ui.requireText("Pane: ${category.name}")
                ui.clickDescription("Back to settings")
                ui.requireText("Settings")
                ui.requireText(category.title)
            }
            ui.search("equalizer")
            ui.scrollTo("Search results")
            ui.requireText("Search results")
            ui.scrollTo(SettingsCategory.PLAYBACK.title)
            ui.clickText(SettingsCategory.PLAYBACK.title)
            ui.requireText("Pane: PLAYBACK")
            ui.search("not-a-setting")
            ui.requireText("No settings match. Try another term, such as theme, equalizer or downloads.")
            ui.clickDescription("Back to settings")
            ui.requireText("Pane: PLAYBACK")
            ui.search("not-a-setting")
            ui.clickDescription("Clear settings search")
            ui.requireText("Pane: PLAYBACK")
            ui.clickDescription("Back to settings")
            ui.requireText("Settings")
        }
    }

    @Test
    fun compactGroupedIndexWorksInBothThemesAndWithScaledText() {
        for (dark in listOf(false, true)) Scene(IntSize(480, 1000), dark = dark, fontScale = 1.3f, isMobile = true).use { ui ->
            ui.requireText("Settings")
            settingsCategories(true).forEach { category ->
                ui.scrollTo(category.title)
                ui.clickText(category.title)
                ui.requireText("Pane: ${category.name}")
                ui.clickDescription("Back to settings")
                ui.requireText("Settings")
                ui.requireText(category.title)
            }
            ui.search("restore backup")
            ui.requireText("No settings match. Try another term, such as theme, equalizer or downloads.")
        }
    }

    @Test
    fun shortNarrowWindowKeepsIndexAndDetailsVisible() {
        for (dark in listOf(false, true)) Scene(IntSize(320, 480), dark = dark, fontScale = 1.3f).use { ui ->
            ui.requireText("Settings")
            ui.scrollTo("Appearance")
            ui.clickText("Appearance")
            ui.requireText("Pane: APPEARANCE")
            ui.clickDescription("Back to settings")
            ui.requireText("Settings")
            ui.search("github")
            ui.scrollTo("About")
            ui.clickText("About")
            ui.requireText("Pane: ABOUT")
            ui.clickDescription("Back to settings")
            ui.requireText("Settings")
        }
    }

    @Test
    fun contentSearchIgnoresCaseAndSeparatesTerms() {
        assertEquals(listOf(SettingsCategory.APPEARANCE), settingsCategories(false, "  BLACK\t theme "))
        assertEquals(listOf(SettingsCategory.PLAYBACK), settingsCategories(false, "equalizer"))
        assertEquals(listOf(SettingsCategory.CONTENT), settingsCategories(false, "country explicit"))
        assertEquals(listOf(SettingsCategory.PRIVACY), settingsCategories(false, "listening history"))
        assertEquals(listOf(SettingsCategory.LYRICS), settingsCategories(false, "deepl"))
        assertEquals(listOf(SettingsCategory.ACCOUNTS, SettingsCategory.APPEARANCE), settingsCategories(false, "spotify"))
        assertEquals(listOf(SettingsCategory.ACCOUNTS), settingsCategories(false, "ListenBrainz"))
        assertEquals(listOf(SettingsCategory.DOWNLOADS), settingsCategories(false, "offline storage"))
        assertEquals(listOf(SettingsCategory.BACKUP), settingsCategories(false, "restore backup"))
        assertEquals(listOf(SettingsCategory.DESKTOP), settingsCategories(false, "mini player"))
        assertTrue(settingsCategories(true, "restore backup").isEmpty())
        assertTrue(settingsCategories(true, "mini player").isEmpty())
        assertTrue(settingsCategories(false, "not-a-setting").isEmpty())
        assertEquals(settingsCategories(false), settingsCategories(false, " \t "))
    }

    // ponytail: reuse the pinned Compose scene API, move to compose-ui-test if that API changes.
    private class Scene(private val size: IntSize, dark: Boolean = false, fontScale: Float = 1f, isMobile: Boolean = false) : AutoCloseable {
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
        private val scene = CanvasLayersComposeScene(recomposer, size = size, density = Density(1f, fontScale), platformContext = context)
        private val surface = Surface.makeRasterN32Premul(size.width, size.height)
        private var time = 0L

        init {
            scene.setContent {
                MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
                    SettingsNavigation(isMobile) { Text("Pane: ${it.name}", Modifier.padding(24.dp)) }
                }
            }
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
        private fun hasText(node: SemanticsNode, text: String) =
            node.config.getOrElse(SemanticsProperties.Text) { emptyList() }.any { it.text == text }

        private fun textNode(text: String): SemanticsNode = nodes().firstOrNull { hasText(it, text) }
            ?: error("Missing text: $text")

        private fun fits(node: SemanticsNode): Boolean {
            val bounds = node.boundsInWindow
            return bounds.width > 0 && bounds.height > 0 && bounds.width >= node.size.width - 1f && bounds.height >= node.size.height - 1f &&
                bounds.left >= 0 && bounds.top >= 0 && bounds.right <= size.width && bounds.bottom <= size.height
        }

        fun requireText(text: String) {
            val node = textNode(text)
            check(fits(node)) { "Text outside $size: $text (${node.boundsInWindow})" }
        }

        fun scrollTo(text: String) {
            var delta = 3f
            repeat(40) {
                val node = nodes().firstOrNull { hasText(it, text) }
                if (node != null && fits(node)) return
                val list = nodes().first { it.config.contains(SemanticsProperties.VerticalScrollAxisRange) }
                val range = list.config[SemanticsProperties.VerticalScrollAxisRange]
                if (node != null) delta = if (node.positionInWindow.y < list.boundsInWindow.top) -3f else 3f
                else if (range.value() >= range.maxValue()) delta = -3f
                scene.sendPointerEvent(PointerEventType.Scroll, list.boundsInWindow.center,
                    scrollDelta = Offset(0f, delta), timeMillis = time / 1_000_000)
                frame()
            }
            requireText(text)
        }

        fun clickText(text: String) = click(nodes().first { node ->
            node.config.contains(SemanticsActions.OnClick) && descendants(node).any { hasText(it, text) }
        })
        fun clickDescription(description: String) = click(nodes().first { node ->
            node.config.contains(SemanticsActions.OnClick) && description in node.config.getOrElse(SemanticsProperties.ContentDescription) { emptyList() }
        })

        private fun click(node: SemanticsNode) {
            val bounds = node.boundsInWindow
            check(bounds.width > 0 && bounds.height > 0 && bounds.left >= 0 && bounds.top >= 0 && bounds.right <= size.width && bounds.bottom <= size.height) {
                "Control outside $size: $bounds"
            }
            val at = bounds.center
            scene.sendPointerEvent(PointerEventType.Move, at, timeMillis = time / 1_000_000)
            scene.sendPointerEvent(PointerEventType.Press, at, timeMillis = time / 1_000_000, buttons = PointerButtons(isPrimaryPressed = true))
            frame()
            scene.sendPointerEvent(PointerEventType.Release, at, timeMillis = time / 1_000_000, buttons = PointerButtons())
            frame()
        }

        fun search(query: String) {
            val input = nodes().first { it.config.contains(SemanticsActions.SetText) }
            check(input.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString(query)))
            frame()
        }

        override fun close() { scene.close(); recomposer.close(); surface.close() }
    }
}
