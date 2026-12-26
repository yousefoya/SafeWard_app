package com.example.safeward.network

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.safeward.MainActivity
import com.example.safeward.R
import com.example.safeward.data.MockDataRepository
import com.example.safeward.model.CsiStreamSample
import com.example.safeward.model.Device
import com.example.safeward.model.RoomTelemetry
import com.example.safeward.model.SecurityLog
import com.example.safeward.model.SosAlert
import com.example.safeward.ui.dashboard.FallAlertActivity
import com.example.safeward.ui.dashboard.WardDashboardActivity
import java.util.Collections
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Foreground Service keeping SafeWard's [TelemetryClient] connection alive when the app
 * is backgrounded or the screen is locked, and raising full-screen Fall / SOS alerts.
 */
class MqttForegroundService : Service(), TelemetryClient.Listener {

    private var client: TelemetryClient? = null
    private val alertedNonces = Collections.synchronizedSet(HashSet<String>())

    override fun onCreate() {
        super.onCreate()
        createNotificationChannels()
        val initialNotification = buildStatusNotification("Connecting to SafeWard telemetry…")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                STATUS_NOTIFICATION_ID,
                initialNotification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(STATUS_NOTIFICATION_ID, initialNotification)
        }
        startTelemetry()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopTelemetry()
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_PUBLISH_SOS -> {
                val roomId = intent.getStringExtra(EXTRA_ROOM_ID).orEmpty()
                val patientName = intent.getStringExtra(EXTRA_PATIENT_NAME).orEmpty()
                val source = intent.getStringExtra(EXTRA_SOURCE).orEmpty().ifEmpty { "PATIENT_APP" }
                val message = intent.getStringExtra(EXTRA_MESSAGE).orEmpty().ifEmpty { "Manual SOS triggered" }
                val timestamp = intent.getStringExtra(EXTRA_TIMESTAMP).orEmpty()
                val nonce = intent.getStringExtra(EXTRA_NONCE).orEmpty()
                if (roomId.isNotEmpty() && nonce.isNotEmpty()) {
                    client?.publishSos(SosAlert(roomId, patientName, source, message, timestamp, nonce))
                }
            }
            else -> {
                if (SessionManager(this).current() == null) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                if (client == null || client?.state == ConnectionState.DISCONNECTED) {
                    startTelemetry()
                }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        stopTelemetry()
        activeInstance = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startTelemetry() {
        activeInstance = this
        client?.disconnect()
        client = TelemetryClientFactory.create(applicationContext, ServerConfig.DEFAULT).also {
            it.connect(this)
        }
    }

    private fun stopTelemetry() {
        client?.disconnect()
        client = null
    }

    // ---- TelemetryClient.Listener ------------------------------------------

    override fun onStateChanged(state: ConnectionState, message: String?) {
        if (SessionManager(this).current() == null) {
            stopSelf()
            return
        }
        val text = when (state) {
            ConnectionState.CONNECTED -> "Live protection active (${message.orEmpty()})"
            ConnectionState.CONNECTING -> "Connecting — ${message.orEmpty()}"
            ConnectionState.ERROR -> "Reconnecting — ${message.orEmpty()}"
            ConnectionState.DISCONNECTED -> "Disconnected"
        }
        updateStatusNotification(text)
        listeners.forEach { it.onStateChanged(state, message) }
    }

    override fun onRoomTelemetry(room: RoomTelemetry) {
        listeners.forEach { it.onRoomTelemetry(room) }
        val isFall = room.fallDetected || room.csiStatus.equals("FALL_DETECTED", ignoreCase = true)
        val role = SessionManager(this).current()?.role
        if (isFall && shouldReceiveEmergencyNotifications(role) && !uiActive &&
            alertedNonces.add("fall_${room.roomId}_${room.nonce}")
        ) {
            val msg = "Fall detected in Room ${room.roomId} — ${room.patientName} (HR ${room.heartRateBpm} bpm)"
            postUrgentAlertNotification(room.roomId, msg)
        }
    }

    override fun onCsiStream(sample: CsiStreamSample) {
        listeners.forEach { it.onCsiStream(sample) }
    }

    override fun onSosAlert(alert: SosAlert) {
        MockDataRepository.getRooms(this)
            .firstOrNull { it.roomId == alert.roomId }
            ?.let { existing ->
                MockDataRepository.updateRoomState(
                    existing.copy(
                        csiStatus = "FALL_DETECTED",
                        fallDetected = true,
                        fallConfidence = 1.0,
                        timestamp = alert.timestamp
                    )
                )
            }
        listeners.forEach { it.onSosAlert(alert) }
        val role = SessionManager(this).current()?.role
        if (shouldReceiveEmergencyNotifications(role) && !uiActive &&
            alertedNonces.add("sos_${alert.roomId}_${alert.nonce}")
        ) {
            val msg = "SOS from Room ${alert.roomId} (${alert.patientName}): ${alert.message}"
            postUrgentAlertNotification(alert.roomId, msg)
        }
    }

    override fun onDeviceStatus(device: Device) {
        listeners.forEach { it.onDeviceStatus(device) }
    }

    override fun onSecurityEvent(log: SecurityLog) {
        listeners.forEach { it.onSecurityEvent(log) }
    }

    override fun onMessageRejected(roomId: String, reason: String) {
        listeners.forEach { it.onMessageRejected(roomId, reason) }
    }

    // ---- Notifications -----------------------------------------------------

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val statusChannel = NotificationChannel(
                CHANNEL_SERVICE_STATUS,
                "SafeWard Background Protection",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps SafeWard telemetry & fall monitoring active."
            }
            val urgentChannel = NotificationChannel(
                CHANNEL_URGENT_ALERTS,
                "SafeWard Emergency Fall & SOS",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Full-screen emergency alerts for falls and manual SOS."
                enableVibration(true)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            nm.createNotificationChannel(statusChannel)
            nm.createNotificationChannel(urgentChannel)
        }
    }

