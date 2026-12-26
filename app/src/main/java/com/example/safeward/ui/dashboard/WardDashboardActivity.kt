package com.example.safeward.ui.dashboard

import android.Manifest
import android.animation.ArgbEvaluator
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.safeward.MainActivity
import com.example.safeward.R
import com.example.safeward.data.MockDataRepository
import com.example.safeward.model.CsiStreamSample
import com.example.safeward.model.Device
import com.example.safeward.model.RoomTelemetry
import com.example.safeward.model.SecurityLog
import com.example.safeward.model.SosAlert
import com.example.safeward.network.ConnectionState
import com.example.safeward.network.MqttForegroundService
import com.example.safeward.network.ServerConfig
import com.example.safeward.network.SessionManager
import com.example.safeward.network.TelemetryClient
import com.example.safeward.network.TelemetryClientFactory
import com.example.safeward.ui.patient.CsiVisualizationActivity
import com.example.safeward.ui.patient.DeviceManagementActivity
import com.example.safeward.ui.patient.PatientProfileActivity
import com.google.android.material.bottomsheet.BottomSheetDialog
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Ward Dashboard & Emergency Fall Alert screen (converted from Mohammad Jalboush's prototype):
 * Displays live Wi-Fi CSI wave sensing, room status counts, heart rate monitor,
 * clickable ward rooms synced with [MockDataRepository] & [TelemetryClient],
 * emergency notifications sheet, and a full-screen red Fall Alert alarm overlay.
 */
class WardDashboardActivity : AppCompatActivity(), TelemetryClient.Listener {

    private lateinit var sessionManager: SessionManager
    private lateinit var userRoleSubtitle: TextView
    private lateinit var statusSublineText: TextView
    private lateinit var unreadDotText: TextView
    private lateinit var enableNotificationsButton: Button
    private lateinit var normalCountText: TextView
    private lateinit var movementCountText: TextView
    private lateinit var fallCountText: TextView
    private lateinit var csiWaveView: CsiWaveView
    private lateinit var csiSummaryText: TextView
    private lateinit var heartRoomTitleText: TextView
    private lateinit var heartBpmText: TextView
    private lateinit var heartNoteText: TextView
    private lateinit var secondaryVitalsText: TextView
    private lateinit var roomCountText: TextView
    private lateinit var openCsiVizButton: Button
    private lateinit var devicesButton: Button
    private lateinit var filterRoomsAll: TextView
    private lateinit var filterRoomsFall: TextView
    private lateinit var filterRoomsMovement: TextView
    private var selectedRoomFilter: String = "ALL"
    private lateinit var simulationBar: View
    private lateinit var toastBanner: View
    private lateinit var toastIcon: ImageView
    private lateinit var toastMessageText: TextView
    private lateinit var toastTimeText: TextView

    // Full-screen Fall Alert overlay
    private lateinit var fallAlertOverlay: View
    private lateinit var alertRing: View
    private lateinit var alertMessageText: TextView
    private lateinit var alertTimerText: TextView

    private lateinit var roomAdapter: WardRoomAdapter
    private val rooms = mutableListOf<RoomTelemetry>()
    private val deviceRssiByRoom = mutableMapOf<String, Int>()
    private val notifications = mutableListOf<WardNotification>()
    private val notifiedFallRooms = mutableSetOf<String>()

    private var selectedRoomId: String? = null
    private var unreadCount = 0
    private var activeAlertRoom: RoomTelemetry? = null
    private var alertStartMs = 0L
    private var isReadOnlyRole = false
    private var isHomeScreen = true
    private var client: TelemetryClient? = null

    private val handler = Handler(Looper.getMainLooper())
    private var toneGenerator: ToneGenerator? = null
    private var ringAnimator: ObjectAnimator? = null
    private var flashAnimator: ValueAnimator? = null
    private var notificationsDialog: BottomSheetDialog? = null
    private var sheetNotificationAdapter: NotificationAdapter? = null

    private val hideToastRunnable = Runnable { toastBanner.visibility = View.GONE }
    private val alarmTickRunnable = object : Runnable {
        override fun run() {
            if (fallAlertOverlay.visibility != View.VISIBLE) return
            val elapsedSec = ((System.currentTimeMillis() - alertStartMs) / 1000L).coerceAtLeast(0L)
            alertTimerText.text = String.format(Locale.US, "%02d:%02d", elapsedSec / 60, elapsedSec % 60)
            handler.postDelayed(this, 500L)
        }
    }
    private val alarmBeepRunnable = object : Runnable {
        override fun run() {
            if (fallAlertOverlay.visibility != View.VISIBLE) return
            playAlertBeep()
            handler.postDelayed(this, 1200L)
        }
    }
    private val sheetRefreshRunnable = object : Runnable {
        override fun run() {
            if (notificationsDialog?.isShowing == true) {
                sheetNotificationAdapter?.notifyDataSetChanged()
                handler.postDelayed(this, 1000L)
            }
        }
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        updateNotificationBannerVisibility()
        showToastBanner(
            if (granted) "System fall notifications enabled." else "Notifications will appear inside SafeWard.",
            "NORMAL"
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_ward_dashboard)

        val root = findViewById<View>(R.id.main)
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        sessionManager = SessionManager(this)
        val session = sessionManager.current()
        if (session == null) {
            backToLogin()
            return
        }

        val user = MockDataRepository.findById(this, session.userId)
        val displayName = user?.name ?: session.role
        isReadOnlyRole = session.role.equals("Family", ignoreCase = true)
        isHomeScreen = !session.role.equals("Doctor", ignoreCase = true)

        bindViews()
        createNotificationChannel()

        userRoleSubtitle.text = if (isReadOnlyRole) {
            "$displayName • Family View (Read-Only)"
        } else {
            "$displayName • ${session.role} Dashboard"
        }

        val logoutButton = findViewById<Button>(R.id.logoutButton)
        if (!isHomeScreen) {
            logoutButton.text = "Back"
            logoutButton.setOnClickListener { finish() }
        } else {
            logoutButton.text = "Log out"
            logoutButton.setOnClickListener {
                MqttForegroundService.stop(this)
                sessionManager.clear()
                backToLogin()
            }
        }

        if (isReadOnlyRole) {
            simulationBar.visibility = View.GONE
            devicesButton.visibility = View.GONE
        }

        roomAdapter = WardRoomAdapter { room ->
            selectedRoomId = room.roomId
            renderDashboard()
            if (room.fallDetected || room.csiStatus.equals("FALL_DETECTED", ignoreCase = true)) {
                showFallAlert(
                    room,
                    "Possible fall in Room ${room.roomId} — ${room.patientName} (HR ${room.heartRateBpm} bpm)"
                )
            }
        }

        val roomsRecycler = findViewById<RecyclerView>(R.id.roomsRecyclerView)
        roomsRecycler.layoutManager = LinearLayoutManager(this)
        roomsRecycler.adapter = roomAdapter

        findViewById<View>(R.id.bellButton).setOnClickListener { openNotificationsSheet() }
        toastBanner.setOnClickListener {
            toastBanner.visibility = View.GONE
            openNotificationsSheet()
        }

        enableNotificationsButton.setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        updateNotificationBannerVisibility()

        findViewById<Button>(R.id.openPatientProfileButton).setOnClickListener {
            val targetRoomId = selectedRoomId ?: rooms.firstOrNull()?.roomId
            val intent = Intent(this, PatientProfileActivity::class.java).apply {
                if (targetRoomId != null) putExtra(PatientProfileActivity.EXTRA_ROOM_ID, targetRoomId)
                if (!isHomeScreen) addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            startActivity(intent)
            if (!isHomeScreen) finish()
        }

        openCsiVizButton.setOnClickListener {
            val targetRoomId = selectedRoomId ?: rooms.firstOrNull()?.roomId
            val intent = Intent(this, CsiVisualizationActivity::class.java).apply {
                if (targetRoomId != null) putExtra(CsiVisualizationActivity.EXTRA_ROOM_ID, targetRoomId)
            }
            startActivity(intent)
        }

        devicesButton.setOnClickListener {
            startActivity(Intent(this, DeviceManagementActivity::class.java))
        }

        filterRoomsAll.setOnClickListener { setRoomFilter("ALL") }
        filterRoomsFall.setOnClickListener { setRoomFilter("FALL") }
        filterRoomsMovement.setOnClickListener { setRoomFilter("MOVEMENT") }
        updateRoomFilterStyles()

        findViewById<Button>(R.id.simulateFallButton).setOnClickListener { simulateFall() }
        findViewById<Button>(R.id.resetWardButton).setOnClickListener { resetWard() }

        findViewById<Button>(R.id.alertCallButton).setOnClickListener {
            startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:911")))
        }
        findViewById<Button>(R.id.alertAckButton).setOnClickListener { acknowledgeActiveFall() }
        findViewById<Button>(R.id.alertNotificationsButton).setOnClickListener {
            openNotificationsSheet()
        }
    }

    private fun bindViews() {
        userRoleSubtitle = findViewById(R.id.userRoleSubtitle)
        statusSublineText = findViewById(R.id.statusSublineText)
        unreadDotText = findViewById(R.id.unreadDotText)
        enableNotificationsButton = findViewById(R.id.enableNotificationsButton)
        normalCountText = findViewById(R.id.normalCountText)
        movementCountText = findViewById(R.id.movementCountText)
        fallCountText = findViewById(R.id.fallCountText)
        csiWaveView = findViewById(R.id.csiWaveView)
        csiSummaryText = findViewById(R.id.csiSummaryText)
        heartRoomTitleText = findViewById(R.id.heartRoomTitleText)
        heartBpmText = findViewById(R.id.heartBpmText)
        heartNoteText = findViewById(R.id.heartNoteText)
        secondaryVitalsText = findViewById(R.id.secondaryVitalsText)
        roomCountText = findViewById(R.id.roomCountText)
        openCsiVizButton = findViewById(R.id.openCsiVizButton)
        devicesButton = findViewById(R.id.devicesButton)
        filterRoomsAll = findViewById(R.id.filterRoomsAll)
        filterRoomsFall = findViewById(R.id.filterRoomsFall)
        filterRoomsMovement = findViewById(R.id.filterRoomsMovement)
        simulationBar = findViewById(R.id.simulationBar)
        toastBanner = findViewById(R.id.toastBanner)
        toastIcon = findViewById(R.id.toastIcon)
        toastMessageText = findViewById(R.id.toastMessageText)
        toastTimeText = findViewById(R.id.toastTimeText)
        fallAlertOverlay = findViewById(R.id.fallAlertOverlay)
        alertRing = findViewById(R.id.alertRing)
        alertMessageText = findViewById(R.id.alertMessageText)
        alertTimerText = findViewById(R.id.alertTimerText)
    }

    override fun onResume() {
        super.onResume()
        MqttForegroundService.setUiActive(true)
        loadInitialData()
        connectStream()
        handleAlertLaunchIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleAlertLaunchIntent(intent)
    }

    override fun onPause() {
        MqttForegroundService.setUiActive(false)
        client?.disconnect()
        stopAlarmEffects()
        super.onPause()
    }

    private fun handleAlertLaunchIntent(launchIntent: Intent?) {
        val alertRoomId = launchIntent?.getStringExtra(EXTRA_ALERT_ROOM_ID) ?: return
        val alertMsg = launchIntent.getStringExtra(EXTRA_ALERT_MESSAGE)
        launchIntent.removeExtra(EXTRA_ALERT_ROOM_ID)
        launchIntent.removeExtra(EXTRA_ALERT_MESSAGE)

        val room = rooms.firstOrNull { it.roomId == alertRoomId } ?: return
        selectedRoomId = room.roomId
        renderDashboard()
        showFallAlert(
            room,
            alertMsg ?: "Emergency alert in Room ${room.roomId} — ${room.patientName}"
        )
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        notificationsDialog?.dismiss()
        stopAlarmEffects()
        super.onDestroy()
    }

    private fun loadInitialData() {
        rooms.clear()
        rooms.addAll(MockDataRepository.getRooms(this))

        deviceRssiByRoom.clear()
        MockDataRepository.getDevices(this).forEach { device ->
            if (!deviceRssiByRoom.containsKey(device.roomId) ||
                device.type.contains("CSI", ignoreCase = true)
            ) {
                deviceRssiByRoom[device.roomId] = device.rssiDbm
            }
        }

        if (selectedRoomId == null || rooms.none { it.roomId == selectedRoomId }) {
            selectedRoomId = rooms.firstOrNull()?.roomId
        }
        renderDashboard()
    }

    private fun connectStream() {
        client?.disconnect()
        client = TelemetryClientFactory.create(this, ServerConfig.DEFAULT).also { it.connect(this) }
    }

    private fun renderDashboard() {
        if (rooms.isEmpty()) return

        val fallRooms = rooms.filter { isFall(it) }
        val normalCount = rooms.count { !isFall(it) && it.csiStatus.equals("NORMAL", ignoreCase = true) }
        val movementCount = rooms.count { !isFall(it) && it.csiStatus.equals("MOVEMENT", ignoreCase = true) }

        normalCountText.text = normalCount.toString()
        movementCountText.text = movementCount.toString()
        fallCountText.text = fallRooms.size.toString()
        roomCountText.text = "${rooms.size} rooms"

        val activeFall = fallRooms.firstOrNull()
        if (activeFall != null && rooms.none { it.roomId == selectedRoomId && isFall(it) }) {
            selectedRoomId = activeFall.roomId
        }

        val lead = rooms.firstOrNull { it.roomId == selectedRoomId } ?: rooms.first()
        selectedRoomId = lead.roomId

        val clock = SimpleDateFormat("hh:mm a", Locale.US).format(Date())
        statusSublineText.text = if (activeFall != null) {
            "Urgent Fall Alert • $clock"
        } else {
            "Systems Calm & Secure • $clock"
        }

        csiWaveView.setCsiStatus(lead.csiStatus)
        val statusLabel = when {
            isFall(lead) -> "Fall detected"
            lead.csiStatus.equals("MOVEMENT", ignoreCase = true) -> "Active movement"
            lead.csiStatus.equals("OFFLINE", ignoreCase = true) -> "Node offline"
            else -> "Calm & still"
        }
        val confPct = (lead.fallConfidence * 100).toInt()
        val rssiPart = deviceRssiByRoom[lead.roomId]?.let { " • Signal ${it} dBm" }.orEmpty()
        csiSummaryText.text = "Room ${lead.roomId} (${lead.patientName}): $statusLabel • Confidence $confPct%$rssiPart"

        heartRoomTitleText.text = "Heart Rate • ${lead.patientName}"
        heartBpmText.text = lead.heartRateBpm.toString()
        heartNoteText.text = when {
            isFall(lead) -> "Sudden spike • Needs immediate check"
            lead.csiStatus.equals("MOVEMENT", ignoreCase = true) -> "Active • Slightly elevated"
            lead.csiStatus.equals("OFFLINE", ignoreCase = true) -> "Sensor offline"
            else -> "Resting • Normal rhythm"
        }
        secondaryVitalsText.text = String.format(
            Locale.US,
            "SpO2 %d%% • %.1f°C • BR %d rpm",
            lead.spo2Percent,
            lead.temperatureC,
            lead.breathingRpm
        )

        val filteredRooms = when (selectedRoomFilter) {
            "FALL" -> rooms.filter { isFall(it) }
            "MOVEMENT" -> rooms.filter { it.csiStatus.equals("MOVEMENT", ignoreCase = true) }
            else -> rooms.toList()
        }
        roomAdapter.submitList(filteredRooms, selectedRoomId, deviceRssiByRoom.toMap())
    }

    private fun setRoomFilter(filter: String) {
        selectedRoomFilter = filter
        updateRoomFilterStyles()
        renderDashboard()
    }

    private fun updateRoomFilterStyles() {
        val pills = listOf(
            "ALL" to filterRoomsAll,
            "FALL" to filterRoomsFall,
            "MOVEMENT" to filterRoomsMovement
        )
        pills.forEach { (key, view) ->
            val selected = key == selectedRoomFilter
            val bgRes = if (selected) R.color.text_soft_charcoal else R.color.surface_warm_linen
            val fgRes = if (selected) R.color.white else R.color.text_soft_charcoal
            ViewCompat.setBackgroundTintList(
                view,
                android.content.res.ColorStateList.valueOf(ContextCompat.getColor(this, bgRes))
            )
            view.setTextColor(ContextCompat.getColor(this, fgRes))
            view.setTypeface(null, if (selected) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
        }
    }

    private fun simulateFall() {
        val target = rooms.firstOrNull { !isFall(it) } ?: rooms.firstOrNull() ?: return
        val nowIso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).format(Date())
        val simulated = target.copy(
            csiStatus = "FALL_DETECTED",
            fallDetected = true,
            fallConfidence = 0.96,
            heartRateBpm = 118,
            timestamp = nowIso
        )
        notifiedFallRooms.remove(simulated.roomId)
        MockDataRepository.updateRoomState(simulated)
        applyRoomUpdate(simulated, fromSimulation = true)
    }

    private fun resetWard() {
        stopAlarmEffects()
        fallAlertOverlay.visibility = View.GONE
        activeAlertRoom = null
        notifiedFallRooms.clear()
        notifications.clear()
        unreadCount = 0
        updateUnreadBadge()
        MockDataRepository.clearRoomOverrides()
        loadInitialData()
        connectStream()
        showToastBanner("Ward status reset to live baseline.", "NORMAL")
    }

    private fun applyRoomUpdate(room: RoomTelemetry, fromSimulation: Boolean) {
        val prev = rooms.firstOrNull { it.roomId == room.roomId }
        val idx = rooms.indexOfFirst { it.roomId == room.roomId }
        if (idx >= 0) rooms[idx] = room else rooms.add(room)

        if (isFall(room)) {
            selectedRoomId = room.roomId
            val shouldAlert = fromSimulation || notifiedFallRooms.add(room.roomId)
            if (shouldAlert) {
                val msg = "Possible fall in Room ${room.roomId} — ${room.patientName} (HR ${room.heartRateBpm} bpm)"
                addNotification(room.roomId, msg, "FALL_DETECTED")
                postSystemFallNotification(room, msg)
                showFallAlert(room, msg)
            }
        } else if (room.csiStatus.equals("MOVEMENT", ignoreCase = true) &&
            (prev == null || !prev.csiStatus.equals("MOVEMENT", ignoreCase = true))
        ) {
            addNotification(room.roomId, "Movement detected in Room ${room.roomId} (${room.patientName})", "MOVEMENT")
        }

        renderDashboard()
    }

    private fun addNotification(roomId: String, message: String, status: String) {
        notifications.add(
            0,
            WardNotification(
                id = System.nanoTime(),
                roomId = roomId,
                message = message,
                status = status,
                timestampMs = System.currentTimeMillis()
            )
        )
        unreadCount++
        updateUnreadBadge()
        showToastBanner(message, status)
        sheetNotificationAdapter?.submitList(notifications.toList())
    }

    private fun updateUnreadBadge() {
        if (unreadCount > 0) {
            unreadDotText.visibility = View.VISIBLE
            unreadDotText.text = if (unreadCount > 9) "9+" else unreadCount.toString()
        } else {
            unreadDotText.visibility = View.GONE
        }
    }

    private fun showToastBanner(message: String, status: String) {
        handler.removeCallbacks(hideToastRunnable)
        toastMessageText.text = message
        toastTimeText.text = SimpleDateFormat("hh:mm:ss a", Locale.US).format(Date())

        val isFall = status.equals("FALL_DETECTED", ignoreCase = true)
        val isMove = status.equals("MOVEMENT", ignoreCase = true)
        val bgRes = when {
            isFall -> R.color.alert_urgent_red
            isMove -> R.color.csi_soft_sky_mist
            else -> R.color.text_soft_charcoal
        }
        val fgRes = if (isMove) R.color.text_soft_charcoal else R.color.white
        val iconRes = when {
            isFall -> R.drawable.ic_alert_triangle
            isMove -> R.drawable.ic_walk
            else -> R.drawable.ic_check_circle
        }

        toastBanner.backgroundTintList = android.content.res.ColorStateList.valueOf(ContextCompat.getColor(this, bgRes))
        val fgColor = ContextCompat.getColor(this, fgRes)
        toastMessageText.setTextColor(fgColor)
        toastTimeText.setTextColor(fgColor)
        toastIcon.setImageResource(iconRes)
        toastIcon.imageTintList = android.content.res.ColorStateList.valueOf(fgColor)

        toastBanner.visibility = View.VISIBLE
        handler.postDelayed(hideToastRunnable, 4500L)
    }

    private fun showFallAlert(room: RoomTelemetry, message: String) {
        activeAlertRoom = room
        alertStartMs = System.currentTimeMillis()
        alertMessageText.text = message
        alertTimerText.text = "00:00"
        fallAlertOverlay.visibility = View.VISIBLE

        startAlarmEffects()
        handler.removeCallbacks(alarmTickRunnable)
        handler.post(alarmTickRunnable)
    }

    private fun acknowledgeActiveFall() {
        val room = activeAlertRoom
        stopAlarmEffects()
        fallAlertOverlay.visibility = View.GONE
        activeAlertRoom = null

        if (room != null) {
            val nowMs = System.currentTimeMillis()
            val responseSec = ((nowMs - alertStartMs) / 1000L).coerceAtLeast(0L)
            getSharedPreferences(FallAlertActivity.PREFS_ALERTS, MODE_PRIVATE)
                .edit()
                .putLong(FallAlertActivity.KEY_LAST_ACK_AT, nowMs)
                .putString(FallAlertActivity.KEY_LAST_ACK_ROOM, room.roomId)
                .putLong(FallAlertActivity.KEY_LAST_RESPONSE_SEC, responseSec)
                .apply()

            val handled = room.copy(
                csiStatus = "NORMAL",
                fallDetected = false,
                fallConfidence = 0.05,
                heartRateBpm = 82
            )
            MockDataRepository.updateRoomState(handled)
            val idx = rooms.indexOfFirst { it.roomId == room.roomId }
            if (idx >= 0) rooms[idx] = handled
            renderDashboard()
            addNotification(room.roomId, "Handled fall alert in Room ${room.roomId} in ${responseSec}s (${room.patientName})", "NORMAL")
            Toast.makeText(this, "Room ${room.roomId} acknowledged (${responseSec}s).", Toast.LENGTH_SHORT).show()
        }
    }

    private fun startAlarmEffects() {
        stopAlarmEffects()

        // Pulsing alert ring animation
        ringAnimator = ObjectAnimator.ofPropertyValuesHolder(
            alertRing,
            PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.14f, 1f),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.14f, 1f)
        ).apply {
            duration = 950L
            repeatCount = ObjectAnimator.INFINITE
            start()
        }

        // Subtle red background flash
        val brightRed = ContextCompat.getColor(this, R.color.alert_urgent_red)
        val deepRed = 0xFFB41E29.toInt()
        flashAnimator = ValueAnimator.ofObject(ArgbEvaluator(), brightRed, deepRed).apply {
            duration = 700L
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener { anim ->
                fallAlertOverlay.setBackgroundColor(anim.animatedValue as Int)
            }
            start()
        }

        // Vibration pattern
        vibrateEmergency()

        // Repeating alarm tone
        handler.removeCallbacks(alarmBeepRunnable)
        handler.post(alarmBeepRunnable)
    }

    private fun stopAlarmEffects() {
        handler.removeCallbacks(alarmTickRunnable)
        handler.removeCallbacks(alarmBeepRunnable)
        ringAnimator?.cancel()
        ringAnimator = null
        flashAnimator?.cancel()
        flashAnimator = null
        try {
            toneGenerator?.release()
        } catch (_: Exception) {
        }
        toneGenerator = null
        try {
            getVibrator()?.cancel()
        } catch (_: Exception) {
        }
    }

    private fun playAlertBeep() {
        try {
            if (toneGenerator == null) {
                toneGenerator = ToneGenerator(AudioManager.STREAM_ALARM, 85)
            }
            toneGenerator?.startTone(ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK, 450)
        } catch (_: Exception) {
            // Audio hardware may be unavailable on some emulators.
        }
    }

    @Suppress("DEPRECATION")
    private fun vibrateEmergency() {
        try {
            val vibrator = getVibrator() ?: return
            val pattern = longArrayOf(0, 350, 150, 350, 150, 600)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createWaveform(pattern, -1))
            } else {
                vibrator.vibrate(pattern, -1)
            }
        } catch (_: Exception) {
        }
    }

    @Suppress("DEPRECATION")
    private fun getVibrator(): Vibrator? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val vm = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
            vm?.defaultVibrator
        } else {
            getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    }

    private fun openNotificationsSheet() {
        unreadCount = 0
        updateUnreadBadge()

        val dialog = BottomSheetDialog(this)
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_notifications, null)

        val sysNote = view.findViewById<TextView>(R.id.systemNotificationNote)
        val emptyText = view.findViewById<TextView>(R.id.emptyNotificationsText)
        val recycler = view.findViewById<RecyclerView>(R.id.notificationsRecyclerView)
        val clearText = view.findViewById<TextView>(R.id.clearNotificationsText)
        val closeButton = view.findViewById<Button>(R.id.closeSheetButton)

        sysNote.text = if (hasPostNotificationPermission()) {
            "Background emergency alerts are enabled."
        } else {
            "System notifications are disabled — alerts are shown inside the app."
        }

        val adapter = NotificationAdapter()
        sheetNotificationAdapter = adapter
        recycler.layoutManager = LinearLayoutManager(this)
        recycler.adapter = adapter

        fun refreshSheetList() {
            adapter.submitList(notifications.toList())
            val empty = notifications.isEmpty()
            emptyText.visibility = if (empty) View.VISIBLE else View.GONE
            recycler.visibility = if (empty) View.GONE else View.VISIBLE
        }
        refreshSheetList()

        clearText.setOnClickListener {
            notifications.clear()
            refreshSheetList()
        }
        closeButton.setOnClickListener { dialog.dismiss() }

        dialog.setOnDismissListener {
            handler.removeCallbacks(sheetRefreshRunnable)
            sheetNotificationAdapter = null
        }

        dialog.setContentView(view)
        notificationsDialog = dialog
        dialog.show()
        handler.postDelayed(sheetRefreshRunnable, 1000L)
    }

    private fun updateNotificationBannerVisibility() {
        enableNotificationsButton.visibility =
            if (!hasPostNotificationPermission()) View.VISIBLE else View.GONE
    }

    private fun hasPostNotificationPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_FALL_ALERTS,
                "Emergency Fall Alerts",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "High-priority alerts when Wi-Fi CSI detects a fall."
                enableVibration(true)
            }
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(channel)
        }
    }

    private fun postSystemFallNotification(room: RoomTelemetry, message: String) {
        if (!hasPostNotificationPermission()) return
        try {
            val intent = Intent(this, WardDashboardActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            val pendingIntent = PendingIntent.getActivity(
                this,
                room.roomId.hashCode(),
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notification = NotificationCompat.Builder(this, CHANNEL_FALL_ALERTS)
                .setSmallIcon(R.drawable.ic_alert_triangle)
                .setContentTitle("SafeWard — Urgent Fall Alert")
                .setContentText(message)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .build()
            NotificationManagerCompat.from(this).notify(room.roomId.hashCode(), notification)
        } catch (_: SecurityException) {
        }
    }

    private fun isFall(room: RoomTelemetry): Boolean =
        room.fallDetected || room.csiStatus.equals("FALL_DETECTED", ignoreCase = true)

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

    override fun onDeviceStatus(device: Device) {
        if (!deviceRssiByRoom.containsKey(device.roomId) ||
            device.type.contains("CSI", ignoreCase = true)
        ) {
            deviceRssiByRoom[device.roomId] = device.rssiDbm
            renderDashboard()
        }
    }

    override fun onRoomTelemetry(room: RoomTelemetry) {
        if (ServerConfig.DEFAULT.mode == ServerConfig.Mode.MOCK &&
            MockDataRepository.hasRoomOverride(room.roomId)
        ) {
            return
        }
        applyRoomUpdate(room, fromSimulation = false)
    }

    override fun onCsiStream(sample: CsiStreamSample) {
        if (sample.roomId != selectedRoomId) return
        val room = rooms.firstOrNull { it.roomId == sample.roomId } ?: return
        if (ServerConfig.DEFAULT.mode == ServerConfig.Mode.MOCK &&
            MockDataRepository.hasRoomOverride(sample.roomId)
        ) {
            return
        }
        csiWaveView.setCsiStatus(sample.csiStatus)
        val rssiPart = deviceRssiByRoom[sample.roomId]?.let { " • ${it} dBm" }.orEmpty()
        csiSummaryText.text = String.format(
            Locale.US,
            "Room %s (%s): %s • Amp %.2f • Var %.2f%s",
            room.roomId,
            room.patientName,
            sample.csiStatus,
            sample.amplitude,
            sample.variance,
            rssiPart
        )
    }

    override fun onSosAlert(alert: SosAlert) {
        val room = rooms.firstOrNull { it.roomId == alert.roomId } ?: return
        val updated = room.copy(
            csiStatus = "FALL_DETECTED",
            fallDetected = true,
            fallConfidence = 1.0,
            timestamp = alert.timestamp
        )
        MockDataRepository.updateRoomState(updated)
        notifiedFallRooms.remove(updated.roomId)
        applyRoomUpdate(updated, fromSimulation = true)
    }

    override fun onSecurityEvent(log: SecurityLog) = Unit
    override fun onMessageRejected(roomId: String, reason: String) = Unit

    companion object {
        private const val CHANNEL_FALL_ALERTS = "safeward_fall_alerts"
        const val EXTRA_ALERT_ROOM_ID = "com.example.safeward.EXTRA_ALERT_ROOM_ID"
        const val EXTRA_ALERT_MESSAGE = "com.example.safeward.EXTRA_ALERT_MESSAGE"
    }
}
