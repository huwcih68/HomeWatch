package vn.edu.course.follow.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.firebase.FirebaseException
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.auth.FirebaseAuthException
import java.io.IOException
import java.io.InterruptedIOException
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import vn.edu.course.follow.BuildConfig
import vn.edu.course.follow.data.ApiException
import vn.edu.course.follow.data.AppCheckUnavailable
import vn.edu.course.follow.domain.*
import vn.edu.course.follow.location.GpsState
import javax.inject.Inject

data class FamilyState(
    val configured: Boolean,
    val account: Account? = null,
    val devices: List<Device> = emptyList(),
    val selectedId: String? = null,
    val pair: PairCode? = null,
    val loading: Boolean = false,
    val busy: Boolean = false,
    val error: String? = null,
    val syncError: String? = null,
    val notificationError: Boolean = false
) {
    val device get() = devices.find { it.id == selectedId } ?: devices.firstOrNull()
}

@HiltViewModel
class FamilyViewModel @Inject constructor(private val repo: FamilyRepository) : ViewModel() {
    private val mutable = MutableStateFlow(FamilyState(repo.configured))
    val state = mutable.asStateFlow()
    private var watch: Job? = null
    private var timeout: Job? = null

    init { refresh() }

    fun refresh() {
        watch?.cancel()
        timeout?.cancel()
        val user = repo.account
        mutable.value = FamilyState(repo.configured, account = user, loading = user != null)
        if (user == null) return
        timeout = viewModelScope.launch {
            delay(12_000)
            mutable.update {
                if (it.loading && it.syncError == null) it.copy(syncError = "Đồng bộ mất nhiều thời gian hơn dự kiến. Hãy thử lại.") else it
            }
        }
        watch = viewModelScope.launch {
            val preferred = if (!user.child) repo.selected(user.uid) else null
            repo.devices(user).retryWhen { cause, attempt ->
                if (cause is ApiException && cause.denied) return@retryWhen false
                if (cause is AppCheckUnavailable || attempt >= 1) {
                    mutable.update { it.copy(syncError = syncErrorLabel(cause)) }
                }
                delay(if (cause is AppCheckUnavailable) 60_000L else 1500L shl attempt.coerceAtMost(4).toInt())
                true
            }.catch { cause ->
                mutable.update { it.copy(loading = false, syncError = syncErrorLabel(cause), devices = emptyList()) }
            }.collect { devices ->
                timeout?.cancel()
                mutable.update { old ->
                    val id = old.selectedId ?: preferred
                    old.copy(loading = false, syncError = null, devices = devices,
                        selectedId = devices.find { it.id == id }?.id ?: devices.firstOrNull()?.id,
                        pair = if (devices.any { it.id !in old.devices.map(Device::id) }) null else old.pair)
                }
            }
        }
    }

    fun message(text: String?) = mutable.update { it.copy(error = text) }

    private fun execute(block: suspend () -> Unit) {
        if (state.value.busy) return
        if (!repo.configured) return message(
            if (!BuildConfig.FIREBASE_CONFIGURED) "Bản cài đặt này chưa được kết nối với Firebase."
            else "Thiếu địa chỉ máy chủ. Cấu hình HOMEWATCH_API_URL trong local.properties và build lại."
        )
        mutable.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            try { block() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (repo.account != state.value.account) refresh()
                message(errorLabel(e))
            } finally { mutable.update { it.copy(busy = false) } }
        }
    }

    fun authenticate(email: String, password: String, register: Boolean) = execute {
        repo.authenticate(email.trim(), password, register)
        refresh()
    }

    fun pair(code: String, name: String) = execute {
        repo.pair(Pairing.normalize(code), name.trim())
        refresh()
    }

    fun generate() = execute {
        val pair = repo.createPairing()
        mutable.update { it.copy(pair = pair) }
    }

    fun closeCode() = mutable.update { it.copy(pair = null) }

    fun select(device: Device) {
        val uid = state.value.account?.uid ?: return
        mutable.update { it.copy(selectedId = device.id) }
        viewModelScope.launch { runCatching { repo.select(uid, device.id) } }
    }

    fun unlink(device: Device) = execute {
        repo.unlink(device.id)
        if (repo.account?.child == true) {
            repo.signOut()
            refresh()
        } else mutable.update { s -> s.copy(devices = s.devices.filterNot { it.id == device.id }) }
    }

    fun signOut() {
        if (state.value.busy || (state.value.account?.child == true && state.value.device != null)) return
        repo.signOut()
        refresh()
    }

    suspend fun foreground(linkId: String) = coroutineScope {
        launch {
            val registered = runCatching { repo.registerNotifications() }.isSuccess
            mutable.update { it.copy(notificationError = !registered) }
        }
        GpsState.sharing.collectLatest { active ->
            while (!active && currentCoroutineContext().isActive) {
                runCatching { repo.heartbeat(linkId) }
                delay(45_000)
            }
        }
    }
}

