package vn.edu.course.follow.screen

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.IntentCompat
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import vn.edu.course.follow.MainActivity
import vn.edu.course.follow.data.Cloud

private const val CHANNEL = "screen_projection"
private const val NOTIFICATION_ID = 7312
private const val STOP = "vn.edu.course.follow.screen.STOP"

/** The service owns the projection. No projection token is kept in persistent or saved UI state. */
internal object ScreenRuntime {
    val sender = MutableStateFlow<ScreenPeer?>(null)
    val viewer = MutableStateFlow<ScreenPeer?>(null)
    val error = MutableStateFlow<String?>(null)
    private val cleanup = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())

    fun end(id: String) {
        cleanup.launch {
            runCatching { withTimeout(10_000) { Cloud.call("endScreen", mapOf("sessionId" to id)) } }
                .onFailure { error.value = "Đã dừng trên máy này. Chưa xác nhận kết thúc với máy chủ." }
        }
    }
}

internal fun Context.canNotifyScreen(): Boolean {
    val manager = getSystemService(NotificationManager::class.java)
    return manager.areNotificationsEnabled() &&
        manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
}

fun stopScreen(context: Context) {
    ScreenRuntime.viewer.value?.close()
    ScreenRuntime.sender.value?.close()
    context.stopService(Intent(context, ProjectionService::class.java))
}

class ProjectionService : Service() {
    private var current: ScreenPeer? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP && current != null && intent.data?.lastPathSegment != current?.id) {
            return START_NOT_STICKY
        }
        if (intent == null || intent.action == STOP) {
            current?.close()
            stopSelf()
            return START_NOT_STICKY
        }
        if (current != null) return START_NOT_STICKY
        val id = intent.getStringExtra("sessionId")
        val consent = IntentCompat.getParcelableExtra(intent, "consent", Intent::class.java)
        val uid = FirebaseAuth.getInstance().currentUser?.uid
        if (id.isNullOrBlank() || consent == null || uid == null || !canNotifyScreen()) {
            ScreenRuntime.error.value = "Không thể chia sẻ. Kiểm tra đăng nhập và quyền thông báo."
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            startVisibleNotification(id)
            val peer = ScreenPeer(applicationContext, id, uid, sending = true) { reason, notifyServer ->
                if (current?.id == id) {
                    if (reason != null) ScreenRuntime.error.value = reason
                    if (ScreenRuntime.sender.value?.id == id) ScreenRuntime.sender.value = null
                    current = null
                    if (notifyServer) ScreenRuntime.end(id)
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
            current = peer
            ScreenRuntime.sender.value = peer
            peer.start(consent)
            scope.launch {
                while (isActive) {
                    delay(2_000)
                    if (!canNotifyScreen()) {
                        peer.close("Đã dừng vì thông báo chia sẻ bị tắt.")
                        break
                    }
                }
            }
        } catch (_: Exception) {
            ScreenRuntime.error.value = "Android không cho phép bắt đầu chia sẻ. Hãy gửi yêu cầu mới."
            if (current != null) current?.close() else ScreenRuntime.end(id)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun startVisibleNotification(id: String) {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Chia sẻ màn hình", NotificationManager.IMPORTANCE_DEFAULT)
        )
        val immutable = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val stop = PendingIntent.getService(this, NOTIFICATION_ID,
            Intent(this, ProjectionService::class.java).setAction(STOP)
                .setData(Uri.Builder().scheme("follow").authority("stop").appendPath(id).build()), immutable)
        val open = PendingIntent.getActivity(this, NOTIFICATION_ID, Intent(this, MainActivity::class.java), immutable)
        val notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle("Đang chia sẻ màn hình")
            .setContentText("Phụ huynh đã liên kết có thể xem. Chạm Dừng để kết thúc.")
            .setOngoing(true)
            .setContentIntent(open)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Dừng", stop)
            .build()
        val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION else 0
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (Build.VERSION.SDK_INT < 34) {
            val metrics = resources.displayMetrics
            current?.resize(metrics.widthPixels, metrics.heightPixels)
        }
    }

    override fun onDestroy() {
        scope.cancel()
        current?.close()
        super.onDestroy()
    }
}
