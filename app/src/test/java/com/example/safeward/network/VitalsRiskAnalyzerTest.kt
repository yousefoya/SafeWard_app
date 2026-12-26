package com.example.safeward.network

import com.example.safeward.model.RoomTelemetry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VitalsRiskAnalyzerTest {

    private fun roomWith(age: Int, hr: Int = 76, spo2: Int = 98, temp: Double = 36.8, fall: Boolean = false) =
        RoomTelemetry(
            roomId = "101",
            patientName = "Test Patient",
            age = age,
            csiStatus = if (fall) "FALL_DETECTED" else "NORMAL",
            fallDetected = fall,
            fallConfidence = if (fall) 0.94 else 0.04,
            heartRateBpm = hr,
            spo2Percent = spo2,
            temperatureC = temp,
            breathingRpm = 16,
            timestamp = "2026-12-26T19:25:00+03:00",
            nonce = "n_age_test"
        )

    @Test
    fun seniorHasStricterHeartRateAndFeverThresholdsThanAdult() {
        // 115 bpm is normal/tolerable for a 30-year-old adult (limit 120), but critical for a 75-year-old senior (limit 110).
        val adult = VitalsRiskAnalyzer.evaluate(roomWith(age = 30, hr = 115))
        val senior = VitalsRiskAnalyzer.evaluate(roomWith(age = 75, hr = 115))

        assertEquals("Adult", adult.ageGroup)
        assertFalse(adult.isCritical)

        assertEquals("Senior 65+", senior.ageGroup)
        assertTrue(senior.isCritical)
        assertTrue(senior.reasons.any { it.contains("High HR 115") })

        // 38.2°C fever triggers alert for Senior (≥38.0°C) but not yet critical for Adult (≥38.5°C).
        assertFalse(VitalsRiskAnalyzer.evaluate(roomWith(age = 30, temp = 38.2)).isCritical)
        assertTrue(VitalsRiskAnalyzer.evaluate(roomWith(age = 75, temp = 38.2)).isCritical)
    }

    @Test
    fun childAllowsHigherHeartRateThanAdult() {
        // 130 bpm is within safe range for an 8-year-old child (limit 145), but critical for an adult (limit 120).
        val child = VitalsRiskAnalyzer.evaluate(roomWith(age = 8, hr = 130))
        val adult = VitalsRiskAnalyzer.evaluate(roomWith(age = 35, hr = 130))

        assertEquals("Child", child.ageGroup)
        assertFalse(child.isCritical)
        assertTrue(adult.isCritical)
    }

    @Test
    fun detectsFallAndLowSpo2() {
        assertTrue(VitalsRiskAnalyzer.evaluate(roomWith(age = 72, fall = true)).isCritical)
        assertTrue(VitalsRiskAnalyzer.evaluate(roomWith(age = 72, spo2 = 91)).isCritical)
    }
}
