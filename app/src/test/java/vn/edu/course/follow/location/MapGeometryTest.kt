package vn.edu.course.follow.location

import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test

class MapGeometryTest {
    private val fix = GeoPoint(10.8, 106.7, 45.0, 1L)

    @Test fun accuracyRingIsClosedAndMeasuredInMetres() {
        for (p in listOf(fix, fix.copy(latitude = 72.0, longitude = 179.999, accuracy = 4800.0))) {
            val ring = p.accuracyRing()
            assertEquals(49, ring.size)
            assertEquals(ring.first(), ring.last())
            ring.forEach {
                val lat1 = Math.toRadians(p.latitude)
                val lat2 = Math.toRadians(it.latitude)
                val dLon = Math.toRadians(it.longitude - p.longitude)
                val a = sin((lat2-lat1)/2).pow(2) + cos(lat1) * cos(lat2) * sin(dLon/2).pow(2)
                assertEquals(p.accuracy, 12_742_017.6 * asin(sqrt(a)), .01)
            }
        }
    }

    @Test fun invalidAndPolarSamplesAreNeverProjected() {
        assertTrue(fix.renderable())
        assertFalse(fix.copy(latitude = 89.0).renderable())
        assertFalse(fix.copy(accuracy = Double.NaN).renderable())
        assertFalse(fix.copy(longitude = 181.0).renderable())
    }

    @Test fun zoomIsBoundedAndReflectsPrecision() {
        assertTrue(fix.copy(accuracy = 5000.0).initialZoom() < fix.initialZoom())
        assertEquals(16.0, fix.copy(accuracy = 1.0).initialZoom(), .001)
        assertTrue(fix.copy(latitude = -85.0, accuracy = 5000.0).initialZoom() in 2.0..16.0)
    }

    @Test fun bothStylesUseTheKeylessVectorService() {
        assertNotEquals(MapSource.style(false), MapSource.style(true))
        listOf(false, true).forEach { dark ->
            val uri = java.net.URI(MapSource.style(dark))
            assertEquals("https", uri.scheme)
            assertEquals("tiles.openfreemap.org", uri.host)
            assertNull(uri.query)
            assertNull(uri.userInfo)
        }
    }
}