internal fun syncErrorLabel(cause: Throwable): String = when {
    cause is ApiException && cause.status == 400 ->
        "Máy chủ từ chối yêu cầu đồng bộ. Hãy kiểm tra ngày giờ tự động trên thiết bị."
    cause is Exception -> errorLabel(cause)
    else -> "Không thể tải danh sách thiết bị. Hãy thử lại."
}

internal fun errorLabel(e: Exception): String {
    // The Android Auth SDK can wrap server codes in a generic FirebaseException.
    // Only match known codes. Raw SDK messages can contain private details.
    if (e is FirebaseException) {
        val code = (e as? FirebaseAuthException)?.errorCode
        firebaseSetupError(code, e.message)?.let { return it }
    }
    return serviceErrorLabel(e)
}

internal fun firebaseSetupError(code: String?, detail: String?): String? {
    fun matches(value: String) = code == value || code == "ERROR_$value" || detail?.contains(value) == true
    return when {
        matches("CONFIGURATION_NOT_FOUND") ->
            "Dự án chưa có cấu hình Firebase Authentication. Hãy bật Authentication trong Firebase Console."
        matches("OPERATION_NOT_ALLOWED") || matches("PASSWORD_LOGIN_DISABLED") ->
            "Phương thức đăng nhập này chưa được bật trong Firebase Authentication."
        matches("INVALID_APP_CHECK_TOKEN") || matches("MISSING_APP_CHECK_TOKEN") ->
            "App Check chưa xác minh được ứng dụng trên thiết bị này."
        matches("API_KEY_INVALID") || matches("API_KEY_ANDROID_APP_BLOCKED") || matches("APP_NOT_AUTHORIZED") ->
            "Firebase chưa cho phép bản cài đặt này. Hãy kiểm tra cấu hình ứng dụng Android."
        else -> null
    }
}

private fun serviceErrorLabel(e: Exception) = when (e) {
    is AppCheckUnavailable -> when {
        e.cause is FirebaseNetworkException || e.cause is IOException ->
            "Không kết nối được với Firebase App Check. Hãy kiểm tra mạng và thử lại."
        BuildConfig.DEBUG ->
            "Firebase App Check chưa xác minh được bản thử nghiệm này. Kiểm tra đăng ký mã debug của thiết bị rồi mở lại Follow."
        else -> "Firebase App Check chưa xác minh được ứng dụng. Hãy kiểm tra Google Play và bản cài đặt trên thiết bị."
    }
    is FirebaseNetworkException -> "Không có kết nối mạng. Hãy thử lại."
    is FirebaseTooManyRequestsException -> "Bạn đã thử quá nhiều lần. Vui lòng thử lại sau."
    is FirebaseAuthException -> when (e.errorCode) {
        "ERROR_EMAIL_ALREADY_IN_USE" -> "Email đã đăng ký. Hãy đăng nhập."
        "ERROR_INVALID_EMAIL" -> "Địa chỉ email không hợp lệ."
        "ERROR_WEAK_PASSWORD" -> "Mật khẩu chưa đáp ứng chính sách bảo mật."
        "ERROR_INVALID_CREDENTIAL", "ERROR_WRONG_PASSWORD", "ERROR_USER_NOT_FOUND" ->
            "Email hoặc mật khẩu không đúng."
        else -> "Không thể xác thực tài khoản. Vui lòng thử lại sau."
    }
    is ApiException -> familyApiError(e.status)
    is InterruptedIOException -> "Máy chủ chưa phản hồi kịp. Hãy kiểm tra trạng thái liên kết trước khi thử lại."
    is IOException -> "Không thể liên lạc với máy chủ. Hãy kiểm tra mạng và thử lại."
    else -> "Thao tác chưa thành công. Kiểm tra kết nối và thử lại."
}

internal fun familyApiError(status: Int) = when (status) {
    400 -> "Dữ liệu không hợp lệ. Hãy kiểm tra mã và tên thiết bị."
    401 -> "Không xác minh được phiên đăng nhập hoặc App Check."
    403 -> "Bạn không có quyền thực hiện thao tác này."
    404 -> "Không tìm thấy thiết bị hoặc dịch vụ. Hãy tải lại danh sách."
    409 -> "Thiết bị đã liên kết hoặc yêu cầu đã được xử lý."
    410, 412 -> "Mã ghép nối sai hoặc đã hết hạn."
    429 -> "Quá nhiều yêu cầu. Hãy thử lại sau một phút."
    else -> "Máy chủ đang bận. Vui lòng thử lại sau."
}
