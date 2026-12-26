package vn.edu.course.follow.data

import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Loopback only. The in-memory test CA is never added to the application's trust store. */
class TransportTest {
    private val server = MockWebServer()
    private lateinit var client: OkHttpClient
    private lateinit var origin: String

    @Before fun setup() {
        val certificate = HeldCertificate.Builder()
            .addSubjectAlternativeName("localhost").addSubjectAlternativeName("127.0.0.1").build()
        val tls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        val trust = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        server.protocols = listOf(Protocol.HTTP_1_1)
        server.useHttps(tls.sslSocketFactory())
        server.start()
        origin = server.url("/").toString().removeSuffix("/")
        client = OkHttpClient.Builder().sslSocketFactory(trust.sslSocketFactory(), trust.trustManager).build()
    }

    @After fun close() {
        client.connectionPool.evictAll()
        client.dispatcher.executorService.shutdown()
        server.close()
    }

    private fun request(action: String) = apiRequest(origin, action, "id-test", "proof-test")

    @Test fun authenticatedHttpsUsesFreshNonceAndPreservesNestedJson() = runBlocking {
        server.enqueue(MockResponse.Builder().body(
            """{"devices":[{"name":"Máy thử","lastSeenMs":1800000000000,"sessionId":null}]}"""
        ).build())
        val call = request("listDevices").post("{}".toRequestBody()).build()
        val data = client.newCall(call).awaitJson()
        val row = (data["devices"] as List<*>).single() as Map<*, *>
        assertEquals("Máy thử", row["name"])
        assertEquals(1800000000000L, row["lastSeenMs"])
        assertNull(row["sessionId"])
        val received = requireNotNull(server.takeRequest(3, TimeUnit.SECONDS))
        assertEquals("POST", received.method)
        assertEquals("/api/v1/listDevices", received.target)
        assertEquals("Bearer id-test", received.headers["Authorization"])
        assertEquals("proof-test", received.headers["X-Firebase-AppCheck"])
        val id = UUID.fromString(received.headers["X-Request-Id"])
        assertEquals(4, id.version())
        assertNotEquals(id.toString(), request("listDevices").build().header("X-Request-Id"))
        assertTrue(received.headers["X-Request-Time"]!!.toLong() <= System.currentTimeMillis())
    }

    @Test fun denialDoesNotExposeRemoteMessage() = runBlocking {
        server.enqueue(MockResponse.Builder().code(403)
            .body("""{"code":"permission-denied","message":"private-device-id"}""").build())
        val failure = runCatching { client.newCall(request("getLocation").build()).awaitJson() }
            .exceptionOrNull() as ApiException
        assertTrue(failure.denied)
        assertEquals("permission-denied", failure.code)
        assertFalse(failure.toString().contains("private-device-id"))
    }

    @Test fun websocketAuthenticatesAndMatchesOnlyItsOwnAcknowledgement() = runBlocking {
        val payload = mapOf("type" to "candidate", "messageId" to "c1", "sessionId" to "session-test")
        server.enqueue(MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                val message = JSONObject(text)
                val valid = message.getString("type") == "sendSignal" &&
                    message.getJSONObject("data").getString("messageId") == "c1" &&
                    UUID.fromString(message.getString("requestId")).version() == 4 &&
                    message.getLong("requestTime") > 0
                webSocket.send("""{"type":"ack","requestId":"wrong","ok":false}""")
                webSocket.send(JSONObject().put("type", "ack").put("requestId", message["requestId"])
                    .put("ok", valid).toString())
                webSocket.send("""{"type":"devices","deviceId":"device-test"}""")
            }
        }).build())
        val channel = EventChannel("uid-test", client) { request("events").build() }
        try {
            withTimeout(10_000) {
                val hint = async { channel.events.first { it["type"] == "devices" } }
                channel.events.first { it["type"] == "connected" }
                assertTrue(channel.sendSignal(payload))
                assertEquals("device-test", hint.await()["deviceId"])
                val upgrade = requireNotNull(server.takeRequest(3, TimeUnit.SECONDS))
                assertEquals("/api/v1/events", upgrade.target)
                assertEquals("Bearer id-test", upgrade.headers["Authorization"])
                assertEquals(1, server.requestCount)
            }
        } finally { channel.shutdown() }
    }

    @Test fun rejectsCleartextAndPathInjection() {
        assertThrows(IllegalArgumentException::class.java) { apiRequest("http://localhost", "events", "id", "proof") }
        assertThrows(IllegalArgumentException::class.java) { request("../other") }
    }
}
