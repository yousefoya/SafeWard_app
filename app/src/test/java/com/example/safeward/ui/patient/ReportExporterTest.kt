package com.example.safeward.ui.patient

import com.example.safeward.model.Device
import org.junit.Assert.assertEquals
import org.junit.Test

class ReportExporterTest {

    @Test
    fun resolvesEsp32S3AndEsp32C3ModelsFromDeviceIdAndType() {
        val s3Explicit = Device("ESP32_S3_CSI_104", "104", "Wi-Fi CSI Node", "ONLINE", -49, true, "")
        val c3Explicit = Device("ESP32_C3_MED_104", "104", "MAX30102 + Temp", "ONLINE", -51, true, "")
        val s3Legacy = Device("ESP32_CSI_101", "101", "Wi-Fi CSI Node", "ONLINE", -48, true, "")
        val c3Legacy = Device("ESP32_MED_101", "101", "MAX30102 + Temp", "ONLINE", -52, true, "")

        assertEquals("ESP32-S3", ReportExporter.resolveNodeModel(s3Explicit))
        assertEquals("ESP32-C3", ReportExporter.resolveNodeModel(c3Explicit))
        assertEquals("ESP32-S3", ReportExporter.resolveNodeModel(s3Legacy))
        assertEquals("ESP32-C3", ReportExporter.resolveNodeModel(c3Legacy))
    }
}
