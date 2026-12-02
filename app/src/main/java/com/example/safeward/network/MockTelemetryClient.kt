package com.example.safeward.network

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.example.safeward.data.MockDataRepository
import com.example.safeward.model.CsiStreamSample
import com.example.safeward.model.RoomTelemetry
import com.example.safeward.model.SosAlert
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * Week-1/2 MOCK implementation of [TelemetryClient]:
 * Replays `assets/mock_data.json` through [MessageValidator], demonstrates replay rejection,
 * and continuously streams simulated `csi_stream` samples (`safeward/rooms/+/csi_stream`)
 * until [disconnect] is called.
 */
class MockTelemetryClient(
    context: Context,
    private val config: ServerConfig = ServerConfig.DEFAULT,
    private val simulatedDelayMs: Long = 400L,
    private val csiIntervalMs: Long = 1000L
) : TelemetryClient {

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()

    @Volatile
    override var state: ConnectionState = ConnectionState.DISCONNECTED
        private set

    @Volatile
    private var listener: TelemetryClient.Listener? = null

    @Volatile
    private var stopped = false

    @Volatile
    private var activeValidator: MessageValidator? = null

    override fun connect(listener: TelemetryClient.Listener) {
        this.listener = listener
        this.stopped = false
        setState(ConnectionState.CONNECTING, "Loading mock_data.json…")

        executor.execute {
            try {
                val data = MockDataRepository.load(appContext)
                // Mock data has fixed timestamps, so anchor the validator clock to last_updated.
                val mockNow = MessageValidator.parseTimestamp(data.lastUpdated)
                    ?: System.currentTimeMillis()
                val validator = MessageValidator(config.maxMessageAgeSeconds, { mockNow })
                activeValidator = validator

                pause(simulatedDelayMs)
                if (stopped) return@execute
                setState(ConnectionState.CONNECTED, "Mock broker (data v${data.version})")

                data.devices.forEach { device -> post { it.onDeviceStatus(device) } }

                data.rooms.forEach { room ->
                    pause(simulatedDelayMs)
                    if (stopped) return@execute
                    deliverRoom(validator, room)
                }

                data.securityLogs.forEach { log -> post { it.onSecurityEvent(log) } }

                // Replay simulation: an attacker re-sends a captured packet.
                data.rooms.firstOrNull()?.let { captured ->
                    pause(simulatedDelayMs)
                    if (stopped) return@execute
                    deliverRoom(validator, captured)
                }

                // Continuous mock CSI stream (mirrors `safeward/rooms/+/csi_stream` in LIVE mode).
                var tick = 0
                while (!stopped && !Thread.currentThread().isInterrupted) {
                    val currentRooms = MockDataRepository.getRooms(appContext)
                    for (room in currentRooms) {
                        if (stopped) break
                        val sample = buildMockCsiSample(room, tick, data.lastUpdated)
                        deliverCsiSample(validator, sample)
                    }
                    tick++
                    pause(csiIntervalMs)
                }
            } catch (_: InterruptedException) {
                // Expected when disconnect() interrupts the sleep loop.
            } catch (e: Exception) {
                if (!stopped) {
                    setState(ConnectionState.ERROR, "Failed to read mock data: ${e.message}")
                }
            }
        }
    }

    override fun publishSos(alert: SosAlert) {
        val validator = activeValidator ?: MessageValidator(config.maxMessageAgeSeconds)
        when (val result = validator.validate(alert.nonce, alert.timestamp)) {
            is MessageValidator.Result.Accepted -> post { it.onSosAlert(alert) }
            is MessageValidator.Result.Rejected ->
                post { it.onMessageRejected(alert.roomId, "${result.attackType}: ${result.reason}") }
        }
    }

    private fun deliverRoom(validator: MessageValidator, room: RoomTelemetry) {
        when (val result = validator.validate(room.nonce, room.timestamp)) {
            is MessageValidator.Result.Accepted -> post { it.onRoomTelemetry(room) }
            is MessageValidator.Result.Rejected ->
                post { it.onMessageRejected(room.roomId, "${result.attackType}: ${result.reason}") }
        }
    }

    private fun deliverCsiSample(validator: MessageValidator, sample: CsiStreamSample) {
        when (val result = validator.validate(sample.nonce, sample.timestamp)) {
            is MessageValidator.Result.Accepted -> post { it.onCsiStream(sample) }
            is MessageValidator.Result.Rejected ->
                post { it.onMessageRejected(sample.roomId, "${result.attackType}: ${result.reason}") }
        }
    }

    private fun buildMockCsiSample(
        room: RoomTelemetry,
        tick: Int,
        fallbackTimestamp: String
    ): CsiStreamSample {
        val wave = abs(sin((tick + room.roomId.hashCode()) * PI / 6.0))
        val (amp, variance) = when {
            room.fallDetected || room.csiStatus.equals("FALL_DETECTED", ignoreCase = true) ->
                (0.84 + 0.14 * wave) to (0.58 + 0.24 * wave)
            room.csiStatus.equals("MOVEMENT", ignoreCase = true) ->
                (0.46 + 0.22 * wave) to (0.20 + 0.16 * wave)
            room.csiStatus.equals("OFFLINE", ignoreCase = true) ->
                0.0 to 0.0
            else ->
                (0.16 + 0.12 * wave) to (0.03 + 0.05 * wave)
        }
        val ts = fallbackTimestamp.ifBlank {
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).format(Date())
        }
        return CsiStreamSample(
            roomId = room.roomId,
            amplitude = (amp * 100).toInt() / 100.0,
            variance = (variance * 100).toInt() / 100.0,
            csiStatus = room.csiStatus,
            timestamp = ts,
            nonce = "n_csi_${room.roomId}_$tick"
        )
    }

    override fun disconnect() {
        stopped = true
        listener = null
        state = ConnectionState.DISCONNECTED
        executor.shutdownNow()
    }

    private fun pause(ms: Long) {
        if (ms > 0) Thread.sleep(ms)
    }

    private fun setState(newState: ConnectionState, message: String?) {
        state = newState
        post { it.onStateChanged(newState, message) }
    }

    private fun post(action: (TelemetryClient.Listener) -> Unit) {
        mainHandler.post { listener?.let(action) }
    }
}
