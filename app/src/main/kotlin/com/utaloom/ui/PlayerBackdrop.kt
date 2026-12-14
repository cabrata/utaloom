package com.utaloom.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.IntSize
import coil3.SingletonImageLoader
import coil3.compose.LocalPlatformContext
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import com.utaloom.platform.artworkBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs

internal data class PlayerBackdrop(val url: String?, val seed: Color? = null, val image: ImageBitmap? = null)
internal val LocalPlayerBackdrop = compositionLocalOf<PlayerBackdrop?> { null }
internal val LocalPlayerVisible = compositionLocalOf { true }

/** Blur a tiny copy once per track. The player and navigation can stretch it without filtering the whole screen. */
private fun softenArtwork(source: ImageBitmap): ImageBitmap {
    val size = 16
    val reduced = ImageBitmap(size, size)
    val paint = Paint().apply { filterQuality = FilterQuality.Medium }
    Canvas(reduced).drawImageRect(source, dstSize = IntSize(size, size), paint = paint)
    val pixels = reduced.toPixelMap()
    val output = ImageBitmap(size, size)
    val canvas = Canvas(output)
    for (y in 0 until size) for (x in 0 until size) {
        var r = 0f
        var g = 0f
        var b = 0f
        var sum = 0f
        for (dy in -3..3) for (dx in -3..3) {
            val color = pixels[(x + dx).coerceIn(0, size - 1), (y + dy).coerceIn(0, size - 1)]
            val weight = (4 - abs(dx)) * (4 - abs(dy)) * color.alpha
            r += color.red * weight
            g += color.green * weight
            b += color.blue * weight
            sum += weight
        }
        if (sum > 0) {
            paint.color = Color(r / sum, g / sum, b / sum)
            canvas.drawRect(x.toFloat(), y.toFloat(), x + 1f, y + 1f, paint)
        }
    }
    return output
}

@Composable
internal fun rememberPlayerBackdrop(url: String?, offline: Boolean): PlayerBackdrop {
    val shared = LocalPlayerBackdrop.current
    if (shared != null && shared.url == url) return shared
    val context = LocalPlatformContext.current
    val result by produceState(PlayerBackdrop(url), url, offline) {
        value = PlayerBackdrop(url)
        if (url == null) return@produceState
        value = withContext(Dispatchers.IO) {
            val request = ImageRequest.Builder(context).data(hiRes(url, 120)).size(128)
                .apply { if (offline) networkCachePolicy(CachePolicy.DISABLED) }.build()
            val image = SingletonImageLoader.get(context).execute(request).image?.let(::artworkBitmap)
            if (image == null) PlayerBackdrop(url) else PlayerBackdrop(url, extractSeed(image), softenArtwork(image))
        }
    }
    return if (result.url == url) result else PlayerBackdrop(url)
}

@Composable
internal fun PlayerBackdrop.draw(modifier: Modifier, opacity: Float) {
    image?.let {
        Image(it, contentDescription = null, modifier = modifier, contentScale = ContentScale.Crop,
            alpha = opacity, filterQuality = FilterQuality.High)
    }
}

/** Fade bitmap opacity directly. A layer alpha would allocate a full window surface for each sleeve. */
@Composable
internal fun FadingBackdrop(art: PlayerBackdrop?, modifier: Modifier, opacity: Float, durationMillis: Int) {
    var previous by remember { mutableStateOf(art) }
    val progress = remember(art) { Animatable(if (previous == art) 1f else 0f) }
    LaunchedEffect(art) {
        if (previous != art) {
            progress.animateTo(1f, tween(durationMillis))
            previous = art
        }
    }
    Box(modifier) {
        val fraction = progress.value
        if (fraction < 1f) previous?.draw(Modifier.fillMaxSize(), opacity * (1f - fraction))
        if (fraction > 0f) art?.draw(Modifier.fillMaxSize(), opacity * fraction)
    }
}

/** A single artwork plane behind the controls, shared by the expanded and detached players. */
@Composable
internal fun GlassPlayerSurface(art: PlayerBackdrop, style: String, content: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val showArt = style != "theme" && art.image != null
    val dark = colors.background.luminance() < 0.5f
    val shade = if (dark) Color.Black else Color.White
    val ink = if (dark) Color.White else Color.Black
    val gradientOnly = style == "gradient"
    // Keep even the brightest cover below 34% white in dark mode, and vice versa in light mode.
    // The flat gradient gets more of the sleeve's seed because no blurred bitmap sits above it.
    val base = if (showArt) lerp(shade, art.seed ?: colors.surfaceContainerHigh, if (gradientOnly) 0.48f else 0.19f)
        else colors.background
    val playerColors = if (!showArt) colors else colors.copy(
        onSurface = ink,
        onBackground = ink,
        onSurfaceVariant = if (dark) Color(0xFFE0E0E4) else Color(0xFF303035),
        primary = lerp(colors.primary, ink, if (dark) 0.60f else 0.50f),
        onPrimary = shade,
    )
    MaterialTheme(colorScheme = playerColors) {
        val tint by animateColorAsState(base, tween(550), label = "Glass tint")
        Surface(Modifier.fillMaxSize(), color = tint, contentColor = playerColors.onSurface) {
            Box(Modifier.fillMaxSize()) {
                if (!gradientOnly && style != "theme") {
                    FadingBackdrop(art, Modifier.matchParentSize(), opacity = 0.36f, durationMillis = 550)
                }
                if (showArt) {
                    Box(Modifier.matchParentSize().background(Brush.verticalGradient(
                        0f to shade.copy(alpha = 0.30f),
                        0.55f to shade.copy(alpha = 0.36f),
                        1f to shade.copy(alpha = 0.69f),
                    )))
                }
                // Keep this slot mounted while the artwork loads so it cannot reset a drag or dialog.
                content()
            }
        }
    }
}
