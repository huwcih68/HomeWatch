package vn.edu.course.follow.location

import kotlin.math.*

internal object MapSource {
    const val LIGHT = "https://tiles.openfreemap.org/styles/liberty"
    const val DARK = "https://tiles.openfreemap.org/styles/dark"
    const val PROVIDER = "https://openfreemap.org/"
    const val SCHEMA = "https://openmaptiles.org/"
    const val COPYRIGHT = "https://www.openstreetmap.org/copyright"

    fun style(dark: Boolean) = if (dark) DARK else LIGHT
}

internal data class MapCoordinate(val latitude: Double, val longitude: Double)

internal const val MERCATOR_LIMIT = 85.05112878
internal fun GeoPoint.renderable() = valid && abs(latitude) <= MERCATOR_LIMIT

/** A geographic polygon keeps the accuracy radius in metres as the camera zooms. */
internal fun GeoPoint.accuracyRing(): List<MapCoordinate> {
    require(renderable())
    val arc = accuracy / 6_371_008.8
    val lat = Math.toRadians(latitude)
    val sinLat = sin(lat)
    val cosLat = cos(lat)
    val sinArc = sin(arc)
    val cosArc = cos(arc)
    return buildList {
        repeat(48) { index ->
            val bearing = -2.0 * PI * index / 48
            val y = asin((sinLat * cosArc + cosLat * sinArc * cos(bearing)).coerceIn(-1.0, 1.0))
            val x = atan2(sin(bearing) * sinArc * cosLat, cosArc - sinLat * sin(y))
            add(MapCoordinate(Math.toDegrees(y).coerceIn(-MERCATOR_LIMIT, MERCATOR_LIMIT),
                longitude + Math.toDegrees(x)))
        }
        add(first())
    }
}

internal fun GeoPoint.initialZoom(): Double {
    // Fit even approximate locations without suggesting street-level precision.
    val metresPerPixelAtZero = 78_271.52 * cos(Math.toRadians(latitude))
    return log2(metresPerPixelAtZero * 90 / accuracy).coerceIn(2.0, 16.0)
}