    private fun buildStatusNotification(statusText: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_SERVICE_STATUS)
            .setSmallIcon(R.drawable.ic_shield_check)
            .setContentTitle("SafeWard Protection")
            .setContentText(statusText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(pendingIntent)
            .build()
    }

    private fun updateStatusNotification(statusText: String) {
        if (!canPostNotifications()) return
        try {
            NotificationManagerCompat.from(this)
                .notify(STATUS_NOTIFICATION_ID, buildStatusNotification(statusText))
        } catch (_: SecurityException) {
        }
    }

    private fun postUrgentAlertNotification(roomId: String, message: String) {
        if (!shouldReceiveEmergencyNotifications(SessionManager(this).current()?.role)) return
        if (!canPostNotifications()) return
        val notifId = URGENT_NOTIFICATION_BASE + roomId.hashCode()
        val alertIntent = Intent(this, FallAlertActivity::class.java).apply {
            putExtra(FallAlertActivity.EXTRA_ROOM_ID, roomId)
            putExtra(FallAlertActivity.EXTRA_ALERT_MESSAGE, message)
            putExtra(FallAlertActivity.EXTRA_NOTIFICATION_ID, notifId)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            roomId.hashCode(),
            alertIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(this, CHANNEL_URGENT_ALERTS)
            .setSmallIcon(R.drawable.ic_alert_triangle)
            .setContentTitle("SafeWard — URGENT EMERGENCY")
            .setContentText(message)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setAutoCancel(true)
            .setFullScreenIntent(pendingIntent, true)
            .setContentIntent(pendingIntent)
            .build()

        try {
            NotificationManagerCompat.from(this).notify(notifId, notification)
        } catch (_: SecurityException) {
        }
    }

    private fun canPostNotifications(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    companion object {
        private const val CHANNEL_SERVICE_STATUS = "safeward_bg_service"
        private const val CHANNEL_URGENT_ALERTS = "safeward_urgent_fall_sos"
        private const val STATUS_NOTIFICATION_ID = 2001
        private const val URGENT_NOTIFICATION_BASE = 3000

        private const val ACTION_START = "com.example.safeward.action.START_MQTT"
        private const val ACTION_STOP = "com.example.safeward.action.STOP_MQTT"
        private const val ACTION_PUBLISH_SOS = "com.example.safeward.action.PUBLISH_SOS"

        private const val EXTRA_ROOM_ID = "extra_room_id"
        private const val EXTRA_PATIENT_NAME = "extra_patient_name"
        private const val EXTRA_SOURCE = "extra_source"
        private const val EXTRA_MESSAGE = "extra_message"
        private const val EXTRA_TIMESTAMP = "extra_timestamp"
        private const val EXTRA_NONCE = "extra_nonce"

        private val listeners = CopyOnWriteArrayList<TelemetryClient.Listener>()

        @Volatile
        private var uiActive = false

        @Volatile
        private var activeInstance: MqttForegroundService? = null

        fun start(context: Context) {
            val intent = Intent(context.applicationContext, MqttForegroundService::class.java)
                .setAction(ACTION_START)
            ContextCompat.startForegroundService(context.applicationContext, intent)
        }

        fun stop(context: Context) {
            val appCtx = context.applicationContext
            if (activeInstance == null) return
            appCtx.startService(
                Intent(appCtx, MqttForegroundService::class.java).setAction(ACTION_STOP)
            )
        }

        fun publishSos(context: Context, alert: SosAlert) {
            val running = activeInstance
            if (running != null && running.client != null) {
                running.client?.publishSos(alert)
                return
            }
            val intent = Intent(context.applicationContext, MqttForegroundService::class.java).apply {
                action = ACTION_PUBLISH_SOS
                putExtra(EXTRA_ROOM_ID, alert.roomId)
                putExtra(EXTRA_PATIENT_NAME, alert.patientName)
                putExtra(EXTRA_SOURCE, alert.source)
                putExtra(EXTRA_MESSAGE, alert.message)
                putExtra(EXTRA_TIMESTAMP, alert.timestamp)
                putExtra(EXTRA_NONCE, alert.nonce)
            }
            ContextCompat.startForegroundService(context.applicationContext, intent)
        }

        /** Emergency Fall & SOS notifications are restricted to clinical responders (Doctor & Nurse). */
        fun shouldReceiveEmergencyNotifications(role: String?): Boolean =
            role.equals("Doctor", ignoreCase = true) || role.equals("Nurse", ignoreCase = true)

        fun setUiActive(active: Boolean) {
            uiActive = active
        }

        fun addListener(listener: TelemetryClient.Listener) {
            listeners.addIfAbsent(listener)
        }

        fun removeListener(listener: TelemetryClient.Listener) {
            listeners.remove(listener)
        }
    }
}
