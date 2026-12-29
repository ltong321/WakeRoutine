package com.wakeroutine.app

import android.content.Context
import android.graphics.Point
import android.view.WindowManager
import kotlin.math.roundToInt

/** A full-display snapshot, in the coordinate space used by accessibility gestures. */
data class ScreenSignature(
    val width: Int,
    val height: Int,
    val rotation: Int,
)

/**
 * A deliberately small description of one tap. The screen signature is part of the point:
 * coordinates captured in one orientation or display size are never reused in another.
 */
data class TapPoint(
    val x: Int,
    val y: Int,
    val screen: ScreenSignature,
) {
    fun isValid(): Boolean =
        screen.width > 0 && screen.height > 0 && x in 0 until screen.width && y in 0 until screen.height

    fun matches(current: ScreenSignature): Boolean = screen == current
}

/**
 * Turns a raw reticle coordinate into the half-open display bounds used by [TapPoint].
 * A touch at the far edge can round up to width/height, which must never be saved.
 */
fun calibratedTapPoint(rawX: Float, rawY: Float, screen: ScreenSignature): TapPoint = TapPoint(
    x = rawX.roundToInt().coerceIn(0, (screen.width - 1).coerceAtLeast(0)),
    y = rawY.roundToInt().coerceIn(0, (screen.height - 1).coerceAtLeast(0)),
    screen = screen,
)

object ScreenMeasurements {
    /** Real display bounds include the status/navigation bars that a tap may cross. */
    @Suppress("DEPRECATION")
    fun current(context: Context): ScreenSignature {
        val windowManager = context.applicationContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val display = windowManager.defaultDisplay
        val size = Point()
        display.getRealSize(size)
        return ScreenSignature(size.x, size.y, display.rotation)
    }
}

data class AutoTapSettings(
    val enabled: Boolean = false,
    val point: TapPoint? = null,
)
