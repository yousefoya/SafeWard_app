package com.example.safeward.ui.patient

import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.Spinner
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
import com.example.safeward.model.CsiStreamSample
import com.example.safeward.model.Device
import com.example.safeward.model.RoomTelemetry
import com.example.safeward.model.SecurityLog
import com.example.safeward.network.ConnectionState
import com.example.safeward.network.ServerConfig
import com.example.safeward.network.SessionManager
import com.example.safeward.network.TelemetryClient
import com.example.safeward.network.TelemetryClientFactory
import java.util.Locale
import kotlin.math.abs
import kotlin.math.sin

/**
 * CSI Visualization Screen (Qasem Shqair):
 * Connected to the unified [TelemetryClient] (MOCK via mock_data.json today, ready for
 * LIVE MQTT csi_stream seamlessly). Displays:
 * - Wi-Fi CSI Amplitude waveform + Fall Threshold line
 * - Patient Motion Variance bars + Breathing Rate (RPM) curve
 * - MOCK scenario preview (Still / Walk / Fall Spike) & PDF/CSV report export
 */
class CsiVisualizationActivity : AppCompatActivity(), TelemetryClient.Listener {

    private enum class Scenario { AUTO, STILL, WALK, FALL }

    private lateinit var sessionManager: SessionManager
    private lateinit var streamSubtitleText: TextView
    private lateinit var modeMockPill: TextView
    private lateinit var modeLivePill: TextView
    private lateinit var roomSpinner: Spinner
    private lateinit var patientLabelText: TextView
    private lateinit var csiMetricsSummaryText: TextView
    private lateinit var csiStateBadge: TextView
    private lateinit var thresholdAlertLabel: TextView
    private lateinit var csiWaveformView: CsiWaveformView
    private lateinit var scenarioBar: View
    private lateinit var scenarioStillPill: TextView
    private lateinit var scenarioWalkPill: TextView
    private lateinit var scenarioFallPill: TextView
    private lateinit var motionBreathingChart: MotionBreathingChartView
    private lateinit var breathingBadgeText: TextView
    private lateinit var hrValueText: TextView
    private lateinit var spo2ValueText: TextView
    private lateinit var tempValueText: TextView

    private val rooms = mutableListOf<RoomTelemetry>()
    private var selectedRoomId: String? = null
    private var currentMode: ServerConfig.Mode = ServerConfig.DEFAULT.mode
    private var selectedScenario: Scenario = Scenario.AUTO
    private var client: TelemetryClient? = null

    private val fallThreshold = 0.72f
    private val maxSamples = 28
    private val maxMotionBars = 12
    private val csiSamples = ArrayDeque<Float>()
    private val motionHistory = ArrayDeque<Float>()
    private val breathingHistory = ArrayDeque<Float>()
    private var latestAmplitude = 0.22f
    private var latestVariance = 0.04f

