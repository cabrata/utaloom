package com.utaloom.ui

import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

val GlassGroupShape: CornerBasedShape = glassShape(26.dp)
val GlassButtonShape: CornerBasedShape = glassShape(12.dp)
internal val GlassCapsuleShape: CornerBasedShape = GlassCorners(CornerSize(50))

internal fun glassShape(radius: Dp): CornerBasedShape = GlassCorners(CornerSize(radius))
internal fun glassGutter(width: Dp) = if (width >= 840.dp) 24.dp else 16.dp

/**
 * Desktop counterpart of Utaloom Android's continuous corners and slightly full
 * capsules. Two tangent cubics ease each long edge into the bend. As space runs
 * out, the curve approaches the near-circular end of a selection pill instead.
 */
@Immutable
private class GlassCorners(
    topStart: CornerSize,
    topEnd: CornerSize = topStart,
    bottomEnd: CornerSize = topStart,
    bottomStart: CornerSize = topStart,
) : CornerBasedShape(topStart, topEnd, bottomEnd, bottomStart) {
    override fun copy(topStart: CornerSize, topEnd: CornerSize, bottomEnd: CornerSize, bottomStart: CornerSize) =
        GlassCorners(topStart, topEnd, bottomEnd, bottomStart)

    override fun createOutline(
        size: Size, topStart: Float, topEnd: Float, bottomEnd: Float, bottomStart: Float,
        layoutDirection: LayoutDirection,
    ): Outline {
        val limit = size.minDimension / 2f
        if (limit <= 0f || topStart + topEnd + bottomStart + bottomEnd == 0f) return Outline.Rectangle(size.toRect())
        val rtl = layoutDirection == LayoutDirection.Rtl
        val tl = if (rtl) topEnd else topStart
        val tr = if (rtl) topStart else topEnd
        val br = if (rtl) bottomStart else bottomEnd
        val bl = if (rtl) bottomEnd else bottomStart
        val path = Path()
        // Each corner is described in the local axes of its incoming and outgoing edges.
        fun bend(x: Float, y: Float, dx: Float, dy: Float, radius: Float) {
            val r = radius.coerceIn(0f, limit)
            val reach = minOf(limit, 1.55f * r)
            path.lineTo(x - dx * reach, y - dy * reach)
            if (r == 0f) return
            val ease = (reach / r - 1f) / 0.55f
            val a = reach * (0.72f - 0.27f * ease)
            val b = reach * (0.46f - 0.04f * ease)
            val c = reach * 0.094f * (1f - ease)
            val mid = reach * (0.281f - 0.071f * ease)
            path.cubicTo(
                x - dx * a, y - dy * a,
                x - dx * b - dy * c, y - dy * b + dx * c,
                x - (dx + dy) * mid, y + (dx - dy) * mid,
            )
            path.cubicTo(
                x - dx * c - dy * b, y - dy * c + dx * b,
                x - dy * a, y + dx * a,
                x - dy * reach, y + dx * reach,
            )
        }
        path.moveTo(minOf(limit, 1.55f * tl), 0f)
        bend(size.width, 0f, 1f, 0f, tr)
        bend(size.width, size.height, 0f, 1f, br)
        bend(0f, size.height, -1f, 0f, bl)
        bend(0f, 0f, 0f, -1f, tl)
        path.close()
        return Outline.Generic(path)
    }

    override fun equals(other: Any?): Boolean = other is GlassCorners &&
        topStart == other.topStart && topEnd == other.topEnd &&
        bottomEnd == other.bottomEnd && bottomStart == other.bottomStart

    override fun hashCode() = ((topStart.hashCode() * 31 + topEnd.hashCode()) * 31 +
        bottomEnd.hashCode()) * 31 + bottomStart.hashCode()
}
