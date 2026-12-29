package com.wakeroutine.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.text.TextUtils
import android.view.accessibility.AccessibilityEvent
import android.view.inputmethod.InputMethodManager

/**
 * Performs one user-calibrated tap on request. It does not read screen text or window content;
 * window-change events are reduced to a package name, and input-method windows are ignored.
 */
class TapAccessibilityService : AccessibilityService() {
    private val inputMethodPackages: Set<String> by lazy {
        val imm = getSystemService(InputMethodManager::class.java)
        imm?.enabledInputMethodList?.mapNotNull { it.packageName }?.toSet().orEmpty()
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        serviceInfo = serviceInfo?.apply {
            eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
            feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC
            notificationTimeout = 100
        }
        AutoTapEngine.attach(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val packageName = event.packageName?.toString()?.takeIf { it.isNotBlank() } ?: return
        if (packageName in inputMethodPackages) return
        AutoTapEngine.onWindowChanged(packageName)
    }

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        AutoTapEngine.detach(this)
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        AutoTapEngine.detach(this)
        super.onDestroy()
    }

    companion object {
        /** Unlike a connection check, this also works before the service is first bound. */
        fun isEnabled(context: Context): Boolean {
            val expected = ComponentName(context.applicationContext, TapAccessibilityService::class.java)
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            ) ?: return false
            val entries = TextUtils.SimpleStringSplitter(':').apply { setString(enabled) }
            while (entries.hasNext()) {
                if (ComponentName.unflattenFromString(entries.next()) == expected) return true
            }
            return false
        }
    }
}
