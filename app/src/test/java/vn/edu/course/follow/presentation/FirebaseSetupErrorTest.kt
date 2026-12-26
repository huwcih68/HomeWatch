package vn.edu.course.follow.presentation

import org.junit.Assert.*
import org.junit.Test
import vn.edu.course.follow.data.ApiException
import vn.edu.course.follow.data.AppCheckUnavailable
import java.io.IOException

class FirebaseSetupErrorTest {
    @Test fun syncReportsAppCheckWithoutExposingSdkDetails() {
        val label = syncErrorLabel(AppCheckUnavailable(Exception("Too many attempts: private-token")))
        assertTrue(label.contains("App Check"))
        assertFalse(label.contains("private-token"))
        assertFalse(label.contains("kiểm tra mạng", ignoreCase = true))
        assertTrue(syncErrorLabel(AppCheckUnavailable(IOException())).contains("mạng"))
    }

    @Test fun syncDistinguishesExpiredLoginClockAndServerFailure() {
        assertTrue(syncErrorLabel(ApiException(401)).contains("phiên đăng nhập"))
        assertTrue(syncErrorLabel(ApiException(400)).contains("ngày giờ"))
        assertTrue(syncErrorLabel(ApiException(503)).contains("Máy chủ"))
    }

    @Test fun genericSdkResponseExplainsMissingAuthWithoutEchoingDetails() {
        val result = requireNotNull(firebaseSetupError(null,
            "An internal error has occurred. [ CONFIGURATION_NOT_FOUND ] private@example.org"))
        assertTrue(result.contains("Firebase Authentication"))
        assertFalse(result.contains("private@example.org"))
    }

    @Test fun disabledProviderIsDistinctFromMissingAuth() {
        val disabled = firebaseSetupError("ERROR_OPERATION_NOT_ALLOWED", null)
        assertNotNull(disabled)
        assertEquals(disabled, firebaseSetupError(null, "[ PASSWORD_LOGIN_DISABLED ]"))
        assertNotEquals(disabled, firebaseSetupError("ERROR_CONFIGURATION_NOT_FOUND", null))
    }

    @Test fun appCheckAndAndroidConfigurationAreReportedSeparately() {
        assertTrue(firebaseSetupError(null, "[ INVALID_APP_CHECK_TOKEN ]")!!.contains("App Check"))
        assertTrue(firebaseSetupError("ERROR_APP_NOT_AUTHORIZED", null)!!.contains("Android"))
        assertNull(firebaseSetupError(null, "HTTP 403"))
    }

    @Test fun ordinaryAccountErrorsKeepTheirOwnHandling() {
        assertNull(firebaseSetupError("ERROR_EMAIL_ALREADY_IN_USE", null))
        assertNull(firebaseSetupError("ERROR_WEAK_PASSWORD", null))
        assertNull(firebaseSetupError(null, null))
    }
}
