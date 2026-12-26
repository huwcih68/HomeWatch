package vn.edu.course.follow.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference
import kotlin.random.Random

/** One authenticated WSS connection per signed-in account, only while a consumer is active. */
internal class EventChannel(
    val uid: String,
    private val client: OkHttpClient,
    private val handshake: suspend (refresh: Boolean) -> Request
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val socket = AtomicReference<WebSocket?>()
    private val acks = ConcurrentHashMap<String, CompletableDeferred<Boolean>>()
    private var failures = 0
    private var refresh = false

    val events = callbackFlow<JsonMap> {
        // OkHttp upgrades HTTPS to secure WebSocket without putting tokens in a URL.
        val request = handshake(refresh)
        val ws = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (!isActive) {
                    webSocket.cancel()
                    return
                }
                socket.set(webSocket)
                failures = 0
                refresh = false
                trySend(mapOf("type" to "connected"))
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (socket.get() !== webSocket) return
                val event = runCatching { JSONObject(text).asMap() }.getOrNull()
                if (event == null) {
                    close(IOException("Invalid event"))
                    return
                }
                when (event["type"]) {
                    "ack" -> (event["requestId"] as? String)?.let { acks[it]?.complete(event["ok"] == true) }
                    "location", "devices", "screen", "signal" ->
                        if (!trySend(event).isSuccess) close(IOException("Event stream overflow"))
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
                close(if (code == 4401) ApiException(401) else IOException("Socket closing"))
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                close(IOException("Socket closed"))
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                close(if (response != null) ApiException(response.code) else t)
            }
        })
        awaitClose {
            socket.compareAndSet(ws, null)
            ws.cancel()
            acks.values.forEach { it.complete(false) }
        }
    }.retryWhen { cause, _ ->
        if (cause is CancellationException) return@retryWhen false
        refresh = cause is ApiException && cause.status == 401
        emit(mapOf("type" to "disconnected"))
        delay((1_000L shl failures.coerceAtMost(4)) + Random.nextLong(500))
        failures++
        true
    }.shareIn(scope, SharingStarted.WhileSubscribed(), replay = 0)

    suspend fun sendSignal(args: Map<String, Any>): Boolean {
        val ws = socket.get() ?: return false
        val id = UUID.randomUUID().toString()
        val wire = JSONObject().put("type", "sendSignal").put("requestId", id)
            .put("requestTime", System.currentTimeMillis()).put("data", JSONObject(args)).toString()
        val ack = CompletableDeferred<Boolean>()
        acks[id] = ack
        return try {
            ws.send(wire) && withTimeoutOrNull(2_000L) { ack.await() } == true
        } finally {
            acks.remove(id)
        }
    }

    fun shutdown() {
        socket.getAndSet(null)?.cancel()
        scope.cancel()
    }
}