    private val tickHandler = Handler(Looper.getMainLooper())
    private var tickCount = 0
    private val mockTickRunnable = object : Runnable {
        override fun run() {
            if (currentMode == ServerConfig.Mode.MOCK) {
                appendSimulatedFrame()
                tickHandler.postDelayed(this, 380L)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_csi_visualization)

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
        if (sessionManager.current() == null) {
            backToLogin()
            return
        }

        selectedRoomId = intent.getStringExtra(EXTRA_ROOM_ID)
        bindViews()
        setupListeners()
        updateModePills()
        updateScenarioPills()
    }

    private fun bindViews() {
        streamSubtitleText = findViewById(R.id.streamSubtitleText)
        modeMockPill = findViewById(R.id.modeMockPill)
        modeLivePill = findViewById(R.id.modeLivePill)
        roomSpinner = findViewById(R.id.roomSpinner)
        patientLabelText = findViewById(R.id.patientLabelText)
        csiMetricsSummaryText = findViewById(R.id.csiMetricsSummaryText)
        csiStateBadge = findViewById(R.id.csiStateBadge)
        thresholdAlertLabel = findViewById(R.id.thresholdAlertLabel)
        csiWaveformView = findViewById(R.id.csiWaveformView)
        scenarioBar = findViewById(R.id.scenarioBar)
        scenarioStillPill = findViewById(R.id.scenarioStillPill)
        scenarioWalkPill = findViewById(R.id.scenarioWalkPill)
        scenarioFallPill = findViewById(R.id.scenarioFallPill)
        motionBreathingChart = findViewById(R.id.motionBreathingChart)
        breathingBadgeText = findViewById(R.id.breathingBadgeText)
        hrValueText = findViewById(R.id.hrValueText)
        spo2ValueText = findViewById(R.id.spo2ValueText)
        tempValueText = findViewById(R.id.tempValueText)
    }

    private fun setupListeners() {
        modeMockPill.setOnClickListener { switchMode(ServerConfig.Mode.MOCK) }
        modeLivePill.setOnClickListener { switchMode(ServerConfig.Mode.LIVE) }

        scenarioStillPill.setOnClickListener { setScenario(Scenario.STILL) }
        scenarioWalkPill.setOnClickListener { setScenario(Scenario.WALK) }
        scenarioFallPill.setOnClickListener { setScenario(Scenario.FALL) }

        findViewById<Button>(R.id.exportReportButton).setOnClickListener { showExportDialog() }
        findViewById<Button>(R.id.openDevicesButton).setOnClickListener {
            startActivity(Intent(this, DeviceManagementActivity::class.java))
        }
        findViewById<Button>(R.id.openFamilyButton).setOnClickListener {
            val roomId = selectedRoomId ?: rooms.firstOrNull()?.roomId
            startActivity(
                Intent(this, FamilyDashboardActivity::class.java)
                    .putExtra(FamilyDashboardActivity.EXTRA_ROOM_ID, roomId)
            )
        }
        findViewById<Button>(R.id.backButton).setOnClickListener { finish() }

        roomSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                rooms.getOrNull(pos)?.let {
                    selectedRoomId = it.roomId
                    selectedScenario = Scenario.AUTO
                    updateScenarioPills()
                    seedWaveForRoom(it)
                    renderRoom()
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
    }

    override fun onResume() {
        super.onResume()
        loadRooms()
        connectStream()
        restartMockTickerIfNeeded()
    }

    override fun onPause() {
        tickHandler.removeCallbacks(mockTickRunnable)
        client?.disconnect()
        super.onPause()
    }

    private fun loadRooms() {
        rooms.clear()
        rooms.addAll(MockDataRepository.getRooms(this))
        if (rooms.isEmpty()) return

        val labels = rooms.map { "Room ${it.roomId} — ${it.patientName}" }
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, labels).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        roomSpinner.adapter = adapter

        val targetIdx = rooms.indexOfFirst { it.roomId == selectedRoomId }.takeIf { it >= 0 } ?: 0
        selectedRoomId = rooms[targetIdx].roomId
        roomSpinner.setSelection(targetIdx)
        seedWaveForRoom(rooms[targetIdx])
        renderRoom()
    }

    private fun switchMode(newMode: ServerConfig.Mode) {
        if (currentMode == newMode) return
        currentMode = newMode
        updateModePills()
        scenarioBar.visibility = if (currentMode == ServerConfig.Mode.MOCK) View.VISIBLE else View.GONE
        connectStream()
        restartMockTickerIfNeeded()
    }

    private fun connectStream() {
        client?.disconnect()
        val config = ServerConfig.DEFAULT.copy(mode = currentMode)
        client = TelemetryClientFactory.create(this, config).also { it.connect(this) }
        streamSubtitleText.text = if (currentMode == ServerConfig.Mode.MOCK) {
            "Source: MOCK (mock_data.json)"
        } else {
            "Source: LIVE (safeward/rooms/+/csi_stream)"
        }
    }

    private fun restartMockTickerIfNeeded() {
        tickHandler.removeCallbacks(mockTickRunnable)
        if (currentMode == ServerConfig.Mode.MOCK) {
            tickHandler.postDelayed(mockTickRunnable, 380L)
        }
    }

    private fun setScenario(scenario: Scenario) {
        selectedScenario = scenario
        updateScenarioPills()
        currentRoom()?.let {
            seedWaveForRoom(it)
            renderRoom()
        }
    }

    private fun currentRoom(): RoomTelemetry? =
        rooms.firstOrNull { it.roomId == selectedRoomId } ?: rooms.firstOrNull()

    private fun effectiveStatus(room: RoomTelemetry): String = when (selectedScenario) {
        Scenario.STILL -> "NORMAL"
        Scenario.WALK -> "MOVEMENT"
        Scenario.FALL -> "FALL_DETECTED"
        Scenario.AUTO -> room.csiStatus
    }

    private fun seedWaveForRoom(room: RoomTelemetry) {
        csiSamples.clear()
        motionHistory.clear()
        breathingHistory.clear()

        val status = effectiveStatus(room)
        repeat(maxSamples) { i ->
            csiSamples.addLast(generateSample(status, i))
        }
        repeat(maxMotionBars) { i ->
            motionHistory.addLast(generateMotionLevel(status, i))
            val breathOffset = (sin(i * 0.65) * 1.4).toFloat()
            breathingHistory.addLast(room.breathingRpm + breathOffset)
        }
        latestAmplitude = csiSamples.lastOrNull() ?: 0.2f
        latestVariance = motionHistory.lastOrNull() ?: 0.04f
    }

    private fun appendSimulatedFrame() {
        val room = currentRoom() ?: return
        tickCount++
        val status = effectiveStatus(room)

        val amp = generateSample(status, tickCount)
        val motion = generateMotionLevel(status, tickCount)
        val breath = room.breathingRpm + (sin(tickCount * 0.45) * 1.5).toFloat()

        pushCsiFrame(amp, motion, breath)
        renderRoom()
    }

    /**
     * Unified entry point for both simulated MOCK frames and future LIVE `csi_stream` packets.
     */
    fun pushCsiFrame(amplitude: Float, variance: Float, breathingRpm: Float) {
        latestAmplitude = amplitude.coerceIn(0f, 1f)
        latestVariance = variance.coerceIn(0f, 1f)

        csiSamples.addLast(latestAmplitude)
        while (csiSamples.size > maxSamples) csiSamples.removeFirst()

        motionHistory.addLast(latestVariance)
        while (motionHistory.size > maxMotionBars) motionHistory.removeFirst()

        breathingHistory.addLast(breathingRpm)
        while (breathingHistory.size > maxMotionBars) breathingHistory.removeFirst()
    }

    private fun generateSample(status: String, step: Int): Float = when (status) {
        "FALL_DETECTED" -> {
            val phase = step % 16
            when (phase) {
                7 -> 0.86f
                8 -> 0.96f
                9 -> 0.78f
                10 -> 0.48f
                else -> 0.20f + abs(sin(step * 0.55)).toFloat() * 0.14f
            }
        }
        "MOVEMENT" -> 0.36f + abs(sin(step * 0.75)).toFloat() * 0.28f
        "OFFLINE" -> 0.05f
        else -> 0.16f + abs(sin(step * 0.35)).toFloat() * 0.12f
    }

    private fun generateMotionLevel(status: String, step: Int): Float = when (status) {
        "FALL_DETECTED" -> {
            if (step % 6 == 3) 0.89f else if (step % 6 == 4) 0.74f else 0.24f
        }
        "MOVEMENT" -> 0.38f + abs(sin(step * 0.9)).toFloat() * 0.28f
        "OFFLINE" -> 0.03f
        else -> 0.10f + abs(sin(step * 0.4)).toFloat() * 0.10f
    }

    private fun renderRoom() {
        val room = currentRoom() ?: return
        val status = effectiveStatus(room)
        val confPct = when (selectedScenario) {
            Scenario.FALL -> 94
            Scenario.WALK -> 22
            Scenario.STILL -> 4
            Scenario.AUTO -> (room.fallConfidence * 100).toInt()
        }

        patientLabelText.text = "Room ${room.roomId} — ${room.patientName}"
        csiMetricsSummaryText.text = String.format(
            Locale.US,
            "Amp: %.2f  •  Var: %.2f  •  Confidence: %d%%",
            latestAmplitude, latestVariance, confPct
        )

        csiStateBadge.text = status
        val badgeBg = when (status) {
            "FALL_DETECTED" -> R.color.alert_critical_rose
            "MOVEMENT" -> R.color.alert_warning_amber
            "OFFLINE" -> R.color.security_soft_lavender
            else -> R.color.status_safe_mint
        }
        val badgeFg = if (status == "FALL_DETECTED") R.color.white else R.color.text_soft_charcoal
        csiStateBadge.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this, badgeBg))
        csiStateBadge.setTextColor(ContextCompat.getColor(this, badgeFg))

