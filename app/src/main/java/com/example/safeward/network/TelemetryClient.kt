package com.example.safeward.network

import com.example.safeward.model.CsiStreamSample
import com.example.safeward.model.Device
import com.example.safeward.model.RoomTelemetry
import com.example.safeward.model.SecurityLog
import com.example.safeward.model.SosAlert

/**
 * Single entry point the UI uses to receive live data.
 * Implementations: [MockTelemetryClient] (Week 1) and [MqttTelemetryClient] (Week 2+).
 * The UI must not care which one is active.
 */
interface TelemetryClient {

    val state: ConnectionState

    /** Starts the connection. Callbacks are delivered on the main thread. */
    fun connect(listener: Listener)

    fun disconnect()

    /** Publishes a manual patient SOS alert to `safeward/rooms/{roomId}/sos`. */
    fun publishSos(alert: SosAlert) {}

    interface Listener {
        fun onStateChanged(state: ConnectionState, message: String? = null) {}
        fun onRoomTelemetry(room: RoomTelemetry) {}
        fun onCsiStream(sample: CsiStreamSample) {}
        fun onSosAlert(alert: SosAlert) {}
        fun onDeviceStatus(device: Device) {}
        fun onSecurityEvent(log: SecurityLog) {}
        /** A message was dropped by [MessageValidator] (e.g. replay attempt). */
        fun onMessageRejected(roomId: String, reason: String) {}
    }
}

enum class ConnectionState { DISCONNECTED, CONNECTING, CONNECTED, ERROR }
