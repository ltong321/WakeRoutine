package com.wakeroutine.app

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.os.Build

data class LauncherApp(
    val packageName: String,
    val label: String,
    val componentName: String,
)

/**
 * Queries only launcher activities. The matching <queries> declaration in the manifest
 * makes this visible on Android 11+ without requesting QUERY_ALL_PACKAGES.
 */
fun loadInstalledLauncherApps(context: Context, excludePackage: String): List<LauncherApp> {
    val pm = context.packageManager
    val query = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    val seen = HashSet<String>()
    val result = mutableListOf<LauncherApp>()
    for (info in queryLauncherActivities(pm, query)) {
        val activity = info.activityInfo ?: continue
        val app = activity.applicationInfo ?: continue
        if (!app.enabled || !activity.enabled) continue
        if (activity.packageName == excludePackage) continue
        if (!seen.add(activity.packageName)) continue
        val label = info.loadLabel(pm)?.toString()?.trim().orEmpty()
            .ifBlank { activity.packageName }
        result += LauncherApp(
            packageName = activity.packageName,
            label = label,
            componentName = activity.name,
        )
    }
    return result
}

/**
 * Resolves a target right before launch. First try the system's launcher intent, then the
 * component the user originally chose, then any current launcher activity of the package.
 * A null result means the app was removed, disabled, or no longer launchable.
 */
fun resolveTargetIntent(context: Context, target: TargetApp): Intent? {
    val pm = context.packageManager
    val launchFlags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED

    pm.getLaunchIntentForPackage(target.packageName)?.let { candidate ->
        candidate.addFlags(launchFlags)
        if (candidate.resolveActivity(pm) != null) return candidate
    }

    val saved = target.componentName?.let { ComponentName.unflattenFromString(it) }
    if (saved != null && saved.packageName == target.packageName) {
        val explicit = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .setComponent(saved)
            .addFlags(launchFlags)
        if (explicit.resolveActivity(pm) != null) return explicit
    }

    val query = Intent(Intent.ACTION_MAIN)
        .addCategory(Intent.CATEGORY_LAUNCHER)
        .setPackage(target.packageName)
    val fallback = queryLauncherActivities(pm, query).firstOrNull { info ->
        val activity = info.activityInfo
        if (activity == null || !activity.enabled) {
            false
        } else {
            val app = activity.applicationInfo
            app != null && app.enabled
        }
    }?.activityInfo ?: return null
    return Intent(Intent.ACTION_MAIN)
        .addCategory(Intent.CATEGORY_LAUNCHER)
        .setComponent(ComponentName(fallback.packageName, fallback.name))
        .addFlags(launchFlags)
}

private fun queryLauncherActivities(pm: PackageManager, intent: Intent): List<ResolveInfo> =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0L))
    } else {
        @Suppress("DEPRECATION")
        pm.queryIntentActivities(intent, 0)
    }
