package com.example.safeward.ui.dashboard

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.example.safeward.R
import com.example.safeward.data.MockDataRepository
import java.util.Locale

/**
 * Full-screen emergency Fall / SOS alarm activity (Mohammad Jalboush — Week 2).
 * Wakes the screen and renders above the lock screen via Full-Screen Intent, plays a
 * continuous alarm tone + vibration waveform, and records response time on Acknowledge.
 */
class FallAlertActivity : AppCompatActivity() {

    private val handler = Handler(Looper.getMainLooper())
    private var toneGenerator: ToneGenerator? = null
    private var vibrator: Vibrator? = null
    private var alertActive = true
    private var currentRoomId = "—"
    private var notificationId = -1
    private var triggeredAtMs = System.currentTimeMillis()

    private lateinit var alertRoomText: TextView
    private lateinit var alertMessageText: TextView
    private lateinit var alertTimeText: TextView

    private val beepRunnable = object : Runnable {
        override fun run() {
            if (!alertActive) return
            toneGenerator?.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 800)
            handler.postDelayed(this, 1300L)
        }
    }

    private val timerRunnable = object : Runnable {
        override fun run() {
            if (!alertActive) return
            val elapsedSec = ((System.currentTimeMillis() - triggeredAtMs) / 1000L).coerceAtLeast(0L)
            alertTimeText.text = String.format(
                Locale.US,
                "Elapsed: %02d:%02d",
                elapsedSec / 60L,
                elapsedSec % 60L
            )
            handler.postDelayed(this, 1000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        showOverLockScreen()
        setContentView(R.layout.activity_fall_alert)

        alertRoomText = findViewById(R.id.alertRoom)
        alertMessageText = findViewById(R.id.alertMessage)
        alertTimeText = findViewById(R.id.alertTime)

        findViewById<Button>(R.id.acknowledgeButton).setOnClickListener {
            acknowledgeAlert()
        }
        findViewById<Button>(R.id.callEmergencyButton).setOnClickListener {
            startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:911")))
        }

        bindAlert(intent)
        startAlarmFeedback()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        stopAlarmFeedback()
        bindAlert(intent)
        startAlarmFeedback()
    }

    private fun bindAlert(alertIntent: Intent) {
        triggeredAtMs = System.currentTimeMillis()
        currentRoomId = alertIntent.getStringExtra(EXTRA_ROOM_ID).orEmpty().ifBlank { "—" }
        notificationId = alertIntent.getIntExtra(EXTRA_NOTIFICATION_ID, -1)
        val message = alertIntent.getStringExtra(EXTRA_ALERT_MESSAGE)
            ?: "Fall or SOS detected — immediate response required"

        alertRoomText.text = "Room $currentRoomId"
        alertMessageText.text = message
        alertTimeText.text = "Elapsed: 00:00"
    }

    private fun showOverLockScreen() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                    WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD
            )
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun startAlarmFeedback() {
        stopAlarmFeedback()
        alertActive = true
        toneGenerator = runCatching { ToneGenerator(AudioManager.STREAM_ALARM, 100) }.getOrNull()
        vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }

        val pattern = longArrayOf(0, 700, 300, 700)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            vibrator?.vibrate(VibrationEffect.createWaveform(pattern, 0))
        } else {
            @Suppress("DEPRECATION")
            vibrator?.vibrate(pattern, 0)
        }
        handler.post(beepRunnable)
        handler.post(timerRunnable)
    }

    private fun stopAlarmFeedback() {
        handler.removeCallbacks(beepRunnable)
        handler.removeCallbacks(timerRunnable)
        toneGenerator?.stopTone()
        toneGenerator?.release()
        toneGenerator = null
        vibrator?.cancel()
    }

    private fun acknowledgeAlert() {
        alertActive = false
        stopAlarmFeedback()

        val nowMs = System.currentTimeMillis()
        val responseTimeSec = ((nowMs - triggeredAtMs) / 1000L).coerceAtLeast(0L)

        getSharedPreferences(PREFS_ALERTS, MODE_PRIVATE)
            .edit()
            .putLong(KEY_LAST_ACK_AT, nowMs)
            .putString(KEY_LAST_ACK_ROOM, currentRoomId)
            .putLong(KEY_LAST_RESPONSE_SEC, responseTimeSec)
            .apply()

        MockDataRepository.getRooms(this)
            .firstOrNull { it.roomId == currentRoomId }
            ?.let { existing ->
                MockDataRepository.updateRoomState(
                    existing.copy(
                        csiStatus = "NORMAL",
                        fallDetected = false,
                        fallConfidence = 0.05
                    )
                )
            }

        if (notificationId != -1) {
            (getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager)
                ?.cancel(notificationId)
        }

        Toast.makeText(
            this,
            "Room $currentRoomId acknowledged (response: ${responseTimeSec}s)",
            Toast.LENGTH_LONG
        ).show()

        startActivity(
            Intent(this, WardDashboardActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        )
        finish()
    }

    override fun onDestroy() {
        alertActive = false
        stopAlarmFeedback()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_ROOM_ID = "com.example.safeward.EXTRA_FALL_ROOM_ID"
        const val EXTRA_ALERT_MESSAGE = "com.example.safeward.EXTRA_FALL_MESSAGE"
        const val EXTRA_NOTIFICATION_ID = "com.example.safeward.EXTRA_FALL_NOTIF_ID"

        const val PREFS_ALERTS = "safeward_alerts"
        const val KEY_LAST_ACK_AT = "last_acknowledged_at"
        const val KEY_LAST_ACK_ROOM = "last_acknowledged_room"
        const val KEY_LAST_RESPONSE_SEC = "last_response_time_sec"
    }
}
