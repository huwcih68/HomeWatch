package vn.edu.course.follow.screen

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ScreenProtocolTest {
    private val id = "ABCD1234EFGH5678IJKL"
    private val session = mapOf(
        "sessionId" to id, "parentId" to "parent", "deviceId" to "child",
        "status" to "requested", "quality" to 720, "expiresAtMs" to 2_000_000_000_000L
    )

    private fun signal(seq: Long, key: String, type: String = "candidate") = mapOf(
        "seq" to seq, "messageId" to key, "senderId" to "child", "type" to type, "data" to "{}"
    )

    @Test fun rejectsCrossAccountOrCrossDeviceSession() {
        val parsed = ScreenSession.parse(id, session)
        assertTrue(parsed.belongsTo("child", null))
        assertTrue(parsed.belongsTo("parent", "child"))
        assertFalse(parsed.belongsTo("parent", "another-child"))
        assertFalse(parsed.belongsTo("another-parent", "child"))
        assertFalse(parsed.belongsTo("parent", null))
        assertFalse(parsed.belongsTo(null, null))
        assertTrue(runCatching { ScreenSession.parse("different", session) }.isFailure)
        assertTrue(runCatching { ScreenSession.parse(id, session + ("quality" to 2160)) }.isFailure)
    }

    @Test fun catchUpFillsGapsAndDoesNotRepeatLiveMessages() = runBlocking {
        val inbox = SignalCursor("child", sending = false)
        val received = mutableListOf<Long>()
        val first = signal(1, "c0", "offer")
        val third = signal(3, "c1")
        inbox.push(third) { received.add(it.seq) }
        assertEquals(0L, inbox.afterSeq)
        inbox.consume(listOf(first, third)) { received.add(it.seq) }
        inbox.push(first) { fail("Replayed offer") }
        inbox.consume(listOf(first, third)) { fail("Replayed REST page") }
        assertEquals(listOf(3L, 1L), received)
        assertEquals(3L, inbox.afterSeq)
    }

    @Test fun malformedOrUnauthorizedSignalNeverAdvancesTheCursor() = runBlocking {
        val inbox = SignalCursor("child", sending = false)
        listOf(
            signal(1, "p1"), signal(1, "c500"), signal(1, "c01"), signal(1, "c1", "answer"),
            signal(1, "c2") + ("senderId" to "intruder"),
            signal(1, "c3") + ("data" to "a".repeat(4097))
        ).forEach { message ->
            val error = runCatching { inbox.consume(listOf(message)) { throw AssertionError() } }.exceptionOrNull()
            assertTrue(error is IllegalArgumentException)
            assertEquals(0L, inbox.afterSeq)
        }
    }

    @Test fun failedDeliveryCanBeRetried() = runBlocking {
        val inbox = SignalCursor("child", sending = false)
        val page = listOf(signal(4L, "c4", "offer"))
        runCatching { inbox.consume(page) { error("consumer stopped") } }
        assertEquals(0L, inbox.afterSeq)
        inbox.consume(page) { assertEquals("offer", it.type) }
        assertEquals(4L, inbox.afterSeq)
    }
}
