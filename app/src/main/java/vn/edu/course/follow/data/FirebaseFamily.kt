package vn.edu.course.follow.data

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.installations.FirebaseInstallations
import com.google.firebase.messaging.FirebaseMessaging
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.tasks.await
import vn.edu.course.follow.BuildConfig
import vn.edu.course.follow.domain.*
import javax.inject.Inject

@Module
@InstallIn(SingletonComponent::class)
abstract class FamilyBindings {
    @Binds abstract fun provideFamily(impl: FirebaseFamily): FamilyRepository
}

class FirebaseFamily @Inject constructor(private val store: SelectionStore) : FamilyRepository {
    override val configured = BuildConfig.FIREBASE_CONFIGURED && BuildConfig.HOMEWATCH_API_URL.isNotEmpty()
    private val auth get() = FirebaseAuth.getInstance()
    override val account get() = if (!configured) null else auth.currentUser?.let {
        Account(it.uid, it.email, it.isAnonymous)
    }

    override suspend fun authenticate(email: String, password: String, register: Boolean) {
        if (register) auth.createUserWithEmailAndPassword(email, password).await()
        else auth.signInWithEmailAndPassword(email, password).await()
    }

    override suspend fun createPairing(): PairCode {
        val data = Cloud.call("createPairing")
        return PairCode(data.getValue("code") as String, (data.getValue("expiresAtMs") as Number).toLong())
    }

    override suspend fun pair(code: String, name: String) {
        if (auth.currentUser == null) auth.signInAnonymously().await()
        check(auth.currentUser?.isAnonymous == true)
        Cloud.call("redeemPairing", mapOf("code" to code, "name" to name))
    }

    override suspend fun registerNotifications() {
        val child = auth.currentUser?.takeIf { it.isAnonymous } ?: throw ApiException(401)
        FirebaseMessaging.getInstance().register().await()
        // A cached FCM registration may predate pairing or a failed API upload.
        val fid = FirebaseInstallations.getInstance().id.await()
        if (auth.currentUser?.uid != child.uid) throw ApiException(401)
        Cloud.call("registerInstallation", mapOf("fid" to fid))
    }

    override suspend fun heartbeat(linkId: String) {
        Cloud.call("heartbeat", mapOf("sharing" to false, "status" to "idle", "linkId" to linkId))
    }

    override suspend fun unlink(deviceId: String) {
        Cloud.call("unlinkDevice", mapOf("deviceId" to deviceId))
        store.clear()
    }

    override suspend fun selected(uid: String) = store.read(uid)
    override suspend fun select(uid: String, deviceId: String) = store.save(uid, deviceId)
    override fun signOut() {
        store.clear()
        if (auth.currentUser?.isAnonymous == true) FirebaseMessaging.getInstance().unregister()
        Cloud.disconnect()
        auth.signOut()
    }

    override fun devices(account: Account): Flow<List<Device>> = deviceSnapshots(account.uid, account.child)
}
