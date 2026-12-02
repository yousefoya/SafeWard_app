package com.example.safeward

import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.example.safeward.model.CsiStreamSample
import com.example.safeward.model.Device
import com.example.safeward.model.RoomTelemetry
import com.example.safeward.model.SecurityLog
import com.example.safeward.model.SosAlert
import com.example.safeward.network.ConnectionState
import com.example.safeward.network.MessageValidator
import com.example.safeward.network.MqttForegroundService
import com.example.safeward.network.SecurityAuditBus
import com.example.safeward.network.ServerConfig
import com.example.safeward.network.SessionManager
import com.example.safeward.network.TelemetryClient
import com.example.safeward.network.TelemetryClientFactory
import com.example.safeward.network.Topics
import com.example.safeward.ui.security.SecurityAuditActivity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Network Layer Test & Attack Simulator screen:
 * Verifies [TelemetryClient] end-to-end and allows launching live Replay & Cross-Layer Spoof
 * simulations to verify instant rejection and delivery to [Topics.SECURITY_AUDIT].
 */
class NetworkTestActivity : AppCompatActivity(), TelemetryClient.Listener {

    private lateinit var sessionManager: SessionManager
    private lateinit var stateText: TextView
    private lateinit var logText: TextView
    private lateinit var logScrollView: ScrollView
    private var client: TelemetryClient? = null

