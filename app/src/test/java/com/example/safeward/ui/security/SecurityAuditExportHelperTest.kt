package com.example.safeward.ui.security

import com.example.safeward.model.SecurityLog
import com.example.safeward.network.MessageValidator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SecurityAuditExportHelperTest {

    private val now = MessageValidator.parseTimestamp("2026-12-02T16:00:00+03:00")!!

    private val sampleLogs = listOf(
        SecurityLog(
            logId = "sim_01",
            attackType = "REPLAY_ATTACK",
            roomId = "101",
            sourceId = "ESP32_CSI_101",
            reason = "Duplicate nonce (n_9f8a12c4), replayed",
            actionTaken = "BLOCKED",
            timestamp = "2026-12-02T15:30:00+03:00" // 30 mins ago (Last 1h + Last 24h + Today)
        ),
        SecurityLog(
            logId = "sim_02",
            attackType = "CROSS_LAYER_SPOOF",
            roomId = "101",
            sourceId = "UNKNOWN_NODE_99",
            reason = "Fake \"fall\" alert rejected",
            actionTaken = "BLOCKED",
            timestamp = "2026-12-02T10:00:00+03:00" // 6 hours ago (Last 24h + Today)
        ),
        SecurityLog(
            logId = "sec_old",
            attackType = "UNAUTHORIZED_DEVICE",
            roomId = "103",
            sourceId = "MAC_AA:BB:CC:11:22:33",
            reason = "Invalid TLS client certificate",
            actionTaken = "REJECTED",
            timestamp = "2026-11-27T10:05:44+03:00" // 5 days ago (All only)
        )
    )

    @Test
    fun filtersByTimeWindowAndAttackType() {
        assertEquals(3, SecurityAuditExportHelper.filterLogs(sampleLogs, null, SecurityTimeFilter.ALL, now).size)
        assertEquals(1, SecurityAuditExportHelper.filterLogs(sampleLogs, null, SecurityTimeFilter.LAST_1H, now).size)
        assertEquals(2, SecurityAuditExportHelper.filterLogs(sampleLogs, null, SecurityTimeFilter.LAST_24H, now).size)
        assertEquals(2, SecurityAuditExportHelper.filterLogs(sampleLogs, null, SecurityTimeFilter.TODAY, now).size)

        val spoofToday = SecurityAuditExportHelper.filterLogs(
            sampleLogs, "CROSS_LAYER_SPOOF", SecurityTimeFilter.TODAY, now
        )
        assertEquals(1, spoofToday.size)
        assertEquals("sim_02", spoofToday.first().logId)
    }

    @Test
    fun exportsValidCsvWithEscaping() {
        val csv = SecurityAuditExportHelper.toCsv(sampleLogs)
        val lines = csv.trim().lines()
        assertEquals(4, lines.size)
        assertEquals("log_id,attack_type,room_id,source_id,action_taken,timestamp,reason", lines[0])
        assertTrue(lines[1].contains("\"Duplicate nonce (n_9f8a12c4), replayed\""))
        assertTrue(lines[2].contains("\"Fake \"\"fall\"\" alert rejected\""))
    }
}
