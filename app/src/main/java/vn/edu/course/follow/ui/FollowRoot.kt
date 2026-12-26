package vn.edu.course.follow.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.*
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import vn.edu.course.follow.domain.Device
import vn.edu.course.follow.location.*
import vn.edu.course.follow.presentation.FamilyState
import vn.edu.course.follow.presentation.FamilyViewModel
import vn.edu.course.follow.screen.*

@Composable
fun FollowRoot(model: FamilyViewModel) {
    val state by model.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snack = remember { SnackbarHostState() }
    LaunchedEffect(state.error, state.account) {
        // Entry keeps errors visible next to the form until the next attempt.
        if (state.account != null) state.error?.let {
            snack.showSnackbar(it, "Đóng", duration = SnackbarDuration.Short)
            model.message(null)
        }
    }
    val child = state.account?.child == true
    val device = state.device
    val syncError = state.syncError
    LaunchedEffect(child, state.loading, syncError, device?.linkId) {
        if (!state.loading && syncError == null && child && device == null) {
            stopScreen(context)
            stopLocation(context)
        }
    }
    Surface(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize()) {
            when {
                state.account == null -> Entry(state, model)
                syncError != null -> Centered {
                    Text("Chưa đồng bộ được thiết bị", style = MaterialTheme.typography.titleLarge)
                    Text(syncError)
                    Button(model::refresh) { Text("Thử lại") }
                    if (!child) TextButton(model::signOut) { Text("Đăng xuất") }
                    else TextButton({ stopScreen(context); stopLocation(context) }) { Text("Dừng mọi chia sẻ") }
                }
                state.loading -> Centered { CircularProgressIndicator(); Text("Đang đồng bộ thiết bị…") }
                child && device == null -> Entry(state, model)
                child && device != null -> ChildHome(device, state, model)
                else -> ParentHome(state, model)
            }
            SnackbarHost(snack, Modifier.align(Alignment.BottomCenter).safeDrawingPadding().imePadding())
        }
    }
}

@Composable
private fun Centered(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally, content = content)
}

private val sections = listOf("Tổng quan", "Vị trí", "Màn hình", "Cài đặt")
private val icons = listOf(Icons.Default.Home, Icons.Default.LocationOn, Icons.Default.PlayArrow, Icons.Default.Settings)

@Composable
private fun ParentHome(state: FamilyState, model: FamilyViewModel) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var confirm by remember { mutableStateOf<Device?>(null) }
    val context = LocalContext.current
    val selected = state.device
    val now by produceState(System.currentTimeMillis()) {
        while (true) { delay(10_000); value = System.currentTimeMillis() }
    }
    BackHandler(tab != 0) { tab = 0 }
    state.pair?.let { PairDialog(it, model::closeCode, model::generate) }
    confirm?.let { device -> UnlinkDialog(device, { confirm = null }) {
        confirm = null
        model.unlink(device)
    } }
    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
        val wide = maxWidth >= 600.dp
        Row {
            if (wide) NavigationRail(windowInsets = WindowInsets(0)) {
                sections.forEachIndexed { i, label ->
                    NavigationRailItem(tab == i, { tab = i }, { Icon(icons[i], null) }, label = { Text(label) })
                }
            }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                key(tab) {
                    Column(Modifier.weight(1f).widthIn(max = 800.dp).fillMaxWidth()
                        .verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        Text(sections[tab], style = MaterialTheme.typography.headlineMedium)
                        if (tab == 3) {
                            Text(state.account?.email.orEmpty(), style = MaterialTheme.typography.titleMedium)
                            Text("Tài khoản phụ huynh", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            state.devices.forEach { d ->
                                HorizontalDivider()
                                Text(d.name, style = MaterialTheme.typography.titleMedium)
                                TextButton({ confirm = d }, enabled = !state.busy) {
                                    Text("Hủy liên kết", color = MaterialTheme.colorScheme.error)
                                }
                            }
                            OutlinedButton({ stopScreen(context); model.signOut() },
                                Modifier.fillMaxWidth(), enabled = !state.busy) { Text("Đăng xuất") }
                        } else if (tab == 0 || selected == null) {
                            Overview(state, model, now) { tab = it }
                        } else {
                            DevicePicker(selected, state.devices, model, now)
                            key(selected.linkId) {
                                if (tab == 1) ParentLocation(selected.id, selected.online(now), selected.sharing, selected.status)
                                else ParentScreen(selected.id, selected.sessionId)
                            }
                        }
                    }
                }
                if (!wide) NavigationBar(windowInsets = WindowInsets(0)) {
                    sections.forEachIndexed { i, label ->
                        NavigationBarItem(tab == i, { tab = i }, { Icon(icons[i], null) }, label = { Text(label) })
                    }
                }
            }
        }
    }
}

