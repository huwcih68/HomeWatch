package vn.edu.course.follow

import android.content.pm.PackageManager
import android.view.WindowManager
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import vn.edu.course.follow.data.SelectionStore

@RunWith(AndroidJUnit4::class)
class EntryTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun accountModesAndMissingConfiguration() {
        assumeFalse(BuildConfig.FIREBASE_CONFIGURED && BuildConfig.HOMEWATCH_API_URL.isNotBlank())
        compose.onNodeWithText("Dành cho phụ huynh").assertIsDisplayed()
        compose.onNodeWithText("Chưa có tài khoản? Đăng ký").performScrollTo().performClick()
        compose.onNodeWithText("Tạo tài khoản").assertExists()
        compose.onNodeWithText("Đây là điện thoại của con").performScrollTo().performClick()
        compose.onNodeWithText("Xác nhận liên kết").assertIsNotEnabled()
        compose.onNodeWithText("Tên điện thoại").performTextInput("Máy thử")
        compose.onNodeWithText("Mã ghép nối").performTextInput("AB23456789")
        compose.onNodeWithText("Xác nhận liên kết").assertIsEnabled().performScrollTo().performClick()
        val expected = if (!BuildConfig.FIREBASE_CONFIGURED)
            "Bản cài đặt này chưa được kết nối với Firebase."
        else "Thiếu địa chỉ máy chủ. Cấu hình HOMEWATCH_API_URL trong local.properties và build lại."
        compose.onNodeWithText(expected).assertExists()
    }

    @Test fun restrictedPermissionsAndWindow() {
        val activity = compose.activity
        @Suppress("DEPRECATION")
        val permissions = activity.packageManager.getPackageInfo(activity.packageName,
            PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty()
        for (p in listOf("CAMERA", "RECORD_AUDIO", "READ_SMS", "ACCESS_BACKGROUND_LOCATION", "READ_CONTACTS"))
            assertFalse("Unexpected permission $p", "android.permission.$p" in permissions)
        compose.runOnIdle { assertTrue(activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0) }
    }

    @Test fun selectionCannotBeOpenedByAnotherAccount() = runBlocking {
        assumeFalse(BuildConfig.FIREBASE_CONFIGURED)
        val store = SelectionStore(compose.activity.applicationContext)
        try {
            store.save("parent1", "child")
            assertEquals("child", store.read("parent1"))
            assertNull(store.read("parent2"))
        } finally { store.clear() }
    }
}
