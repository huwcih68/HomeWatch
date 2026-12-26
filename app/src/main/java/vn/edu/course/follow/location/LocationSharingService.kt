package vn.edu.course.follow.location

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import com.google.android.gms.location.LocationAvailability
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.firebase.auth.FirebaseAuth
import vn.edu.course.follow.data.ApiException
import vn.edu.course.follow.data.deviceSnapshots
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import vn.edu.course.follow.MainActivity
import vn.edu.course.follow.data.Cloud

private const val CHANNEL = "follow_location"
private const val NOTIFICATION_ID = 3011
private const val STOP = "vn.edu.course.follow.location.STOP"

object GpsState {
    private val active = MutableStateFlow(false)
    private val message = MutableStateFlow("idle")
    val sharing = active.asStateFlow()
    val status = message.asStateFlow()
    internal fun set(sharing: Boolean, status: String) {
        message.value = status
        active.value = sharing
    }
}

internal fun Context.hasGeoPermission(precise: Boolean = false): Boolean {
    val name = if (precise) Manifest.permission.ACCESS_FINE_LOCATION else Manifest.permission.ACCESS_COARSE_LOCATION
    return ContextCompat.checkSelfPermission(this, name) == PackageManager.PERMISSION_GRANTED
}

internal fun Context.canNotifyLocation(): Boolean {
    val manager = getSystemService(NotificationManager::class.java) ?: return false
    return manager.areNotificationsEnabled() &&
        manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
}

internal fun Context.locationEnabled(): Boolean =
    getSystemService(LocationManager::class.java)?.let(LocationManagerCompat::isLocationEnabled) == true

fun stopLocation(context: Context) {
    context.stopService(Intent(context, LocationSharingService::class.java))
}

internal fun startLocation(context: Context, linkId: String) {
    when {
        linkId.isBlank() -> GpsState.set(false, "unlinked")
        !context.hasGeoPermission() -> GpsState.set(false, "permission_denied")
        !context.canNotifyLocation() -> GpsState.set(false, "notifications_off")
        !context.locationEnabled() -> GpsState.set(false, "gps_off")
        else -> try {
            ContextCompat.startForegroundService(
                context, Intent(context, LocationSharingService::class.java).putExtra("linkId", linkId)
            )
        } catch (_: SecurityException) {
            GpsState.set(false, "permission_denied")
        } catch (_: IllegalStateException) {
            GpsState.set(false, "error")
        }
    }
}

