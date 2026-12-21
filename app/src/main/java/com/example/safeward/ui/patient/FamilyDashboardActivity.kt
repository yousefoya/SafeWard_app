package com.example.safeward.ui.patient

import android.content.Intent
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.example.safeward.MainActivity
import com.example.safeward.R
import com.example.safeward.data.MockDataRepository
import com.example.safeward.model.Device
import com.example.safeward.model.RoomTelemetry
import com.example.safeward.model.SecurityLog
import com.example.safeward.network.ConnectionState
import com.example.safeward.network.MqttForegroundService
import com.example.safeward.network.ServerConfig
import com.example.safeward.network.SessionManager
import com.example.safeward.network.TelemetryClient
import com.example.safeward.network.TelemetryClientFactory
import java.util.Locale

/**
 * Simplified Family Dashboard screen (Qasem Shqair):
 * Displays a single patient's status, Heart Rate, SpO2, Temperature,
 * a direct Call Nurse button, and PDF/CSV report export.
 */
class FamilyDashboardActivity : AppCompatActivity(), TelemetryClient.Listener {

    private lateinit var sessionManager: SessionManager
    private lateinit var statusHeroCard: LinearLayout
    private lateinit var patientNameText: TextView
    private lateinit var patientRoomMetaText: TextView
    private lateinit var statusHeadlineText: TextView
    private lateinit var lastUpdatedText: TextView
    private lateinit var familyHeartRateValue: TextView
    private lateinit var familySpo2Value: TextView
    private lateinit var familyTempValue: TextView
    private lateinit var callNurseButton: Button

