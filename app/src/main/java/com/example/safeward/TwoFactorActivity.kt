package com.example.safeward

import android.os.Bundle
import android.os.CountDownTimer
import android.view.View
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.example.safeward.data.MockDataRepository
import com.example.safeward.network.SessionManager
import com.example.safeward.ui.auth.OtpCodeView
import com.example.safeward.ui.auth.RoleRouter

class TwoFactorActivity : AppCompatActivity() {
    private var lockoutTimer: CountDownTimer? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_two_factor)

        val userId = intent.getStringExtra(EXTRA_USER_ID).orEmpty()
        val user = MockDataRepository.findById(this, userId)
        if (user == null) {
            Toast.makeText(this, "Session expired. Please sign in again.", Toast.LENGTH_LONG).show()
            finish()
            return
        }

        findViewById<TextView>(R.id.accountText).text =
            "Verification code for ${user.email} (${user.role})"
        findViewById<TextView>(R.id.devOtpCodeText).text = user.mockOtp

        val otpCodeView = findViewById<OtpCodeView>(R.id.otpCodeView)
        val otpErrorText = findViewById<TextView>(R.id.otpErrorText)
        val verifyButton = findViewById<Button>(R.id.verifyButton)
        val autoFillButton = findViewById<View>(R.id.autoFillOtpButton)
        val devOtpBanner = findViewById<View>(R.id.devOtpBanner)

        val preferences = getSharedPreferences(OTP_PREFS, MODE_PRIVATE)
        val attemptsKey = "failed_attempts_$userId"
        val lockUntilKey = "lock_until_$userId"

        fun setVerificationEnabled(enabled: Boolean) {
            otpCodeView.isEnabled = enabled
            verifyButton.isEnabled = enabled
            autoFillButton.isEnabled = enabled
            devOtpBanner.isEnabled = enabled
        }

        fun startLockout(lockUntil: Long) {
            setVerificationEnabled(false)
            lockoutTimer?.cancel()
            lockoutTimer = object : CountDownTimer(
                (lockUntil - System.currentTimeMillis()).coerceAtLeast(0L),
                1_000L
            ) {
                override fun onTick(millisUntilFinished: Long) {
                    val minutes = (millisUntilFinished + 59_999L) / 60_000L
                    otpErrorText.text =
                        "Too many incorrect codes. Try again in $minutes min."
                    otpErrorText.visibility = View.VISIBLE
                }

                override fun onFinish() {
                    preferences.edit()
                        .remove(attemptsKey)
                        .remove(lockUntilKey)
                        .apply()
                    setVerificationEnabled(true)
                    otpErrorText.visibility = View.GONE
                }
            }.start()
        }

        val savedLockUntil = preferences.getLong(lockUntilKey, 0L)
        if (savedLockUntil > System.currentTimeMillis()) {
            startLockout(savedLockUntil)
        } else if (savedLockUntil != 0L) {
            preferences.edit()
                .remove(attemptsKey)
                .remove(lockUntilKey)
                .apply()
        }

        val fillAction = View.OnClickListener {
            otpCodeView.setCode(user.mockOtp)
            otpErrorText.visibility = View.GONE
        }
        autoFillButton.setOnClickListener(fillAction)
        devOtpBanner.setOnClickListener(fillAction)

        otpCodeView.onCodeChanged = { otpErrorText.visibility = View.GONE }

        verifyButton.setOnClickListener {
            if (otpCodeView.getCode().isBlank()) {
                otpErrorText.text = "Enter the verification code"
                otpErrorText.visibility = View.VISIBLE
                return@setOnClickListener
            }

            if (otpCodeView.getCode() == user.mockOtp) {
                preferences.edit()
                    .remove(attemptsKey)
                    .remove(lockUntilKey)
                    .apply()
                Toast.makeText(this, "Welcome ${user.name} (${user.role})", Toast.LENGTH_SHORT).show()
                SessionManager(this).start(user)
                RoleRouter.launchHome(this, user)
                finish()
            } else {
                val attempts = preferences.getInt(attemptsKey, 0) + 1
                preferences.edit().putInt(attemptsKey, attempts).apply()
                otpCodeView.showError()

                if (attempts >= MAX_ATTEMPTS) {
                    val lockUntil = System.currentTimeMillis() + LOCKOUT_DURATION_MS
                    preferences.edit().putLong(lockUntilKey, lockUntil).apply()
                    startLockout(lockUntil)
                } else {
                    val remaining = MAX_ATTEMPTS - attempts
                    otpErrorText.text =
                        "Incorrect verification code. $remaining attempts remaining."
                    otpErrorText.visibility = View.VISIBLE
                }
            }
        }
    }

    override fun onDestroy() {
        lockoutTimer?.cancel()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_USER_ID = "com.example.safeward.EXTRA_USER_ID"
        private const val OTP_PREFS = "safeward_otp_lockout"
        private const val MAX_ATTEMPTS = 3
        private const val LOCKOUT_DURATION_MS = 15 * 60 * 1000L
    }
}