package io.github.tavca.betterframe.nav

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.ImageView
import android.widget.LinearLayout
import io.github.tavca.betterframe.R
import kotlin.math.abs

/**
 * The floating button. Folded it is a translucent dot that can be dragged; a tap unfolds Back and
 * Home next to it. The service owns the window and moves it.
 */
@SuppressLint("ViewConstructor")
class NavButtonView(context: Context, right: Boolean, private val listener: Listener) : LinearLayout(context) {
    interface Listener {
        fun onBack()
        fun onHome()
        fun onDragStart()
        /** The finger's distance from where the drag began. */
        fun onDrag(dx: Int, dy: Int)
        fun onDragEnd()
    }

    val size = dp(SIZE_DP)

    private val dot = ImageView(context).apply {
        contentDescription = context.getString(R.string.nav_button_open)
        background = dotDrawable()
        setOnClickListener { setUnfolded(!unfolded) }
        setOnTouchListener(DragListener())
    }
    private val back = action(R.drawable.ic_arrow_back, R.string.back) {
        listener.onBack()
        foldLater()
    }
    private val home = action(R.drawable.ic_home, R.string.nav_button_home) {
        setUnfolded(false)
        listener.onHome()
    }
    private val fold = Runnable { setUnfolded(false) }

    var unfolded = false
        private set

    init {
        orientation = HORIZONTAL
        // Sides are physical here, whatever the reading direction.
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        addView(back, LayoutParams(size, size))
        addView(home, LayoutParams(size, size))
        setSide(right)
        setUnfolded(false)
    }

    /** Puts the dot at the screen edge, so that Back and Home unfold towards the middle. */
    fun setSide(right: Boolean) {
        removeView(dot)
        addView(dot, if (right) childCount else 0, LayoutParams(size, size))
    }

    fun setUnfolded(value: Boolean) {
        unfolded = value
        val v = if (value) VISIBLE else GONE
        back.visibility = v
        home.visibility = v
        background = if (value) GradientDrawable().apply { setColor(Color.argb(200, 0, 0, 0)); cornerRadius = size / 2f } else null
        alpha = if (value) 1f else IDLE_ALPHA
        removeCallbacks(fold)
        if (value) foldLater()
    }

    private fun foldLater() {
        removeCallbacks(fold)
        postDelayed(fold, FOLD_AFTER_MS)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(fold)
        super.onDetachedFromWindow()
    }

    /** The window reports touches elsewhere on the screen as ACTION_OUTSIDE. */
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_OUTSIDE) {
            if (unfolded) setUnfolded(false)
            return true
        }
        return super.onTouchEvent(event)
    }

    private inner class DragListener : OnTouchListener {
        private val slop = ViewConfiguration.get(context).scaledTouchSlop
        private var startX = 0f
        private var startY = 0f
        private var dragging = false

        override fun onTouch(v: View, e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    // Screen coordinates: the window itself moves along with the finger.
                    startX = e.rawX
                    startY = e.rawY
                    dragging = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (e.rawX - startX).toInt()
                    val dy = (e.rawY - startY).toInt()
                    if (!dragging && !unfolded && (abs(dx) > slop || abs(dy) > slop)) {
                        dragging = true
                        this@NavButtonView.alpha = 1f
                        listener.onDragStart()
                    }
                    if (dragging) listener.onDrag(dx, dy)
                }
                MotionEvent.ACTION_UP -> if (dragging) endDrag() else v.performClick()
                MotionEvent.ACTION_CANCEL -> if (dragging) endDrag()
            }
            return true
        }

        private fun endDrag() {
            dragging = false
            this@NavButtonView.alpha = IDLE_ALPHA
            listener.onDragEnd()
        }
    }

    private fun action(icon: Int, label: Int, onClick: () -> Unit) = ImageView(context).apply {
        setImageResource(icon)
        contentDescription = context.getString(label)
        val pad = dp(14)
        setPadding(pad, pad, pad, pad)
        background = RippleDrawable(ColorStateList.valueOf(Color.argb(90, 255, 255, 255)), null, oval(Color.WHITE))
        setOnClickListener { onClick() }
    }

    /** A dark disc with a light ring and dot: readable on light and dark apps alike. */
    private fun dotDrawable() = LayerDrawable(
        arrayOf(
            InsetDrawable(oval(Color.argb(170, 0, 0, 0)).apply { setStroke(dp(2), Color.argb(200, 255, 255, 255)) }, dp(4)),
            InsetDrawable(oval(Color.WHITE), dp(18)),
        )
    )

    private fun oval(color: Int) = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    companion object {
        const val FOLD_AFTER_MS = 4_000L
        private const val SIZE_DP = 56
        private const val IDLE_ALPHA = 0.6f
    }
}
