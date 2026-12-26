package vn.edu.course.follow.screen

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.isActive
import vn.edu.course.follow.data.ApiException
import vn.edu.course.follow.data.Cloud
import java.io.IOException

/** WSS hints trigger authenticated reads. Only a fresh server response can extend the local lease. */
internal object ScreenRepository {
    // Sign-out may race composition disposal. The accompanying REST read then gets an explicit denial.
    private fun events(): Flow<Map<String, Any?>> = flow { emitAll(Cloud.events()) }
        .catch { if (it !is ApiException || !it.denied) throw it }

    suspend fun session(id: String): ScreenSession =
        ScreenSession.parse(id, Cloud.call("getScreen", mapOf("sessionId" to id)))

    fun refreshes(id: String, period: () -> Long): Flow<Unit> = merge(
        events().filter {
            it["type"] == "connected" || (it["type"] == "screen" && it["sessionId"] == id)
        }.map { Unit },
        flow {
            while (currentCoroutineContext().isActive) {
                emit(Unit)
                delay(period())
            }
        }
    ).conflate()

    // Null means REST catch-up. Preserve every live signal while a catch-up request is in flight.
    fun signaling(id: String, period: () -> Long): Flow<Map<*, *>?> = merge(
        events().filter {
            it["type"] == "connected" || (it["type"] == "signal" && it["sessionId"] == id)
        }.map { it["message"] as? Map<*, *> },
        flow<Map<*, *>?> {
            while (currentCoroutineContext().isActive) {
                emit(null)
                delay(period())
            }
        }
    ).buffer(512)

    suspend fun signals(id: String, afterSeq: Long): List<*> =
        Cloud.call("listSignals", mapOf("sessionId" to id, "afterSeq" to afterSeq))["messages"] as List<*>

    suspend fun send(id: String, messageId: String, type: String, data: String) {
        // The server accepts identical retries for the same sender and message ID.
        val args = mapOf("sessionId" to id, "messageId" to messageId, "type" to type, "data" to data)
        if (Cloud.sendSignal(args)) return
        var retryDelay = 250L
        while (currentCoroutineContext().isActive) {
            try {
                Cloud.call("signalScreen", args)
                return
            } catch (failure: IOException) {
                if (failure is ApiException && failure.status in 400..499 && failure.status !in setOf(408, 429)) {
                    throw failure
                }
                delay(retryDelay)
                retryDelay = (retryDelay * 2).coerceAtMost(4_000L)
            }
        }
    }
}
