package com.example.safeward.network

/**
 * Server / broker connection settings.
 *
 * Week 1: [Mode.MOCK] reads assets/mock_data.json.
 * Week 2+: switch to [Mode.LIVE] once the backend team shares the broker address
 * and CA certificate.
 */
data class ServerConfig(
    val mode: Mode = Mode.MOCK,
    val brokerHost: String = "broker.safeward.local",   // TODO: real broker host from backend team
    val brokerPort: Int = 8883,                         // MQTT over TLS
    val useTls: Boolean = true,
    val clientIdPrefix: String = "safeward-android-",
    val keepAliveSeconds: Int = 30,
    /** Messages older than this are rejected (anti-replay). */
    val maxMessageAgeSeconds: Long = 120
) {
    enum class Mode { MOCK, LIVE }

    val brokerUri: String
        get() = "${if (useTls) "ssl" else "tcp"}://$brokerHost:$brokerPort"

    companion object {
        val DEFAULT = ServerConfig()
    }
}

/** Unified Week-2 MQTT topic contract shared across Android & Networking teams. */
object Topics {
    const val ROOM_TELEMETRY = "safeward/rooms/+/telemetry"     // + = room_id
    const val CSI_STREAM = "safeward/rooms/+/csi_stream"        // + = room_id
    const val ROOM_SOS = "safeward/rooms/+/sos"                 // + = room_id
    const val DEVICE_STATUS = "safeward/devices/+/status"
    const val SECURITY_AUDIT = "safeward/security/audit"

    // Legacy aliases kept so existing Week-1 references continue to compile cleanly.
    const val FALL_ALERTS = ROOM_SOS
    const val SECURITY_LOG = SECURITY_AUDIT

    fun roomTelemetry(roomId: String) = "safeward/rooms/$roomId/telemetry"
    fun roomCsiStream(roomId: String) = "safeward/rooms/$roomId/csi_stream"
    fun roomSos(roomId: String) = "safeward/rooms/$roomId/sos"
}