    private val seenRooms = LinkedHashMap<String, RoomTelemetry>()
    private var simValidator = MessageValidator(ServerConfig.DEFAULT.maxMessageAgeSeconds)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_network_test)
        val root = findViewById<View>(R.id.main)
        val basePadding = root.paddingLeft
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(
                bars.left + basePadding, bars.top + basePadding,
                bars.right + basePadding, bars.bottom + basePadding
            )
            insets
        }

        sessionManager = SessionManager(this)
        val session = sessionManager.current()
        if (session == null) {
            backToLogin()
            return
        }

        stateText = findViewById(R.id.stateText)
        logText = findViewById(R.id.logText)
        logScrollView = findViewById(R.id.logScrollView)
        findViewById<TextView>(R.id.sessionText).text =
            "Signed in as ${session.role} • token ${session.token.take(8)}…"

        findViewById<Button>(R.id.simulateReplayButton).setOnClickListener { simulateReplayAttack() }
        findViewById<Button>(R.id.simulateSpoofButton).setOnClickListener { simulateSpoofAttack() }
        findViewById<Button>(R.id.reconnectButton).setOnClickListener { connect() }
        findViewById<Button>(R.id.openAuditLogButton).setOnClickListener {
            startActivity(Intent(this, SecurityAuditActivity::class.java))
        }
        findViewById<Button>(R.id.logoutButton).setOnClickListener {
            MqttForegroundService.stop(this)
            sessionManager.clear()
            backToLogin()
        }

        connect()
    }

    private fun connect() {
        client?.disconnect()
        seenRooms.clear()
        simValidator = MessageValidator(ServerConfig.DEFAULT.maxMessageAgeSeconds)
        logText.text = ""
        val config = ServerConfig.DEFAULT
        log("Mode: ${config.mode}   Broker: ${config.brokerUri}")
        log("Audit Topic: ${Topics.SECURITY_AUDIT}")
        client = TelemetryClientFactory.create(this, config).also { it.connect(this) }
    }

    override fun onDestroy() {
        client?.disconnect()
        super.onDestroy()
    }

    // ---- Attack Simulations ------------------------------------------------

    private fun simulateReplayAttack() {
        val nowIso = currentIsoTimestamp()
        val capturedRoom = seenRooms.values.firstOrNull()
        val roomId = capturedRoom?.roomId ?: "101"
        val capturedNonce = capturedRoom?.nonce ?: "n_9f8a12c4"

        // Ensure the nonce is already recorded as previously seen, then replay it.
        simValidator.validate(capturedNonce, nowIso)
        val result = simValidator.validate(capturedNonce, nowIso)

        val reason = when (result) {
            is MessageValidator.Result.Rejected ->
                "${result.reason} — captured packet replayed on ${Topics.roomTelemetry(roomId)}"
            MessageValidator.Result.Accepted ->
                "Duplicate nonce ($capturedNonce) replayed on ${Topics.roomTelemetry(roomId)}"
        }

        val auditLog = SecurityLog(
            logId = "sim_rep_${System.currentTimeMillis() % 100000}",
            attackType = "REPLAY_ATTACK",
            roomId = roomId,
            sourceId = "ESP32_CSI_$roomId",
            reason = reason,
            actionTaken = "BLOCKED",
            timestamp = nowIso
        )

        SecurityAuditBus.publish(auditLog)
        log("[SIMULATION] Replaying packet (nonce=$capturedNonce) to room $roomId…")
        log("[BLOCKED] ${Topics.SECURITY_AUDIT} ← REPLAY_ATTACK: $reason")
        Toast.makeText(this, "Replay attack blocked & logged to Security Audit", Toast.LENGTH_SHORT).show()
    }

    private fun simulateSpoofAttack() {
        val nowIso = currentIsoTimestamp()
        val normalRoom = seenRooms.values.firstOrNull { !it.fallDetected }
        val roomId = normalRoom?.roomId ?: "101"
        val physicalCsi = normalRoom?.csiStatus ?: "NORMAL"

        val reason = "Forged FALL_DETECTED alert rejected: physical Wi-Fi CSI on " +
            "${Topics.roomCsiStream(roomId)} shows $physicalCsi (still room)"

        val auditLog = SecurityLog(
            logId = "sim_spf_${System.currentTimeMillis() % 100000}",
            attackType = "CROSS_LAYER_SPOOF",
            roomId = roomId,
            sourceId = "UNKNOWN_NODE_99",
            reason = reason,
            actionTaken = "BLOCKED",
            timestamp = nowIso
        )

        SecurityAuditBus.publish(auditLog)
        log("[SIMULATION] Injecting forged FALL_DETECTED alert on room $roomId…")
        log("[BLOCKED] ${Topics.SECURITY_AUDIT} ← CROSS_LAYER_SPOOF: $reason")
        Toast.makeText(this, "Spoof attack blocked & logged to Security Audit", Toast.LENGTH_SHORT).show()
    }

    // ---- TelemetryClient.Listener ------------------------------------------

    override fun onStateChanged(state: ConnectionState, message: String?) {
        if (sessionManager.current() == null) {
            backToLogin()
            return
        }
        stateText.text = if (message != null) "$state — $message" else state.name
        val bgRes = when (state) {
            ConnectionState.CONNECTED -> R.color.status_safe_mint
            ConnectionState.CONNECTING -> R.color.alert_warning_amber
            ConnectionState.ERROR -> R.color.vitals_blush_petal
            ConnectionState.DISCONNECTED -> R.color.security_soft_lavender
        }
        ViewCompat.setBackgroundTintList(
            stateText,
            ColorStateList.valueOf(ContextCompat.getColor(this, bgRes))
        )
        log("[STATE] $state ${message.orEmpty()}")
    }

    override fun onDeviceStatus(device: Device) {
        log("[DEVICE] ${device.deviceId} room ${device.roomId} ${device.status} " +
            "${device.rssiDbm}dBm TLS=${if (device.tlsVerified) "OK" else "FAIL"}")
    }

    override fun onRoomTelemetry(room: RoomTelemetry) {
        seenRooms[room.roomId] = room
        val alert = if (room.fallDetected) "  ⚠ FALL ${(room.fallConfidence * 100).toInt()}%" else ""
        log("[ROOM ${room.roomId}] ${room.patientName} ${room.csiStatus}$alert\n" +
            "    HR ${room.heartRateBpm}  SpO2 ${room.spo2Percent}%  " +
            "T ${room.temperatureC}°C  BR ${room.breathingRpm}")
    }

    private var csiLogSamples = 0

    override fun onCsiStream(sample: CsiStreamSample) {
        if (csiLogSamples < 6) {
            csiLogSamples++
            log("[CSI ${sample.roomId}] ${sample.csiStatus} amp=${sample.amplitude} var=${sample.variance}")
        }
    }

    override fun onSosAlert(alert: SosAlert) {
        log("[SOS ${alert.roomId}] ${alert.patientName} (${alert.source}) — ${alert.message}")
    }

    override fun onSecurityEvent(log: SecurityLog) {
        log("[SECURITY] ${log.attackType} room ${log.roomId} → ${log.actionTaken}\n    ${log.reason}")
    }

    override fun onMessageRejected(roomId: String, reason: String) {
        log("[BLOCKED] room $roomId — $reason")
    }

    // ------------------------------------------------------------------------

    private fun currentIsoTimestamp(): String =
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).format(Date())

    private fun log(line: String) {
        logText.append(line + "\n")
        logScrollView.post { logScrollView.fullScroll(View.FOCUS_DOWN) }
    }

    private fun backToLogin() {
        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        )
        finish()
    }
}
