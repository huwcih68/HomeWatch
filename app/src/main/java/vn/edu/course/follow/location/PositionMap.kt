package vn.edu.course.follow.location

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext

private fun Context.networkChanges() = callbackFlow {
    val manager = requireNotNull(getSystemService(ConnectivityManager::class.java))
    fun report() {
        val active = manager.getNetworkCapabilities(manager.activeNetwork)
        trySend(active?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true)
    }
    val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) = report()
        override fun onLost(network: Network) = report()
    }
    manager.registerDefaultNetworkCallback(callback)
    report()
    awaitClose { manager.unregisterNetworkCallback(callback) }
}.distinctUntilChanged()

@Composable
internal fun rememberMapConnectivity(): Boolean {
    val app = LocalContext.current.applicationContext
    val connected by remember(app) { app.networkChanges() }.collectAsStateWithLifecycle(initialValue = true)
    return connected
}

@Composable
internal fun PositionMap(
    point: GeoPoint,
    path: List<GeoPoint>,
    current: Boolean,
    styleUrl: String = MapSource.style(isSystemInDarkTheme()),
    online: Boolean = rememberMapConnectivity()
) {
    if (!point.renderable()) {
        Text("Điểm này nằm ngoài phạm vi hiển thị của bản đồ.", color = MaterialTheme.colorScheme.error)
        return
    }
    val owner = LocalLifecycleOwner.current
    val route by produceState<Route?>(null, path) {
        value = if (path.size >= 2) withContext(Dispatchers.Default) { Route.from(path) } else null
    }
    val palette = MaterialTheme.colorScheme
    val history = path.isNotEmpty()
    val label = when {
        history -> "Điểm lịch sử"
        current && online -> "Vị trí trực tiếp"
        else -> "Ghi nhận lần cuối"
    }
    val color = when {
        history -> palette.primary
        current && online -> palette.primary
        else -> palette.tertiary
    }.toArgb()
    var retry by remember { mutableIntStateOf(0) }
    var load by remember(styleUrl, retry) { mutableStateOf(MapLoad.LOADING) }
    var previousNetwork by remember { mutableStateOf(online) }
    var surface by remember { mutableStateOf<MapSurface?>(null) }
    LaunchedEffect(online) {
        if (online && !previousNetwork && load != MapLoad.READY) retry++
        previousNetwork = online
    }
    LaunchedEffect(load, retry, online) {
        if (online && load == MapLoad.LOADING) {
            delay(20_000)
            if (load == MapLoad.LOADING) load = MapLoad.FAILED
        }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Surface(shape = MaterialTheme.shapes.extraLarge, color = palette.surfaceContainer) {
            Column {
                Box(Modifier.fillMaxWidth().height(310.dp).clip(MaterialTheme.shapes.extraLarge)) {
                    key(owner, styleUrl, retry) {
                        AndroidView(
                            modifier = Modifier.matchParentSize().semantics { contentDescription = "Bản đồ · $label" },
                            factory = { context ->
                                MapSurface(context, owner, styleUrl, point, palette.primary.toArgb()) { load = it }
                                    .also { surface = it }
                            },
                            onRelease = { released ->
                                if (surface === released) surface = null
                                released.release()
                            },
                            update = { it.display(point, color, route, history) }
                        )
                    }
                    if (online && load == MapLoad.LOADING) LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                Attribution()
            }
        }
        val message = when {
            !online -> "Mất mạng. Bản đồ có thể chỉ hiện vùng đã lưu tạm."
            load == MapLoad.FAILED -> "Không tải được bản đồ. Bạn vẫn có thể xem tọa độ bên dưới."
            load == MapLoad.INCOMPLETE -> "Một số vùng bản đồ chưa tải được."
            else -> null
        }
        if (message != null) Text(message, style = MaterialTheme.typography.bodyMedium, color = palette.onSurfaceVariant)
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(onClick = { surface?.recenter() }) {
                Text(if (history) "Về điểm đã chọn" else "Về vị trí thiết bị")
            }
            if (route?.bounds != null) TextButton(onClick = { surface?.fitRoute() }) { Text("Xem toàn tuyến") }
            if (online && message != null) TextButton(onClick = { retry++ }) { Text("Tải lại bản đồ") }
        }
    }
}

@Composable
private fun Attribution() {
    val links = TextLinkStyles(style = SpanStyle(color = MaterialTheme.colorScheme.primary,
        textDecoration = TextDecoration.Underline))
    Text(buildAnnotatedString {
        withLink(LinkAnnotation.Url(MapSource.PROVIDER, links)) { append("OpenFreeMap") }
        append("  ·  ")
        withLink(LinkAnnotation.Url(MapSource.SCHEMA, links)) { append("© OpenMapTiles") }
        append("  ·  ")
        withLink(LinkAnnotation.Url(MapSource.COPYRIGHT, links)) { append("© OpenStreetMap contributors") }
    }, modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp), style = MaterialTheme.typography.bodySmall)
}
