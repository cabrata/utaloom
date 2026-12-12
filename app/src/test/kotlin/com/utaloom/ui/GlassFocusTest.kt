@file:Suppress("INVISIBLE_REFERENCE", "INVISIBLE_MEMBER")

package com.utaloom.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.asComposeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.toComposeEvent
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.platform.FrameRecomposer
import androidx.compose.ui.platform.PlatformContext
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.scene.CanvasLayersComposeScene
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Surface
import org.junit.Assert.assertEquals
import org.junit.Test
import java.awt.Canvas
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import javax.imageio.ImageIO

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class GlassFocusTest {
    @Test
    fun mouseClickHidesAccentButTabShowsItAgain() {
        val keyboard = Canvas()
        val accent = Color.Magenta
        var clicks = 0
        var frameTime = 0L
        val dispatcher = TestSceneDispatcher()
        val recomposer = FrameRecomposer(dispatcher)
        val size = IntSize(180, 70)
        val context = object : PlatformContext by PlatformContext.Empty() {
            override val windowInfo = object : WindowInfo {
                override val isWindowFocused = true
                override val containerSize = size
                override val containerDpSize = DpSize(180.dp, 70.dp)
            }
            override val inputModeManager = object : InputModeManager {
                override var inputMode = InputMode.Keyboard
                override fun requestInputMode(inputMode: InputMode): Boolean { this.inputMode = inputMode; return true }
            }
        }
        val scene = CanvasLayersComposeScene(recomposer, size = size, platformContext = context)
        val raster = Surface.makeRasterN32Premul(size.width, size.height)
        fun frame() {
            repeat(12) {
                dispatcher.drain()
                frameTime += 16_000_000L
                recomposer.performFrame(frameTime)
                scene.measureAndLayout()
                scene.draw(raster.canvas.asComposeCanvas())
            }
        }
        fun tab(modifiers: Int = 0) {
            for (type in listOf(KeyEvent.KEY_PRESSED, KeyEvent.KEY_RELEASED)) {
                scene.sendKeyEvent(KeyEvent(keyboard, type, frameTime / 1_000_000,
                    modifiers, KeyEvent.VK_TAB, KeyEvent.CHAR_UNDEFINED).toComposeEvent())
            }
            frame()
        }
        fun mouse(kind: PointerEventType, at: Offset, pressed: Boolean = false) {
            scene.sendPointerEvent(kind, at, timeMillis = frameTime / 1_000_000,
                type = PointerType.Mouse, buttons = PointerButtons(isPrimaryPressed = pressed))
            frame()
        }
        fun ringAt(x: Int): Boolean = raster.makeImageSnapshot().use { image ->
            checkNotNull(image.encodeToData(EncodedImageFormat.PNG)).use { png ->
                ImageIO.read(png.bytes.inputStream()).getRGB(x, 32) == accent.toArgb()
            }
        }

        try {
            scene.setContent {
                MaterialTheme(colorScheme = darkColorScheme(primary = accent)) {
                    GlassFocusScope {
                        Row(Modifier.fillMaxSize().background(Color.Black).padding(8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            repeat(2) {
                                val interaction = rememberControlInteraction()
                                Box(Modifier.size(72.dp, 48.dp)
                                    .desktopControl(interaction, RectangleShape)
                                    .clickable(interactionSource = interaction, indication = null) { clicks++ })
                            }
                        }
                    }
                }
            }
            frame()
            tab()
            assertEquals("keyboard Tab draws the accent", true, ringAt(8))
            mouse(PointerEventType.Move, Offset(40f, 32f))
            mouse(PointerEventType.Press, Offset(40f, 32f), pressed = true)
            mouse(PointerEventType.Release, Offset(40f, 32f))
            mouse(PointerEventType.Move, Offset(170f, 62f))
            assertEquals("button remains clickable", 1, clicks)
            assertEquals("mouse click does not leave a focus ring", false, ringAt(8))
            tab()
            assertEquals("Tab still moves and displays keyboard focus", true, ringAt(88))
            tab(InputEvent.SHIFT_DOWN_MASK)
            assertEquals("keyboard can restore focus to the clicked button", true, ringAt(8))
        } finally {
            scene.close()
            recomposer.close()
            raster.close()
        }
    }
}