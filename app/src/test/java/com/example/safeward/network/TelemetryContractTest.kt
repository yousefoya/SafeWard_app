package com.example.safeward.network

import com.example.safeward.model.CsiStreamSample
import com.example.safeward.model.SosAlert
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TelemetryContractTest {

    @Test
    fun validatesCsiStreamSamplesAndRejectsReplays() {
        val sample = CsiStreamSample(
            roomId = "101",
            amplitude = 0.84,
            variance = 0.62,
            csiStatus = "FALL_DETECTED",
            timestamp = "2026-12-02T17:10:00+03:00",
            nonce = "n_csi_84a19f"
        )

        val now = MessageValidator.parseTimestamp("2026-12-02T17:10:15+03:00")!!
        val validator = MessageValidator(maxAgeSeconds = 120, clock = { now })

        assertTrue(validator.validate(sample.nonce, sample.timestamp) is MessageValidator.Result.Accepted)
        val replay = validator.validate(sample.nonce, sample.timestamp)
        assertTrue(replay is MessageValidator.Result.Rejected && replay.attackType == "REPLAY_ATTACK")
    }

    @Test
    fun validatesSosAlertAndMatchesUnifiedMqttTopics() {
        val alert = SosAlert(
            roomId = "102",
            patientName = "Fatima Al-Zahrani",
            source = "PATIENT_APP",
            message = "Manual SOS triggered by patient",
            timestamp = "2026-12-02T17:10:05+03:00",
            nonce = "n_sos_31c7b2"
        )

        val now = MessageValidator.parseTimestamp("2026-12-02T17:10:10+03:00")!!
        val validator = MessageValidator(maxAgeSeconds = 120, clock = { now })
        assertTrue(validator.validate(alert.nonce, alert.timestamp) is MessageValidator.Result.Accepted)

        assertEquals("safeward/rooms/102/sos", Topics.roomSos(alert.roomId))
        assertEquals("safeward/rooms/102/csi_stream", Topics.roomCsiStream(alert.roomId))
        assertEquals("safeward/rooms/102/telemetry", Topics.roomTelemetry(alert.roomId))
        assertEquals(ServerConfig.Mode.MOCK, ServerConfig.DEFAULT.mode)
        assertEquals("ssl://broker.safeward.local:8883", ServerConfig.DEFAULT.brokerUri)
    }
}