        thresholdAlertLabel.text = if (latestAmplitude >= fallThreshold || status == "FALL_DETECTED") {
            "⚠ THRESHOLD CROSSED"
        } else {
            "Threshold: ${String.format(Locale.US, "%.2f", fallThreshold)}"
        }

        csiWaveformView.setWaveData(csiSamples.toList(), fallThreshold, status)
        motionBreathingChart.setData(motionHistory.toList(), breathingHistory.toList())

        breathingBadgeText.text = "${room.breathingRpm} RPM"
        hrValueText.text = "${room.heartRateBpm} bpm"
        spo2ValueText.text = "${room.spo2Percent} %"
        tempValueText.text = String.format(Locale.US, "%.1f °C", room.temperatureC)
    }

    private fun showExportDialog() {
        val room = currentRoom() ?: return
        val options = arrayOf("Export PDF Report", "Export CSV Report")
        AlertDialog.Builder(this)
            .setTitle("Export Room ${room.roomId} Report")
            .setItems(options) { _, which ->
                val result = if (which == 0) {
                    ReportExporter.exportRoomReportPdf(this, room, latestAmplitude, latestVariance, fallThreshold)
                } else {
                    ReportExporter.exportRoomReportCsv(this, room, latestAmplitude, latestVariance, fallThreshold)
                }
                result
                    .onSuccess { path ->
                        Toast.makeText(this, "Saved: $path", Toast.LENGTH_LONG).show()
                    }
                    .onFailure { err ->
                        Toast.makeText(this, "Export failed: ${err.message}", Toast.LENGTH_LONG).show()
                    }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun updateModePills() {
        val activeBg = ColorStateList.valueOf(ContextCompat.getColor(this, R.color.text_soft_charcoal))
        val inactiveBg = ColorStateList.valueOf(ContextCompat.getColor(this, R.color.surface_warm_linen))
        val activeFg = ContextCompat.getColor(this, R.color.white)
        val inactiveFg = ContextCompat.getColor(this, R.color.text_soft_charcoal)

        val isMock = currentMode == ServerConfig.Mode.MOCK
        modeMockPill.backgroundTintList = if (isMock) activeBg else inactiveBg
        modeMockPill.setTextColor(if (isMock) activeFg else inactiveFg)
        modeLivePill.backgroundTintList = if (!isMock) activeBg else inactiveBg
        modeLivePill.setTextColor(if (!isMock) activeFg else inactiveFg)
    }

    private fun updateScenarioPills() {
        val activeBg = ColorStateList.valueOf(ContextCompat.getColor(this, R.color.text_soft_charcoal))
        val inactiveBg = ColorStateList.valueOf(ContextCompat.getColor(this, R.color.surface_warm_linen))
        val activeFg = ContextCompat.getColor(this, R.color.white)
        val inactiveFg = ContextCompat.getColor(this, R.color.text_soft_charcoal)

        mapOf(
            Scenario.STILL to scenarioStillPill,
            Scenario.WALK to scenarioWalkPill,
            Scenario.FALL to scenarioFallPill
        ).forEach { (scenario, pill) ->
            val selected = scenario == selectedScenario
            pill.backgroundTintList = if (selected) activeBg else inactiveBg
            pill.setTextColor(if (selected) activeFg else inactiveFg)
        }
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
        if (sessionManager.current() == null) {
            backToLogin()
            return
        }
        val modeTag = if (currentMode == ServerConfig.Mode.MOCK) "MOCK" else "LIVE"
        streamSubtitleText.text = "$modeTag • ${state.name}${if (!message.isNullOrBlank()) " ($message)" else ""}"
    }

    override fun onRoomTelemetry(room: RoomTelemetry) {
        if (currentMode == ServerConfig.Mode.MOCK &&
            MockDataRepository.hasRoomOverride(room.roomId)
        ) {
            return
        }
        val idx = rooms.indexOfFirst { it.roomId == room.roomId }
        if (idx >= 0) rooms[idx] = room else rooms.add(room)

        if (room.roomId == selectedRoomId && currentMode == ServerConfig.Mode.LIVE) {
            // Map live RoomTelemetry fall confidence / status into waveform until direct csi_stream frames arrive.
            val derivedAmp = when (room.csiStatus) {
                "FALL_DETECTED" -> 0.88f.coerceAtLeast(room.fallConfidence.toFloat())
                "MOVEMENT" -> 0.52f
                "OFFLINE" -> 0.05f
                else -> 0.22f
            }
            val derivedVar = when (room.csiStatus) {
                "FALL_DETECTED" -> 0.86f
                "MOVEMENT" -> 0.48f
                "OFFLINE" -> 0.03f
                else -> 0.14f
            }
            pushCsiFrame(derivedAmp, derivedVar, room.breathingRpm.toFloat())
            renderRoom()
        }
    }

    override fun onCsiStream(sample: CsiStreamSample) {
        if (sample.roomId != selectedRoomId) return
        if (currentMode == ServerConfig.Mode.MOCK && selectedScenario != Scenario.AUTO) return
        val room = currentRoom() ?: return
        if (currentMode == ServerConfig.Mode.LIVE && sample.csiStatus != room.csiStatus) {
            val idx = rooms.indexOfFirst { it.roomId == room.roomId }
            if (idx >= 0) {
                rooms[idx] = room.copy(
                    csiStatus = sample.csiStatus,
                    fallDetected = sample.csiStatus.equals("FALL_DETECTED", ignoreCase = true)
                )
            }
        }
        pushCsiFrame(sample.amplitude.toFloat(), sample.variance.toFloat(), room.breathingRpm.toFloat())
        renderRoom()
    }

    override fun onDeviceStatus(device: Device) = Unit
    override fun onSecurityEvent(log: SecurityLog) = Unit
    override fun onMessageRejected(roomId: String, reason: String) = Unit

    companion object {
        const val EXTRA_ROOM_ID = "com.example.safeward.EXTRA_ROOM_ID"
    }
}
