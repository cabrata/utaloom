package com.utaloom.ui

import androidx.compose.ui.graphics.Color
import org.junit.Test
import kotlin.math.abs
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance

class ThemeColorTest {
    @Test
    fun hsvHandlesPrimariesGreysAndHueWrap() {
        listOf(
            Color.Black to floatArrayOf(0f, 0f, 0f),
            Color.White to floatArrayOf(0f, 0f, 1f),
            Color(0.5f, 0.5f, 0.5f) to floatArrayOf(0f, 0f, 0.5f),
            Color.Red to floatArrayOf(0f, 1f, 1f),
            Color.Green to floatArrayOf(120f, 1f, 1f),
            Color.Blue to floatArrayOf(240f, 1f, 1f),
            Color.Magenta to floatArrayOf(300f, 1f, 1f),
        ).forEach { (color, expected) ->
            val actual = rgbToHsv(color.red, color.green, color.blue)
            check(actual.zip(expected.toList()).all { (a, b) -> abs(a - b) < 0.003f })
        }
        for (r in 0..8) for (g in 0..8) for (b in 0..8) {
            val hsv = rgbToHsv(r / 8f, g / 8f, b / 8f)
            val color = Color.hsv(hsv[0], hsv[1], hsv[2])
            check(abs(color.red - r / 8f) < 0.005f && abs(color.green - g / 8f) < 0.005f && abs(color.blue - b / 8f) < 0.005f)
        }
        listOf(false, true).forEach { dark ->
            val scheme = schemeFromSeed(DefaultSeed, dark)
            check(scheme.primary.alpha == 1f && scheme.background.alpha == 1f)
        }
    }

    @Test
    fun materialStyleKeepsExistingPaletteAndUnknownStylesFallBack() {
        listOf(DefaultSeed, Color.Red, Color.Green, Color.Gray).forEach { seed ->
            listOf(false, true).forEach { dark ->
                val original = schemeFromSeed(seed, dark)
                listOf("material", "unknown").forEach { style ->
                    val actual = appColorScheme(seed, dark, style)
                    check(actual.primary == original.primary && actual.background == original.background)
                    check(actual.surfaceContainerLow == original.surfaceContainerLow && actual.onSurface == original.onSurface)
                }
            }
        }
    }

    @Test
    fun glassAndTrueBlackKeepTextReadableOnEveryContentPlane() {
        fun contrast(a: Color, b: Color): Float {
            val first = a.luminance()
            val second = b.luminance()
            return (maxOf(first, second) + 0.05f) / (minOf(first, second) + 0.05f)
        }
        (listOf(DefaultSeed, Color.White, Color.Black, Color.Gray) + (0 until 360).flatMap { hue ->
            listOf(0.35f, 0.5f, 0.9f).map { saturation -> Color.hsv(hue.toFloat(), saturation, 1f) }
        }).forEach { seed ->
            listOf("material", "glass").forEach { style ->
                listOf(false, true).forEach { dark ->
                    listOf(false, true).forEach { black ->
                        val scheme = appColorScheme(seed, dark, style, black)
                        fun readable(foreground: Color, background: Color, pair: String) {
                            val ratio = contrast(foreground, background)
                            check(ratio >= 4.5f) { "$pair contrast=$ratio seed=$seed style=$style dark=$dark black=$black foreground=$foreground background=$background" }
                        }
                        if (black) check(listOf(scheme.background, scheme.surface, scheme.surfaceDim, scheme.surfaceContainerLowest, scheme.surfaceContainerLow).all { it == Color.Black })
                        readable(scheme.onPrimary, scheme.primary, "onPrimary/primary")
                        readable(scheme.onPrimaryContainer, scheme.primaryContainer, "onPrimaryContainer/primaryContainer")
                        readable(scheme.onBackground, scheme.background, "onBackground/background")
                        listOf(
                            "surface" to scheme.surface,
                            "surfaceVariant" to scheme.surfaceVariant,
                            "surfaceDim" to scheme.surfaceDim,
                            "surfaceBright" to scheme.surfaceBright,
                            "surfaceContainerLowest" to scheme.surfaceContainerLowest,
                            "surfaceContainerLow" to scheme.surfaceContainerLow,
                            "surfaceContainer" to scheme.surfaceContainer,
                            "surfaceContainerHigh" to scheme.surfaceContainerHigh,
                            "surfaceContainerHighest" to scheme.surfaceContainerHighest,
                        ).forEach { (name, surface) ->
                            readable(scheme.onSurface, surface, "onSurface/$name")
                            readable(scheme.onSurfaceVariant, surface, "onSurfaceVariant/$name")
                        }
                        if (style == "glass") {
                            // Verify the actual 88% scrim and reflection over both extreme artwork backdrops.
                            listOf(Color.Black, Color.White).forEach { cover ->
                                val chrome = scheme.surfaceContainerLow.copy(alpha = 0.88f).compositeOver(cover)
                                val reflection = Color.White.copy(alpha = if (dark || black) 0.04f else 0.32f).compositeOver(chrome)
                                readable(scheme.onSurface, reflection, "onSurface/glassChrome($cover)")
                                readable(scheme.onSurfaceVariant, reflection, "onSurfaceVariant/glassChrome($cover)")
                                val player = cover.copy(alpha = 0.09f).compositeOver(scheme.background)
                                readable(scheme.onSurfaceVariant, player, "onSurfaceVariant/playerBackdrop($cover)")
                            }
                        }
                    }
                }
            }
        }
    }
}
