package io.github.tavca.betterframe.slideshow

import io.github.tavca.betterframe.data.CropFocus
import io.github.tavca.betterframe.data.ScaleMode
import kotlin.math.max
import kotlin.math.min

/** Decides how an image is placed on the screen. */
object ScaleDecider {
    data class Placement(val scale: Float, val dx: Float, val dy: Float, val cropped: Boolean)

    /** Share of the image (0..1) a fill/crop would cut off: 4:3 on a 16:9 screen loses 25 %. */
    fun lostFraction(imgW: Int, imgH: Int, viewW: Int, viewH: Int): Float {
        if (imgW <= 0 || imgH <= 0 || viewW <= 0 || viewH <= 0) return 0f
        val ia = imgW.toFloat() / imgH
        val va = viewW.toFloat() / viewH
        return 1f - min(ia, va) / max(ia, va)
    }

    fun shouldCrop(mode: ScaleMode, maxCropPercent: Int, imgW: Int, imgH: Int, viewW: Int, viewH: Int): Boolean =
        when (mode) {
            ScaleMode.FIT -> false
            ScaleMode.FILL -> true
            // A tiny tolerance avoids flipping on rounding (e.g. 3:2 vs 16:10 at exactly the threshold).
            ScaleMode.SMART -> lostFraction(imgW, imgH, viewW, viewH) <= maxCropPercent / 100f + 0.0005f
        }

    fun place(imgW: Int, imgH: Int, viewW: Int, viewH: Int, crop: Boolean, focus: CropFocus): Placement {
        val sx = viewW.toFloat() / imgW
        val sy = viewH.toFloat() / imgH
        val s = if (crop) max(sx, sy) else min(sx, sy)
        val w = imgW * s
        val h = imgH * s
        val dx = (viewW - w) / 2f
        // When the top and bottom are cut, keep more of the top: faces are usually there.
        val dy = if (crop && focus == CropFocus.TOP && h > viewH) (viewH - h) * 0.2f else (viewH - h) / 2f
        return Placement(s, dx, dy, crop)
    }
}

/** Night schedule maths, in minutes after midnight. */
object NightSchedule {
    fun isNight(nowMinutes: Int, start: Int, end: Int): Boolean = when {
        start == end -> false
        start < end -> nowMinutes in start until end
        else -> nowMinutes >= start || nowMinutes < end
    }

    /** Minutes from [nowMinutes] until [target] (1..1440). */
    fun minutesUntil(nowMinutes: Int, target: Int): Int {
        val d = (target - nowMinutes + 1440) % 1440
        return if (d == 0) 1440 else d
    }
}
