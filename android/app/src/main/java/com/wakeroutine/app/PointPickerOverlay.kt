package com.wakeroutine.app

import android.app.Activity
import android.app.PendingIntent
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * A two-stage overlay used to calibrate one screen coordinate:
 *  1. a small draggable "选点" pill passes all other touches through to the target app;
 *  2. the pill opens a full-screen reticle that captures a drag/tap coordinate.
 *
 * Nothing is saved until the user explicitly taps "记住这里". The overlay holds only an
 * application context, so it survives while the host Activity is behind the target app.
 */
object PointPickerOverlay {
    private const val TAG = "PointPickerOverlay"
    private const val REQUEST_BACK_TO_HOST = 4001

    private class ActivePicker(
        val context: Context,
        val target: TargetApp,
        val windowManager: WindowManager,
    ) {
        var bubble: View? = null
        var bubbleParams: WindowManager.LayoutParams? = null
        var capture: View? = null
        var captureParams: WindowManager.LayoutParams? = null
        var reticle: ReticleView? = null
    }

    @SuppressLint("StaticFieldLeak") // ActivePicker.context is always activity.applicationContext.
    private var activePicker: ActivePicker? = null
    private var feedbackMessage: String? = null

    fun isActive(): Boolean = activePicker != null

    fun consumeFeedback(): String? {
        val message = feedbackMessage
        feedbackMessage = null
        return message
    }

    fun start(activity: Activity, target: TargetApp): Boolean {
        if (activePicker != null) return false
        val context = activity.applicationContext
        val windowManager = context.getSystemService(WindowManager::class.java) ?: return false
        val launchIntent = resolveTargetIntent(activity, target) ?: return false

        val picker = ActivePicker(context, target, windowManager)
        activePicker = picker
        try {
            addBubble(picker)
        } catch (exception: Exception) {
            Log.w(TAG, "Could not show the picker bubble", exception)
            activePicker = null
            return false
        }
        try {
            activity.startActivity(launchIntent)
        } catch (exception: Exception) {
            Log.w(TAG, "Could not open the target for picking", exception)
            closePicker()
            return false
        }
        return true
    }

    /** Called when the host returns without confirming; remove the overlay without navigating. */
    fun cancelSilently() {
        closePicker()
    }

    private fun closePicker() {
        val picker = activePicker ?: return
        activePicker = null
        picker.bubble?.let { view -> removeView(picker, view) }
        picker.capture?.let { view -> removeView(picker, view) }
        picker.bubble = null
        picker.capture = null
        picker.reticle = null
    }

    private fun removeView(picker: ActivePicker, view: View) {
        try {
            picker.windowManager.removeViewImmediate(view)
        } catch (exception: IllegalArgumentException) {
            Log.d(TAG, "Overlay view was already detached", exception)
        }
    }

    // ---------------------------------------------------------------------------------
    // Stage 1: draggable pill over the target app
    // ---------------------------------------------------------------------------------

