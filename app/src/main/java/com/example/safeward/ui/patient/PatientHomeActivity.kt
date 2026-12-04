package com.example.safeward.ui.patient

import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.example.safeward.MainActivity
import com.example.safeward.R
import com.example.safeward.data.MockDataRepository
import com.example.safeward.network.SessionManager

class PatientHomeActivity : AppCompatActivity() {

    private lateinit var braceletStatusText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_patient_home)

        val session = SessionManager(this).current()
        if (session == null) {
            startActivity(
                Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            )
            finish()
            return
        }

        val patientName = MockDataRepository.findById(this, session.userId)?.name ?: "Patient"
        findViewById<TextView>(R.id.patientGreetingText).text = "Hello, $patientName"
        braceletStatusText = findViewById(R.id.braceletStatusText)

        findViewById<Button>(R.id.sosButton).setOnClickListener {
            Toast.makeText(this, "SOS demo only - no alert was sent", Toast.LENGTH_LONG).show()
        }
    }

    override fun onResume() {
        super.onResume()
        if (::braceletStatusText.isInitialized) {
            val status = braceletStatus()
            braceletStatusText.text = status
            braceletStatusText.backgroundTintList = ContextCompat.getColorStateList(
                this,
                if (status == "Connected") R.color.status_safe_mint else R.color.alert_warning_amber
            )
        }
    }

    private fun braceletStatus(): String {
        val bracelet = MockDataRepository.getDevices(this)
            .firstOrNull { it.type.contains("MAX30102", ignoreCase = true) }
        return when (bracelet?.status?.uppercase()) {
            "ONLINE" -> "Connected"
            "OFFLINE" -> "Disconnected"
            null -> "No status available"
            else -> bracelet.status.replace('_', ' ').lowercase()
                .replaceFirstChar { it.uppercase() }
        }
    }
}
