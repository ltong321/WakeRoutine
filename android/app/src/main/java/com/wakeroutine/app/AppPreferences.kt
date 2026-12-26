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
        prefs.edit()
            .putString(KEY_PACKAGE, target.packageName)
            .putString(KEY_LABEL, target.label)
            .putString(KEY_COMPONENT, target.componentName)
            .apply()
    }

    fun clearTarget() {
        prefs.edit()
            .remove(KEY_PACKAGE)
            .remove(KEY_LABEL)
            .remove(KEY_COMPONENT)
            .apply()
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
    }
}