    private var assignedRoomId: String? = null
    private var currentRoom: RoomTelemetry? = null
    private var client: TelemetryClient? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_family_dashboard)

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
        val isFamilyHome = session.role.equals("Family", ignoreCase = true)

        assignedRoomId = intent.getStringExtra(EXTRA_ROOM_ID)

        statusHeroCard = findViewById(R.id.statusHeroCard)
        patientNameText = findViewById(R.id.patientNameText)
        patientRoomMetaText = findViewById(R.id.patientRoomMetaText)
        statusHeadlineText = findViewById(R.id.statusHeadlineText)
        lastUpdatedText = findViewById(R.id.lastUpdatedText)
        familyHeartRateValue = findViewById(R.id.familyHeartRateValue)
        familySpo2Value = findViewById(R.id.familySpo2Value)
        familyTempValue = findViewById(R.id.familyTempValue)
        callNurseButton = findViewById(R.id.callNurseButton)

        callNurseButton.setOnClickListener { callNurseStation() }
        findViewById<Button>(R.id.exportFamilyReportButton).setOnClickListener { showExportDialog() }
        findViewById<Button>(R.id.signOutButton).setOnClickListener {
            MqttForegroundService.stop(this)
            sessionManager.clear()
            backToLogin()
        }
        val backButton = findViewById<Button>(R.id.backButton)
        if (isFamilyHome) {
            backButton.visibility = View.GONE
        } else {
            backButton.setOnClickListener { finish() }
        }
    }

    override fun onResume() {
        super.onResume()
        loadInitialPatient()
        connectStream()
    }

    override fun onPause() {
        client?.disconnect()
        super.onPause()
    }

    private fun loadInitialPatient() {
        val rooms = MockDataRepository.getRooms(this)
        val target = rooms.firstOrNull { it.roomId == assignedRoomId } ?: rooms.firstOrNull()
        if (target != null) {
            assignedRoomId = target.roomId
            currentRoom = target
            renderPatient(target)
        }
    }

    private fun connectStream() {
        client?.disconnect()
        client = TelemetryClientFactory.create(this, ServerConfig.DEFAULT).also { it.connect(this) }
    }

    private fun renderPatient(room: RoomTelemetry) {
        patientNameText.text = room.patientName
        patientRoomMetaText.text = "Room ${room.roomId}  •  Age ${room.age}"

        val (headline, cardBgRes, textRes) = when {
            room.fallDetected || room.csiStatus == "FALL_DETECTED" ->
                Triple("Fall Alert — Staff Notified", R.color.alert_critical_rose, R.color.white)
            room.csiStatus == "MOVEMENT" ->
                Triple("Active Movement", R.color.alert_warning_amber, R.color.text_soft_charcoal)
            room.csiStatus == "OFFLINE" ->
                Triple("Sensor Temporarily Offline", R.color.security_soft_lavender, R.color.text_soft_charcoal)
            else ->
                Triple("Stable & Resting", R.color.status_safe_mint, R.color.text_soft_charcoal)
        }

        statusHeroCard.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this, cardBgRes))
        patientNameText.setTextColor(ContextCompat.getColor(this, textRes))
        statusHeadlineText.text = headline

        val timeShort = room.timestamp.substringAfter('T').take(5).ifEmpty { "--:--" }
        lastUpdatedText.text = "Last updated: $timeShort"

        familyHeartRateValue.text = "${room.heartRateBpm} bpm"
        familySpo2Value.text = "${room.spo2Percent} %"
        familyTempValue.text = String.format(Locale.US, "%.1f °C", room.temperatureC)
    }

    private fun callNurseStation() {
        val roomLabel = currentRoom?.roomId?.let { "Room $it" } ?: "the ward"
        AlertDialog.Builder(this)
            .setTitle("Call Nurse Station")
            .setMessage("Contact the assigned nurse regarding $roomLabel ($NURSE_STATION_PHONE)?")
            .setPositiveButton("Call Now") { _, _ ->
                val dialIntent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:$NURSE_STATION_PHONE"))
                try {
                    startActivity(dialIntent)
                } catch (e: Exception) {
                    Toast.makeText(this, "Dialer unavailable. Call $NURSE_STATION_PHONE", Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showExportDialog() {
        val room = currentRoom ?: return
        val options = arrayOf("Export PDF Summary", "Export CSV Summary")
        AlertDialog.Builder(this)
            .setTitle("Export Patient Report")
            .setItems(options) { _, which ->
                val approxAmp = if (room.fallDetected) 0.90f else if (room.csiStatus == "MOVEMENT") 0.52f else 0.22f
                val approxVar = if (room.fallDetected) 0.85f else if (room.csiStatus == "MOVEMENT") 0.48f else 0.14f
                val result = if (which == 0) {
                    ReportExporter.exportRoomReportPdf(this, room, approxAmp, approxVar, 0.72f)
                } else {
                    ReportExporter.exportRoomReportCsv(this, room, approxAmp, approxVar, 0.72f)
                }
                result
                    .onSuccess { path -> Toast.makeText(this, "Saved: $path", Toast.LENGTH_LONG).show() }
                    .onFailure { err -> Toast.makeText(this, "Export failed: ${err.message}", Toast.LENGTH_LONG).show() }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun backToLogin() {
        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        )
        finish()
    }

    // ---- TelemetryClient.Listener ------------------------------------------

    override fun onStateChanged(state: ConnectionState, message: String?) {
        if (sessionManager.current() == null) backToLogin()
    }

    override fun onRoomTelemetry(room: RoomTelemetry) {
        if (ServerConfig.DEFAULT.mode == ServerConfig.Mode.MOCK &&
            MockDataRepository.hasRoomOverride(room.roomId)
        ) {
            return
        }
        if (assignedRoomId == null || room.roomId == assignedRoomId) {
            assignedRoomId = room.roomId
            currentRoom = room
            renderPatient(room)
        }
    }

    override fun onDeviceStatus(device: Device) = Unit
    override fun onSecurityEvent(log: SecurityLog) = Unit
    override fun onMessageRejected(roomId: String, reason: String) = Unit

    companion object {
        const val EXTRA_ROOM_ID = "com.example.safeward.EXTRA_ROOM_ID"
        private const val NURSE_STATION_PHONE = "+962790000101"
    }
}
