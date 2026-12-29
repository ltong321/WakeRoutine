package com.wakeroutine.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.content.Context
import android.graphics.Path
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.ViewConfiguration

enum class AutoTapFailure {
    INVALID_POINT,
    SERVICE_UNAVAILABLE,
    SCREEN_CHANGED,
    DEVICE_LOCKED,
    APP_NOT_OPENED,
    APP_LEFT_FOREGROUND,
    GESTURE_REJECTED,
    GESTURE_CANCELLED,
    GESTURE_TIMEOUT,
}

sealed interface AutoTapOutcome {
    data class Tapped(val x: Int, val y: Int) : AutoTapOutcome
    data class Failed(val reason: AutoTapFailure) : AutoTapOutcome
}

/**
 * Schedules one gesture per wake trigger. It waits for the target to own a window, lets the
 * window settle, re-checks every safety condition, and only then asks the accessibility service
 * to tap. Nothing is replayed, retried, or dispatched to an app that is not in front.
 */
@SuppressLint("StaticFieldLeak") // PendingTap and activeService only retain application/service refs.
object AutoTapEngine {
    private const val TAG = "AutoTapEngine"
    private const val SETTLE_MS = 900L
    private const val MAX_WAIT_MS = 8_000L
    private const val GESTURE_TIMEOUT_MS = 2_000L

