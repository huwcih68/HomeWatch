package vn.edu.course.follow.location

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import vn.edu.course.follow.data.ApiException
import vn.edu.course.follow.data.Cloud
import vn.edu.course.follow.data.snapshots

internal class LocationRepository @Inject constructor() {
    suspend fun open(deviceId: String): String {
        val grant = Cloud.call("openLocation", mapOf("deviceId" to deviceId))
        return (grant["linkId"] as? String)?.takeIf { it.isNotBlank() } ?: error("Missing location grant")
    }

    private fun point(value: Any?): GeoPoint? {
        val data = value as? Map<*, *> ?: return null
        return GeoPoint(
            (data["latitude"] as? Number)?.toDouble() ?: return null,
            (data["longitude"] as? Number)?.toDouble() ?: return null,
            (data["accuracy"] as? Number)?.toDouble() ?: return null,
            (data["capturedAtMs"] as? Number)?.toLong() ?: return null
        ).takeIf { it.valid }
    }

    fun latest(deviceId: String, linkId: String) = snapshots("location", deviceId) {
        point(Cloud.call("getLocation", mapOf("deviceId" to deviceId, "linkId" to linkId))["point"])
    }

    suspend fun history(deviceId: String, linkId: String, date: LocalDate): List<GeoPoint> {
        val (start, end) = dayBounds(date)
        val args = mutableMapOf<String, Any>(
            "deviceId" to deviceId, "linkId" to linkId, "fromMs" to start, "toMs" to end
        )
        return buildList {
            var after = start - 1
            while (true) {
                val page = Cloud.call("locationHistory", args)
                val rows = page["points"] as? List<*> ?: error("Missing points")
                rows.mapNotNull(::point).filterTo(this) { it.capturedAtMs in start until end }
                val next = (page["nextAfterMs"] as? Number)?.toLong() ?: break
                check(next > after && next < end)
                after = next
                args["afterMs"] = next
            }
        }
    }
}

internal data class MapUi(
    val deviceId: String = "",
    val latest: GeoPoint? = null,
    val cached: Boolean = true,
    val date: LocalDate? = null,
    val points: List<GeoPoint> = emptyList(),
    val loading: Boolean = true,
    val error: String? = null
)

@HiltViewModel
internal class LocationViewModel @Inject constructor(
    private val repository: LocationRepository
) : ViewModel() {
    private val _ui = MutableStateFlow(MapUi())
    val ui = _ui.asStateFlow()
    private var job: Job? = null

    fun show(deviceId: String, date: LocalDate?) {
        stop()
        _ui.value = MapUi(deviceId = deviceId, date = date)
        job = viewModelScope.launch {
            while (isActive) {
                try {
                    coroutineScope {
                        val linkId = repository.open(deviceId)
                        // A grant lasts 5 minutes. Refresh only while the GPS tab is visible.
                        launch {
                            while (isActive) {
                                delay(240_000)
                                check(repository.open(deviceId) == linkId)
                            }
                        }
                        if (date == null) {
                            repository.latest(deviceId, linkId).collect { point ->
                                _ui.update { it.copy(latest = point, cached = false, loading = false) }
                            }
                        } else {
                            val points = repository.history(deviceId, linkId, date)
                            _ui.update { it.copy(points = points, loading = false) }
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    val denied = failure is ApiException && failure.denied
                    _ui.value = MapUi(
                        deviceId = deviceId, date = date, loading = false,
                        error = if (denied) "Bạn không còn quyền xem vị trí này."
                        else "Chưa tải được vị trí. Hãy kiểm tra kết nối."
                    )
                    if (denied) break
                    delay(20_000)
                }
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        _ui.value = MapUi()
    }
}
