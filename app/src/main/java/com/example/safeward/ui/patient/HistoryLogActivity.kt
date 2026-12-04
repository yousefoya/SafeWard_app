package com.example.safeward.ui.patient

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.example.safeward.MainActivity
import com.example.safeward.R
import com.example.safeward.data.MockDataRepository
import com.example.safeward.model.HistoryLog
import com.example.safeward.network.SessionManager
import java.util.Locale

class HistoryLogActivity : AppCompatActivity() {

    private data class RoomOption(val label: String, val roomId: String?)

    private lateinit var roomFilter: Spinner
    private lateinit var eventFilter: Spinner
    private lateinit var historyList: LinearLayout
    private lateinit var emptyState: TextView
    private var allEvents: List<HistoryLog> = emptyList()
    private var roomOptions: List<RoomOption> = emptyList()
    private var selectedEventFilter = HistoryEventFilter.ALL

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_history_log)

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

        if (SessionManager(this).current() == null) {
            backToLogin()
            return
        }

        roomFilter = findViewById(R.id.historyRoomFilter)
        eventFilter = findViewById(R.id.historyEventFilter)
        historyList = findViewById(R.id.historyList)
        emptyState = findViewById(R.id.historyEmptyState)
        allEvents = MockDataRepository.load(this).historyLogs

        val rooms = MockDataRepository.getRooms(this)
        roomOptions = listOf(RoomOption("All rooms", null)) +
            rooms.map { RoomOption("Room ${it.roomId}", it.roomId) }
        roomFilter.adapter = spinnerAdapter(roomOptions.map { it.label })
        eventFilter.adapter = spinnerAdapter(
            listOf("All events", "Fall", "Night Wandering")
        )

        val initialRoomId = intent.getStringExtra(EXTRA_ROOM_ID)
        val roomIndex = roomOptions.indexOfFirst { it.roomId == initialRoomId }
        if (roomIndex > 0) roomFilter.setSelection(roomIndex)

        val onFilterChanged = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (parent === eventFilter) {
                    selectedEventFilter = when (position) {
                        1 -> HistoryEventFilter.FALL
                        2 -> HistoryEventFilter.NIGHT_WANDERING
                        else -> HistoryEventFilter.ALL
                    }
                }
                renderHistory()
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
        roomFilter.onItemSelectedListener = onFilterChanged
        eventFilter.onItemSelectedListener = onFilterChanged

        findViewById<Button>(R.id.historyBackButton).setOnClickListener { finish() }
        renderHistory()
    }

    private fun spinnerAdapter(labels: List<String>) =
        ArrayAdapter(this, android.R.layout.simple_spinner_item, labels).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }

    private fun renderHistory() {
        if (!::historyList.isInitialized) return
        val roomId = roomOptions.getOrNull(roomFilter.selectedItemPosition)?.roomId
        val events = filterHistoryLogs(allEvents, roomId, selectedEventFilter)
        historyList.removeAllViews()
        emptyState.visibility = if (events.isEmpty()) View.VISIBLE else View.GONE

        events.forEach { event ->
            historyList.addView(createEventCard(event))
        }
    }

    private fun createEventCard(event: HistoryLog): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_security_card)
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        val title = TextView(this).apply {
            text = event.eventType.toDisplayName()
            setTextColor(getColor(R.color.text_soft_charcoal))
            textSize = 16f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        val metadata = TextView(this).apply {
            text = "Room ${event.roomId} • ${event.timestamp.replace('T', ' ').take(16)}"
            setTextColor(getColor(R.color.text_muted_slate))
            textSize = 12f
        }
        val details = TextView(this).apply {
            text = "${event.details}\nHeart rate: ${event.heartRateBpm} bpm"
            setTextColor(getColor(R.color.text_muted_slate))
            textSize = 14f
        }
        card.addView(title)
        card.addView(metadata, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(4) })
        card.addView(details, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) })
        return card
    }

    private fun String.toDisplayName(): String = split('_')
        .joinToString(" ") { it.lowercase(Locale.ROOT).replaceFirstChar(Char::uppercase) }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun backToLogin() {
        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        )
        finish()
    }

    companion object {
        const val EXTRA_ROOM_ID = "com.example.safeward.EXTRA_HISTORY_ROOM_ID"
    }
}
