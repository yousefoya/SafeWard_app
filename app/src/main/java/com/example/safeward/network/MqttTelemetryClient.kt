package com.example.safeward.network

import android.content.Context
import com.example.safeward.data.MockDataRepository
import com.example.safeward.model.SecurityLog
import com.example.safeward.model.SosAlert
import org.eclipse.paho.client.mqttv3.IMqttDeliveryToken
import org.eclipse.paho.client.mqttv3.MqttCallback
import org.eclipse.paho.client.mqttv3.MqttClient
import org.eclipse.paho.client.mqttv3.MqttConnectOptions
import org.eclipse.paho.client.mqttv3.MqttMessage
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence
import org.json.JSONObject
import java.net.InetAddress
import java.net.Socket
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory
import kotlin.math.min

/**
 * Live MQTT-over-TLS implementation of [TelemetryClient] backed by Eclipse Paho.
 *
 * - Enforces TLS 1.2+ with hostname verification and optional bundled CA (`res/raw/safeward_ca.crt`).
 * - Subscribes with QoS 1 to all unified [Topics].
 * - Passes incoming telemetry, CSI stream, and SOS frames through [MessageValidator].
 * - Automatically reconnects with exponential back-off (2s -> 60s max).
 */
class MqttTelemetryClient(
    context: Context,
    private val config: ServerConfig = ServerConfig.DEFAULT
) : TelemetryClient {

    private val appContext = context.applicationContext
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val executor: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor()
    private val validator = MessageValidator(config.maxMessageAgeSeconds)

    @Volatile
    override var state: ConnectionState = ConnectionState.DISCONNECTED
        private set

    @Volatile
    private var listener: TelemetryClient.Listener? = null

    @Volatile
    private var stopped = false

    @Volatile
    private var mqttClient: MqttClient? = null

    @Volatile
    private var reconnectFuture: ScheduledFuture<*>? = null

    private var reconnectAttempt = 0

    override fun connect(listener: TelemetryClient.Listener) {
        this.listener = listener
        this.stopped = false
        this.reconnectAttempt = 0
        reconnectFuture?.cancel(false)
        scheduleConnect(delaySeconds = 0L)
    }

    override fun disconnect() {
        stopped = true
        listener = null
        reconnectFuture?.cancel(true)
        reconnectFuture = null
        val clientToClose = mqttClient
        mqttClient = null
        state = ConnectionState.DISCONNECTED
        executor.execute {
            try {
                if (clientToClose?.isConnected == true) {
                    clientToClose.disconnectForcibly(500L, 500L)
                }
                clientToClose?.close()
            } catch (_: Exception) {
            }
        }
    }

    override fun publishSos(alert: SosAlert) {
        executor.execute {
            val client = mqttClient
            if (client == null || !client.isConnected) {
                post {
                    it.onMessageRejected(alert.roomId, "PUBLISH_FAILED: MQTT broker not connected")
                }
                return@execute
            }
            try {
                val payload = MockDataRepository.serializeSosAlert(alert).toByteArray(Charsets.UTF_8)
                val msg = MqttMessage(payload).apply {
                    qos = QOS_AT_LEAST_ONCE
                    isRetained = false
                }
                client.publish(Topics.roomSos(alert.roomId), msg)
                post { it.onSosAlert(alert) }
            } catch (e: Exception) {
                post {
                    it.onMessageRejected(alert.roomId, "PUBLISH_FAILED: ${e.message}")
                }
            }
        }
    }

    private fun scheduleConnect(delaySeconds: Long) {
        if (stopped) return
        reconnectFuture?.cancel(false)
        reconnectFuture = executor.schedule({ connectNow() }, delaySeconds, TimeUnit.SECONDS)
    }

    private fun connectNow() {
        if (stopped) return
        setState(ConnectionState.CONNECTING, "Connecting to ${config.brokerUri}…")

        try {
            mqttClient?.let { old ->
                try {
                    if (old.isConnected) old.disconnectForcibly(200L, 200L)
                    old.close()
                } catch (_: Exception) {
                }
            }

            val clientId = "${config.clientIdPrefix}${UUID.randomUUID().toString().take(8)}"
            val client = MqttClient(config.brokerUri, clientId, MemoryPersistence())
            client.setCallback(object : MqttCallback {
                override fun connectionLost(cause: Throwable?) {
                    if (stopped) return
                    setState(
                        ConnectionState.ERROR,
                        "Connection lost (${cause?.message ?: "network interrupted"})"
                    )
                    scheduleBackoffReconnect()
                }

                override fun messageArrived(topic: String, message: MqttMessage) {
                    if (!stopped) {
                        handleIncomingMessage(topic, String(message.payload, Charsets.UTF_8))
                    }
                }

                override fun deliveryComplete(token: IMqttDeliveryToken?) = Unit
            })

            val options = buildConnectOptions()
            client.connect(options)

            val topics = arrayOf(
                Topics.ROOM_TELEMETRY,
                Topics.CSI_STREAM,
                Topics.ROOM_SOS,
                Topics.DEVICE_STATUS,
                Topics.SECURITY_AUDIT
            )
            val qosLevels = IntArray(topics.size) { QOS_AT_LEAST_ONCE }
            client.subscribe(topics, qosLevels)

            mqttClient = client
            reconnectAttempt = 0
            setState(ConnectionState.CONNECTED, "Live TLS (${config.brokerHost})")
        } catch (e: Exception) {
            if (stopped) return
            setState(ConnectionState.ERROR, "Broker error: ${e.message ?: "unreachable"}")
            scheduleBackoffReconnect()
        }
    }

    private fun scheduleBackoffReconnect() {
        if (stopped) return
        val delay = min(MAX_BACKOFF_SECONDS, BASE_BACKOFF_SECONDS shl min(reconnectAttempt, 5))
        reconnectAttempt++
        setState(ConnectionState.CONNECTING, "Reconnecting in ${delay}s…")
        scheduleConnect(delay)
    }

    private fun buildConnectOptions(): MqttConnectOptions {
        val options = MqttConnectOptions().apply {
            isCleanSession = true
            keepAliveInterval = config.keepAliveSeconds
            connectionTimeout = CONNECT_TIMEOUT_SECONDS
            isAutomaticReconnect = false
        }

        SessionManager(appContext).current()?.let { session ->
            options.userName = session.userId
            options.password = session.token.toCharArray()
        }

        if (config.useTls) {
            options.socketFactory = buildTlsSocketFactory()
            options.isHttpsHostnameVerificationEnabled = true
        }
        return options
    }

    private fun buildTlsSocketFactory(): SSLSocketFactory {
        val sslContext = SSLContext.getInstance("TLSv1.2")
        val caResId = appContext.resources.getIdentifier(
            "safeward_ca",
            "raw",
            appContext.packageName
        )

        if (caResId != 0) {
            val cf = CertificateFactory.getInstance("X.509")
            val keyStore = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null, null) }
            appContext.resources.openRawResource(caResId).use { input ->
                cf.generateCertificates(input).forEachIndexed { index, cert ->
                    keyStore.setCertificateEntry("safeward_ca_$index", cert)
                }
            }
            val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
            tmf.init(keyStore)
            sslContext.init(null, tmf.trustManagers, null)
        } else {
            val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
            tmf.init(null as KeyStore?)
            sslContext.init(null, tmf.trustManagers, null)
        }

        return Tls12OnlySocketFactory(sslContext.socketFactory)
    }

    private fun handleIncomingMessage(topic: String, payload: String) {
        try {
            val json = JSONObject(payload)
            when {
                topic.endsWith("/telemetry") -> {
                    val room = MockDataRepository.parseRoom(json)
                    validateAndDispatch(room.roomId, room.nonce, room.timestamp) {
                        post { it.onRoomTelemetry(room) }
                    }
                }
                topic.endsWith("/csi_stream") -> {
                    val sample = MockDataRepository.parseCsiStream(json)
                    validateAndDispatch(sample.roomId, sample.nonce, sample.timestamp) {
                        post { it.onCsiStream(sample) }
                    }
                }
                topic.endsWith("/sos") -> {
                    val alert = MockDataRepository.parseSosAlert(json)
                    validateAndDispatch(alert.roomId, alert.nonce, alert.timestamp) {
                        post { it.onSosAlert(alert) }
                    }
                }
                topic.startsWith("safeward/devices/") && topic.endsWith("/status") -> {
                    val device = MockDataRepository.parseDevice(json)
                    post { it.onDeviceStatus(device) }
                }
                topic == Topics.SECURITY_AUDIT -> {
                    val log = MockDataRepository.parseSecurity(json)
                    SecurityAuditBus.publish(log)
                    post { it.onSecurityEvent(log) }
                }
            }
        } catch (e: Exception) {
            val roomId = topic.split('/').getOrNull(2).orEmpty().ifEmpty { "unknown" }
            post { it.onMessageRejected(roomId, "INVALID_PAYLOAD: ${e.message}") }
        }
    }

    private fun validateAndDispatch(
        roomId: String,
        nonce: String,
        timestamp: String,
        onValid: () -> Unit
    ) {
        when (val result = validator.validate(nonce, timestamp)) {
            is MessageValidator.Result.Accepted -> onValid()
            is MessageValidator.Result.Rejected -> {
                val reason = "${result.attackType}: ${result.reason}"
                val auditLog = SecurityLog(
                    logId = "mqtt_rej_${System.currentTimeMillis() % 100000}",
                    attackType = result.attackType,
                    roomId = roomId,
                    sourceId = "MQTT_VALIDATOR",
                    reason = result.reason,
                    actionTaken = "BLOCKED",
                    timestamp = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).format(Date())
                )
                SecurityAuditBus.publish(auditLog)
                post { it.onMessageRejected(roomId, reason) }
            }
        }
    }

    private fun setState(newState: ConnectionState, message: String?) {
        state = newState
        post { it.onStateChanged(newState, message) }
    }

    private fun post(action: (TelemetryClient.Listener) -> Unit) {
        mainHandler.post { listener?.let(action) }
    }

    /** Enforces TLS 1.2 / 1.3 only across API 24+ devices. */
    private class Tls12OnlySocketFactory(
        private val delegate: SSLSocketFactory
    ) : SSLSocketFactory() {

        override fun getDefaultCipherSuites(): Array<String> = delegate.defaultCipherSuites
        override fun getSupportedCipherSuites(): Array<String> = delegate.supportedCipherSuites

        override fun createSocket(s: Socket?, host: String?, port: Int, autoClose: Boolean): Socket =
            enableModernTls(delegate.createSocket(s, host, port, autoClose))

        override fun createSocket(host: String?, port: Int): Socket =
            enableModernTls(delegate.createSocket(host, port))

        override fun createSocket(host: String?, port: Int, localHost: InetAddress?, localPort: Int): Socket =
            enableModernTls(delegate.createSocket(host, port, localHost, localPort))

        override fun createSocket(host: InetAddress?, port: Int): Socket =
            enableModernTls(delegate.createSocket(host, port))

        override fun createSocket(address: InetAddress?, port: Int, localAddress: InetAddress?, localPort: Int): Socket =
            enableModernTls(delegate.createSocket(address, port, localAddress, localPort))

        private fun enableModernTls(socket: Socket): Socket {
            if (socket is SSLSocket) {
                val allowed = socket.supportedProtocols.filter { it == "TLSv1.2" || it == "TLSv1.3" }
                if (allowed.isNotEmpty()) {
                    socket.enabledProtocols = allowed.toTypedArray()
                }
            }
            return socket
        }
    }

    companion object {
        private const val QOS_AT_LEAST_ONCE = 1
        private const val CONNECT_TIMEOUT_SECONDS = 10
        private const val BASE_BACKOFF_SECONDS = 2L
        private const val MAX_BACKOFF_SECONDS = 60L
    }
}
