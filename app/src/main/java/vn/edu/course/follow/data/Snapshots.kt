package vn.edu.course.follow.data

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import vn.edu.course.follow.domain.Device

/** Push messages are hints only. Always read the authorized REST snapshot. */
internal fun <T> snapshots(
    type: String, deviceId: String? = null, load: suspend () -> T
): Flow<T> = channelFlow {
    launch {
        Cloud.events().onSubscription { emit(mapOf("type" to "sync")) }
            .filter { event ->
                event["type"] in setOf("sync", "connected") ||
                    (event["type"] == type && (deviceId == null || event["deviceId"] == null ||
                        event["deviceId"] == deviceId))
            }.collect { send(Unit) }
    }
    // Reconcile if an invalidation was lost or a network blocks WebSocket upgrades.
    while (isActive) {
        delay(45_000)
        send(Unit)
    }
}.conflate().map { load() }

internal fun deviceSnapshots(uid: String, child: Boolean): Flow<List<Device>> =
    snapshots("devices") {
        val response = Cloud.call("listDevices")
        val devices = response["devices"] as? List<*> ?: error("Missing device list")
        devices.map { row ->
            val item = row as Map<*, *>
            val id = item["deviceId"] as String
            check(!child || id == uid)
            Device(id, item["linkId"] as String, item["name"] as String,
                (item["lastSeenMs"] as? Number)?.toLong(), item["sharing"] == true,
                item["status"] as String, item["sessionId"] as? String)
        }.sortedBy { it.name }
    }
