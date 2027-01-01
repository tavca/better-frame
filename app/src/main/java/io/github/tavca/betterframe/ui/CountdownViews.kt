package io.github.tavca.betterframe.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.ceil

/** Whole seconds left, as shown in every countdown. */
fun secondsLeft(ms: Long): Int = ceil(ms / 1000.0).toInt()

/** A short text over a thin bar that drains: the indicator for the timers on the plain-View screens. */
class CountdownView(context: Context) : LinearLayout(context) {
    private val density = resources.displayMetrics.density
    private fun px(dp: Int) = (dp * density).toInt()

    val label = TextView(context).apply {
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        gravity = Gravity.CENTER
    }

    /** How much of the time is left, 1 to 0. */
    var fraction = 0f
        private set

    private val bar = object : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(canvas: Canvas) {
            paint.color = Color.argb(70, 255, 255, 255)
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
            paint.color = Color.WHITE
            canvas.drawRect(0f, 0f, width * fraction, height.toFloat(), paint)
        }
    }

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(px(16), px(8), px(16), px(10))
        background = GradientDrawable().apply { setColor(Color.argb(190, 0, 0, 0)); cornerRadius = px(16).toFloat() }
        addView(label)
        addView(bar, LayoutParams(px(180), px(3)).apply { topMargin = px(6) })
        visibility = GONE
    }

    fun show(text: String, remainingMs: Long, totalMs: Long) {
        label.text = text
        fraction = (remainingMs.toFloat() / totalMs).coerceIn(0f, 1f)
        visibility = VISIBLE
        bar.invalidate()
    }

    fun hide() {
        visibility = GONE
    }
}

/**
 * A ring that fills while the screen or OK is held. It appears after a moment, so taps do not flash it.
 */
class HoldRing(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 6 * density }
    private var start = 0L
    private var duration = 0L

    val running: Boolean get() = start != 0L

    init {
        visibility = GONE
    }

    fun start(durationMs: Long) {
        start = SystemClock.uptimeMillis()
        duration = durationMs
        visibility = VISIBLE
        invalidate()
    }

    fun stop() {
        start = 0L
        visibility = GONE
    }

    override fun onDraw(canvas: Canvas) {
        if (start == 0L) return
        val held = SystemClock.uptimeMillis() - start
        if (held >= DELAY_MS) {
            val inset = paint.strokeWidth
            val r = RectF(inset, inset, width - inset, height - inset)
            paint.color = Color.argb(140, 0, 0, 0)
            canvas.drawArc(r, 0f, 360f, false, paint)
            paint.color = Color.WHITE
            canvas.drawArc(r, -90f, 360f * (held.toFloat() / duration).coerceAtMost(1f), false, paint)
        }
        if (held < duration) postInvalidateOnAnimation()
    }

    private companion object {
        const val DELAY_MS = 300L
    }
}
