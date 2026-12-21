package io.github.tavca.betterframe.nav

/** Where the folded button rests: at the left or right edge, [y] from 0 (top) to 1 (bottom). */
data class NavButtonPosition(val right: Boolean, val y: Float)

/** Turns resting places into pixels and back, for a screen of [width] × [height] and a button of [size]. */
class NavButtonArea(private val width: Int, private val height: Int, private val size: Int, private val margin: Int) {
    private val travel get() = (height - size - 2 * margin).coerceAtLeast(0)

    fun left(p: NavButtonPosition): Int = if (p.right) maxLeft else margin

    fun top(p: NavButtonPosition): Int = margin + (travel * p.y.coerceIn(0f, 1f)).toInt()

    private val maxLeft get() = (width - size - margin).coerceAtLeast(margin)

    /** Keeps a dragged button on the screen. */
    fun clampLeft(left: Int) = left.coerceIn(margin, maxLeft)

    fun clampTop(top: Int) = top.coerceIn(margin, margin + travel)

    /** The resting place for a button let go at [left], [top]: the nearer side edge. */
    fun snap(left: Int, top: Int) = NavButtonPosition(
        right = left + size / 2 > width / 2,
        y = if (travel == 0) 0f else (clampTop(top) - margin) / travel.toFloat(),
    )
}
