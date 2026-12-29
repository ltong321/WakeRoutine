package com.wakeroutine.app

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig

/**
 * Owns the microphone, the offline keyword spotter, and the foreground notification.
 *
 * One session = one Worker Thread + one generation number. A wake command is one-shot:
 * the worker exits immediately, releasing the microphone before the target flow finishes.
 * The service stays alive without recording only while a permitted tap is pending.
 * Lifecycle updates are posted to the main thread and ignored if their generation is no
 * longer current. Listening is only published after all native/audio resources are ready.
 */
class WakeWordService : Service() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var notificationManager: NotificationManager
    private lateinit var preferences: AppPreferences

    @Volatile
    private var worker: Thread? = null

    @Volatile
    private var activeRecorder: AudioRecord? = null

    @Volatile
    private var stopRequested = false

    @Volatile
    private var forcedErrorMessage: String? = null

    // Written and read on the main thread. A detected command ends microphone use at once.
    // The service remains alive without recording only while one armed tap is pending; the
    // outcome is remembered until worker cleanup finishes so the terminal UI is published once.
    private var autoTapPending = false
    private var autoTapOutcome: AutoTapOutcome? = null

    private var generation = 0

    override fun onCreate() {
        super.onCreate()
        notificationManager = getSystemService(NotificationManager::class.java)
        preferences = AppPreferences(this)
        createNotificationChannels()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> beginSession()
            ACTION_STOP -> requestStop()
            else -> if (worker == null && !autoTapPending) stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun beginSession() {
        // A double tap or duplicated start command must never spawn a second AudioRecord.
        if (worker != null || autoTapPending) return
        AutoTapEngine.cancelAll()
        autoTapPending = false
        autoTapOutcome = null

        val wakeWord = preferences.getWakeWord()
        val startingNotification = buildOngoingNotification(
            WakePhase.STARTING,
            null,
            wakeWord,
        )
        try {
            startForegroundCompat(startingNotification)
        } catch (exception: Exception) {
            Log.e(TAG, "Could not enter the foreground", exception)
            val detail = exception.message?.takeIf { it.isNotBlank() }
                ?: exception.javaClass.simpleName
            WakeRuntime.update(
                phase = WakePhase.ERROR,
                message = getString(R.string.runtime_error_start, detail),
                event = getString(R.string.runtime_error_interrupted_event),
            )
            stopSelf()
            return
        }

        stopRequested = false
        forcedErrorMessage = null
        generation += 1
        val sessionGeneration = generation
        WakeRuntime.update(
            phase = WakePhase.STARTING,
            message = getString(R.string.runtime_starting),
            event = getString(R.string.runtime_preparing_event),
        )
        val thread = Thread(
            { runSession(sessionGeneration, wakeWord) },
            "wake-word-engine",
        )
        worker = thread
        thread.start()
    }

    /**
     * Called from the Activity's Stop button, the foreground notification's Stop action,
     * and system teardown. AudioRecord.stop() unblocks a pending read so the worker can
     * always reach its finally block, even when no audio is arriving.
     */
    private fun requestStop() {
        AutoTapEngine.cancelAll()
        autoTapPending = false
        autoTapOutcome = null
        stopRequested = true
        stopAudioForWakeup()
        worker?.interrupt()
        if (worker == null) finishStoppedSession()
    }

    private fun stopAudioForWakeup() {
        val recorder = activeRecorder ?: return
        try {
            if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) recorder.stop()
        } catch (exception: IllegalStateException) {
            Log.d(TAG, "AudioRecord was not recording when stop was requested", exception)
        }
    }

    @SuppressLint("MissingPermission", "WakelockTimeout", "Wakelock")
    private fun runSession(sessionGeneration: Int, wakeWord: WakeWordOption) {
        var spotter: KeywordSpotter? = null
        var stream: OnlineStream? = null
        var recorder: AudioRecord? = null
        var wakeLock: PowerManager.WakeLock? = null
        var errorMessage: String? = null
        var detectedTarget: TargetApp? = null

        try {
            // The Activity requests this before starting, but permissions can be revoked
            // from system settings while the process is alive. Never start a fake session.
            if (ContextCompat.checkSelfPermission(this, android.Manifest.permission.RECORD_AUDIO) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                errorMessage = getString(R.string.runtime_error_audio)
                return
            }

            try {
                spotter = KeywordSpotter(
                    assets,
                    buildKeywordSpotterConfig(wakeWord.keywordAsset),
                )
            } catch (exception: Throwable) {
                Log.e(TAG, "KeywordSpotter creation failed", exception)
                errorMessage = getString(R.string.runtime_error_model)
                return
            }

            if (stopRequested) return
            stream = spotter.createStream()

            recorder = createAudioRecord()
            if (recorder == null) {
                errorMessage = getString(R.string.runtime_error_audio)
                return
            }
            activeRecorder = recorder
            if (stopRequested) return

            val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = powerManager.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "$packageName:wake-word-engine",
            ).apply {
                setReferenceCounted(false)
                acquire()
            }

            recorder.startRecording()
            if (recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                errorMessage = getString(R.string.runtime_error_audio)
                return
            }

            postEngineReady(sessionGeneration, wakeWord)

            val shorts = ShortArray(CHUNK_SAMPLES)
            var wakeHandled = false
            while (!stopRequested) {
                val read = try {
                    recorder.read(shorts, 0, CHUNK_SAMPLES)
                } catch (exception: Exception) {
                    if (!stopRequested) {
                        Log.e(TAG, "AudioRecord.read failed", exception)
                        errorMessage = getString(R.string.runtime_error_audio)
                    }
                    break
                }
                if (stopRequested) break
                if (read < 0) {
                    Log.e(TAG, "AudioRecord.read returned $read")
                    errorMessage = getString(R.string.runtime_error_audio)
                    break
                }
                if (read == 0) continue

                // Feed exactly the samples that arrived. Passing a full-size buffer with
                // stale trailing data would make the model hear phantom audio.
                val samples = FloatArray(read) { shorts[it] / 32768.0f }
                val currentStream = stream
                currentStream.acceptWaveform(samples, SAMPLE_RATE)

                while (!stopRequested && spotter.isReady(currentStream)) {
                    spotter.decode(currentStream)
                    val keyword = spotter.getResult(currentStream).keyword
                    if (keyword.isNotBlank()) {
                        // Reset immediately. Also never pass a custom keyword string to
                        // createStream(): that would append another keyword to the selected asset.
                        spotter.reset(currentStream)

                        val target = preferences.getTarget()
                        if (target == null) {
                            errorMessage = getString(R.string.runtime_error_target_missing)
                            stopRequested = true
                            break
                        }

                        postDetected(sessionGeneration, target, wakeWord)
                        detectedTarget = target
                        wakeHandled = true
                        break
                    }
                }
                // A wake command is a one-shot operation. Leave the audio loop immediately so
                // the finally block stops and releases AudioRecord before the target opens.
                if (wakeHandled) break
            }
        } catch (exception: Throwable) {
            if (!stopRequested) {
                Log.e(TAG, "Listening session failed", exception)
                if (errorMessage == null) {
                    errorMessage = if (exception is SecurityException) {
                        getString(R.string.runtime_error_audio)
                    } else {
                        val detail = exception.message?.takeIf { it.isNotBlank() }
                            ?: exception.javaClass.simpleName
                        getString(R.string.runtime_error_start, detail)
                    }
                }
            } else {
                Log.w(TAG, "Session ended while stopping", exception)
            }
        } finally {
            activeRecorder = null
            try {
                recorder?.stop()
            } catch (exception: IllegalStateException) {
                Log.d(TAG, "Recorder was already stopped during cleanup", exception)
            }
            try {
                recorder?.release()
            } catch (exception: Throwable) {
                Log.w(TAG, "Recorder release failed", exception)
            }
            try {
                stream?.release()
            } catch (exception: Throwable) {
                Log.w(TAG, "Stream release failed", exception)
            }
            try {
                spotter?.release()
            } catch (exception: Throwable) {
                Log.w(TAG, "KeywordSpotter release failed", exception)
            }
            if (wakeLock?.isHeld == true) wakeLock.release()

            // Run the detected command only after the recorder and native resources above
            // have been released. Both steps are posted together so no start/stop command can
            // run between opening the target and accounting for this session's cleanup.
            val targetToOpen = detectedTarget
            mainHandler.post {
                if (sessionGeneration != generation) return@post
                if (targetToOpen != null && !stopRequested && errorMessage == null) {
                    handleDetectedKeyword(sessionGeneration, targetToOpen, wakeWord)
                }
                completeSession(sessionGeneration, errorMessage ?: forcedErrorMessage)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun createAudioRecord(): AudioRecord? {
        val minBuffer = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuffer <= 0) return null
        val bufferBytes = maxOf(minBuffer * 2, CHUNK_SAMPLES * 2 * 4)
        val recorder = try {
            AudioRecord(
                MediaRecorder.AudioSource.MIC,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferBytes,
            )
        } catch (exception: Exception) {
            Log.e(TAG, "AudioRecord could not be created", exception)
            return null
        }
        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            return null
        }
        return recorder
    }

    private fun buildKeywordSpotterConfig(keywordsAsset: String): KeywordSpotterConfig =
        KeywordSpotterConfig(
            featConfig = FeatureConfig(
                sampleRate = SAMPLE_RATE,
                featureDim = 80,
                dither = 0.0f,
            ),
            modelConfig = OnlineModelConfig(
                transducer = OnlineTransducerModelConfig(
                    encoder = "kws/encoder-epoch-13-avg-2-chunk-16-left-64.int8.onnx",
                    decoder = "kws/decoder-epoch-13-avg-2-chunk-16-left-64.onnx",
                    joiner = "kws/joiner-epoch-13-avg-2-chunk-16-left-64.int8.onnx",
                ),
                tokens = "kws/tokens.txt",
                numThreads = 1,
                provider = "cpu",
                modelType = "",
            ),
            maxActivePaths = 4,
            keywordsFile = keywordsAsset,
            keywordsScore = 1.0f,
            keywordsThreshold = 0.25f,
            numTrailingBlanks = 1,
        )

    // ---------------------------------------------------------------------------------
    // Main-thread session updates
    // ---------------------------------------------------------------------------------

    private fun postEngineReady(sessionGeneration: Int, wakeWord: WakeWordOption) {
        mainHandler.post {
            if (sessionGeneration != generation || worker == null || stopRequested) return@post
            val target = preferences.getTarget()
            if (target == null) {
                failForMissingTarget(sessionGeneration)
                return@post
            }
            WakeRuntime.update(
                phase = WakePhase.LISTENING,
                message = getString(
                    R.string.runtime_listening,
                    wakeWord.phrase,
                    target.label,
                ),
                event = getString(R.string.runtime_engine_ready_event),
            )
            updateOngoingNotification(WakePhase.LISTENING, target.label, wakeWord)
        }
    }

    private fun postDetected(
        sessionGeneration: Int,
        target: TargetApp,
        wakeWord: WakeWordOption,
    ) {
        mainHandler.post {
            if (sessionGeneration != generation || worker == null) return@post
            notificationManager.cancel(NOTIFICATION_ID_ALERT)
            WakeRuntime.update(
                phase = WakePhase.EXECUTING,
                message = getString(R.string.runtime_executing, target.label),
                event = getString(R.string.runtime_hit_event, wakeWord.phrase),
            )
            updateOngoingNotification(WakePhase.EXECUTING, target.label, wakeWord)
        }
    }

    /**
     * Overlay permission permits a background Activity start. If it is absent, or the
     * launch throws, we deliberately do not swallow the failure: a high-priority,
     * clickable notification is the honest fallback route to the target application.
     */
    private fun handleDetectedKeyword(
        sessionGeneration: Int,
        target: TargetApp,
        wakeWord: WakeWordOption,
    ) {
        if (sessionGeneration != generation || worker == null || stopRequested) return

        val launchIntent = try {
            resolveTargetIntent(this, target)
        } catch (exception: Exception) {
            Log.e(TAG, "Target resolution failed", exception)
            null
        }
        if (launchIntent == null) {
            failForMissingTarget(sessionGeneration)
            return
        }

        if (!Settings.canDrawOverlays(this)) {
            sendAlertNotification(
                title = getString(R.string.notification_alert_title, wakeWord.phrase),
                text = getString(R.string.notification_alert_text, target.label),
                launchIntent = launchIntent,
            )
            showExecutionFallback(
                sessionGeneration,
                target,
                R.string.runtime_fallback,
                wakeWord,
            )
            return
        }

        try {
            startActivity(launchIntent)
            armAutoTap(sessionGeneration, target, wakeWord)
        } catch (exception: Exception) {
            Log.e(TAG, "Background launch failed; sending an alert instead", exception)
            // A target can disappear between resolution and launch. That is a target
            // error rather than a notification fallback.
            if (resolveTargetIntent(this, target) == null) {
                failForMissingTarget(sessionGeneration)
                return
            }
            sendAlertNotification(
                title = getString(R.string.notification_alert_title, wakeWord.phrase),
                text = getString(R.string.notification_alert_text, target.label),
                launchIntent = launchIntent,
            )
            showExecutionFallback(
                sessionGeneration,
                target,
                R.string.runtime_fallback_launch,
                wakeWord,
            )
        }
    }

    /**
     * Arms at most one accessibility gesture for this wake event. It is only considered
     * after the real background launch returned without throwing. The engine itself
     * re-checks the foreground package, display signature, and keyguard state before
     * dispatching; every failure is reported to the user instead of being silently retried.
     */
    private fun armAutoTap(
        sessionGeneration: Int,
        target: TargetApp,
        wakeWord: WakeWordOption,
    ) {
        if (sessionGeneration != generation || worker == null || stopRequested) return
        val settings = preferences.getAutoTapSettings()
        if (!settings.enabled) return
        val point = settings.point ?: return

        autoTapPending = true
        WakeRuntime.update(
            phase = WakePhase.EXECUTING,
            message = getString(R.string.runtime_auto_tap_pending, target.label),
            event = getString(R.string.runtime_auto_tap_pending_event),
        )
        updateOngoingNotification(WakePhase.EXECUTING, target.label, wakeWord)
        AutoTapEngine.arm(this, target.packageName, point) { outcome ->
            handleAutoTapOutcome(sessionGeneration, outcome)
        }
    }

    private fun handleAutoTapOutcome(sessionGeneration: Int, outcome: AutoTapOutcome) {
        // The audio worker may already have released the microphone while this tap was
        // pending. The worker can also still be finishing cleanup when an immediate
        // validation error is reported. Whichever happens last owns the final transition.
        if (sessionGeneration != generation || stopRequested || !autoTapPending) return
        autoTapPending = false
        autoTapOutcome = outcome
        if (worker == null) {
            finishStoppedSession(outcome)
        }
    }

    private fun autoTapFailureMessage(reason: AutoTapFailure): String = getString(
        when (reason) {
            AutoTapFailure.INVALID_POINT -> R.string.auto_tap_failure_invalid_point
            AutoTapFailure.SERVICE_UNAVAILABLE -> R.string.auto_tap_failure_service_unavailable
            AutoTapFailure.SCREEN_CHANGED -> R.string.auto_tap_failure_screen_changed
            AutoTapFailure.DEVICE_LOCKED -> R.string.auto_tap_failure_device_locked
            AutoTapFailure.APP_NOT_OPENED -> R.string.auto_tap_failure_app_not_opened
            AutoTapFailure.APP_LEFT_FOREGROUND -> R.string.auto_tap_failure_app_left_foreground
            AutoTapFailure.GESTURE_REJECTED -> R.string.auto_tap_failure_gesture_rejected
            AutoTapFailure.GESTURE_CANCELLED -> R.string.auto_tap_failure_gesture_cancelled
            AutoTapFailure.GESTURE_TIMEOUT -> R.string.auto_tap_failure_gesture_timeout
        },
    )

    private fun showExecutionFallback(
        sessionGeneration: Int,
        target: TargetApp,
        messageRes: Int,
        wakeWord: WakeWordOption,
    ) {
        if (sessionGeneration != generation || worker == null) return
        WakeRuntime.update(
            phase = WakePhase.EXECUTING,
            message = getString(messageRes),
            event = getString(R.string.runtime_fallback_event),
        )
        updateOngoingNotification(WakePhase.EXECUTING, target.label, wakeWord)
    }

    /**
     * Stops the worker because the selected app is no longer resolvable. The worker's
     * finally block releases every resource and publishes ERROR (not IDLE), allowing
     * the UI to say exactly what happened.
     */
    private fun failForMissingTarget(sessionGeneration: Int) {
        if (sessionGeneration != generation || worker == null) return
        forcedErrorMessage = getString(R.string.runtime_error_target_missing)
        // Even when the selected app disappeared, the user still said the wake word.
        // Leave a visible, clickable route back to the app instead of failing silently.
        sendAlertNotification(
            title = getString(R.string.notification_alert_retry_title),
            text = getString(R.string.notification_alert_retry_text),
            launchIntent = null,
        )
        stopRequested = true
        stopAudioForWakeup()
        worker?.interrupt()
    }

    /**
     * Publishes the final idle state once the microphone worker and any permitted tap are
     * both finished. [outcome] is null for a plain stop or a launch without auto tap.
     */
    private fun finishStoppedSession(outcome: AutoTapOutcome? = null) {
        AutoTapEngine.cancelAll()
        autoTapPending = false
        autoTapOutcome = null
        worker = null
        activeRecorder = null
        stopRequested = true
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (exception: Throwable) {
            Log.w(TAG, "stopForeground failed", exception)
        }

        val message: String
        val event: String
        when (outcome) {
            is AutoTapOutcome.Tapped -> {
                message = getString(R.string.runtime_auto_tap_done)
                event = getString(R.string.runtime_auto_tap_done_event)
            }

            is AutoTapOutcome.Failed -> {
                val reason = autoTapFailureMessage(outcome.reason)
                message = getString(R.string.runtime_auto_tap_failed, reason)
                event = getString(R.string.runtime_auto_tap_failed_event)
                sendAlertNotification(
                    title = getString(R.string.notification_auto_tap_title),
                    text = getString(R.string.notification_auto_tap_text, reason),
                    launchIntent = null,
                )
            }

            null -> {
                message = getString(R.string.runtime_stopped)
                event = getString(R.string.runtime_stopped_event)
            }
        }
        WakeRuntime.update(phase = WakePhase.IDLE, message = message, event = event)
        stopSelf()
    }

    private fun completeSession(sessionGeneration: Int, errorMessage: String?) {
        if (sessionGeneration != generation) return
        worker = null
        activeRecorder = null
        if (errorMessage != null) {
            AutoTapEngine.cancelAll()
            autoTapPending = false
            autoTapOutcome = null
            stopRequested = true
            try {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } catch (exception: Throwable) {
                Log.w(TAG, "stopForeground failed", exception)
            }
            WakeRuntime.update(
                phase = WakePhase.ERROR,
                message = errorMessage,
                event = getString(R.string.runtime_error_interrupted_event),
            )
            stopSelf()
            return
        }
        // AudioRecord has already been released by the worker's finally block. Keep the
        // foreground service alive only while a pending tap still needs its callback; the
        // tap engine is left untouched until it reports its single outcome.
        if (autoTapPending) return
        finishStoppedSession(autoTapOutcome)
    }

    override fun onDestroy() {
        val wasWaitingForTap = autoTapPending
        AutoTapEngine.cancelAll()
        autoTapPending = false
        autoTapOutcome = null
        val abandonedWorker = worker
        if (abandonedWorker != null) {
            // Normally the service is only destroyed after completeSession() has set
            // worker = null. This path covers an external/system stop while active.
            stopRequested = true
            generation += 1 // invalidates every pending worker update
            mainHandler.removeCallbacksAndMessages(null)
            stopAudioForWakeup()
            abandonedWorker.interrupt()
            try {
                abandonedWorker.join(1_200)
            } catch (exception: InterruptedException) {
                Thread.currentThread().interrupt()
            }
            worker = null
            activeRecorder = null
            try {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } catch (_: Throwable) {
                // Nothing else to release here; the worker's finally block owns the rest.
            }
            WakeRuntime.update(
                phase = WakePhase.IDLE,
                message = getString(R.string.runtime_stopped),
                event = getString(R.string.runtime_stopped_event),
            )
        } else if (wasWaitingForTap) {
            // External/system teardown while only the pending tap kept the service alive.
            try {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } catch (_: Throwable) {
                // The window token is already being removed by the system.
            }
            WakeRuntime.update(
                phase = WakePhase.IDLE,
                message = getString(R.string.runtime_stopped),
                event = getString(R.string.runtime_stopped_event),
            )
        }
        super.onDestroy()
    }

    companion object {
        private const val TAG = "WakeWordService"
        const val ACTION_START = "com.wakeroutine.app.action.START_LISTENING"
        const val ACTION_STOP = "com.wakeroutine.app.action.STOP_LISTENING"

        private const val CHANNEL_LISTENING = "wake_listening"
        private const val CHANNEL_ALERTS = "wake_alerts"
        private const val NOTIFICATION_ID_LISTENING = 2001
        private const val NOTIFICATION_ID_ALERT = 2002
        private const val REQUEST_MAIN = 3001
        private const val REQUEST_STOP = 3002
        private const val REQUEST_ALERT_LAUNCH = 3003

        private const val SAMPLE_RATE = 16_000
        private const val CHUNK_SAMPLES = 1_600

        fun start(context: Context) {
            val intent = Intent(context, WakeWordService::class.java).setAction(ACTION_START)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, WakeWordService::class.java).setAction(ACTION_STOP)
            context.startService(intent)
        }
    }

    // ---------------------------------------------------------------------------------
    // Notifications
    // ---------------------------------------------------------------------------------

    private fun createNotificationChannels() {
        val listening = NotificationChannel(
            CHANNEL_LISTENING,
            getString(R.string.notification_channel_listening),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.notification_channel_listening_description)
            setShowBadge(false)
            enableVibration(false)
            setSound(null, null)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        val alerts = NotificationChannel(
            CHANNEL_ALERTS,
            getString(R.string.notification_channel_alerts),
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = getString(R.string.notification_channel_alerts_description)
            setShowBadge(true)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        notificationManager.createNotificationChannels(listOf(listening, alerts))
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            startForeground(
                NOTIFICATION_ID_LISTENING,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
            )
        } else {
            startForeground(NOTIFICATION_ID_LISTENING, notification)
        }
    }

    private fun updateOngoingNotification(
        phase: WakePhase,
        targetLabel: String?,
        wakeWord: WakeWordOption,
    ) {
        notificationManager.notify(
            NOTIFICATION_ID_LISTENING,
            buildOngoingNotification(phase, targetLabel, wakeWord),
        )
    }

    private fun buildOngoingNotification(
        phase: WakePhase,
        targetLabel: String?,
        wakeWord: WakeWordOption,
    ): Notification {
        val title = when (phase) {
            WakePhase.STARTING -> getString(R.string.notification_title_starting)
            WakePhase.EXECUTING -> getString(R.string.notification_title_executing)
            else -> getString(R.string.notification_title_listening, wakeWord.phrase)
        }
        val text = when (phase) {
            WakePhase.STARTING -> getString(R.string.notification_text_starting)
            WakePhase.EXECUTING -> getString(
                R.string.notification_text_executing,
                targetLabel.orEmpty(),
            )
            else -> getString(R.string.notification_text_listening, targetLabel.orEmpty())
        }

        return NotificationCompat.Builder(this, CHANNEL_LISTENING)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(ContextCompat.getColor(this, R.color.pine_800))
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(mainActivityPendingIntent())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .addAction(
                R.drawable.ic_stop,
                getString(R.string.notification_stop),
                stopServicePendingIntent(),
            )
            .build()
    }

    private fun sendAlertNotification(title: String, text: String, launchIntent: Intent?) {
        val pendingIntent = if (launchIntent != null) {
            PendingIntent.getActivity(
                this,
                REQUEST_ALERT_LAUNCH,
                launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        } else {
            mainActivityPendingIntent()
        }

        val notification = NotificationCompat.Builder(this, CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(ContextCompat.getColor(this, R.color.pine_800))
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setShowWhen(true)
            .setWhen(System.currentTimeMillis())
            .build()
        notificationManager.notify(NOTIFICATION_ID_ALERT, notification)
    }

    private fun mainActivityPendingIntent(): PendingIntent {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        return PendingIntent.getActivity(
            this,
            REQUEST_MAIN,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun stopServicePendingIntent(): PendingIntent {
        val intent = Intent(this, WakeWordService::class.java).setAction(ACTION_STOP)
        return PendingIntent.getService(
            this,
            REQUEST_STOP,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
