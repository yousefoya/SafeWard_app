package com.example.safeward.network

import com.example.safeward.model.RoomTelemetry

/**
 * Age-aware clinical vitals & fall risk analyzer on the Android side.
 *
 * Adjusts danger thresholds based on the patient's [RoomTelemetry.age]
 * (Child <12, Adolescent 12–17, Adult 18–64, Senior 65+) so the ESP32 wristband
 * only needs to read raw sensors and publish over MQTT.
 */
object VitalsRiskAnalyzer {

    data class AgeThresholds(
        val groupLabel: String,
        val minSafeHrBpm: Int,
        val maxSafeHrBpm: Int,
        val minSafeSpo2Percent: Int,
        val maxSafeTempC: Double,
        val minSafeTempC: Double
    )

    data class Assessment(
        val isCritical: Boolean,
        val ageGroup: String,
        val reasons: List<String>
    ) {
        fun summaryFor(room: RoomTelemetry): String =
            "Room ${room.roomId} — ${room.patientName} (${room.age}y, $ageGroup): ${reasons.joinToString(" • ")}"
    }

    /** Returns clinically tailored alert thresholds for the patient's age. */
    fun thresholdsForAge(age: Int): AgeThresholds = when {
        age in 1..11 -> AgeThresholds(
            groupLabel = "Child",
            minSafeHrBpm = 65,
            maxSafeHrBpm = 145,
            minSafeSpo2Percent = 92,
            maxSafeTempC = 38.5,
            minSafeTempC = 35.5
        )
        age in 12..17 -> AgeThresholds(
            groupLabel = "Adolescent",
            minSafeHrBpm = 55,
            maxSafeHrBpm = 130,
            minSafeSpo2Percent = 92,
            maxSafeTempC = 38.5,
            minSafeTempC = 35.2
        )
        age >= 65 -> AgeThresholds(
            groupLabel = "Senior 65+",
            minSafeHrBpm = 50,
            maxSafeHrBpm = 110,
            minSafeSpo2Percent = 93,
            maxSafeTempC = 38.0,
            minSafeTempC = 35.2
        )
        else -> AgeThresholds(
            groupLabel = "Adult",
            minSafeHrBpm = 50,
            maxSafeHrBpm = 120,
            minSafeSpo2Percent = 92,
            maxSafeTempC = 38.5,
            minSafeTempC = 35.0
        )
    }

    fun evaluate(room: RoomTelemetry): Assessment {
        val limits = thresholdsForAge(room.age)
        val reasons = mutableListOf<String>()

        if (room.fallDetected || room.csiStatus.equals("FALL_DETECTED", ignoreCase = true)) {
            val pct = (room.fallConfidence * 100).toInt().coerceIn(0, 100)
            reasons += "Fall detected ($pct%)"
        }
        if (room.heartRateBpm in 1 until limits.minSafeHrBpm) {
            reasons += "Low HR ${room.heartRateBpm} bpm (<${limits.minSafeHrBpm})"
        } else if (room.heartRateBpm > limits.maxSafeHrBpm) {
            reasons += "High HR ${room.heartRateBpm} bpm (>${limits.maxSafeHrBpm})"
        }
        if (room.spo2Percent in 1 until limits.minSafeSpo2Percent) {
            reasons += "Low SpO2 ${room.spo2Percent}% (<${limits.minSafeSpo2Percent}%)"
        }
        if (room.temperatureC >= limits.maxSafeTempC) {
            reasons += "High Fever ${room.temperatureC}°C (≥${limits.maxSafeTempC}°C)"
        } else if (room.temperatureC in 1.0..limits.minSafeTempC) {
            reasons += "Low Temp ${room.temperatureC}°C (≤${limits.minSafeTempC}°C)"
        }

        return Assessment(
            isCritical = reasons.isNotEmpty(),
            ageGroup = limits.groupLabel,
            reasons = reasons
        )
    }
}
