package com.example.safeward.network

import android.os.Handler
import android.os.Looper
import com.example.safeward.model.SecurityLog
import java.util.concurrent.CopyOnWriteArrayList

/**
 * In-app live channel for [Topics.SECURITY_AUDIT] (`safeward/security/audit`).
 *
 * Bridges live/simulated attack rejections (e.g. Replay & Cross-Layer Spoof triggered
 * from NetworkTestActivity or MessageValidator) directly into SecurityAuditActivity,
 * and tracks Security Officer Block/Unblock overrides per source ID.
 */
object SecurityAuditBus {

    fun interface Listener {
        fun onAuditEvent(log: SecurityLog)
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<Listener>()
    private val capturedEvents = mutableListOf<SecurityLog>()
    private val unblockedSources = mutableSetOf<String>()

    @Synchronized
    fun publish(log: SecurityLog) {
        val effective = applyOverride(log)
        if (capturedEvents.none { it.logId == effective.logId }) {
            capturedEvents.add(0, effective)
        }
        mainHandler.post {
            listeners.forEach { it.onAuditEvent(effective) }
        }
    }

    @Synchronized
    fun snapshot(): List<SecurityLog> = capturedEvents.map { applyOverride(it) }

    @Synchronized
    fun setSourceBlocked(sourceId: String, blocked: Boolean) {
        if (blocked) {
            unblockedSources.remove(sourceId)
        } else {
            unblockedSources.add(sourceId)
        }
        val newAction = if (blocked) "BLOCKED" else "UNBLOCKED"
        for (i in capturedEvents.indices) {
            if (capturedEvents[i].sourceId == sourceId) {
                capturedEvents[i] = capturedEvents[i].copy(actionTaken = newAction)
            }
        }
    }

    @Synchronized
    fun isSourceUnblocked(sourceId: String): Boolean = sourceId in unblockedSources

    @Synchronized
    fun applyOverride(log: SecurityLog): SecurityLog =
        if (log.sourceId in unblockedSources) log.copy(actionTaken = "UNBLOCKED") else log

    fun addListener(listener: Listener) {
        listeners.addIfAbsent(listener)
    }

    fun removeListener(listener: Listener) {
        listeners.remove(listener)
    }
}
