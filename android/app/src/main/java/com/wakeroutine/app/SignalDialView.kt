package com.wakeroutine.app

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * A deliberately instrument-like wake indicator: 48 radial ticks around a calm, dark
 * "signal plate". Only STARTING / LISTENING / EXECUTING animate. The view never starts
 * an animation while it is detached, hidden, in the background, or when the system has
 * animations turned off.
 */
class SignalDialView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private val density = resources.displayMetrics.density
    private val scaledDensity = resources.displayMetrics.scaledDensity

    private val discPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeWidth = dp(1.35f)
    }
    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
        color = Color.parseColor("#F7FAF1")
    }
    private val tinyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    }

    private var phase: WakePhase = WakePhase.IDLE
    private var animator: ValueAnimator? = null
    private var fraction = 0f
    private var wakeWordLines: List<String> = listOf("豆包", "豆包")

    // Geometry is calculated in onSizeChanged.
    private var centerX = 0f
    private var centerY = 0f
    private var outerRadius = 0f
    private var orbitRect = RectF()

    init {
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    fun setState(newPhase: WakePhase) {
        if (newPhase == phase) return
        phase = newPhase
        if (isAttachedToWindow) syncAnimation()
        invalidate()
    }

    fun setWakeWordLines(lines: List<String>) {
        val newLines = lines.filter { it.isNotBlank() }.take(2)
        if (newLines.isEmpty() || newLines == wakeWordLines) return
        wakeWordLines = newLines
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        centerX = w / 2f
        centerY = h / 2f
        outerRadius = min(w, h) / 2f - dp(4f)
        val orbitRadius = outerRadius * 0.78f
        orbitRect = RectF(
            centerX - orbitRadius,
            centerY - orbitRadius,
            centerX + orbitRadius,
            centerY + orbitRadius,
        )

        val discRadius = outerRadius * 0.80f
        discPaint.shader = RadialGradient(
            centerX,
            centerY - discRadius * 0.18f,
            discRadius,
            intArrayOf(Color.parseColor("#1B473B"), Color.parseColor("#0B2A23"), Color.parseColor("#061A15")),
            floatArrayOf(0f, 0.62f, 1f),
            Shader.TileMode.CLAMP,
        )
        titlePaint.textSize = outerRadius * 0.255f
        tinyPaint.textSize = scaledDensity * 7.6f
        tickPaint.strokeWidth = dp(1.35f)
    }

    override fun onDraw(canvas: Canvas) {
        if (outerRadius <= 0f) return

        // The plate: soft radial gradient with a hairline outer edge.
        canvas.drawCircle(centerX, centerY, outerRadius * 0.80f, discPaint)
        ringPaint.color = Color.parseColor("#B9CCC2")
        ringPaint.alpha = 30
        ringPaint.strokeWidth = dp(1f)
        canvas.drawCircle(centerX, centerY, outerRadius * 0.992f, ringPaint)

        val accent = when (phase) {
            WakePhase.STARTING, WakePhase.LISTENING -> Color.parseColor("#D0F28A")
            WakePhase.EXECUTING, WakePhase.ERROR -> Color.parseColor("#E56B46")
            WakePhase.IDLE -> Color.parseColor("#B9CCC2")
        }
        val rotateDegrees = -90f + 360f * fraction

        // Quiet halo around the plate while listening; a warm double ripple while launching.
        when (phase) {
            WakePhase.LISTENING -> {
                val pulse = 0.5f + 0.5f * sin(fraction * Math.PI * 2.0).toFloat()
                ringPaint.color = accent
                ringPaint.alpha = (22 + 42 * pulse).toInt()
                ringPaint.strokeWidth = dp(2f)
                canvas.drawCircle(centerX, centerY, outerRadius * (0.785f + 0.018f * pulse), ringPaint)
            }

            WakePhase.EXECUTING -> {
                for (offset in 0..1) {
                    val p = (fraction + offset * 0.5f) % 1f
                    ringPaint.color = accent
                    ringPaint.alpha = ((1f - p) * 120f).toInt()
                    ringPaint.strokeWidth = dp(2f)
                    canvas.drawCircle(
                        centerX,
                        centerY,
                        outerRadius * (0.54f + 0.30f * p),
                        ringPaint,
                    )
                }
            }

            else -> Unit
        }

        // 48 signal ticks; the four cardinal ticks are slightly longer.
        for (i in 0 until 48) {
            val angle = -90f + i * 7.5f
            val major = i % 4 == 0
            val inner = outerRadius * if (major) 0.842f else 0.875f
            val outer = outerRadius * 0.955f
            val active = phase != WakePhase.IDLE

            if (active) {
                val glow = (1f - angularDistance(angle, rotateDegrees) / 66f).coerceIn(0f, 1f)
                val baseAlpha = if (major) 96 else 54
                tickPaint.color = if (glow > 0f) accent else Color.parseColor("#B9CCC2")
                tickPaint.alpha = if (glow > 0f) {
                    (baseAlpha + (245 - baseAlpha) * glow).toInt()
                } else {
                    if (major) 96 else 54
                }
                tickPaint.strokeWidth = dp(if (glow > 0.45f) 1.75f else 1.35f)
            } else {
                tickPaint.color = Color.parseColor("#B9CCC2")
                tickPaint.alpha = if (major) 96 else 54
                tickPaint.strokeWidth = dp(1.35f)
            }

            val radians = Math.toRadians(angle.toDouble())
            val cosA = cos(radians).toFloat()
            val sinA = sin(radians).toFloat()
            canvas.drawLine(
                centerX + inner * cosA,
                centerY + inner * sinA,
                centerX + outer * cosA,
                centerY + outer * sinA,
                tickPaint,
            )
        }

        // Orbit: a rotating comet arc (or a still, quiet arc for error/idle).
        if (phase != WakePhase.IDLE) {
            ringPaint.color = accent
            ringPaint.strokeWidth = dp(2.3f)
            val sweep = when (phase) {
                WakePhase.STARTING -> 44f
                WakePhase.LISTENING -> 76f
                WakePhase.EXECUTING -> 112f
                WakePhase.ERROR -> 84f
                WakePhase.IDLE -> 0f
            }
            val start = if (phase == WakePhase.ERROR) -132f else rotateDegrees - sweep * 0.36f
            ringPaint.alpha = if (phase == WakePhase.ERROR) 220 else 18
            canvas.drawArc(orbitRect, start, sweep, false, ringPaint)

            if (phase != WakePhase.ERROR) {
                ringPaint.alpha = 220
                ringPaint.strokeWidth = dp(2.5f)
                canvas.drawArc(orbitRect, start, sweep, false, ringPaint)
                val tip = Math.toRadians((start + sweep).toDouble())
                dotPaint.color = accent
                dotPaint.alpha = 255
                val orbitRadius = outerRadius * 0.78f
                canvas.drawCircle(
                    centerX + orbitRadius * cos(tip).toFloat(),
                    centerY + orbitRadius * sin(tip).toFloat(),
                    dp(2.7f),
                    dotPaint,
                )
            } else {
                dotPaint.color = accent
                dotPaint.alpha = 230
                canvas.drawCircle(centerX, centerY + outerRadius * 0.78f, dp(2.2f), dotPaint)
            }
        } else {
            ringPaint.color = Color.parseColor("#B9CCC2")
            ringPaint.alpha = 48
            ringPaint.strokeWidth = dp(1.4f)
            canvas.drawCircle(centerX, centerY, outerRadius * 0.78f, ringPaint)
        }

        // Tiny editorial labels above and below the wordmark.
        tinyPaint.letterSpacing = 0.16f
        tinyPaint.color = if (phase == WakePhase.IDLE) Color.parseColor("#B9CCC2") else accent
        tinyPaint.alpha = if (phase == WakePhase.IDLE) 168 else 230
        canvas.drawText("WAKE WORD", centerX, centerY - outerRadius * 0.585f, tinyPaint)
        tinyPaint.letterSpacing = 0.11f
        canvas.drawText("离线识别", centerX, centerY + outerRadius * 0.635f, tinyPaint)

        // The selected word, kept as two stacked lines for a small piece of typographic ritual.
        when (wakeWordLines.size) {
            1 -> drawCenteredText(canvas, wakeWordLines[0], centerX, centerY, titlePaint)
            else -> {
                val titleOffset = outerRadius * 0.143f
                drawCenteredText(canvas, wakeWordLines[0], centerX, centerY - titleOffset, titlePaint)
                drawCenteredText(canvas, wakeWordLines[1], centerX, centerY + titleOffset, titlePaint)
            }
        }
    }

    private fun drawCenteredText(canvas: Canvas, text: String, x: Float, centerY: Float, paint: Paint) {
        val metrics = paint.fontMetrics
        val baseline = centerY - (metrics.ascent + metrics.descent) / 2f
        canvas.drawText(text, x, baseline, paint)
    }

    private fun angularDistance(a: Float, b: Float): Float {
        val delta = ((a - b) % 360f + 540f) % 360f - 180f
        return abs(delta)
    }

    private fun shouldAnimate(): Boolean =
        isAttachedToWindow && isShown && windowVisibility == VISIBLE &&
            phase != WakePhase.IDLE && phase != WakePhase.ERROR &&
            ValueAnimator.areAnimatorsEnabled()

    private fun syncAnimation() {
        if (!isAttachedToWindow) return
        if (shouldAnimate()) {
            val wantedDuration = if (phase == WakePhase.EXECUTING) 1400L else 3600L
            val running = animator
            if (running == null) {
                val newAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = wantedDuration
                    repeatCount = ValueAnimator.INFINITE
                    interpolator = LinearInterpolator()
                    addUpdateListener { animation ->
                        fraction = animation.animatedValue as Float
                        invalidate()
                    }
                    start()
                }
                animator = newAnimator
            } else if (!running.isRunning) {
                running.duration = wantedDuration
                running.start()
            } else if (running.duration != wantedDuration) {
                running.duration = wantedDuration
            }
        } else {
            animator?.cancel()
            animator = null
            fraction = 0f
            invalidate()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (isAttachedToWindow) syncAnimation()
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (isAttachedToWindow) syncAnimation()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (isAttachedToWindow) syncAnimation()
    }

    private fun dp(value: Float): Float = value * density
}
