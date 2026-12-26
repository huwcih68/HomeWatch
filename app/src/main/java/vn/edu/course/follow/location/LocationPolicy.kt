package vn.edu.course.follow.location

import java.time.LocalDate
import java.time.ZoneId

internal data class GeoPoint(
    val latitude: Double,
    val longitude: Double,
    val accuracy: Double,
    val capturedAtMs: Long
) {
    val valid get() = latitude in -90.0..90.0 && longitude in -180.0..180.0 &&
        accuracy > 0 && accuracy <= 5_000 && capturedAtMs > 0

    fun isFresh(nowMs: Long): Boolean =
        valid && nowMs - capturedAtMs in 0L..90_000L

    fun isCurrent(nowMs: Long, online: Boolean, sharing: Boolean, cached: Boolean, status: String) =
        isFresh(nowMs) && online && sharing && !cached && status in setOf("live", "approximate")
}

internal fun dayBounds(date: LocalDate, zone: ZoneId = ZoneId.systemDefault()): Pair<Long, Long> =
    date.atStartOfDay(zone).toInstant().toEpochMilli() to
        date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()

/** Never draw a straight route across long outages or very imprecise samples. */
internal fun segments(points: List<GeoPoint>): List<List<GeoPoint>> {
    val lines = mutableListOf<List<GeoPoint>>()
    var line = mutableListOf<GeoPoint>()
    for (point in points) {
        if (!point.valid || point.accuracy > 150 ||
            (line.isNotEmpty() && point.capturedAtMs - line.last().capturedAtMs !in 1..300_000L)
        ) {
            if (line.size > 1) lines.add(line)
            line = mutableListOf()
        }
        if (point.valid && point.accuracy <= 150) line.add(point)
    }
    if (line.size > 1) lines.add(line)
    return lines
}

internal fun gpsLabel(status: String) = when (status) {
    "starting" -> "Đang xác nhận liên kết"
    "waiting" -> "Đang tìm vị trí"
    "live" -> "Đang chia sẻ vị trí"
    "approximate" -> "Đang chia sẻ vị trí gần đúng"
    "low_accuracy" -> "Tín hiệu yếu, chưa gửi được vị trí mới"
    "gps_off" -> "Dịch vụ vị trí đang tắt"
    "offline" -> "Mất mạng, sẽ thử lại khi có kết nối"
    "unavailable" -> "Chưa xác định được vị trí"
    "permission_denied" -> "Chưa cấp quyền vị trí"
    "notifications_off" -> "Hãy bật thông báo để chia sẻ vị trí"
    "unlinked" -> "Liên kết không còn hiệu lực"
    "error" -> "Không thể cập nhật vị trí"
    else -> "Đã dừng chia sẻ vị trí"
}
