package com.example.safeward.ui.security

import com.example.safeward.model.SecurityLog
import com.example.safeward.network.MessageValidator
import java.text.ParseException
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

enum class SecurityTimeFilter {
    ALL,
    LAST_1H,
    LAST_24H,
    TODAY
}

/**
 * Pure-Kotlin filtering and RFC-4180 CSV serialization for Security Audit Logs.
 */
object SecurityAuditExportHelper {

    private const val ONE_HOUR_MS = 60 * 60 * 1000L
    private const val ONE_DAY_MS = 24 * ONE_HOUR_MS

    fun filterLogs(
        logs: List<SecurityLog>,
        attackType: String?,
        timeFilter: SecurityTimeFilter,
        nowMillis: Long = System.currentTimeMillis()
    ): List<SecurityLog> {
        return logs.filter { log ->
            val matchesType = attackType == null || log.attackType == attackType
            val matchesTime = matchesTimeFilter(log.timestamp, timeFilter, nowMillis)
            matchesType && matchesTime
        }
    }

    fun matchesTimeFilter(
        timestamp: String,
        filter: SecurityTimeFilter,
        nowMillis: Long = System.currentTimeMillis()
    ): Boolean {
        if (filter == SecurityTimeFilter.ALL) return true
        val eventMillis = parseFlexibleTimestamp(timestamp) ?: return false
        return when (filter) {
            SecurityTimeFilter.ALL -> true
            SecurityTimeFilter.LAST_1H -> (nowMillis - eventMillis) in 0..ONE_HOUR_MS
            SecurityTimeFilter.LAST_24H -> (nowMillis - eventMillis) in 0..ONE_DAY_MS
            SecurityTimeFilter.TODAY -> isSameDay(eventMillis, nowMillis)
        }
    }

    fun toCsv(logs: List<SecurityLog>): String {
        val sb = StringBuilder()
        sb.appendLine("log_id,attack_type,room_id,source_id,action_taken,timestamp,reason")
        for (log in logs) {
            sb.append(csvField(log.logId)).append(',')
            sb.append(csvField(log.attackType)).append(',')
            sb.append(csvField(log.roomId)).append(',')
            sb.append(csvField(log.sourceId)).append(',')
            sb.append(csvField(log.actionTaken)).append(',')
            sb.append(csvField(log.timestamp)).append(',')
            sb.append(csvField(log.reason)).append('\n')
        }
        return sb.toString()
    }

    internal fun parseFlexibleTimestamp(raw: String): Long? {
        MessageValidator.parseTimestamp(raw)?.let { return it }
        return try {
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).parse(raw)?.time
        } catch (_: ParseException) {
            null
        }
    }

    private fun isSameDay(firstMillis: Long, secondMillis: Long): Boolean {
        val c1 = Calendar.getInstance().apply { time = Date(firstMillis) }
        val c2 = Calendar.getInstance().apply { time = Date(secondMillis) }
        return c1.get(Calendar.YEAR) == c2.get(Calendar.YEAR) &&
            c1.get(Calendar.DAY_OF_YEAR) == c2.get(Calendar.DAY_OF_YEAR)
    }

    private fun csvField(value: String): String {
        val needsQuoting = value.contains(',') || value.contains('"') ||
            value.contains('\n') || value.contains('\r')
        return if (needsQuoting) {
            "\"${value.replace("\"", "\"\"")}\""
        } else {
            value
        }
    }
}
