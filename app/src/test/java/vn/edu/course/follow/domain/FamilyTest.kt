package vn.edu.course.follow.domain

import org.junit.Assert.*
import org.junit.Test
import vn.edu.course.follow.presentation.FamilyState

class FamilyTest {
    @Test fun commaInEmailDomainIsFlaggedUntilCorrected() {
        assertTrue(hasCommaInEmailDomain("parent@example,com"))
        assertTrue(hasCommaInEmailDomain("parent@example，com"))
        assertFalse(hasCommaInEmailDomain("parent@example.com"))
        assertFalse(hasCommaInEmailDomain("parent+tag@school.edu.vn"))
        assertFalse(hasCommaInEmailDomain("parent"))
    }

    private val device = Device("A", "link1", "Máy A", 100_000, false, "idle", null)

    @Test fun pairingUsesOneCanonicalAlphabetAndLength() {
        assertEquals("AB23456789", Pairing.normalize(" ab23456789 "))
        assertTrue(Pairing.valid("AB23456789"))
        listOf("AB2345678", "AB234567890", "0123456789", "AB 3456789", "https://example.org")
            .forEach { assertFalse(Pairing.valid(it)) }
    }

    @Test fun staleOrMissingHeartbeatCannotIndicateOnline() {
        assertTrue(device.online(205_000))
        assertFalse(device.online(205_001))
        assertFalse(device.copy(lastSeen = null).online(100_000))
        assertFalse(device.online(0))
    }

    @Test fun selectedDeviceMustStillBeLinked() {
        val second = device.copy(id = "B", linkId = "link2")
        val state = FamilyState(true, devices = listOf(device, second), selectedId = "B")
        assertEquals(second, state.device)
        assertEquals(device, state.copy(devices = listOf(device)).device)
        assertNull(state.copy(devices = emptyList()).device)
    }
}
