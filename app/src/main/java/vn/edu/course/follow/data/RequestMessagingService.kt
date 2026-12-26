package vn.edu.course.follow.data

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import vn.edu.course.follow.MainActivity
import vn.edu.course.follow.R

// FCM 26 uses onRegistered(FID) in place of the deprecated onNewToken callback.
@android.annotation.SuppressLint("MissingFirebaseInstanceTokenRefresh")
class RequestMessagingService : FirebaseMessagingService() {
    override fun onRegistered(installationId: String) {
        if (FirebaseAuth.getInstance().currentUser?.isAnonymous != true) return
        // FCM invokes this on a worker thread. Registration is retried on the next app resume.
        runBlocking {
            withTimeoutOrNull(8000) {
                runCatching { Cloud.call("registerInstallation", mapOf("fid" to installationId)) }
            }
        }
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val child = FirebaseAuth.getInstance().currentUser?.takeIf { it.isAnonymous } ?: return
        val id = message.data["sessionId"]?.takeIf { it.matches(Regex("[A-Za-z0-9]{20}")) } ?: return
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED) return
        // A delayed push or an incorrectly supplied FID must not prompt an unrelated device.
        val request = runBlocking {
            withTimeoutOrNull(6_000) {
                runCatching {
                    Cloud.call("getScreen", mapOf("sessionId" to id))
                }.getOrNull()
            }
        } ?: return
        if (request["sessionId"] != id || request["status"] != "requested" || request["deviceId"] != child.uid) return
        val ttl = ((request["expiresAtMs"] as? Number)?.toLong() ?: return) - System.currentTimeMillis()
        if (ttl <= 0) return
        val manager = getSystemService(NotificationManager::class.java)
        val channel = "requests"
        manager.createNotificationChannel(NotificationChannel(channel, "Yêu cầu chia sẻ", NotificationManager.IMPORTANCE_HIGH))
        val open = PendingIntent.getActivity(this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        // Never use push data as a grant. The activity reads the authenticated device snapshot.
        val notification = NotificationCompat.Builder(this, channel).setSmallIcon(R.drawable.ic_request)
            .setContentTitle("Yêu cầu xem màn hình")
            .setContentText("Mở Follow để xem và quyết định chia sẻ.")
            .setContentIntent(open).setTimeoutAfter(ttl.coerceAtMost(90_000)).setAutoCancel(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).build()
        runCatching { manager.notify(REQUEST_ID, notification) }
    }

    companion object { const val REQUEST_ID = 2401 }
}
