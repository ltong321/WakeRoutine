package com.wakeroutine.app

import android.os.Handler
import android.os.Looper
import java.util.concurrent.CopyOnWriteArraySet

enum class WakePhase {
    IDLE,
    STARTING,
    LISTENING,
    EXECUTING,
    ERROR,
}

data class WakeSnapshot(
    val phase: WakePhase,
    val message: String,
    val lastEvent: String? = null,
    val lastEventMillis: Long = 0L,
)

val WakePhase.isActive: Boolean
    get() = this == WakePhase.STARTING || this == WakePhase.LISTENING || this == WakePhase.EXECUTING

/**
 * In-process runtime state. It is deliberately never persisted: after a process death
 * the UI must not pretend that a foreground microphone service is still listening.
 */
object WakeRuntime {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArraySet<(WakeSnapshot) -> Unit>()

    @Volatile
    var snapshot: WakeSnapshot = WakeSnapshot(WakePhase.IDLE, message = "")
        private set

    /**
     * Listeners are always called on the main thread. A fresh listener immediately receives
     * the latest snapshot so a recreated Activity (or one returning from the background)
     * can never show a stale state.
     */
    fun addListener(listener: (WakeSnapshot) -> Unit) {
        listeners.add(listener)
        mainHandler.post { listener(snapshot) }
    }

    fun removeListener(listener: (WakeSnapshot) -> Unit) {
        listeners.remove(listener)
    }

    /**
     * Publish on the main thread even when the caller is already there. Always queueing keeps
     * updates from the audio worker and from Activity callbacks in one consistent order.
     * Passing null for event keeps the previous event (and its timestamp).
     */
    fun update(
        phase: WakePhase,
        message: String,
        event: String? = null,
        eventAt: Long = System.currentTimeMillis(),
    ) {
        mainHandler.post {
            val previous = snapshot
            snapshot = WakeSnapshot(
                phase = phase,
                message = message,
                lastEvent = event ?: previous.lastEvent,
                lastEventMillis = if (event != null) eventAt else previous.lastEventMillis,
            )
            for (listener in listeners) {
                listener(snapshot)
            }
        }
    }
}
