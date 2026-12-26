package com.example.safeward.network

import com.example.safeward.model.RoomTelemetry

/**
 * Analyzes incoming room & wristband sensor readings on the Android side so the
 * ESP32 hardware only needs to read sensors and publish raw telemetry over MQTT.
 */
object VitalsRiskAnalyzer {

    const val MIN_SAFE_HR_BPM = 50
    const val MAX_SAFE_HR_BPM = 120
    const val MIN_SAFE_SPO2_PERCENT = 92
    const val MAX_SAFE_TEMP_C = 38.5
    const val MIN_SAFE_TEMP_C = 35.0

    data class Assessment(
        val isCritical: Boolean,
        val reasons: List<String>
    ) {
        fun summaryFor(room: RoomTelemetry): String =
            "Room ${room.roomId} — ${room.patientName}: ${reasons.joinToString(" • ")}"
    }

    fun evaluate(room: RoomTelemetry): Assessment {
        val reasons = mutableListOf<String>()

        if (room.fallDetected || room.csiStatus.equals("FALL_DETECTED", ignoreCase = true)) {
            val pct = (room.fallConfidence * 100).toInt().coerceIn(0, 100)
            reasons += "Fall detected ($pct%)"
        }
        if (room.heartRateBpm in 1 until MIN_SAFE_HR_BPM) {
            reasons += "Low Heart Rate (${room.heartRateBpm} bpm)"
        } else if (room.heartRateBpm > MAX_SAFE_HR_BPM) {
            reasons += "High Heart Rate (${room.heartRateBpm} bpm)"
        }
        if (room.spo2Percent in 1 until MIN_SAFE_SPO2_PERCENT) {
            reasons += "Low SpO2 (${room.spo2Percent}%)"
        }
        if (room.temperatureC >= MAX_SAFE_TEMP_C) {
            reasons += "High Fever (${room.temperatureC}°C)"
        } else if (room.temperatureC in 1.0..MIN_SAFE_TEMP_C) {
            reasons += "Low Temperature (${room.temperatureC}°C)"
        }

        return Assessment(isCritical = reasons.isNotEmpty(), reasons = reasons)
    }
}
