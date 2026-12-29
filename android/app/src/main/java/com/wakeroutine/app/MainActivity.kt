package com.wakeroutine.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.snackbar.Snackbar
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var preferences: AppPreferences
    private lateinit var scrollRoot: ScrollView
    private lateinit var heroPanel: View
    private lateinit var heroIntro: TextView
    private lateinit var signalDial: SignalDialView
    private lateinit var wakeWordGroup: ChipGroup
    private lateinit var wakeWordChips: List<Chip>
    private lateinit var wakeWordNote: TextView
    private lateinit var statusDot: View
    private lateinit var statusText: TextView
    private lateinit var dialTitle: TextView
    private lateinit var dialMessage: TextView
    private lateinit var eventText: TextView
    private lateinit var targetCard: MaterialCardView
    private lateinit var targetTitle: TextView
    private lateinit var targetSubtitle: TextView
    private lateinit var micDetail: TextView
    private lateinit var micAction: TextView
    private lateinit var notificationAction: TextView
    private lateinit var overlayAction: TextView
    private lateinit var accessibilityAction: TextView
    private lateinit var autoTapSwitch: MaterialSwitch
    private lateinit var autoTapStatus: TextView
    private lateinit var pickPointAction: TextView
    private lateinit var clearPointAction: TextView
    private lateinit var startButton: MaterialButton
    private lateinit var stopButton: MaterialButton
    private lateinit var versionText: TextView

    private var startAfterPermissions = false
    private var updatingAutoTapSwitch = false

    private val timeFormat: SimpleDateFormat by lazy {
        SimpleDateFormat(getString(R.string.time_pattern), Locale.getDefault())
    }

    private val runtimeListener: (WakeSnapshot) -> Unit = { snapshot ->
        renderSnapshot(snapshot)
    }

    private val startPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        updatePermissionUi()
        val shouldStart = startAfterPermissions
        startAfterPermissions = false
        if (!hasRequiredRuntimeAccess()) {
            showPermissionBlockedDialog()
            return@registerForActivityResult
        }
        if (shouldStart) continueStartAfterPermissions()
    }

    private val micPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        updatePermissionUi()
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        updatePermissionUi()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        preferences = AppPreferences(this)
        bindViews()
        versionText.text = getString(R.string.version_line_format, BuildConfig.VERSION_NAME)

        wakeWordChips.forEachIndexed { index, chip ->
            val option = WakeWordCatalog.options[index]
            chip.setOnClickListener { onWakeWordSelected(option) }
        }
        targetCard.setOnClickListener { onTargetCardClicked() }
        micAction.setOnClickListener {
            if (!hasMicPermission()) {
                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
        notificationAction.setOnClickListener {
            when {
                !hasNotificationPermission() -> notificationPermissionLauncher.launch(
                    Manifest.permission.POST_NOTIFICATIONS,
                )
                !NotificationManagerCompat.from(this).areNotificationsEnabled() -> openAppSettings()
            }
        }
        overlayAction.setOnClickListener {
            if (!Settings.canDrawOverlays(this)) openOverlaySettings()
        }
        accessibilityAction.setOnClickListener {
            if (!TapAccessibilityService.isEnabled(this)) showAccessibilityRequiredDialog()
        }
        autoTapSwitch.setOnCheckedChangeListener { _, isChecked ->
            onAutoTapSwitchChanged(isChecked)
        }
        pickPointAction.setOnClickListener { onPickPointClicked() }
        clearPointAction.setOnClickListener { onClearPointClicked() }
        startButton.setOnClickListener { onStartClicked() }
        stopButton.setOnClickListener { stopListening() }

        updatePermissionUi()
        refreshWakeWordUi()
        refreshTargetCard()
        refreshAutoTapUi()
    }

    override fun onStart() {
        super.onStart()
        WakeRuntime.addListener(runtimeListener)
    }

    override fun onStop() {
        WakeRuntime.removeListener(runtimeListener)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        val returnedWithoutPickerAction = PointPickerOverlay.isActive()
        if (returnedWithoutPickerAction) PointPickerOverlay.cancelSilently()
        val pickerFeedback = PointPickerOverlay.consumeFeedback()
        // The user may be returning from a permission page or from selecting the target.
        updatePermissionUi()
        refreshWakeWordUi()
        refreshTargetCard()
        refreshAutoTapUi()
        if (pickerFeedback != null) {
            showSnackbar(pickerFeedback)
        } else if (returnedWithoutPickerAction) {
            showSnackbar(getString(R.string.auto_tap_picker_cancelled))
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        updatePermissionUi()
        refreshWakeWordUi()
        refreshTargetCard()
        refreshAutoTapUi()
    }

    private fun bindViews() {
        scrollRoot = findViewById(R.id.scrollRoot)
        heroPanel = findViewById(R.id.heroPanel)
        heroIntro = findViewById(R.id.heroIntro)
        signalDial = findViewById(R.id.signalDial)
        wakeWordGroup = findViewById(R.id.wakeWordGroup)
        wakeWordChips = listOf(
            R.id.wakeWordDoubao,
            R.id.wakeWordXiaoai,
            R.id.wakeWordXiaoyi,
            R.id.wakeWordXiaodu,
            R.id.wakeWordXiaobu,
        ).map { findViewById<Chip>(it) }
        check(wakeWordChips.size == WakeWordCatalog.options.size) {
            "Wake-word chips and catalog are out of sync"
        }
        wakeWordNote = findViewById(R.id.wakeWordNote)
        statusDot = findViewById(R.id.statusDot)
        statusText = findViewById(R.id.statusText)
        dialTitle = findViewById(R.id.dialTitle)
        dialMessage = findViewById(R.id.dialMessage)
        eventText = findViewById(R.id.eventText)
        targetCard = findViewById(R.id.targetCard)
        targetTitle = findViewById(R.id.targetTitle)
        targetSubtitle = findViewById(R.id.targetSubtitle)
        micDetail = findViewById(R.id.micDetail)
        micAction = findViewById(R.id.micAction)
        notificationAction = findViewById(R.id.notificationAction)
        overlayAction = findViewById(R.id.overlayAction)
        accessibilityAction = findViewById(R.id.accessibilityAction)
        autoTapSwitch = findViewById(R.id.autoTapSwitch)
        autoTapStatus = findViewById(R.id.autoTapStatus)
        pickPointAction = findViewById(R.id.pickPointAction)
        clearPointAction = findViewById(R.id.clearPointAction)
        startButton = findViewById(R.id.startButton)
        stopButton = findViewById(R.id.stopButton)
        versionText = findViewById(R.id.versionText)
    }

    // ---------------------------------------------------------------------------------
    // Wake runtime state
    // ---------------------------------------------------------------------------------

    private fun renderSnapshot(snapshot: WakeSnapshot) {
        val wakeWord = preferences.getWakeWord()
        val statusRes = when (snapshot.phase) {
            WakePhase.IDLE -> R.string.status_idle
            WakePhase.STARTING -> R.string.status_starting
            WakePhase.LISTENING -> R.string.status_listening
            WakePhase.EXECUTING -> R.string.status_executing
            WakePhase.ERROR -> R.string.status_error
        }
        val titleRes = when (snapshot.phase) {
            WakePhase.IDLE -> R.string.phase_idle_title
            WakePhase.STARTING -> R.string.phase_starting_title
            WakePhase.LISTENING -> R.string.phase_listening_title
            WakePhase.EXECUTING -> R.string.phase_executing_title
            WakePhase.ERROR -> R.string.phase_error_title
        }
        val status = getString(statusRes)
        statusText.text = status
        dialTitle.setText(titleRes)
        dialMessage.text = snapshot.message.ifBlank { getString(R.string.initial_message) }
        signalDial.setState(snapshot.phase)
        signalDial.setWakeWordLines(wakeWord.dialLines)
        signalDial.contentDescription = getString(
            R.string.dial_state_description,
            wakeWord.phrase,
            status,
        )

        val dotColor = when (snapshot.phase) {
            WakePhase.STARTING, WakePhase.LISTENING -> R.color.lime_400
            WakePhase.EXECUTING, WakePhase.ERROR -> R.color.clay_400
            WakePhase.IDLE -> R.color.off_white
        }
        ViewCompat.setBackgroundTintList(
            statusDot,
            ColorStateList.valueOf(ContextCompat.getColor(this, dotColor)),
        )

        val active = snapshot.phase.isActive
        startButton.isEnabled = !active
        stopButton.isEnabled = active
        wakeWordGroup.alpha = if (active) 0.72f else 1f
        startButton.setText(
            if (snapshot.phase == WakePhase.ERROR) R.string.action_retry
            else R.string.action_start,
        )

        val event = snapshot.lastEvent
        eventText.text = if (event.isNullOrBlank()) {
            getString(R.string.event_none)
        } else {
            getString(
                R.string.event_with_time,
                event,
                timeFormat.format(Date(snapshot.lastEventMillis)),
            )
        }

        if (snapshot.phase == WakePhase.ERROR) refreshTargetCard()
        refreshAutoTapUi()
    }

    private fun onStartClicked() {
        if (WakeRuntime.snapshot.phase.isActive) return

        val target = preferences.getTarget()
        if (target == null) {
            showSnackbar(getString(R.string.snackbar_select_app))
            return
        }
        val launchable = try {
            resolveTargetIntent(this, target) != null
        } catch (exception: Exception) {
            Log.e(TAG, "Could not resolve the selected target", exception)
            false
        }
        if (!launchable) {
            refreshTargetCard()
            showSnackbar(getString(R.string.snackbar_target_unavailable))
            return
        }
        if (!ensureAutoTapReady()) return

        val missingRuntimePermissions = requiredRuntimePermissions()
        if (missingRuntimePermissions.isNotEmpty()) {
            startAfterPermissions = true
            startPermissionLauncher.launch(missingRuntimePermissions.toTypedArray())
            return
        }
        if (!hasNotificationAccess()) {
            showPermissionBlockedDialog()
            return
        }
        continueStartAfterPermissions()
    }

    private fun continueStartAfterPermissions() {
        if (!hasRequiredRuntimeAccess()) {
            showPermissionBlockedDialog()
            return
        }
        if (!ensureAutoTapReady()) return
        if (!Settings.canDrawOverlays(this)) {
            if (preferences.getAutoTapSettings().enabled) {
                showAutoTapOverlayRequiredDialog()
            } else {
                showOverlayChoiceDialog()
            }
            return
        }
        launchWakeService()
    }

    private fun launchWakeService() {
        try {
            WakeWordService.start(this)
            // Prevent a second tap in the few milliseconds before STARTING arrives.
            startButton.isEnabled = false
            scrollRoot.post {
                val offset = (heroPanel.top - dp(8)).coerceAtLeast(0)
                scrollRoot.smoothScrollTo(0, offset)
            }
        } catch (exception: Exception) {
            Log.e(TAG, "Could not start the wake service", exception)
            renderSnapshot(WakeRuntime.snapshot)
            val detail = exception.message?.takeIf { it.isNotBlank() }
                ?: exception.javaClass.simpleName
            showSnackbar(getString(R.string.snackbar_start_failed, detail))
        }
    }

    private fun stopListening() {
        try {
            WakeWordService.stop(this)
        } catch (exception: Exception) {
            Log.e(TAG, "Could not stop the wake service", exception)
            val detail = exception.message?.takeIf { it.isNotBlank() }
                ?: exception.javaClass.simpleName
            showSnackbar(getString(R.string.snackbar_stop_failed, detail))
        }
    }

    // ---------------------------------------------------------------------------------
    // Target app picker
    // ---------------------------------------------------------------------------------

    private fun onTargetCardClicked() {
        if (WakeRuntime.snapshot.phase.isActive || !startButton.isEnabled) {
            showSnackbar(getString(R.string.snackbar_stop_before_change))
            return
        }
        showAppPicker()
    }

    private fun showAppPicker() {
        val apps = try {
            loadInstalledLauncherApps(this, packageName)
        } catch (exception: Exception) {
            Log.e(TAG, "Could not list launcher apps", exception)
            emptyList()
        }
        if (apps.isEmpty()) {
            showSnackbar(getString(R.string.app_picker_empty))
            return
        }

        val preferredLabel = getString(R.string.preferred_app_label)
        val sorted = apps.sortedWith(
            compareBy<LauncherApp> { if (it.label == preferredLabel) 0 else 1 }
                .thenBy { it.label.lowercase(Locale.getDefault()) }
                .thenBy { it.packageName },
        )
        val adapter = AppChoiceAdapter(this, sorted)
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.app_picker_title)
            .setAdapter(adapter) { _, which ->
                val selected = sorted[which]
                preferences.saveTarget(
                    TargetApp(
                        packageName = selected.packageName,
                        label = selected.label,
                        componentName = selected.componentName,
                    ),
                )
                refreshTargetCard()
                refreshAutoTapUi()
            }
            .setNegativeButton(R.string.dialog_cancel, null)
            .show()
    }

    private fun refreshTargetCard() {
        val target = preferences.getTarget()
        if (target == null) {
            targetTitle.setText(R.string.target_empty_title)
            targetSubtitle.text = getString(
                R.string.target_empty_subtitle,
                preferences.getWakeWord().phrase,
            )
            return
        }
        targetTitle.text = target.label
        val launchable = try {
            resolveTargetIntent(this, target) != null
        } catch (exception: Exception) {
            Log.e(TAG, "Could not check the selected target", exception)
            false
        }
        targetSubtitle.setText(
            if (launchable) R.string.target_selected_subtitle
            else R.string.target_missing_subtitle,
        )
    }

    // ---------------------------------------------------------------------------------
    // Wake word picker
    // ---------------------------------------------------------------------------------

    private fun onWakeWordSelected(option: WakeWordOption) {
        if (WakeRuntime.snapshot.phase.isActive || !startButton.isEnabled) {
            showSnackbar(getString(R.string.snackbar_stop_before_change))
            refreshWakeWordUi()
            return
        }
        if (preferences.getWakeWord().id != option.id) {
            preferences.saveWakeWord(option)
        }
        refreshWakeWordUi()
        renderSnapshot(WakeRuntime.snapshot)
    }

    private fun refreshWakeWordUi() {
        val wakeWord = preferences.getWakeWord()
        wakeWordChips.forEachIndexed { index, chip ->
            val option = WakeWordCatalog.options[index]
            chip.isChecked = option.id == wakeWord.id
        }
        wakeWordNote.text = getString(R.string.wake_word_note, wakeWord.phrase)
        heroIntro.text = getString(R.string.hero_intro, wakeWord.phrase)
        micDetail.text = getString(R.string.permission_mic_detail, wakeWord.phrase)
        signalDial.setWakeWordLines(wakeWord.dialLines)
        signalDial.contentDescription = getString(
            R.string.dial_state_description,
            wakeWord.phrase,
            statusText.text.toString(),
        )
    }

    // ---------------------------------------------------------------------------------
    // Optional auto tap: a calibrated tap after the target app reaches the foreground
    // ---------------------------------------------------------------------------------

    private fun onAutoTapSwitchChanged(isChecked: Boolean) {
        if (updatingAutoTapSwitch) return
        if (WakeRuntime.snapshot.phase.isActive || !startButton.isEnabled) {
            setAutoTapSwitchSilently(false)
            showSnackbar(getString(R.string.snackbar_stop_before_tap_change))
            return
        }
        if (!isChecked) {
            preferences.saveAutoTapEnabled(false)
            refreshAutoTapUi()
            return
        }
        val settings = preferences.getAutoTapSettings()
        val point = settings.point
        if (point == null) {
            setAutoTapSwitchSilently(false)
            showSnackbar(getString(R.string.snackbar_auto_tap_need_point))
            return
        }
        if (!point.matches(ScreenMeasurements.current(this))) {
            setAutoTapSwitchSilently(false)
            preferences.saveAutoTapEnabled(false)
            refreshAutoTapUi()
            showSnackbar(getString(R.string.snackbar_auto_tap_screen_changed))
            return
        }
        preferences.saveAutoTapEnabled(true)
        refreshAutoTapUi()
        if (!TapAccessibilityService.isEnabled(this)) showAccessibilityRequiredDialog()
    }

    private fun setAutoTapSwitchSilently(checked: Boolean) {
        updatingAutoTapSwitch = true
        autoTapSwitch.isChecked = checked
        updatingAutoTapSwitch = false
    }

    private fun refreshAutoTapUi() {
        val target = preferences.getTarget()
        val screen = ScreenMeasurements.current(this)
        var settings = preferences.getAutoTapSettings()
        val storedPoint = settings.point
        val wrongScreen = storedPoint != null && !storedPoint.matches(screen)
        if (wrongScreen && settings.enabled) {
            preferences.saveAutoTapEnabled(false)
            settings = preferences.getAutoTapSettings()
        }
        val point = settings.point

        setAutoTapSwitchSilently(settings.enabled)
        autoTapStatus.text = when {
            target == null -> getString(R.string.auto_tap_no_target)
            point == null -> getString(R.string.auto_tap_point_missing)
            wrongScreen -> getString(R.string.auto_tap_point_wrong_screen)
            else -> getString(R.string.auto_tap_point_set, target.label, point.x, point.y)
        }

        val locked = WakeRuntime.snapshot.phase.isActive || !startButton.isEnabled
        autoTapSwitch.isEnabled = target != null && point != null && !locked
        pickPointAction.isEnabled = target != null && !locked
        clearPointAction.isEnabled = point != null && !locked
        pickPointAction.alpha = if (pickPointAction.isEnabled) 1f else 0.45f
        clearPointAction.alpha = if (clearPointAction.isEnabled) 1f else 0.45f
        clearPointAction.visibility = if (point == null) View.GONE else View.VISIBLE
    }

    private fun ensureAutoTapReady(): Boolean {
        val settings = preferences.getAutoTapSettings()
        if (!settings.enabled) return true
        val point = settings.point
        if (point == null) {
            refreshAutoTapUi()
            showSnackbar(getString(R.string.snackbar_auto_tap_need_point))
            return false
        }
        if (!point.matches(ScreenMeasurements.current(this))) {
            refreshAutoTapUi()
            showSnackbar(getString(R.string.snackbar_auto_tap_screen_changed))
            return false
        }
        if (!TapAccessibilityService.isEnabled(this)) {
            showAccessibilityRequiredDialog()
            return false
        }
        if (!AutoTapEngine.isConnected()) {
            updatePermissionUi()
            showSnackbar(getString(R.string.snackbar_auto_tap_not_connected))
            return false
        }
        return true
    }

    private fun onPickPointClicked() {
        if (WakeRuntime.snapshot.phase.isActive || !startButton.isEnabled) {
            showSnackbar(getString(R.string.snackbar_stop_before_tap_change))
            return
        }
        val target = preferences.getTarget()
        if (target == null) {
            showSnackbar(getString(R.string.snackbar_auto_tap_target_first))
            return
        }
        val launchable = try {
            resolveTargetIntent(this, target) != null
        } catch (exception: Exception) {
            Log.e(TAG, "Could not resolve the target for picking", exception)
            false
        }
        if (!launchable) {
            refreshTargetCard()
            showSnackbar(getString(R.string.snackbar_target_unavailable))
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            showAutoTapOverlayRequiredDialog()
            return
        }
        if (!TapAccessibilityService.isEnabled(this)) {
            showAccessibilityRequiredDialog()
            return
        }
        if (!AutoTapEngine.isConnected()) {
            updatePermissionUi()
            showSnackbar(getString(R.string.snackbar_auto_tap_not_connected))
            return
        }
        if (!PointPickerOverlay.start(this, target)) {
            showSnackbar(getString(R.string.snackbar_auto_tap_picker_start_failed))
            return
        }
        Toast.makeText(
            applicationContext,
            getString(R.string.auto_tap_picker_waiting, target.label),
            Toast.LENGTH_LONG,
        ).show()
    }

    private fun onClearPointClicked() {
        if (WakeRuntime.snapshot.phase.isActive || !startButton.isEnabled) {
            showSnackbar(getString(R.string.snackbar_stop_before_tap_change))
            return
        }
        preferences.clearAutoTapPoint()
        refreshAutoTapUi()
        showSnackbar(getString(R.string.snackbar_auto_tap_point_cleared))
    }

    // ---------------------------------------------------------------------------------
    // Permissions and optional overlay access
    // ---------------------------------------------------------------------------------

    private fun hasMicPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    private fun hasNotificationPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    private fun hasNotificationAccess(): Boolean =
        hasNotificationPermission() &&
            NotificationManagerCompat.from(this).areNotificationsEnabled()

    private fun hasRequiredRuntimeAccess(): Boolean =
        hasMicPermission() && hasNotificationAccess()

    private fun requiredRuntimePermissions(): List<String> = buildList {
        if (!hasMicPermission()) add(Manifest.permission.RECORD_AUDIO)
        if (!hasNotificationPermission()) add(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun updatePermissionUi() {
        setPermissionState(
            action = micAction,
            granted = hasMicPermission(),
            actionLabelRes = R.string.permission_action_allow,
        )
        setPermissionState(
            action = notificationAction,
            granted = hasNotificationAccess(),
            actionLabelRes = R.string.permission_action_allow,
        )
        setPermissionState(
            action = overlayAction,
            granted = Settings.canDrawOverlays(this),
            actionLabelRes = R.string.permission_action_enable,
        )
        setPermissionState(
            action = accessibilityAction,
            granted = TapAccessibilityService.isEnabled(this),
            actionLabelRes = R.string.permission_action_enable,
        )
    }

    private fun setPermissionState(
        action: TextView,
        granted: Boolean,
        actionLabelRes: Int,
    ) {
        action.setText(if (granted) R.string.permission_granted else actionLabelRes)
        action.setBackgroundResource(
            if (granted) R.drawable.bg_state_badge else R.drawable.bg_action_soft,
        )
        action.setTextColor(
            ContextCompat.getColor(this, if (granted) R.color.ink_600 else R.color.pine_900),
        )
        action.isClickable = !granted
        action.isFocusable = !granted
    }

    private fun showPermissionBlockedDialog() {
        val missingMic = !hasMicPermission()
        val missingNotification = !hasNotificationAccess()
        if (!missingMic && !missingNotification) return

        val messages = buildList {
            if (missingMic) add(getString(R.string.permission_dialog_mic_message))
            if (missingNotification) {
                add(getString(R.string.permission_dialog_notification_message))
            }
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(
                if (missingMic) R.string.permission_dialog_mic_title
                else R.string.permission_dialog_notification_title,
            )
            .setMessage(messages.joinToString("\n\n"))
            .setPositiveButton(R.string.permission_dialog_open_settings) { _, _ -> openAppSettings() }
            .setNegativeButton(R.string.dialog_cancel, null)
            .show()
    }

    private fun showOverlayChoiceDialog() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.dialog_overlay_title)
            .setMessage(R.string.dialog_overlay_message)
            .setPositiveButton(R.string.dialog_overlay_open_settings) { _, _ -> openOverlaySettings() }
            .setNeutralButton(R.string.dialog_overlay_continue) { _, _ -> launchWakeService() }
            .setNegativeButton(R.string.dialog_cancel, null)
            .show()
    }

    private fun showAccessibilityRequiredDialog() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.dialog_auto_tap_accessibility_title)
            .setMessage(R.string.dialog_auto_tap_accessibility_message)
            .setPositiveButton(R.string.dialog_auto_tap_accessibility_confirm) { _, _ ->
                openAccessibilitySettings()
            }
            .setNegativeButton(R.string.dialog_cancel, null)
            .show()
    }

    private fun showAutoTapOverlayRequiredDialog() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.dialog_auto_tap_overlay_title)
            .setMessage(R.string.dialog_auto_tap_overlay_message)
            .setPositiveButton(R.string.dialog_auto_tap_overlay_confirm) { _, _ ->
                openOverlaySettings()
            }
            .setNegativeButton(R.string.dialog_cancel, null)
            .show()
    }

    private fun openAccessibilitySettings() {
        try {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        } catch (exception: Exception) {
            Log.e(TAG, "Could not open accessibility settings", exception)
            openAppSettings()
        }
    }

    private fun openOverlaySettings() {
        try {
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName"),
                ),
            )
        } catch (exception: Exception) {
            Log.e(TAG, "Could not open the overlay permission page", exception)
            openAppSettings()
        }
    }

    private fun openAppSettings() {
        try {
            startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:$packageName"),
                ),
            )
        } catch (exception: Exception) {
            Log.e(TAG, "Could not open app settings", exception)
        }
    }

    // ---------------------------------------------------------------------------------
    // Small UI helpers
    // ---------------------------------------------------------------------------------

    private fun showSnackbar(message: String) {
        Snackbar.make(scrollRoot, message, Snackbar.LENGTH_LONG)
            .setBackgroundTint(ContextCompat.getColor(this, R.color.pine_900))
            .setTextColor(ContextCompat.getColor(this, R.color.off_white))
            .setActionTextColor(ContextCompat.getColor(this, R.color.lime_400))
            .show()
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density + 0.5f).toInt()

    private class AppChoiceAdapter(
        context: Context,
        private val items: List<LauncherApp>,
    ) : BaseAdapter() {
        private val inflater = LayoutInflater.from(context)

        override fun getCount(): Int = items.size

        override fun getItem(position: Int): Any = items[position]

        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val view = convertView ?: inflater.inflate(R.layout.item_app_choice, parent, false)
            val app = items[position]
            view.findViewById<TextView>(R.id.appInitial).text = monogram(app.label)
            view.findViewById<TextView>(R.id.appLabel).text = app.label
            view.findViewById<TextView>(R.id.appPackage).text = app.packageName
            return view
        }

        private fun monogram(label: String): String {
            val trimmed = label.trim()
            if (trimmed.isEmpty()) return "?"
            val codePoint = trimmed.codePointAt(0)
            return String(Character.toChars(codePoint)).uppercase(Locale.getDefault())
        }
    }

    private companion object {
        const val TAG = "MainActivity"
    }
}