    private fun addBubble(picker: ActivePicker) {
        val context = picker.context
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedBackground(
                context,
                ContextCompat.getColor(context, R.color.pine_900),
                radiusDp = 28f,
            )
            elevation = dpFloat(context, 10f)
            setPadding(dp(context, 6), dp(context, 2), dp(context, 4), dp(context, 2))
            contentDescription = context.getString(R.string.auto_tap_picker_bubble_description)
        }
        val open = bubbleText(
            context,
            context.getString(R.string.auto_tap_picker_bubble),
            ContextCompat.getColor(context, R.color.lime_400),
        )
        val close = bubbleText(
            context,
            "×",
            ContextCompat.getColor(context, R.color.off_white),
        ).apply {
            contentDescription = context.getString(R.string.auto_tap_picker_bubble_close)
        }
        root.addView(open)
        root.addView(close)
        attachBubbleTouch(open, picker, root) { openCapture(picker) }
        attachBubbleTouch(close, picker, root) {
            feedbackMessage = context.getString(R.string.auto_tap_picker_cancelled)
            cancelAndReturn(picker)
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(context, 20)
            y = dp(context, 140)
        }
        picker.bubble = root
        picker.bubbleParams = params
        picker.windowManager.addView(root, params)
    }

    private fun bubbleText(context: Context, label: String, color: Int): TextView =
        TextView(context).apply {
            text = label
            textSize = 15f
            setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL))
            setTextColor(color)
            gravity = Gravity.CENTER
            minHeight = dp(context, 48)
            minWidth = dp(context, 48)
            setPadding(dp(context, 14), dp(context, 8), dp(context, 14), dp(context, 8))
            isClickable = true
            isFocusable = true
        }

    @SuppressLint("ClickableViewAccessibility") // ACTION_UP calls performClick() after checking drag slop.
    private fun attachBubbleTouch(
        view: TextView,
        picker: ActivePicker,
        root: View,
        onClick: () -> Unit,
    ) {
        val context = view.context
        val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        view.setOnClickListener { onClick() }
        view.setOnTouchListener(object : View.OnTouchListener {
            private var downRawX = 0f
            private var downRawY = 0f
            private var startX = 0
            private var startY = 0
            private var moved = false

            override fun onTouch(v: View, event: MotionEvent): Boolean {
                val params = picker.bubbleParams ?: return false
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downRawX = event.rawX
                        downRawY = event.rawY
                        startX = params.x
                        startY = params.y
                        moved = false
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = event.rawX - downRawX
                        val dy = event.rawY - downRawY
                        if (abs(dx) > touchSlop || abs(dy) > touchSlop) moved = true
                        if (moved) {
                            val screen = ScreenMeasurements.current(context)
                            val rootWidth = root.width.coerceAtLeast(0)
                            val rootHeight = root.height.coerceAtLeast(0)
                            params.x = (startX + dx).roundToInt()
                                .coerceIn(0, (screen.width - rootWidth).coerceAtLeast(0))
                            params.y = (startY + dy).roundToInt()
                                .coerceIn(0, (screen.height - rootHeight).coerceAtLeast(0))
                            try {
                                picker.windowManager.updateViewLayout(root, params)
                            } catch (exception: IllegalArgumentException) {
                                Log.d(TAG, "Bubble was detached while dragging", exception)
                            }
                        }
                        return true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (!moved) v.performClick()
                        return true
                    }
                    MotionEvent.ACTION_CANCEL -> return true
                }
                return false
            }
        })
    }

    // ---------------------------------------------------------------------------------
    // Stage 2: full-screen reticle
    // ---------------------------------------------------------------------------------

    private fun openCapture(picker: ActivePicker) {
        val context = picker.context
        picker.bubble?.let { view -> removeView(picker, view) }
        picker.bubble = null

        val screen = ScreenMeasurements.current(context)
        val reticle = ReticleView(context, screen.width / 2f, screen.height / 2f)
        val root = FrameLayout(context)
        val reticleLayout = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT,
        )
        root.addView(reticle, reticleLayout)

        val panel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            background = roundedBackground(
                context,
                Color.argb(248, 18, 35, 30),
                radiusDp = 24f,
            )
            setPadding(dp(context, 18), dp(context, 16), dp(context, 18), dp(context, 16))
        }
        val title = TextView(context).apply {
            text = context.getString(R.string.auto_tap_picker_title)
            textSize = 18f
            setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL))
            setTextColor(Color.WHITE)
        }
        val instruction = TextView(context).apply {
            text = context.getString(R.string.auto_tap_picker_instruction, picker.target.label)
            textSize = 13f
            setTextColor(Color.rgb(214, 226, 218))
            setLineSpacing(dpFloat(context, 2f), 1f)
        }
        val coordinates = TextView(context).apply {
            textSize = 14f
            typeface = Typeface.MONOSPACE
            setTextColor(ContextCompat.getColor(context, R.color.lime_400))
        }
        reticle.onPointChanged = { x, y ->
            coordinates.text = context.getString(R.string.auto_tap_picker_coordinates, x, y)
        }
        reticle.onPointChanged(reticle.selectedX.roundToInt(), reticle.selectedY.roundToInt())
        reticle.invalidate()

        val buttons = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val cancel = overlayButton(
            context,
            context.getString(R.string.auto_tap_picker_cancel),
            Color.TRANSPARENT,
            Color.WHITE,
            Color.argb(150, 255, 255, 255),
        ).apply {
            setOnClickListener {
                feedbackMessage = context.getString(R.string.auto_tap_picker_cancelled)
                cancelAndReturn(picker)
            }
        }
        val confirm = overlayButton(
            context,
            context.getString(R.string.auto_tap_picker_confirm),
            ContextCompat.getColor(context, R.color.lime_400),
            ContextCompat.getColor(context, R.color.pine_900),
            null,
        ).apply {
            setOnClickListener { confirmPicker(picker) }
        }
        buttons.addView(cancel, LinearLayout.LayoutParams(0, dp(context, 52), 1f).apply {
            marginEnd = dp(context, 5)
        })
        buttons.addView(confirm, LinearLayout.LayoutParams(0, dp(context, 52), 1f).apply {
            marginStart = dp(context, 5)
        })

        panel.addView(title)
        panel.addView(instruction, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = dp(context, 6) })
        panel.addView(coordinates, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = dp(context, 10) })
        panel.addView(buttons, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = dp(context, 14) })

        val panelLayout = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
        ).apply {
            gravity = Gravity.BOTTOM
            setMargins(dp(context, 14), 0, dp(context, 14), dp(context, 52))
        }
        root.addView(panel, panelLayout)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        picker.capture = root
        picker.captureParams = params
        picker.reticle = reticle
        picker.windowManager.addView(root, params)
    }

    private fun confirmPicker(picker: ActivePicker) {
        val reticle = picker.reticle ?: return
        val context = picker.context
        val screen = ScreenMeasurements.current(context)
        val preferences = AppPreferences(context)
        val currentTarget = preferences.getTarget()
        feedbackMessage = if (currentTarget?.packageName != picker.target.packageName) {
            context.getString(R.string.auto_tap_picker_target_changed)
        } else {
            val point = calibratedTapPoint(reticle.selectedX, reticle.selectedY, screen)
            if (point.isValid()) {
                preferences.saveAutoTapPoint(point)
                context.getString(R.string.auto_tap_picker_saved, point.x, point.y)
            } else {
                context.getString(R.string.auto_tap_picker_target_changed)
            }
        }
        cancelAndReturn(picker)
    }

    private fun cancelAndReturn(picker: ActivePicker) {
        closePicker()
        returnToHost(picker.context)
    }

    private fun returnToHost(context: Context) {
        try {
            val intent = Intent(context, MainActivity::class.java).apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP,
                )
            }
            val pendingIntent = PendingIntent.getActivity(
                context,
                REQUEST_BACK_TO_HOST,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            pendingIntent.send()
        } catch (exception: Exception) {
            Log.w(TAG, "Could not bring the host back to the foreground", exception)
        }
    }

    private fun overlayButton(
        context: Context,
        label: String,
        backgroundColor: Int,
        textColor: Int,
        strokeColor: Int?,
    ): TextView = TextView(context).apply {
        text = label
        textSize = 15f
        setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL))
        gravity = Gravity.CENTER
        setTextColor(textColor)
        background = roundedBackground(
            context,
            backgroundColor,
            radiusDp = 20f,
            strokeColor = strokeColor,
        )
        minHeight = dp(context, 52)
        isClickable = true
        isFocusable = true
        setPadding(dp(context, 12), dp(context, 8), dp(context, 12), dp(context, 8))
    }

    private class ReticleView(
        context: Context,
        initialX: Float,
        initialY: Float,
    ) : View(context) {
        var selectedX: Float = initialX
            private set
        var selectedY: Float = initialY
            private set
        var onPointChanged: (Int, Int) -> Unit = { _, _ -> }

        private val density = resources.displayMetrics.density
        private val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(150, 255, 255, 255)
            strokeWidth = dpFloat(context, 1f)
            style = Paint.Style.STROKE
        }
        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ContextCompat.getColor(context, R.color.lime_400)
            strokeWidth = dpFloat(context, 3f)
            style = Paint.Style.STROKE
        }
        private val outerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(190, 255, 255, 255)
            strokeWidth = dpFloat(context, 1f)
            style = Paint.Style.STROKE
        }
        private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ContextCompat.getColor(context, R.color.lime_400)
            style = Paint.Style.FILL
        }
        private val scrimColor = Color.argb(132, 9, 24, 19)
        private val screenLocation = IntArray(2)

        init {
            isClickable = true
            isFocusable = true
            contentDescription = context.getString(R.string.auto_tap_picker_title)
            setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                        updatePoint(event.rawX, event.rawY)
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        updatePoint(event.rawX, event.rawY)
                        performClick()
                        true
                    }
                    else -> true
                }
            }
        }

        private fun updatePoint(rawX: Float, rawY: Float) {
            selectedX = rawX
            selectedY = rawY
            onPointChanged(rawX.roundToInt(), rawY.roundToInt())
            invalidate()
        }

        override fun performClick(): Boolean {
            super.performClick()
            return true
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            canvas.drawColor(scrimColor)
            getLocationOnScreen(screenLocation)
            val cx = selectedX - screenLocation[0]
            val cy = selectedY - screenLocation[1]
            canvas.drawLine(0f, cy, width.toFloat(), cy, guidePaint)
            canvas.drawLine(cx, 0f, cx, height.toFloat(), guidePaint)
            canvas.drawCircle(cx, cy, 30f * density, outerPaint)
            canvas.drawCircle(cx, cy, 22f * density, ringPaint)
            canvas.drawCircle(cx, cy, 5f * density, dotPaint)
        }
    }

    private fun roundedBackground(
        context: Context,
        color: Int,
        radiusDp: Float,
        strokeColor: Int? = null,
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = radiusDp * context.resources.displayMetrics.density
        setColor(color)
        if (strokeColor != null) setStroke(dp(context, 1), strokeColor)
    }

    private fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density + 0.5f).toInt()

    private fun dpFloat(context: Context, value: Float): Float =
        value * context.resources.displayMetrics.density
}
