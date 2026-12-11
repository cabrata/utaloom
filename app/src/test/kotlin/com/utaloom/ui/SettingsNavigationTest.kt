package com.utaloom.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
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
        assertTrue(categories.contains(SettingsCategory.ACCOUNTS))
        assertTrue(categories.contains(SettingsCategory.LYRICS))
        assertEquals(SettingsCategory.ABOUT, categories.last())
    }

    @Test
    fun wideNavigationAndSearchOpenMatchingPanes() {
        Scene(IntSize(1100, 1000)).use { ui ->
            settingsCategories(false).forEach { category ->
                ui.clickText(category.title)
                ui.requireText("Pane: ${category.name}")
            }
            ui.search("equalizer")
            ui.requireText("Search results")
            ui.clickText(SettingsCategory.PLAYBACK.title)
            ui.requireText("Pane: PLAYBACK")
            ui.search("not-a-setting")
            ui.requireText("No settings match. Try another term, such as theme, equalizer or downloads.")
            ui.clickDescription("Clear settings search")
            ui.requireText("Pane: PLAYBACK")
        }
    }

    @Test
    fun compactChooserWorksInBothThemesAndWithScaledText() {
        for (dark in listOf(false, true)) Scene(IntSize(480, 1000), dark = dark, fontScale = 1.3f).use { ui ->
            var selected = SettingsCategory.ACCOUNTS
            settingsCategories(false).forEach { category ->
                ui.clickDescription("Settings category: ${selected.title}")
                ui.clickText(category.title)
                ui.requireText("Pane: ${category.name}")
                selected = category
            }
        }
    }

    @Test
    fun shortNarrowWindowKeepsChooserAndContentVisible() {
        for (dark in listOf(false, true)) Scene(IntSize(320, 480), dark = dark, fontScale = 1.3f).use { ui ->
            ui.requireText("Pane: ACCOUNTS")
            ui.clickDescription("Settings category: Accounts & integrations")
            ui.clickText("Appearance")
            ui.requireText("Pane: APPEARANCE")
            ui.search("github")
            ui.clickText("About")
            ui.requireText("Pane: ABOUT")
        }
    }

    @Test
    fun contentSearchIgnoresCaseAndSeparatesTerms() {
        assertEquals(listOf(SettingsCategory.APPEARANCE), settingsCategories(false, "  BLACK\t theme "))
        assertEquals(listOf(SettingsCategory.PLAYBACK), settingsCategories(false, "equalizer"))
        assertEquals(listOf(SettingsCategory.LYRICS), settingsCategories(false, "deepl"))
        assertEquals(listOf(SettingsCategory.ACCOUNTS), settingsCategories(false, "spotify"))
        assertEquals(listOf(SettingsCategory.ACCOUNTS), settingsCategories(false, "ListenBrainz"))
        assertEquals(listOf(SettingsCategory.DOWNLOADS), settingsCategories(false, "restore backup"))
        assertEquals(listOf(SettingsCategory.DESKTOP), settingsCategories(false, "mini player"))
        assertTrue(settingsCategories(true, "mini player").isEmpty())
        assertTrue(settingsCategories(false, "not-a-setting").isEmpty())
        assertEquals(settingsCategories(false), settingsCategories(false, " \t "))
    }

    // ponytail: reuse the pinned Compose scene API, move to compose-ui-test if that API changes.
    private class Scene(private val size: IntSize, dark: Boolean = false, fontScale: Float = 1f) : AutoCloseable {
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
                    SettingsNavigation(false) { Text("Pane: ${it.name}", Modifier.padding(24.dp)) }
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

        fun requireText(text: String) {
            val bounds = textNode(text).boundsInWindow
            check(bounds.width > 0 && bounds.height > 0 && bounds.left >= 0 && bounds.top >= 0 && bounds.right <= size.width && bounds.bottom <= size.height) {
                "Text outside $size: $text ($bounds)"
            }
        }
        fun clickText(text: String) = click(nodes().first { node ->
            node.config.contains(SemanticsActions.OnClick) && descendants(node).any { hasText(it, text) }
        })
        fun clickDescription(description: String) = click(nodes().first { node ->
            node.config.contains(SemanticsActions.OnClick) && description in node.config.getOrElse(SemanticsProperties.ContentDescription) { emptyList() }
        })

        private fun click(node: SemanticsNode) {
            val at = node.boundsInWindow.center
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