class LocationSharingService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val fused by lazy { LocationServices.getFusedLocationProviderClient(this) }
    private val notifications by lazy { requireNotNull(getSystemService(NotificationManager::class.java)) }
    private var linkId = ""
    private var uid = ""
    private var stopReason = "idle"
    private var lastStatus = ""
    private var lastHeartbeat = 0L
    private var lastHeartbeatStatus = ""
    private var authorized = false
    private var interval = 0L
    private var pending: GeoPoint? = null
    private var lastCapture = 0L
    private var lastMovement: Location? = null
    private var stillSince = 0L
    private var signal = "waiting"

    private val callback = object : LocationCallback() {
        override fun onLocationAvailability(value: LocationAvailability) {
            if (!value.isLocationAvailable) signal = "unavailable"
        }

        override fun onLocationResult(result: LocationResult) {
            val fix = result.lastLocation ?: return
            val point = GeoPoint(fix.latitude, fix.longitude, fix.accuracy.toDouble(), fix.time)
            val now = SystemClock.elapsedRealtime()
            if (!point.isFresh(System.currentTimeMillis()) ||
                now - fix.elapsedRealtimeNanos / 1_000_000L !in 0L..90_000L ||
                (point.accuracy > 300 && hasGeoPermission(precise = true))
            ) {
                signal = "low_accuracy"
                pending = null
                return
            }
            if (point.capturedAtMs <= maxOf(lastCapture, pending?.capturedAtMs ?: 0L)) return
            val anchor = lastMovement
            if (anchor == null || anchor.distanceTo(fix) > maxOf(30f, anchor.accuracy, fix.accuracy) ||
                (fix.hasSpeed() && fix.speed > 1.5f)
            ) {
                stillSince = now
                lastMovement = fix
            }
            pending = point
            signal = if (point.accuracy > 100 || !hasGeoPermission(true)) "approximate" else "live"
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null || intent.action == STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (linkId.isNotEmpty()) return START_NOT_STICKY
        linkId = intent.getStringExtra("linkId").orEmpty()
        uid = FirebaseAuth.getInstance().currentUser?.uid.orEmpty()
        when {
            uid.isBlank() || linkId.isBlank() -> finish("unlinked")
            !hasGeoPermission() -> finish("permission_denied")
            !canNotifyLocation() -> finish("notifications_off")
            else -> try {
                notifications.createNotificationChannel(NotificationChannel(
                    CHANNEL, "Chia sẻ vị trí", NotificationManager.IMPORTANCE_LOW
                ))
                ServiceCompat.startForeground(
                    this, NOTIFICATION_ID, notification("starting"),
                    if (android.os.Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0
                )
                GpsState.set(true, "starting")
                scope.launch {
                    deviceSnapshots(uid, child = true)
                        .retryWhen { error, _ ->
                            if (error is ApiException && error.denied) return@retryWhen false
                            delay(10_000)
                            true
                        }
                        .catch { finish("unlinked") }
                        .collect { devices ->
                            if (devices.none { it.id == uid && it.linkId == linkId }) finish("unlinked")
                        }
                }
                scope.launch {
                    while (isActive) {
                        try {
                            update()
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: SecurityException) {
                            finish("permission_denied")
                            break
                        } catch (error: ApiException) {
                            // An idle heartbeat sent just before start can race a publish.
                            // On denial, discard the fix and require a fresh server grant
                            // before resuming. An invalid link also fails that heartbeat.
                            if (error.status == 403 &&
                                authorized
                            ) {
                                pauseSampling()
                                authorized = false
                                report("starting")
                                delay(5_000)
                                continue
                            }
                            if (error.denied) {
                                finish("unlinked")
                                break
                            }
                            // Do not retry rejected or superseded location fixes.
                            if (error.status in setOf(400, 409, 412)) pending = null
                            authorized = false
                            report("error")
                            delay(10_000L)
                        } catch (_: Exception) {
                            authorized = false
                            pauseSampling()
                            report("error")
                            delay(10_000L)
                        }
                        delay(5_000L)
                    }
                }
            } catch (_: SecurityException) {
                finish("permission_denied")
            } catch (_: IllegalStateException) {
                finish("error")
            }
        }
        return START_NOT_STICKY
    }

    private fun finish(reason: String) {
        stopReason = reason
        scope.cancel()
        stopSelf()
    }

    private fun online(): Boolean {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return false
        return cm.getNetworkCapabilities(cm.activeNetwork)
            ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    }

    private suspend fun update() {
        if (FirebaseAuth.getInstance().currentUser?.uid != uid) return finish("unlinked")
        if (!hasGeoPermission()) return finish("permission_denied")
        if (!canNotifyLocation()) return finish("notifications_off")
        if (!online()) {
            authorized = false
            pauseSampling()
            return report("offline")
        }
        val now = SystemClock.elapsedRealtime()
        val enabled = locationEnabled()
        if (!enabled) pauseSampling()
        val status = when {
            !enabled -> "gps_off"
            signal == "low_accuracy" || signal == "unavailable" -> signal
            System.currentTimeMillis() - lastCapture !in 0L..90_000L -> "waiting"
            else -> signal
        }
        if (!authorized || now - lastHeartbeat >= 45_000L || status != lastHeartbeatStatus) {
            authorized = false
            heartbeat(true, status)
            currentCoroutineContext().ensureActive()
            authorized = true
            lastHeartbeat = now
            lastHeartbeatStatus = status
        }
        report(status)
        currentCoroutineContext().ensureActive()
        if (!enabled) return
        val savePower = !hasGeoPermission(true) || (stillSince > 0 && now - stillSince > 120_000L)
        val desired = if (savePower) 60_000L else 15_000L
        if (interval != desired) requestSamples(desired, savePower)
        currentCoroutineContext().ensureActive()
        val sample = pending ?: return
        if (sample.isFresh(System.currentTimeMillis()) && sample.capturedAtMs > lastCapture &&
            hasGeoPermission() && locationEnabled() && canNotifyLocation()
        ) {
            Cloud.call("publishLocation", mapOf(
                "linkId" to linkId, "latitude" to sample.latitude, "longitude" to sample.longitude,
                "accuracy" to sample.accuracy, "capturedAtMs" to sample.capturedAtMs
            ))
            lastCapture = sample.capturedAtMs
            report(signal)
        }
        if (sample === pending) pending = null
    }

    @SuppressLint("MissingPermission")
    private suspend fun requestSamples(periodMs: Long, savePower: Boolean) {
        if (!hasGeoPermission()) return finish("permission_denied")
        val priority = if (savePower) Priority.PRIORITY_BALANCED_POWER_ACCURACY else Priority.PRIORITY_HIGH_ACCURACY
        val request = LocationRequest.Builder(priority, periodMs)
            .setMinUpdateIntervalMillis(periodMs)
            .setMaxUpdateAgeMillis(0)
            .build()
        fused.requestLocationUpdates(request, callback, Looper.getMainLooper()).await()
        interval = periodMs
    }

    private fun pauseSampling() {
        if (interval != 0L) fused.removeLocationUpdates(callback)
        interval = 0L
        pending = null
        lastMovement = null
        stillSince = 0L
        signal = "waiting"
    }

    private suspend fun heartbeat(active: Boolean, status: String) {
        Cloud.call("heartbeat", mapOf("linkId" to linkId, "sharing" to active, "status" to status))
    }

    @SuppressLint("MissingPermission")
    private fun report(status: String) {
        if (lastStatus == status) return
        if (!canNotifyLocation()) return finish("notifications_off")
        GpsState.set(true, status)
        notifications.notify(NOTIFICATION_ID, notification(status))
        lastStatus = status
    }

    private fun notification(status: String): Notification {
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val stop = PendingIntent.getService(
            this, NOTIFICATION_ID, Intent(this, LocationSharingService::class.java).setAction(STOP), flags
        )
        val open = PendingIntent.getActivity(this, NOTIFICATION_ID, Intent(this, MainActivity::class.java), flags)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("Follow · Chia sẻ vị trí")
            .setContentText(gpsLabel(status))
            .setOngoing(true).setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(open)
            .addAction(android.R.drawable.ic_media_pause, "Dừng chia sẻ", stop)
            .build()
    }

    override fun onDestroy() {
        scope.cancel()
        runCatching { fused.removeLocationUpdates(callback) }
        pending = null
        lastMovement = null
        GpsState.set(false, stopReason)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        if (uid.isNotEmpty() && linkId.isNotEmpty() && stopReason != "unlinked" &&
            FirebaseAuth.getInstance().currentUser?.uid == uid
        ) {
            // Best effort only. Presence expiry covers process death and offline stops.
            CoroutineScope(Dispatchers.Main.immediate).launch {
                runCatching { heartbeat(false, stopReason) }
            }
        }
        super.onDestroy()
    }
}
