package com.example.safeward.ui.patient

import com.example.safeward.model.HistoryLog
import org.junit.Assert.assertEquals
import org.junit.Test

class HistoryLogFilterTest {

    private val events = listOf(
        HistoryLog("fall-1", "101", "FALL_DETECTED", "Fall", 110, "2026-11-27T12:00:00"),
        HistoryLog("wander", "102", "NIGHT_WANDERING", "Walking", 86, "2026-11-27T02:00:00"),
        HistoryLog("fall-2", "102", "FALL", "Another fall", 105, "2026-11-28T12:00:00")
    )

    @Test
    fun filtersByRoomAndEventTypeAndOrdersNewestFirst() {
        val result = filterHistoryLogs(events, "102", HistoryEventFilter.FALL)

        assertEquals(listOf("fall-2"), result.map { it.eventId })
    }

    @Test
    fun includesFallVariantsAndNightWanderingEvents() {
        val falls = filterHistoryLogs(events, null, HistoryEventFilter.FALL)
        val wandering = filterHistoryLogs(events, null, HistoryEventFilter.NIGHT_WANDERING)

        assertEquals(listOf("fall-2", "fall-1"), falls.map { it.eventId })
        assertEquals(listOf("wander"), wandering.map { it.eventId })
    }
}