    private data class PendingTap(
        val id: Long,
        val context: Context,
        val targetPackage: String,
        val point: TapPoint,
        val armedAt: Long,
        val callback: (AutoTapOutcome) -> Unit,
        var sawTarget: Boolean = false,
        var gestureStarted: Boolean = false,
        var settleRunnable: Runnable? = null,
        var deadlineRunnable: Runnable? = null,
        var timeoutRunnable: Runnable? = null,
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private var nextId = 0L

    @Volatile
    private var activeService: TapAccessibilityService? = null
    private var pending: PendingTap? = null
    private var lastForegroundPackage: String? = null

    fun attach(service: TapAccessibilityService) {
        activeService = service
    }

    fun detach(service: TapAccessibilityService) {
        if (activeService !== service) return
        activeService = null
        lastForegroundPackage = null
        pending?.let { fail(it.id, AutoTapFailure.SERVICE_UNAVAILABLE) }
    }

    fun isConnected(): Boolean = activeService != null

    fun isPending(): Boolean = pending != null

    /** Reports even immediate validation errors asynchronously, keeping wake UI updates ordered. */
    fun arm(
        context: Context,
        targetPackage: String,
        point: TapPoint,
        callback: (AutoTapOutcome) -> Unit,
    ): Long {
        cancelAll()
        val id = ++nextId
        val appContext = context.applicationContext
        if (!point.isValid()) {
            reportImmediately(callback, AutoTapFailure.INVALID_POINT)
            return id
        }
        if (activeService == null) {
            reportImmediately(callback, AutoTapFailure.SERVICE_UNAVAILABLE)
            return id
        }
        if (!point.matches(ScreenMeasurements.current(appContext))) {
            reportImmediately(callback, AutoTapFailure.SCREEN_CHANGED)
            return id
        }
        if (!isDeviceReady(appContext)) {
            reportImmediately(callback, AutoTapFailure.DEVICE_LOCKED)
            return id
        }

        val now = SystemClock.uptimeMillis()
        val request = PendingTap(
            id = id,
            context = appContext,
            targetPackage = targetPackage,
            point = point,
            armedAt = now,
            callback = callback,
        )
        pending = request
        val deadline = Runnable { onDeadline(id) }
        request.deadlineRunnable = deadline
        mainHandler.postDelayed(deadline, MAX_WAIT_MS)

        if (lastForegroundPackage == targetPackage) {
            request.sawTarget = true
            scheduleSettle(request)
        }
        return id
    }

    /** Called by the accessibility service for window-state events, excluding input methods. */
    fun onWindowChanged(packageName: String) {
        lastForegroundPackage = packageName
        val request = pending ?: return
        if (request.gestureStarted) return

        if (packageName != request.targetPackage) {
            if (request.sawTarget) fail(request.id, AutoTapFailure.APP_LEFT_FOREGROUND)
            return
        }
        request.sawTarget = true
        scheduleSettle(request)
    }

    fun cancelAll() {
        val request = pending ?: return
        pending = null
        clearCallbacks(request)
    }

    private fun reportImmediately(callback: (AutoTapOutcome) -> Unit, reason: AutoTapFailure) {
        mainHandler.post { callback(AutoTapOutcome.Failed(reason)) }
    }

    private fun scheduleSettle(request: PendingTap) {
        request.settleRunnable?.let(mainHandler::removeCallbacks)
        val settle = Runnable { attemptTap(request.id) }
        request.settleRunnable = settle
        mainHandler.postDelayed(settle, SETTLE_MS)
    }

    private fun onDeadline(id: Long) {
        val request = pending?.takeIf { it.id == id } ?: return
        request.deadlineRunnable = null
        if (!request.sawTarget || lastForegroundPackage != request.targetPackage) {
            fail(id, AutoTapFailure.APP_NOT_OPENED)
        } else {
            attemptTap(id)
        }
    }

    private fun attemptTap(id: Long) {
        val request = pending?.takeIf { it.id == id } ?: return
        request.settleRunnable?.let(mainHandler::removeCallbacks)
        request.settleRunnable = null
        request.deadlineRunnable?.let(mainHandler::removeCallbacks)
        request.deadlineRunnable = null

        if (lastForegroundPackage != request.targetPackage) {
            fail(id, AutoTapFailure.APP_LEFT_FOREGROUND)
            return
        }
        val service = activeService ?: run {
            fail(id, AutoTapFailure.SERVICE_UNAVAILABLE)
            return
        }
        if (!request.point.matches(ScreenMeasurements.current(request.context))) {
            fail(id, AutoTapFailure.SCREEN_CHANGED)
            return
        }
        if (!isDeviceReady(request.context)) {
            fail(id, AutoTapFailure.DEVICE_LOCKED)
            return
        }

        val path = Path().apply {
            moveTo(request.point.x.toFloat(), request.point.y.toFloat())
        }
        val gesture = GestureDescription.Builder()
            // Match the platform's tap timeout (100 ms on current Android) as the CTS
            // accessibility gesture helpers do. The old 64 ms stroke was cancelled on
            // at least one real device before the tap completed.
            .addStroke(
                GestureDescription.StrokeDescription(
                    path,
                    0L,
                    ViewConfiguration.getTapTimeout().toLong(),
                ),
            )
            .build()
        val callback = object : AccessibilityService.GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                completeGesture(id, completed = true)
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                completeGesture(id, completed = false)
            }
        }
        request.gestureStarted = true
        val accepted = try {
            service.dispatchGesture(gesture, callback, null)
        } catch (e: RuntimeException) {
            Log.w(TAG, "Unable to dispatch tap gesture", e)
            false
        }
        if (!accepted) {
            fail(id, AutoTapFailure.GESTURE_REJECTED)
            return
        }
        val timeout = Runnable { fail(id, AutoTapFailure.GESTURE_TIMEOUT) }
        request.timeoutRunnable = timeout
        mainHandler.postDelayed(timeout, GESTURE_TIMEOUT_MS)
    }

    private fun completeGesture(id: Long, completed: Boolean) {
        val request = pending?.takeIf { it.id == id } ?: return
        pending = null
        clearCallbacks(request)
        request.callback(
            if (completed) AutoTapOutcome.Tapped(request.point.x, request.point.y)
            else AutoTapOutcome.Failed(AutoTapFailure.GESTURE_CANCELLED),
        )
    }

    private fun fail(id: Long, reason: AutoTapFailure) {
        val request = pending?.takeIf { it.id == id } ?: return
        pending = null
        clearCallbacks(request)
        request.callback(AutoTapOutcome.Failed(reason))
    }

    private fun clearCallbacks(request: PendingTap) {
        request.settleRunnable?.let(mainHandler::removeCallbacks)
        request.deadlineRunnable?.let(mainHandler::removeCallbacks)
        request.timeoutRunnable?.let(mainHandler::removeCallbacks)
        request.settleRunnable = null
        request.deadlineRunnable = null
        request.timeoutRunnable = null
    }

    private fun isDeviceReady(context: Context): Boolean {
        val powerManager = context.getSystemService(PowerManager::class.java)
        val keyguardManager = context.getSystemService(KeyguardManager::class.java)
        return powerManager != null && keyguardManager != null &&
            powerManager.isInteractive && !keyguardManager.isKeyguardLocked
    }
}
