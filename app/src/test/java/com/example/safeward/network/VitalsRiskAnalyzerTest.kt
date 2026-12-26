package com.example.safeward.network

import com.example.safeward.model.RoomTelemetry
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VitalsRiskAnalyzerTest {

    private fun normalRoom() = RoomTelemetry(
        roomId = "101",
        patientName = "Ahmad Al-Masri",
        age = 72,
        csiStatus = "NORMAL",
        fallDetected = false,
        fallConfidence = 0.04,
        heartRateBpm = 76,
        spo2Percent = 98,
        temperatureC = 36.8,
        breathingRpm = 16,
        timestamp = "2026-12-26T19:10:00+03:00",
        nonce = "n_test_01"
    )

    @Test
    fun normalVitalsAreNotCritical() {
        val result = VitalsRiskAnalyzer.evaluate(normalRoom())
        assertFalse(result.isCritical)
        assertTrue(result.reasons.isEmpty())
    }

    @Test
    fun detectsDangerousVitalsWithoutFall() {
        val highHr = VitalsRiskAnalyzer.evaluate(normalRoom().copy(heartRateBpm = 135))
        assertTrue(highHr.isCritical)
        assertTrue(highHr.reasons.any { it.contains("High Heart Rate") })

        val lowSpo2 = VitalsRiskAnalyzer.evaluate(normalRoom().copy(spo2Percent = 88))
        assertTrue(lowSpo2.isCritical)
        assertTrue(lowSpo2.reasons.any { it.contains("Low SpO2") })

        val fever = VitalsRiskAnalyzer.evaluate(normalRoom().copy(temperatureC = 39.2))
        assertTrue(fever.isCritical)
        assertTrue(fever.reasons.any { it.contains("High Fever") })
    }

    @Test
    fun detectsFallEvenWhenVitalsAreNormal() {
        val fall = VitalsRiskAnalyzer.evaluate(normalRoom().copy(fallDetected = true, fallConfidence = 0.94))
        assertTrue(fall.isCritical)
        assertTrue(fall.reasons.any { it.contains("Fall detected") })
    }
}
