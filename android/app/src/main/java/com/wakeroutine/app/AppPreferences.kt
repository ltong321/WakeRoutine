package com.wakeroutine.app

import android.content.Context

data class TargetApp(
    val packageName: String,
    val label: String,
    val componentName: String? = null,
)

class AppPreferences(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getTarget(): TargetApp? {
        val packageName = prefs.getString(KEY_PACKAGE, null)?.takeIf { it.isNotBlank() }
            ?: return null
        val label = prefs.getString(KEY_LABEL, null)?.takeIf { it.isNotBlank() } ?: packageName
        return TargetApp(
            packageName = packageName,
            label = label,
            componentName = prefs.getString(KEY_COMPONENT, null),
        )
    }

    fun saveTarget(target: TargetApp) {
        val previousPackage = prefs.getString(KEY_PACKAGE, null)
        val editor = prefs.edit()
            .putString(KEY_PACKAGE, target.packageName)
            .putString(KEY_LABEL, target.label)
            .putString(KEY_COMPONENT, target.componentName)
        // A point belongs to the app it was captured in. Never carry it over to another app.
        if (previousPackage != target.packageName) {
            removeAutoTap(editor)
        }
        editor.apply()
    }

    fun clearTarget() {
        val editor = prefs.edit()
            .remove(KEY_PACKAGE)
            .remove(KEY_LABEL)
            .remove(KEY_COMPONENT)
        removeAutoTap(editor)
        editor.apply()
    }

    /** Reads only settings that belong to the currently selected target and form a valid point. */
    fun getAutoTapSettings(): AutoTapSettings {
        val targetPackage = prefs.getString(KEY_PACKAGE, null) ?: return AutoTapSettings()
        if (prefs.getString(KEY_AUTO_TAP_PACKAGE, null) != targetPackage) return AutoTapSettings()
        val hasPoint = prefs.getBoolean(KEY_AUTO_TAP_HAS_POINT, false)
        val point = if (hasPoint) {
            TapPoint(
                x = prefs.getInt(KEY_AUTO_TAP_X, -1),
                y = prefs.getInt(KEY_AUTO_TAP_Y, -1),
                screen = ScreenSignature(
                    width = prefs.getInt(KEY_AUTO_TAP_WIDTH, 0),
                    height = prefs.getInt(KEY_AUTO_TAP_HEIGHT, 0),
                    rotation = prefs.getInt(KEY_AUTO_TAP_ROTATION, -1),
                ),
            ).takeIf { it.isValid() }
        } else {
            null
        }
        return AutoTapSettings(
            enabled = point != null && prefs.getBoolean(KEY_AUTO_TAP_ENABLED, false),
            point = point,
        )
    }

    /** Enabling without a point is rejected so an enabled switch always means a complete config. */
    fun saveAutoTapEnabled(enabled: Boolean) {
        if (enabled && getAutoTapSettings().point == null) return
        prefs.edit().putBoolean(KEY_AUTO_TAP_ENABLED, enabled).apply()
    }

    fun saveAutoTapPoint(point: TapPoint) {
        val targetPackage = prefs.getString(KEY_PACKAGE, null) ?: return
        if (!point.isValid()) return
        prefs.edit()
            .putString(KEY_AUTO_TAP_PACKAGE, targetPackage)
            .putInt(KEY_AUTO_TAP_X, point.x)
            .putInt(KEY_AUTO_TAP_Y, point.y)
            .putInt(KEY_AUTO_TAP_WIDTH, point.screen.width)
            .putInt(KEY_AUTO_TAP_HEIGHT, point.screen.height)
            .putInt(KEY_AUTO_TAP_ROTATION, point.screen.rotation)
            .putBoolean(KEY_AUTO_TAP_HAS_POINT, true)
            .apply()
    }

    fun clearAutoTapPoint() {
        val editor = prefs.edit()
        removeAutoTap(editor)
        editor.apply()
    }

    private fun removeAutoTap(editor: android.content.SharedPreferences.Editor) {
        editor.remove(KEY_AUTO_TAP_ENABLED)
            .remove(KEY_AUTO_TAP_PACKAGE)
            .remove(KEY_AUTO_TAP_X)
            .remove(KEY_AUTO_TAP_Y)
            .remove(KEY_AUTO_TAP_WIDTH)
            .remove(KEY_AUTO_TAP_HEIGHT)
            .remove(KEY_AUTO_TAP_ROTATION)
            .remove(KEY_AUTO_TAP_HAS_POINT)
    }

    fun getWakeWord(): WakeWordOption =
        WakeWordCatalog.find(prefs.getString(KEY_WAKE_WORD_ID, null))

    fun saveWakeWord(wakeWord: WakeWordOption) {
        prefs.edit().putString(KEY_WAKE_WORD_ID, wakeWord.id).apply()
    }

    private companion object {
        const val PREFS_NAME = "wake_routine"
        const val KEY_PACKAGE = "target_package"
        const val KEY_LABEL = "target_label"
        const val KEY_COMPONENT = "target_component"
        const val KEY_WAKE_WORD_ID = "wake_word_id"
        const val KEY_AUTO_TAP_ENABLED = "auto_tap_enabled"
        const val KEY_AUTO_TAP_PACKAGE = "auto_tap_target_package"
        const val KEY_AUTO_TAP_X = "auto_tap_x"
        const val KEY_AUTO_TAP_Y = "auto_tap_y"
        const val KEY_AUTO_TAP_WIDTH = "auto_tap_screen_width"
        const val KEY_AUTO_TAP_HEIGHT = "auto_tap_screen_height"
        const val KEY_AUTO_TAP_ROTATION = "auto_tap_screen_rotation"
        const val KEY_AUTO_TAP_HAS_POINT = "auto_tap_has_point"
    }
}
