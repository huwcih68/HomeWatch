package vn.edu.course.follow.screen

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.delay
import org.webrtc.SurfaceViewRenderer

@Composable
fun ParentScreen(deviceId: String, sessionId: String?) {
    val model: ScreenViewModel = viewModel(key = "parent-screen")
    val session by model.state.collectAsStateWithLifecycle()
    val viewer by ScreenRuntime.viewer.collectAsStateWithLifecycle()
    val activity = LocalActivity.current
    var quality by rememberSaveable { mutableIntStateOf(720) }
    var fullscreen by rememberSaveable(session.id) { mutableStateOf(false) }
    LaunchedEffect(deviceId, sessionId) { model.observe(deviceId, sessionId) }
    DisposableEffect(model, activity) {
        onDispose { if (activity?.isChangingConfigurations != true) model.leaveViewer() }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val peer = viewer?.takeIf { it.id == session.id }
        if (peer != null) {
            val info by peer.info.collectAsStateWithLifecycle()
            Text("Chia sẻ trực tiếp", style = MaterialTheme.typography.titleLarge)
            if (!fullscreen) {
                Viewer(peer, info, Modifier.fillMaxWidth().height(360.dp))
            } else {
                Dialog(
                    onDismissRequest = { fullscreen = false },
                    properties = DialogProperties(
                        usePlatformDefaultWidth = false, decorFitsSystemWindows = false,
                        securePolicy = SecureFlagPolicy.SecureOn
                    )
                ) {
                    Column(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding()) {
                        Viewer(peer, info, Modifier.fillMaxWidth().weight(1f))
                        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween) {
                            FilledTonalButton(onClick = { fullscreen = false }) { Text("Thu nhỏ") }
                            Button(onClick = model::denyOrStop) { Text("Kết thúc") }
                        }
                    }
                }
            }
            StreamMetrics(info)
            OutlinedButton(onClick = { fullscreen = true }, Modifier.fillMaxWidth()) { Text("Toàn màn hình") }
            StopButton("Kết thúc phiên", model::denyOrStop)
        } else when (session.status) {
            "loading" -> LinearProgressIndicator(Modifier.fillMaxWidth())
            "unavailable" -> OutlinedButton(onClick = model::denyOrStop) { Text("Hủy yêu cầu") }
            "active" -> {
                Text("Đang chờ kết nối video…")
                StopButton("Kết thúc phiên", model::denyOrStop)
            }
            "requested" -> {
                Text("Đang chờ xác nhận", style = MaterialTheme.typography.titleLarge)
                Remaining(session)
                OutlinedButton(onClick = model::denyOrStop) { Text("Hủy yêu cầu") }
            }
            else -> {
                Text("Chất lượng video", style = MaterialTheme.typography.titleLarge)
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ScreenPolicy.bitrate.keys.forEach { option ->
                        FilterChip(
                            selected = quality == option, onClick = { quality = option },
                            label = { Text("${option}p", style = MaterialTheme.typography.labelMedium) }
                        )
                    }
                }
                Text("Chỉ xem hình ảnh sau khi con đồng ý. Cả hai bên đều có thể dừng bất cứ lúc nào.",
                    style = MaterialTheme.typography.bodyMedium)
                Button(enabled = !session.busy, onClick = { model.request(deviceId, quality) },
                    modifier = Modifier.fillMaxWidth()) {
                    Text(if (session.busy) "Đang gửi…" else "Yêu cầu chia sẻ màn hình")
                }
            }
        }
        ScreenError(session)
    }
}

