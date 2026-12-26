package vn.edu.course.follow.location

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocationPolicyTest {
    private val fix = GeoPoint(10.8, 106.7, 14.0, 1_000_000L)

    @Test fun invalidCoordinatesAndUnboundedAccuracyAreRejected() {
        assertTrue(fix.valid)
        assertFalse(fix.copy(accuracy = 0.0).valid)
        assertFalse(fix.copy(accuracy = Double.NaN).valid)
        assertFalse(fix.copy(accuracy = 5000.1).valid)
        assertFalse(fix.copy(latitude = -90.1).valid)
        assertFalse(fix.copy(longitude = Double.POSITIVE_INFINITY).valid)
        assertFalse(fix.copy(capturedAtMs = 0).valid)
    }

    @Test fun onlyFreshOnlineConfirmedFixesCountAsCurrent() {
        fun current(age: Long = 0, online: Boolean = true, active: Boolean = true,
                    cached: Boolean = false, status: String = "live") =
            fix.isCurrent(fix.capturedAtMs + age, online, active, cached, status)
        assertTrue(current())
        assertTrue(current(age = 90_000, status = "approximate"))
        assertFalse(current(age = 90_001))
        assertFalse(current(age = -1))
        assertFalse(current(cached = true))
        assertFalse(current(active = false))
        assertFalse(current(online = false))
        assertFalse(current(status = "gps_off"))
        assertFalse(current(status = "waiting"))
    }

    @Test fun routeDoesNotBridgeLowAccuracyOrLongInterruptions() {
        fun at(ms: Long) = fix.copy(capturedAtMs = ms)
        val samples = listOf(at(1), at(2), at(3).copy(accuracy = 400.0), at(4), at(5), at(400_000), at(400_001))
        assertEquals(listOf(listOf(at(1), at(2)), listOf(at(4), at(5)), listOf(at(400_000), at(400_001))),
            segments(samples))
        assertTrue(segments(listOf(fix)).isEmpty())
    }

    @Test fun dayBoundsUseLocalMidnightAndAnExclusiveUpperBound() {
        val (start, end) = dayBounds(LocalDate.parse("2026-07-10"), ZoneId.of("Asia/Ho_Chi_Minh"))
        assertEquals(Instant.parse("2026-07-09T17:00:00Z").toEpochMilli(), start)
        assertEquals(Instant.parse("2026-07-10T17:00:00Z").toEpochMilli(), end)
    }

    @Test fun daylightSavingUsesNextCalendarDayRatherThanTwentyFourHours() {
        val (start, end) = dayBounds(LocalDate.parse("2026-03-08"), ZoneId.of("America/New_York"))
        assertEquals(23 * 3_600_000L, end - start)
    }
}
