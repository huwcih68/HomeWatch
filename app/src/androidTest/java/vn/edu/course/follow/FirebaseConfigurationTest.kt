package vn.edu.course.follow

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.messaging.FirebaseMessaging
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FirebaseConfigurationTest {
    /** Local wiring only. Do not sign in, mint a token or modify remote state. */
    @Test fun configuredAndroidClientInitializes() {
        assumeTrue(BuildConfig.FIREBASE_CONFIGURED)
        val app = FirebaseApp.getInstance()
        val options = app.options
        assertSame(InstrumentationRegistry.getInstrumentation().targetContext.applicationContext, app.applicationContext)
        assertEquals(BuildConfig.APPLICATION_ID, app.applicationContext.packageName)
        assertFalse(options.projectId.isNullOrBlank())
        assertFalse(options.apiKey.isNullOrBlank())
        assertFalse(options.gcmSenderId.isNullOrBlank())
        assertTrue(options.applicationId.startsWith("1:${options.gcmSenderId}:android:"))
        assertSame(FirebaseAuth.getInstance(app), FirebaseAuth.getInstance())
        assertSame(FirebaseAppCheck.getInstance(app), FirebaseAppCheck.getInstance())
        assertNotNull(FirebaseMessaging.getInstance())
    }
}