@Composable
fun ChildScreen(sessionId: String?) {
    val model: ScreenViewModel = viewModel(key = "child-screen")
    val session by model.state.collectAsStateWithLifecycle()
    val sender by ScreenRuntime.sender.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var canNotify by remember { mutableStateOf(context.canNotifyScreen()) }
    LifecycleResumeEffect(context) {
        canNotify = context.canNotifyScreen()
        onPauseOrDispose {}
    }
    var pending by rememberSaveable { mutableStateOf<String?>(null) }
    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val id = pending
        pending = null
        if (id != null && sessionId == id) {
            val token = result.data
            if (result.resultCode == Activity.RESULT_OK && token != null) model.accept(context, id, token)
            else model.denyOrStop()
        }
    }
    LaunchedEffect(sessionId) { model.observe(null, sessionId) }
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge,
        color = if (sender != null || session.status == "requested") MaterialTheme.colorScheme.primaryContainer
        else MaterialTheme.colorScheme.surfaceContainer
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Màn hình", style = MaterialTheme.typography.titleLarge)
            val peer = sender
            if (peer != null) {
                val info by peer.info.collectAsStateWithLifecycle()
                Text("Đang chia sẻ với phụ huynh", style = MaterialTheme.typography.titleMedium)
                StreamMetrics(info)
                StopButton("Dừng chia sẻ màn hình") { peer.close() }
            } else when (session.status) {
                "loading" -> LinearProgressIndicator(Modifier.fillMaxWidth())
                "requested" -> {
                    Text("Phụ huynh muốn xem màn hình", style = MaterialTheme.typography.titleMedium)
                    Remaining(session)
                    Text("Nội dung bạn chọn có thể chứa thông tin riêng tư. Video không có âm thanh. Bạn có thể dừng từ thông báo.",
                        style = MaterialTheme.typography.bodyMedium)
                    if (canNotify) {
                        Button(onClick = {
                            pending = session.id
                            try {
                                val manager = context.getSystemService(MediaProjectionManager::class.java)
                                consent.launch(manager.createScreenCaptureIntent())
                            } catch (_: Exception) {
                                pending = null
                                ScreenRuntime.error.value = "Thiết bị không cho phép chia sẻ màn hình."
                            }
                        }, enabled = pending == null, modifier = Modifier.fillMaxWidth()) { Text("Chọn nội dung chia sẻ") }
                    } else {
                        Text("Bật thông báo để luôn có nút dừng khi chia sẻ.")
                        TextButton(onClick = {
                            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.fromParts("package", context.packageName, null)))
                        }) { Text("Mở cài đặt") }
                    }
                    OutlinedButton(onClick = model::denyOrStop, modifier = Modifier.fillMaxWidth()) { Text("Từ chối") }
                }
                "active" -> {
                    Text("Phiên trên máy này đã gián đoạn. Hãy kết thúc để nhận yêu cầu mới.")
                    StopButton("Kết thúc phiên", model::denyOrStop)
                }
                else -> Text("Không chia sẻ màn hình", style = MaterialTheme.typography.titleMedium)
            }
            ScreenError(session)
        }
    }
}

@Composable
private fun Remaining(session: SessionUi) {
    var now by remember(session.id) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(session.expiresAt) {
        while (now < session.expiresAt) {
            delay(1000)
            now = System.currentTimeMillis()
        }
    }
    val seconds = ((session.expiresAt - now + 999) / 1000).coerceAtLeast(0)
    Text("${session.quality}p · Còn $seconds giây", style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun ScreenError(session: SessionUi) {
    val failure by ScreenRuntime.error.collectAsStateWithLifecycle()
    (session.error ?: failure)?.let { Text(it, color = MaterialTheme.colorScheme.error) }
}

@Composable
private fun StopButton(label: String, stop: () -> Unit) {
    Button(onClick = stop, modifier = Modifier.fillMaxWidth(),
        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) { Text(label) }
}

@Composable
private fun StreamMetrics(info: StreamInfo) {
    Text("${info.status} · ${info.fps ?: "—"} FPS · RTT ${info.rtt ?: "—"} ms",
        style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun Viewer(peer: ScreenPeer, info: StreamInfo, modifier: Modifier) {
    Box(modifier.background(Color.Black), contentAlignment = Alignment.Center) {
        if (info.hasTrack) {
            key(peer) {
                AndroidView(
                    factory = { context -> SurfaceViewRenderer(context).also { renderer ->
                        renderer.setSecure(true)
                        peer.attach(renderer)
                    } },
                    modifier = Modifier.fillMaxSize(),
                    onRelease = peer::detach,
                    update = {}
                )
            }
        } else Text(info.status, color = Color.White)
    }
}
