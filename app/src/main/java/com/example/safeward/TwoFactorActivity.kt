package com.example.safeward

import android.os.Bundle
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

        val fillAction = View.OnClickListener {
            otpCodeView.setCode(user.mockOtp)
            otpErrorText.visibility = View.GONE
        }
        findViewById<View>(R.id.autoFillOtpButton).setOnClickListener(fillAction)
        findViewById<View>(R.id.devOtpBanner).setOnClickListener(fillAction)

        otpCodeView.onCodeChanged = { otpErrorText.visibility = View.GONE }

        verifyButton.setOnClickListener {
            if (otpCodeView.getCode() == user.mockOtp) {
                Toast.makeText(this, "Welcome ${user.name} (${user.role})", Toast.LENGTH_SHORT).show()
                SessionManager(this).start(user)
                RoleRouter.launchHome(this, user)
                finish()
            } else {
                otpErrorText.text = "Incorrect verification code"
                otpErrorText.visibility = View.VISIBLE
                otpCodeView.showError()
            }
        }
    }

    companion object {
        const val EXTRA_USER_ID = "com.example.safeward.EXTRA_USER_ID"
    }
}
