package com.example.safeward.ui.patient

import android.content.ContentValues
import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.example.safeward.model.Device
import com.example.safeward.model.RoomTelemetry
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Zero-dependency CSV & PDF report exporter for SafeWard (Qasem Shqair).
 * Saves reports to Downloads on Android 10+ (MediaStore) or app-specific Documents on older versions.
 */
object ReportExporter {

    private fun timestamp(): String =
        SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())

    private fun humanTime(): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())

    // ---- Room / CSI / Vitals Reports ---------------------------------------

    fun exportRoomReportCsv(
        context: Context,
        room: RoomTelemetry,
        csiAmplitude: Float,
        csiVariance: Float,
        fallThreshold: Float
    ): Result<String> {
        val filename = "SafeWard_Room${room.roomId}_${timestamp()}.csv"
        val csv = buildString {
            appendLine("GeneratedAt,RoomId,PatientName,Age,CSIStatus,FallDetected,FallConfidence,HeartRateBpm,SpO2Percent,TempC,BreathingRpm,CSIAmplitude,CSIVariance,FallThreshold,Timestamp")
            appendLine(
                listOf(
                    humanTime(),
                    room.roomId,
                    escapeCsv(room.patientName),
                    room.age,
                    room.csiStatus,
                    room.fallDetected,
                    String.format(Locale.US, "%.2f", room.fallConfidence),
                    room.heartRateBpm,
                    room.spo2Percent,
                    String.format(Locale.US, "%.1f", room.temperatureC),
                    room.breathingRpm,
                    String.format(Locale.US, "%.3f", csiAmplitude),
                    String.format(Locale.US, "%.3f", csiVariance),
                    String.format(Locale.US, "%.2f", fallThreshold),
                    room.timestamp
                ).joinToString(",")
            )
        }
        return saveText(context, filename, "text/csv", csv)
    }

    fun exportRoomReportPdf(
        context: Context,
        room: RoomTelemetry,
        csiAmplitude: Float,
        csiVariance: Float,
        fallThreshold: Float
    ): Result<String> {
        val filename = "SafeWard_Room${room.roomId}_${timestamp()}.pdf"
        val lines = listOf(
            "SafeWard — Patient & Wi-Fi CSI Report",
            "Generated: ${humanTime()}",
            "------------------------------------------------",
            "Room ID: ${room.roomId}",
            "Patient Name: ${room.patientName} (Age: ${room.age})",
            "CSI Status: ${room.csiStatus}",
            "Fall Detected: ${if (room.fallDetected) "YES" else "NO"}",
            "Fall Confidence: ${(room.fallConfidence * 100).toInt()}%",
            "",
            "Vital Signs:",
            "  • Heart Rate: ${room.heartRateBpm} bpm",
            "  • Blood Oxygen (SpO2): ${room.spo2Percent} %",
            "  • Body Temperature: ${String.format(Locale.US, "%.1f", room.temperatureC)} °C",
            "  • Breathing Rate: ${room.breathingRpm} rpm",
            "",
            "Wi-Fi CSI Metrics:",
            "  • Latest Amplitude: ${String.format(Locale.US, "%.3f", csiAmplitude)}",
            "  • Latest Variance: ${String.format(Locale.US, "%.3f", csiVariance)}",
            "  • Fall Threshold: ${String.format(Locale.US, "%.2f", fallThreshold)}",
            "",
            "Last Reading Timestamp: ${room.timestamp}"
        )
        return savePdf(context, filename, "SafeWard Patient Report", lines)
    }

    // ---- Devices (ESP32-C3 & ESP32-S3) Reports -----------------------------

    fun exportDevicesCsv(context: Context, devices: List<Device>): Result<String> {
        val filename = "SafeWard_Devices_${timestamp()}.csv"
        val csv = buildString {
            appendLine("GeneratedAt,DeviceId,NodeModel,RoomId,Type,Status,RSSI_dBm,TLSVerified,LastSeen")
            val now = humanTime()
            devices.forEach { d ->
                val model = resolveNodeModel(d)
                appendLine(
                    listOf(
                        now,
                        escapeCsv(d.deviceId),
                        model,
                        d.roomId,
                        escapeCsv(d.type),
                        d.status,
                        d.rssiDbm,
                        d.tlsVerified,
                        d.lastSeen
                    ).joinToString(",")
                )
            }
        }
        return saveText(context, filename, "text/csv", csv)
    }

    fun exportDevicesPdf(context: Context, devices: List<Device>): Result<String> {
        val filename = "SafeWard_Devices_${timestamp()}.pdf"
        val lines = mutableListOf(
            "SafeWard — ESP32-C3 & ESP32-S3 Devices Report",
            "Generated: ${humanTime()}",
            "Total Nodes: ${devices.size}  |  Online: ${devices.count { it.status.equals("ONLINE", true) }}  |  TLS OK: ${devices.count { it.tlsVerified }}",
            "------------------------------------------------"
        )
        devices.forEach { d ->
            val model = resolveNodeModel(d)
            lines.add("• ${d.deviceId} [$model] — Room ${d.roomId}")
            lines.add("    Type: ${d.type} | Status: ${d.status} | RSSI: ${d.rssiDbm} dBm | TLS: ${if (d.tlsVerified) "OK" else "FAIL"}")
        }
        return savePdf(context, filename, "SafeWard Devices Report", lines)
    }

    fun resolveNodeModel(device: Device): String {
        val combined = "${device.deviceId} ${device.type}".uppercase(Locale.US)
        return when {
            combined.contains("S3") -> "ESP32-S3"
            combined.contains("C3") -> "ESP32-C3"
            combined.contains("CSI") -> "ESP32-S3"
            combined.contains("MED") || combined.contains("MAX30102") || combined.contains("TEMP") -> "ESP32-C3"
            else -> "ESP32-S3"
        }
    }

    private fun escapeCsv(value: String): String {
        val clean = value.replace("\"", "\"\"")
        return if (clean.contains(',') || clean.contains('"') || clean.contains('\n')) "\"$clean\"" else clean
    }

    private fun saveText(context: Context, filename: String, mimeType: String, content: String): Result<String> =
        saveWithStream(context, filename, mimeType) { out ->
            out.write(content.toByteArray(Charsets.UTF_8))
        }

    private fun savePdf(context: Context, filename: String, title: String, lines: List<String>): Result<String> =
        saveWithStream(context, filename, "application/pdf") { out ->
            val doc = PdfDocument()
            val pageInfo = PdfDocument.PageInfo.Builder(595, 842, 1).create()
            val page = doc.startPage(pageInfo)
            val canvas = page.canvas

            val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#2D343E")
                textSize = 18f
                isFakeBoldText = true
            }
            val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#2D343E")
                textSize = 12f
            }

            var y = 56f
            canvas.drawText(title, 40f, y, titlePaint)
            y += 28f

            for (line in lines) {
                if (y > 800f) break
                canvas.drawText(line, 40f, y, bodyPaint)
                y += 20f
            }

            doc.finishPage(page)
            doc.writeTo(out)
            doc.close()
        }

    private fun saveWithStream(
        context: Context,
        filename: String,
        mimeType: String,
        writer: (OutputStream) -> Unit
    ): Result<String> = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, filename)
                put(MediaStore.Downloads.MIME_TYPE, mimeType)
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/SafeWard")
            }
            val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: error("Could not create Downloads entry")
            context.contentResolver.openOutputStream(uri)?.use(writer)
                ?: error("Could not open output stream")
            "Downloads/SafeWard/$filename"
        } else {
            val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS), "SafeWard")
            if (!dir.exists()) dir.mkdirs()
            val file = File(dir, filename)
            FileOutputStream(file).use(writer)
            file.absolutePath
        }
    }
}
