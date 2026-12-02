package com.example.safeward.ui.security

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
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
import com.example.safeward.NetworkTestActivity
import com.example.safeward.R
import com.example.safeward.data.MockDataRepository
import com.example.safeward.model.Device
import com.example.safeward.model.SecurityLog
import com.example.safeward.network.ConnectionState
import com.example.safeward.network.MqttForegroundService
import com.example.safeward.network.SecurityAuditBus
import com.example.safeward.network.ServerConfig
import com.example.safeward.network.SessionManager
import com.example.safeward.network.TelemetryClient
import com.example.safeward.network.TelemetryClientFactory
import com.example.safeward.network.Topics
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Security Audit Log screen (Zeina Nasrallah):
 * Bound to [Topics.SECURITY_AUDIT] (`safeward/security/audit`).
 * Displays a live feed of blocked Replay, Cross-Layer Spoofing, and Unauthorized Device
 * attempts with attack-type & time filters, TLS node status, and CSV report export.
 */
class SecurityAuditActivity : AppCompatActivity(), TelemetryClient.Listener, SecurityAuditBus.Listener {

    private lateinit var sessionManager: SessionManager
    private lateinit var statusBanner: LinearLayout
    private lateinit var connectionStatusText: TextView
    private lateinit var auditTopicText: TextView
    private lateinit var tlsNodesText: TextView
    private lateinit var totalEventsCount: TextView
    private lateinit var replayCount: TextView
    private lateinit var spoofCount: TextView
    private lateinit var recyclerView: RecyclerView
    private lateinit var emptyStateText: TextView

    private lateinit var filterButtons: Map<String?, TextView>
    private lateinit var timeFilterButtons: Map<SecurityTimeFilter, TextView>
    private val adapter = SecurityLogAdapter { log -> toggleSourceBlock(log) }

    private val allLogs = mutableListOf<SecurityLog>()
    private val devices = LinkedHashMap<String, Device>()
    private var selectedAttackFilter: String? = null
    private var selectedTimeFilter: SecurityTimeFilter = SecurityTimeFilter.ALL
    private var liveBlockCounter = 0

    private var client: TelemetryClient? = null
    private var lastExportFileName: String = "safeward_security_audit.csv"
    private var pendingNotification: Triple<Uri, String, Int>? = null

