package com.example.safeward.ui.auth

import com.example.safeward.ui.patient.PatientHomeActivity
import org.junit.Assert.assertEquals
import org.junit.Test

class RoleRouterTest {

    @Test
    fun patientRoleRoutesToPatientHomeCaseInsensitively() {
        assertEquals(PatientHomeActivity::class.java, RoleRouter.destinationFor("Patient"))
        assertEquals(PatientHomeActivity::class.java, RoleRouter.destinationFor("patient"))
    }
}
