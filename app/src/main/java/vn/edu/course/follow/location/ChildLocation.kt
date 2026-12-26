package vn.edu.course.follow.location

import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
fun ChildLocation(linkId: String = "") {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val active by GpsState.sharing.collectAsStateWithLifecycle()
    val status by GpsState.status.collectAsStateWithLifecycle()
    var rationale by remember(linkId) { mutableStateOf(false) }
    var settings by remember(linkId) { mutableStateOf(false) }
    var consentLink by rememberSaveable { mutableStateOf<String?>(null) }
    val permissions = arrayOf(ACCESS_COARSE_LOCATION, ACCESS_FINE_LOCATION)
    fun needsExplanation() = activity != null &&
        ActivityCompat.shouldShowRequestPermissionRationale(activity, ACCESS_COARSE_LOCATION)
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val sameLink = consentLink == linkId
        consentLink = null
        if (!sameLink) GpsState.set(false, "unlinked")
        else if (context.hasGeoPermission()) startLocation(context, linkId)
        else {
            GpsState.set(false, "permission_denied")
            settings = !needsExplanation()
        }
    }
    fun requestPermission() {
        consentLink = linkId
        request.launch(permissions)
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
        shape = MaterialTheme.shapes.extraLarge
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Vị trí", style = MaterialTheme.typography.titleLarge)
            Text(gpsLabel(status), style = MaterialTheme.typography.titleMedium)
            Text(
                if (active) "Dừng ở đây hoặc từ thông báo trên điện thoại."
                else "Phụ huynh đã liên kết có thể xem vị trí và hành trình, kể cả khi bạn rời ứng dụng.",
                style = MaterialTheme.typography.bodyMedium
            )
            if (status == "gps_off") {
                TextButton(onClick = { context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }) {
                    Text("Mở cài đặt vị trí")
                }
            }
            if (settings || status == "notifications_off" || status == "approximate") {
                TextButton(onClick = {
                    context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", context.packageName, null)))
                }) { Text("Quản lý quyền ứng dụng") }
            }
            if (active) {
                FilledTonalButton(
                    onClick = { stopLocation(context) },
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer
                    )
                ) { Text("Dừng chia sẻ vị trí") }
            } else {
                Button(
                    onClick = {
                        settings = false
                        when {
                            !context.canNotifyLocation() -> GpsState.set(false, "notifications_off")
                            context.hasGeoPermission() -> startLocation(context, linkId)
                            needsExplanation() -> rationale = true
                            else -> requestPermission()
                        }
                    },
                    enabled = linkId.isNotBlank()
                ) { Text("Chia sẻ vị trí") }
            }
        }
    }
    if (rationale) AlertDialog(
        onDismissRequest = { rationale = false },
        title = { Text("Cho phép dùng vị trí?") },
        text = { Text("Bạn có thể chọn vị trí gần đúng hoặc chính xác. Việc chia sẻ tiếp tục cho đến khi bạn dừng hoặc hủy liên kết.") },
        confirmButton = {
            TextButton(onClick = { rationale = false; requestPermission() }) { Text("Tiếp tục") }
        },
        dismissButton = { TextButton(onClick = { rationale = false }) { Text("Để sau") } }
    )
}