    private val requestNotificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val pending = pendingNotification
            pendingNotification = null
            if (granted && pending != null) {
                showExportSavedNotification(pending.first, pending.second, pending.third)
            }
        }

    private val createCsvDocument =
        registerForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri: Uri? ->
            if (uri != null) {
                writeCsvToUri(uri)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_security_audit)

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

        val user = MockDataRepository.findById(this, session.userId)
        val displayName = user?.name ?: session.role
        findViewById<TextView>(R.id.officerSubtitleText).text =
            "$displayName • ${session.role} Officer"

        statusBanner = findViewById(R.id.statusBanner)
        connectionStatusText = findViewById(R.id.connectionStatusText)
        auditTopicText = findViewById(R.id.auditTopicText)
        tlsNodesText = findViewById(R.id.tlsNodesText)
        totalEventsCount = findViewById(R.id.totalEventsCount)
        replayCount = findViewById(R.id.replayCount)
        spoofCount = findViewById(R.id.spoofCount)
        recyclerView = findViewById(R.id.securityRecyclerView)
        emptyStateText = findViewById(R.id.emptyStateText)

        auditTopicText.text = "Topic: ${Topics.SECURITY_AUDIT}"

        recyclerView.layoutManager = LinearLayoutManager(this)
        recyclerView.adapter = adapter

        filterButtons = mapOf(
            null to findViewById(R.id.filterAll),
            "CROSS_LAYER_SPOOF" to findViewById(R.id.filterSpoof),
            "REPLAY_ATTACK" to findViewById(R.id.filterReplay),
            "UNAUTHORIZED_DEVICE" to findViewById(R.id.filterUnauthorized)
        )
        filterButtons.forEach { (filterKey, button) ->
            button.setOnClickListener {
                selectedAttackFilter = filterKey
                updateAttackFilterStyles()
                renderList()
            }
        }
        updateAttackFilterStyles()

        timeFilterButtons = mapOf(
            SecurityTimeFilter.ALL to findViewById(R.id.timeFilterAll),
            SecurityTimeFilter.LAST_1H to findViewById(R.id.timeFilter1h),
            SecurityTimeFilter.LAST_24H to findViewById(R.id.timeFilter24h),
            SecurityTimeFilter.TODAY to findViewById(R.id.timeFilterToday)
        )
        timeFilterButtons.forEach { (timeKey, button) ->
            button.setOnClickListener {
                selectedTimeFilter = timeKey
                updateTimeFilterStyles()
                renderList()
            }
        }
        updateTimeFilterStyles()

        findViewById<Button>(R.id.exportCsvButton).setOnClickListener { launchCsvExport() }
        findViewById<Button>(R.id.refreshButton).setOnClickListener { connectStream() }
        findViewById<Button>(R.id.networkTestButton).setOnClickListener {
            startActivity(Intent(this, NetworkTestActivity::class.java))
        }
        findViewById<Button>(R.id.logoutButton).setOnClickListener {
            MqttForegroundService.stop(this)
            sessionManager.clear()
            backToLogin()
        }

        connectStream()
    }

    override fun onStart() {
        super.onStart()
        SecurityAuditBus.addListener(this)
        syncCapturedBusEvents()
    }

    override fun onStop() {
        SecurityAuditBus.removeListener(this)
        super.onStop()
    }

    private fun connectStream() {
        client?.disconnect()
        allLogs.clear()
        devices.clear()
        liveBlockCounter = 0
        syncCapturedBusEvents()
        updateSummaryAndList()
        tlsNodesText.text = "Verifying ESP32 TLS nodes…"

        client = TelemetryClientFactory.create(this, ServerConfig.DEFAULT)
            .also { it.connect(this) }
    }

    private fun syncCapturedBusEvents() {
        val busEvents = SecurityAuditBus.snapshot()
        var added = false
        for (event in busEvents.asReversed()) {
            if (allLogs.none { it.logId == event.logId }) {
                allLogs.add(0, event)
                added = true
            }
        }
        if (added) {
            updateSummaryAndList()
        }
    }

    override fun onDestroy() {
        client?.disconnect()
        super.onDestroy()
    }

    // ---- SecurityAuditBus.Listener (safeward/security/audit) ---------------

    override fun onAuditEvent(log: SecurityLog) {
        if (allLogs.none { it.logId == log.logId }) {
            allLogs.add(0, log)
            updateSummaryAndList()
        }
    }

    // ---- TelemetryClient.Listener ------------------------------------------

    override fun onStateChanged(state: ConnectionState, message: String?) {
        if (sessionManager.current() == null) {
            backToLogin()
            return
        }
        val bannerColorRes = when (state) {
            ConnectionState.CONNECTED -> R.color.status_safe_mint
            ConnectionState.CONNECTING -> R.color.alert_warning_amber
            ConnectionState.ERROR -> R.color.vitals_blush_petal
            ConnectionState.DISCONNECTED -> R.color.security_soft_lavender
        }
        ViewCompat.setBackgroundTintList(
            statusBanner,
            ColorStateList.valueOf(ContextCompat.getColor(this, bannerColorRes))
        )
        connectionStatusText.text = when (state) {
            ConnectionState.CONNECTED -> "✓ Protection Active — ${message.orEmpty()}"
            ConnectionState.CONNECTING -> "Connecting — ${message.orEmpty()}"
            ConnectionState.ERROR -> "Connection Error — ${message.orEmpty()}"
            ConnectionState.DISCONNECTED -> "Disconnected"
        }
    }

    override fun onDeviceStatus(device: Device) {
        devices[device.deviceId] = device
        val verifiedCount = devices.values.count { it.tlsVerified }
        tlsNodesText.text = "$verifiedCount / ${devices.size} ESP32 nodes TLS verified"
    }

    override fun onSecurityEvent(log: SecurityLog) {
        val effective = SecurityAuditBus.applyOverride(log)
        if (allLogs.none { it.logId == effective.logId }) {
            allLogs.add(effective)
            updateSummaryAndList()
        }
    }

    override fun onMessageRejected(roomId: String, reason: String) {
        liveBlockCounter++
        val attackType = reason.substringBefore(':').trim().ifEmpty { "REPLAY_ATTACK" }
        val details = reason.substringAfter(':', reason).trim()
        val now = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).format(Date())

        val liveEvent = SecurityLog(
            logId = "live_%02d".format(liveBlockCounter),
            attackType = attackType,
            roomId = roomId,
            sourceId = "LIVE_VALIDATOR",
            reason = details,
            actionTaken = "BLOCKED",
            timestamp = now
        )
        if (allLogs.none { it.logId == liveEvent.logId }) {
            allLogs.add(0, liveEvent)
            updateSummaryAndList()
        }
    }

    // ---- CSV Export --------------------------------------------------------

    private fun launchCsvExport() {
        val current = filteredLogs()
        if (current.isEmpty()) {
            Toast.makeText(this, "No security events to export for this filter.", Toast.LENGTH_SHORT).show()
            return
        }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
        lastExportFileName = "safeward_security_audit_$stamp.csv"
        createCsvDocument.launch(lastExportFileName)
    }

    private fun writeCsvToUri(uri: Uri) {
        val current = filteredLogs()
        val csv = SecurityAuditExportHelper.toCsv(current)
        try {
            contentResolver.openOutputStream(uri)?.use { out ->
                out.write(csv.toByteArray(Charsets.UTF_8))
            }
            Toast.makeText(
                this,
                "Exported ${current.size} security incident(s) to CSV",
                Toast.LENGTH_LONG
            ).show()
            notifyCsvExportSaved(uri, lastExportFileName, current.size)
        } catch (e: Exception) {
            Toast.makeText(
                this,
                "CSV export failed: ${e.message}",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun notifyCsvExportSaved(uri: Uri, fileName: String, count: Int) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            pendingNotification = Triple(uri, fileName, count)
            requestNotificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        showExportSavedNotification(uri, fileName, count)
    }

    private fun showExportSavedNotification(uri: Uri, fileName: String, count: Int) {
        ensureExportNotificationChannel()

        val openIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "text/csv")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            EXPORT_NOTIFICATION_ID,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(this, EXPORT_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_shield_check)
            .setContentTitle("Security Audit Report Downloaded")
            .setContentText("$fileName • $count incident(s) saved")
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText("Saved $fileName with $count security incident(s). Tap to open.")
            )
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            NotificationManagerCompat.from(this).notify(EXPORT_NOTIFICATION_ID, notification)
        }
    }

    private fun ensureExportNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                EXPORT_CHANNEL_ID,
                "Security Audit Exports",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Confirms when a SafeWard Security Audit CSV report is saved."
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(channel)
        }
    }

    // ---- Block / Unblock Control -------------------------------------------

    private fun toggleSourceBlock(log: SecurityLog) {
        val isCurrentlyUnblocked = log.actionTaken.equals("UNBLOCKED", ignoreCase = true)
        val shouldBlock = isCurrentlyUnblocked
        SecurityAuditBus.setSourceBlocked(log.sourceId, blocked = shouldBlock)

        val newAction = if (shouldBlock) "BLOCKED" else "UNBLOCKED"
        for (i in allLogs.indices) {
            if (allLogs[i].sourceId == log.sourceId) {
                allLogs[i] = allLogs[i].copy(actionTaken = newAction)
            }
        }
        updateSummaryAndList()

        val msg = if (shouldBlock) {
            "Blocked ${log.sourceId} (Room ${log.roomId})"
        } else {
            "Unblocked ${log.sourceId} (Room ${log.roomId})"
        }
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    // ---- UI helpers --------------------------------------------------------

    private fun filteredLogs(): List<SecurityLog> =
        SecurityAuditExportHelper.filterLogs(
            logs = allLogs,
            attackType = selectedAttackFilter,
            timeFilter = selectedTimeFilter
        )

    private fun updateSummaryAndList() {
        totalEventsCount.text = allLogs.count {
            !it.actionTaken.equals("UNBLOCKED", ignoreCase = true)
        }.toString()
        replayCount.text = allLogs.count { it.attackType == "REPLAY_ATTACK" }.toString()
        spoofCount.text = allLogs.count {
            it.attackType == "CROSS_LAYER_SPOOF" || it.attackType == "UNAUTHORIZED_DEVICE"
        }.toString()
        renderList()
    }

    private fun renderList() {
        val filtered = filteredLogs()
        adapter.submitList(filtered)
        val isEmpty = filtered.isEmpty()
        emptyStateText.visibility = if (isEmpty) View.VISIBLE else View.GONE
        recyclerView.visibility = if (isEmpty) View.GONE else View.VISIBLE
    }

    private fun updateAttackFilterStyles() {
        filterButtons.forEach { (key, view) ->
            val selected = key == selectedAttackFilter
            val bgColor = if (selected) R.color.text_soft_charcoal else R.color.surface_warm_linen
            val textColor = if (selected) R.color.white else R.color.text_soft_charcoal
            ViewCompat.setBackgroundTintList(
                view,
                ColorStateList.valueOf(ContextCompat.getColor(this, bgColor))
            )
            view.setTextColor(ContextCompat.getColor(this, textColor))
            view.setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
        }
    }

    private fun updateTimeFilterStyles() {
        timeFilterButtons.forEach { (key, view) ->
            val selected = key == selectedTimeFilter
            val bgColor = if (selected) R.color.security_soft_lavender else R.color.surface_warm_linen
            val textColor = R.color.text_soft_charcoal
            ViewCompat.setBackgroundTintList(
                view,
                ColorStateList.valueOf(ContextCompat.getColor(this, bgColor))
            )
            view.setTextColor(ContextCompat.getColor(this, textColor))
            view.setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
        }
    }

    private fun backToLogin() {
        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        )
        finish()
    }

    private companion object {
        const val EXPORT_CHANNEL_ID = "safeward_security_exports"
        const val EXPORT_NOTIFICATION_ID = 4102
    }
}
