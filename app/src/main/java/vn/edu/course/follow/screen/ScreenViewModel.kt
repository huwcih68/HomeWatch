package vn.edu.course.follow.screen

import android.app.Application
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import vn.edu.course.follow.data.ApiException
import vn.edu.course.follow.data.Cloud
import java.io.IOException

internal data class SessionUi(
    val id: String? = null,
    val status: String = "idle",
    val expiresAt: Long = 0,
    val quality: Int = 720,
    val busy: Boolean = false,
    val error: String? = null
)

internal class ScreenViewModel(app: Application) : AndroidViewModel(app) {
    val state = MutableStateFlow(SessionUi())
    private var listener: Job? = null
    private var expiry: Job? = null
    private var device: String? = null
    private var parent = false
    private var dismissed: String? = null
    private var operation: Job? = null

    fun observe(deviceId: String?, sessionId: String?) {
        if (device == deviceId && sessionId == state.value.id && listener != null) return
        listener?.cancel()
        listener = null
        expiry?.cancel()
        if (device != deviceId || sessionId != state.value.id) {
            ScreenRuntime.viewer.value?.takeIf { it.id != sessionId }?.close()
        }
        device = deviceId
        parent = deviceId != null
        if (sessionId == null) {
            state.value = SessionUi()
            return
        }
        state.value = SessionUi(id = sessionId, status = "loading")
        expiry = viewModelScope.launch {
            delay(12_000)
            if (state.value.id == sessionId && state.value.status == "loading") {
                state.update { it.copy(status = "unavailable", error = "Chưa thể xác minh phiên. Đang chờ kết nối mạng.") }
            }
        }
        listener = viewModelScope.launch {
            ScreenRepository.refreshes(sessionId) {
                if (state.value.status == "active") ScreenPolicy.VERIFY_INTERVAL else 4_000L
            }.collect {
                val snap = try {
                    ScreenRepository.session(sessionId)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (failure: Exception) {
                    if (failure is IOException && !(failure is ApiException && failure.denied)) return@collect
                    if (state.value.id == sessionId) {
                        endLocal(sessionId)
                        state.update { it.copy(status = "ended", error = "Không đọc được thông tin phiên.") }
                    }
                    cancel()
                    return@collect
                }
                if (state.value.id != sessionId || device != deviceId || dismissed == sessionId) return@collect
                val expiresAt = snap.expiresAtMs
                val status = snap.status
                if (expiresAt <= System.currentTimeMillis() || status == "ended" ||
                    !snap.belongsTo(FirebaseAuth.getInstance().currentUser?.uid, deviceId)) {
                    endLocal(sessionId)
                    state.update { it.copy(status = "ended", busy = false) }
                    cancel()
                    return@collect
                }
                state.value = SessionUi(sessionId, status, expiresAt, snap.quality)
                expiry?.cancel()
                expiry = viewModelScope.launch {
                    delay((expiresAt - System.currentTimeMillis()).coerceAtLeast(0))
                    if (state.value.id == sessionId) state.update { it.copy(status = "ended", busy = false) }
                }
                if (parent && status == "active" && dismissed != sessionId &&
                    ScreenRuntime.viewer.value?.id != sessionId) {
                    val peer = ScreenPeer(getApplication(), sessionId, requireNotNull(deviceId), false) { reason, notifyServer ->
                        if (ScreenRuntime.viewer.value?.id == sessionId) ScreenRuntime.viewer.value = null
                        dismissed = sessionId
                        if (state.value.id == sessionId) state.update { it.copy(status = "ended", busy = false) }
                        if (reason != null) ScreenRuntime.error.value = reason
                        if (notifyServer) ScreenRuntime.end(sessionId)
                    }
                    ScreenRuntime.viewer.value = peer
                    peer.start()
                }
            }
        }
    }

    private fun endLocal(sessionId: String) {
        val local = if (parent) ScreenRuntime.viewer.value else ScreenRuntime.sender.value
        if (local?.id == sessionId) local.close(notifyServer = false)
    }

    fun request(deviceId: String, quality: Int) {
        if (operation?.isActive == true) return
        ScreenRuntime.error.value = null
        state.update { it.copy(busy = true, error = null) }
        operation = viewModelScope.launch {
            try {
                val result = Cloud.call("requestScreen", mapOf("deviceId" to deviceId, "quality" to quality))
                val id = requireNotNull(result["sessionId"] as? String)
                if (device != deviceId) ScreenRuntime.end(id)
                else if (state.value.id != id) observe(deviceId, id)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                state.update { it.copy(busy = false, error = "Chưa gửi được yêu cầu. Kiểm tra mạng hoặc thử lại sau.") }
            }
        }
    }

    fun denyOrStop() {
        val id = state.value.id ?: return
        dismissed = id
        val local = if (parent) ScreenRuntime.viewer.value else ScreenRuntime.sender.value
        if (local?.id == id) local.close() else ScreenRuntime.end(id)
        state.update { it.copy(status = "ended", busy = false) }
    }

    fun accept(context: Context, sessionId: String, consent: Intent) {
        val session = state.value
        if (session.id != sessionId || session.status != "requested" ||
            session.expiresAt <= System.currentTimeMillis()) {
            state.update { it.copy(error = "Yêu cầu đã hết hạn.") }
            return
        }
        ScreenRuntime.error.value = null
        try {
            check(context.canNotifyScreen())
            ContextCompat.startForegroundService(context, Intent(context, ProjectionService::class.java)
                .putExtra("sessionId", sessionId).putExtra("consent", consent))
        } catch (_: Exception) {
            state.update { it.copy(error = "Không thể chia sẻ. Kiểm tra quyền thông báo và gửi yêu cầu mới.") }
            denyOrStop()
        }
    }

    fun leaveViewer() {
        if (!parent) return
        if (state.value.status in listOf("active", "requested")) denyOrStop()
        observe(null, null)
    }

    override fun onCleared() {
        listener?.cancel()
        if (parent) ScreenRuntime.viewer.value?.close()
    }
}
