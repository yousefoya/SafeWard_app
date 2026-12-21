package com.example.safeward.ui.auth

import android.app.Activity
import android.content.Context
import android.content.Intent
import com.example.safeward.NetworkTestActivity
import com.example.safeward.model.User
import com.example.safeward.network.MqttForegroundService
import com.example.safeward.ui.dashboard.WardDashboardActivity
import com.example.safeward.ui.patient.FamilyDashboardActivity
import com.example.safeward.ui.patient.PatientHomeActivity
import com.example.safeward.ui.patient.PatientProfileActivity
import com.example.safeward.ui.security.SecurityAuditActivity

/** Maps authenticated users to their role-specific SafeWard home activity. */
object RoleRouter {

    fun destinationFor(role: String): Class<out Activity> = when {
        role.equals("Doctor", ignoreCase = true) -> PatientProfileActivity::class.java
        role.equals("Patient", ignoreCase = true) -> PatientHomeActivity::class.java
        role.equals("Nurse", ignoreCase = true) -> WardDashboardActivity::class.java
        role.equals("Family", ignoreCase = true) -> FamilyDashboardActivity::class.java
        role.equals("Security", ignoreCase = true) -> SecurityAuditActivity::class.java
        else -> NetworkTestActivity::class.java
    }

    fun launchHome(context: Context, user: User) {
        MqttForegroundService.start(context)
        context.startActivity(
            Intent(context, destinationFor(user.role))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        )
    }
}
