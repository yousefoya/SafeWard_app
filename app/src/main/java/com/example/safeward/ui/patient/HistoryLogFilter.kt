package com.example.safeward.ui.patient

import com.example.safeward.model.HistoryLog
import java.util.Locale

enum class HistoryEventFilter {
    ALL,
    FALL,
    NIGHT_WANDERING
}

internal fun filterHistoryLogs(
    events: List<HistoryLog>,
    roomId: String?,
    eventFilter: HistoryEventFilter
): List<HistoryLog> = events
    .asSequence()
    .filter { roomId == null || it.roomId == roomId }
    .filter { eventFilter.matches(it.eventType) }
    .sortedByDescending { it.timestamp }
    .toList()

private fun HistoryEventFilter.matches(eventType: String): Boolean {
    val normalized = eventType
        .uppercase(Locale.ROOT)
        .replace(Regex("[^A-Z0-9]+"), "_")
        .trim('_')
    return when (this) {
        HistoryEventFilter.ALL -> true
        HistoryEventFilter.FALL -> normalized == "FALL" || normalized.startsWith("FALL_")
        HistoryEventFilter.NIGHT_WANDERING -> normalized == "NIGHT_WANDERING"
    }
}
