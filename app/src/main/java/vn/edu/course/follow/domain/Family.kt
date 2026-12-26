package vn.edu.course.follow.domain

import kotlinx.coroutines.flow.Flow

data class Account(val uid: String, val email: String?, val child: Boolean)

// Flag a common keyboard typo without silently changing the account identifier.
internal fun hasCommaInEmailDomain(email: String): Boolean =
    email.substringAfterLast('@', "").any { it == ',' || it == '，' }

data class PairCode(val value: String, val expiresAt: Long)
data class Device(
    val id: String,
    val linkId: String,
    val name: String,
    val lastSeen: Long?,
    val sharing: Boolean,
    val status: String,
    val sessionId: String?
) {
    fun online(now: Long) = lastSeen != null && now - lastSeen in -15_000L..105_000L
}

object Pairing {
    private val pattern = Regex("[A-Z2-9]{10}")
    fun normalize(value: String) = value.trim().uppercase(java.util.Locale.ROOT)
    fun valid(code: String) = pattern.matches(code)
}

interface FamilyRepository {
    val configured: Boolean
    val account: Account?
    fun devices(account: Account): Flow<List<Device>>
    suspend fun authenticate(email: String, password: String, register: Boolean)
    suspend fun createPairing(): PairCode
    suspend fun pair(code: String, name: String)
    suspend fun unlink(deviceId: String)
    suspend fun heartbeat(linkId: String)
    suspend fun registerNotifications()
    suspend fun selected(uid: String): String?
    suspend fun select(uid: String, deviceId: String)
    fun signOut()
}
