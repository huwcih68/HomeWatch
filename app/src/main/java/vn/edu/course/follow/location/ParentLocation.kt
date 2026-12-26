package vn.edu.course.follow.location

import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private val dayFormat = DateTimeFormatter.ofPattern("dd/MM/yyyy")
private val timeFormat = DateTimeFormatter.ofPattern("HH:mm:ss")
private fun GeoPoint.time() = Instant.ofEpochMilli(capturedAtMs).atZone(ZoneId.systemDefault())
private fun GeoPoint.coordinates() = String.format(Locale.ROOT, "%.5f, %.5f", latitude, longitude)

@Composable
fun ParentLocation(deviceId: String, online: Boolean, sharing: Boolean, status: String) {
    val model = viewModel<LocationViewModel>()
    val ui by model.ui.collectAsStateWithLifecycle()
    var day by rememberSaveable(deviceId) { mutableStateOf<Long?>(null) }
    var picking by rememberSaveable(deviceId) { mutableStateOf(false) }
    val date = day?.let { LocalDate.ofEpochDay(it) }
    LifecycleStartEffect(deviceId, date) {
        model.show(deviceId, date)
        onStopOrDispose { model.stop() }
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = day == null, onClick = { day = null }, label = { Text("Vị trí mới nhất") })
            FilterChip(selected = day != null, onClick = { picking = true },
                label = { Text(date?.format(dayFormat) ?: "Lịch sử") })
        }
        if (picking) SelectDay(date ?: LocalDate.now(), { picking = false }) {
            day = it.toEpochDay()
            picking = false
        }
        when {
            ui.deviceId != deviceId || ui.date != date || ui.loading ->
                LinearProgressIndicator(Modifier.fillMaxWidth())
            ui.error != null -> {
                Text(ui.error.orEmpty(), color = MaterialTheme.colorScheme.error)
                TextButton(onClick = { model.show(deviceId, date) }) { Text("Thử lại") }
            }
            date != null -> key(deviceId, date) {
                History(ui.points) { model.show(deviceId, date) }
            }
            else -> {
                Text(
                    (if (online) "Trực tuyến" else "Ngoại tuyến") + " · " +
                        if (sharing && !online) "Không rõ trạng thái chia sẻ" else gpsLabel(status),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                val point = ui.latest
                if (point == null) {
                    Text("Chưa có vị trí được chia sẻ.", style = MaterialTheme.typography.titleMedium)
                } else {
                    val now by produceState(System.currentTimeMillis()) {
                        while (true) {
                            value = System.currentTimeMillis()
                            delay(5_000)
                        }
                    }
                    val connected = rememberMapConnectivity()
                    val current = connected && point.isCurrent(now, online, sharing, ui.cached, status)
                    key(deviceId) {
                        PositionMap(point, emptyList(), current, online = connected)
                        PointInfo(point, if (current) "Vị trí hiện tại" else "Ghi nhận lần cuối")
                    }
                    if (ui.cached) Text("Đang chờ đồng bộ với máy chủ.")
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SelectDay(initial: LocalDate, dismiss: () -> Unit, select: (LocalDate) -> Unit) {
    val picker = rememberDatePickerState(initialSelectedDateMillis =
        initial.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
    val selected = picker.selectedDateMillis?.let {
        Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()
    }
    DatePickerDialog(
        onDismissRequest = dismiss,
        confirmButton = {
            TextButton(
                enabled = selected != null && !selected.isAfter(LocalDate.now()),
                onClick = { selected?.let(select) }
            ) { Text("Xem ngày này") }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text("Hủy") } }
    ) { DatePicker(state = picker, title = null, showModeToggle = false) }
}

@Composable
private fun History(points: List<GeoPoint>, refresh: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween) {
        Text(if (points.isEmpty()) "Chưa có hành trình" else "${points.size} điểm ghi nhận",
            style = MaterialTheme.typography.titleMedium)
        TextButton(onClick = refresh) { Text("Cập nhật") }
    }
    if (points.isEmpty()) return
    var selected by remember(points) { mutableIntStateOf(points.lastIndex) }
    var page by remember(points) { mutableIntStateOf(points.lastIndex / 5) }
    val point = points[selected]
    PositionMap(point, points, false)
    PointInfo(point, "Điểm ${selected + 1} trong ngày")
    Text("Đường nối bỏ qua điểm sai số trên 150 m và khoảng trống trên 5 phút.",
        style = MaterialTheme.typography.bodySmall)
    Column {
        points.subList(page * 5, minOf(points.size, page * 5 + 5)).forEachIndexed { index, sample ->
            val position = page * 5 + index
            Surface(
                onClick = { selected = position },
                shape = MaterialTheme.shapes.medium,
                color = if (selected == position) MaterialTheme.colorScheme.secondaryContainer
                    else MaterialTheme.colorScheme.surface
            ) {
                Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(sample.time().format(timeFormat), style = MaterialTheme.typography.labelLarge)
                    Text(sample.coordinates(), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        if (points.size > 5) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { page-- }, enabled = page > 0) { Text("Trước") }
            Text("${page + 1} / ${points.lastIndex / 5 + 1}")
            TextButton(onClick = { page++ }, enabled = page < points.lastIndex / 5) { Text("Sau") }
        }
    }
}

@Composable
private fun PointInfo(point: GeoPoint, heading: String) {
    val context = LocalContext.current.applicationContext
    val address by produceState<String?>(null, point.latitude, point.longitude) {
        value = null
        value = resolveAddress(context, point) ?: "Chưa xác định được địa chỉ"
    }
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(heading, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Text(address ?: "Đang tìm địa chỉ…", style = MaterialTheme.typography.titleMedium)
            Text(point.coordinates(), style = MaterialTheme.typography.bodyMedium)
            Text("${point.time().format(timeFormat)} · ${point.time().format(dayFormat)} · ±${point.accuracy.roundToInt()} m",
                style = MaterialTheme.typography.bodySmall)
            if (point.accuracy > 100) Text("Vị trí gần đúng", style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Suppress("DEPRECATION")
private suspend fun resolveAddress(context: Context, point: GeoPoint): String? = try {
    if (!Geocoder.isPresent()) null else withTimeoutOrNull(10_000) {
        val geocoder = Geocoder(context, Locale.forLanguageTag("vi-VN"))
        if (Build.VERSION.SDK_INT >= 33) {
            suspendCancellableCoroutine<String?> { continuation ->
                geocoder.getFromLocation(point.latitude, point.longitude, 1, object : Geocoder.GeocodeListener {
                    override fun onGeocode(addresses: MutableList<Address>) {
                        if (continuation.isActive) continuation.resume(addresses.firstOrNull()?.getAddressLine(0))
                    }
                    override fun onError(errorMessage: String?) {
                        if (continuation.isActive) continuation.resume(null)
                    }
                })
            }
        } else withContext(Dispatchers.IO) {
            geocoder.getFromLocation(point.latitude, point.longitude, 1)?.firstOrNull()?.getAddressLine(0)
        }
    }
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    null
}