@Composable
private fun Overview(state: FamilyState, model: FamilyViewModel, now: Long, navigate: (Int) -> Unit) {
    if (state.devices.isEmpty()) {
        Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.extraLarge) {
            Column(Modifier.fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(Icons.Default.Phone, null, Modifier.size(36.dp))
                Text("Chưa có thiết bị", style = MaterialTheme.typography.titleLarge)
                Text("Tạo mã trên máy này rồi nhập mã trên điện thoại của con.")
            }
        }
    }
    state.devices.forEach { device ->
        Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = MaterialTheme.shapes.extraLarge) {
            Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(device.name, style = MaterialTheme.typography.titleLarge)
                Presence(device, now)
                Text(if (device.online(now)) gpsLabel(device.status) else "Chưa xác nhận trạng thái chia sẻ",
                    style = MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button({ model.select(device); navigate(1) }, Modifier.weight(1f)) { Text("Vị trí") }
                    FilledTonalButton({ model.select(device); navigate(2) }, Modifier.weight(1f)) { Text("Màn hình") }
                }
            }
        }
    }
    Button(model::generate, Modifier.fillMaxWidth().heightIn(min = 52.dp), enabled = !state.busy) {
        Icon(Icons.Default.Add, null)
        Spacer(Modifier.width(8.dp))
        Text("Liên kết thiết bị")
    }
}

@Composable
private fun DevicePicker(device: Device, devices: List<Device>, model: FamilyViewModel, now: Long) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton({ expanded = true }, Modifier.fillMaxWidth()) {
            Text(device.name, Modifier.weight(1f))
            Icon(Icons.Default.ArrowDropDown, "Đổi thiết bị")
        }
        DropdownMenu(expanded, { expanded = false }) {
            devices.forEach { d -> DropdownMenuItem(text = { Text(d.name) }, onClick = { model.select(d); expanded = false }) }
        }
    }
    Presence(device, now)
}

@Composable
private fun Presence(device: Device, now: Long) {
    val online = device.online(now)
    val seen = device.lastSeen?.let { android.text.format.DateFormat.format("HH:mm · dd/MM", it) }
    Text(if (online) "Trực tuyến" else if (seen == null) "Chưa rõ kết nối" else "Ngoại tuyến · Lần cuối $seen",
        style = MaterialTheme.typography.labelLarge,
        color = if (online) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun ChildHome(device: Device, state: FamilyState, model: FamilyViewModel) {
    val owner = LocalLifecycleOwner.current
    val context = LocalContext.current
    var confirm by remember { mutableStateOf(false) }
    val scroll = rememberScrollState()
    LaunchedEffect(owner, device.linkId) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { model.foreground(device.linkId) }
    }
    LaunchedEffect(device.sessionId) { if (device.sessionId != null) scroll.animateScrollTo(0) }
    if (confirm) UnlinkDialog(device, { confirm = false }) {
        confirm = false
        stopLocation(context)
        stopScreen(context)
        model.unlink(device)
    }
    Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(scroll),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(device.name, style = MaterialTheme.typography.headlineMedium)
            Text("Đã liên kết với phụ huynh", color = MaterialTheme.colorScheme.primary)
            if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (state.notificationError) Notice("Chưa đăng ký được thông báo. Giữ ứng dụng mở để nhận yêu cầu.")
            NotificationAccess()
            ChildScreen(device.sessionId)
            ChildLocation(device.linkId)
            TextButton({ confirm = true }, enabled = !state.busy) {
                Text("Hủy liên kết thiết bị", color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
private fun NotificationAccess() {
    val activity = LocalActivity.current ?: return
    val manager = remember(activity) { NotificationManagerCompat.from(activity) }
    var allowed by remember { mutableStateOf(manager.areNotificationsEnabled()) }
    var rationale by remember { mutableStateOf(false) }
    var settings by rememberSaveable { mutableStateOf(false) }
    val permission = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.POST_NOTIFICATIONS else ""
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        allowed = manager.areNotificationsEnabled()
        settings = !it && !ActivityCompat.shouldShowRequestPermissionRationale(activity, permission)
    }
    LifecycleResumeEffect(activity) {
        allowed = manager.areNotificationsEnabled()
        onPauseOrDispose {}
    }
    fun openSettings() = activity.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        Uri.fromParts("package", activity.packageName, null)))
    if (rationale) AlertDialog(onDismissRequest = { rationale = false }, title = { Text("Thông báo chia sẻ") },
        text = { Text("Thông báo cho bạn biết khi có yêu cầu và cho phép dừng ngay phiên đang chạy.") },
        confirmButton = { TextButton({ rationale = false; request.launch(permission) }) { Text("Tiếp tục") } },
        dismissButton = { TextButton({ rationale = false }) { Text("Để sau") } })
    if (!allowed) Notice("Bật thông báo để nhận yêu cầu và dùng nút dừng khi đang chia sẻ.")
    OutlinedButton(onClick = {
        when {
            allowed || settings || Build.VERSION.SDK_INT < 33 -> openSettings()
            activity.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED -> openSettings()
            ActivityCompat.shouldShowRequestPermissionRationale(activity, permission) -> rationale = true
            else -> request.launch(permission)
        }
    }) { Text(if (allowed || settings) "Quản lý quyền ứng dụng" else "Bật thông báo") }
}

@Composable
private fun UnlinkDialog(device: Device, cancel: () -> Unit, unlink: () -> Unit) {
    AlertDialog(onDismissRequest = cancel, title = { Text("Hủy liên kết với ${device.name}?") },
        text = { Text("Phiên đang chạy sẽ kết thúc. Cần ghép nối lại để tiếp tục chia sẻ.") },
        confirmButton = { TextButton(unlink) { Text("Hủy liên kết", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(cancel) { Text("Giữ liên kết") } })
}
