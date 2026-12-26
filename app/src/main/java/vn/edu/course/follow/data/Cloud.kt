package vn.edu.course.follow.data

import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.tasks.await
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import vn.edu.course.follow.BuildConfig
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException

class ApiException(val status: Int, val code: String = "") : IOException("HTTP $status") {
    val denied get() = status in setOf(401, 403, 404, 410)
}

internal class AppCheckUnavailable(cause: Exception) : IOException("Firebase App Check unavailable", cause)

internal typealias JsonMap = Map<String, Any?>

internal fun JSONObject.asMap(): JsonMap = keys().asSequence().associateWith { this[it].unpack() }
private fun Any?.unpack(): Any? = when {
    this === JSONObject.NULL -> null
    this is JSONObject -> asMap()
    this is JSONArray -> List(length()) { get(it).unpack() }
    else -> this
}

/** All client requests, including WebSocket upgrades, use the same authenticated HTTPS origin. */
object Cloud {
    private val auth get() = FirebaseAuth.getInstance()
    private val client = OkHttpClient.Builder()
        .followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .connectTimeout(10, TimeUnit.SECONDS)
        .callTimeout(20, TimeUnit.SECONDS)
        .pingInterval(15, TimeUnit.SECONDS)
        .build()
    private val contentType = "application/json; charset=utf-8".toMediaType()
    @Volatile private var channel: EventChannel? = null

    private suspend fun request(action: String, uid: String, refresh: Boolean): Request.Builder {
        val user = auth.currentUser?.takeIf { it.uid == uid } ?: throw ApiException(401)
        val token = user.getIdToken(refresh).await().token ?: throw ApiException(401)
        val proof = try {
            FirebaseAppCheck.getInstance().getAppCheckToken(refresh).await().token
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            throw AppCheckUnavailable(failure)
        }
        if (auth.currentUser?.uid != uid) throw ApiException(401)
        return apiRequest(BuildConfig.HOMEWATCH_API_URL, action, token, proof)
    }

    suspend fun call(name: String, args: Map<String, Any> = emptyMap()): JsonMap {
        val uid = auth.currentUser?.uid ?: throw ApiException(401)
        val body = JSONObject(args).toString().toRequestBody(contentType)
        for (attempt in 0..1) {
            val request = request(name, uid, attempt != 0).post(body).build()
            try {
                currentCoroutineContext().ensureActive()
                val result = client.newCall(request).awaitJson()
                if (auth.currentUser?.uid != uid) throw ApiException(401)
                return result
            } catch (e: ApiException) {
                // Retry only an explicit authentication rejection, never an ambiguous write.
                if (e.status != 401 || attempt != 0 || auth.currentUser?.uid != uid) throw e
            }
        }
        throw ApiException(401)
    }

    @Synchronized private fun eventChannel(uid: String): EventChannel {
        channel?.let { if (it.uid == uid) return it else it.shutdown() }
        return EventChannel(uid, client) { force -> request("events", uid, force).build() }
            .also { channel = it }
    }

    fun events(): SharedFlow<JsonMap> =
        eventChannel(auth.currentUser?.uid ?: throw ApiException(401)).events

    suspend fun sendSignal(args: Map<String, Any>): Boolean =
        channel?.takeIf { it.uid == auth.currentUser?.uid }?.sendSignal(args) ?: false

    @Synchronized fun disconnect() {
        channel?.shutdown()
        channel = null
    }
}

internal fun apiRequest(origin: String, action: String, idToken: String, appCheck: String): Request.Builder {
    require(origin.startsWith("https://") && action.matches(Regex("[a-zA-Z][a-zA-Z0-9]*")))
    require(idToken.isNotBlank() && appCheck.isNotBlank())
    return Request.Builder()
        .url("$origin/api/v1/$action")
        .header("Authorization", "Bearer $idToken")
        .header("X-Firebase-AppCheck", appCheck)
        .header("X-Request-Id", UUID.randomUUID().toString())
        .header("X-Request-Time", System.currentTimeMillis().toString())
        .header("Cache-Control", "no-store")
}

internal suspend fun Call.awaitJson(): JsonMap = suspendCancellableCoroutine { pending ->
    pending.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            pending.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
            pending.resumeWith(runCatching {
                response.use {
                    val text = it.body.string()
                    if (!it.isSuccessful) {
                        val code = runCatching { JSONObject(text).optString("code") }.getOrNull().orEmpty()
                        throw ApiException(it.code, code)
                    }
                    JSONObject(text).asMap()
                }
            })
        }
    })
}
