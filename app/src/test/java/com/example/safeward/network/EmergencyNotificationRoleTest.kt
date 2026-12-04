package com.example.safeward.network

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EmergencyNotificationRoleTest {

    @Test
    fun onlyDoctorAndNurseReceiveEmergencyNotifications() {
        assertTrue(MqttForegroundService.shouldReceiveEmergencyNotifications("Doctor"))
        assertTrue(MqttForegroundService.shouldReceiveEmergencyNotifications("Nurse"))
        assertTrue(MqttForegroundService.shouldReceiveEmergencyNotifications("doctor"))
        assertTrue(MqttForegroundService.shouldReceiveEmergencyNotifications("NURSE"))

        assertFalse(MqttForegroundService.shouldReceiveEmergencyNotifications("Patient"))
        assertFalse(MqttForegroundService.shouldReceiveEmergencyNotifications("Family"))
        assertFalse(MqttForegroundService.shouldReceiveEmergencyNotifications("Security"))
        assertFalse(MqttForegroundService.shouldReceiveEmergencyNotifications(null))
        assertFalse(MqttForegroundService.shouldReceiveEmergencyNotifications(""))
    }
}
