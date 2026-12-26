package vn.edu.course.follow.screen

import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjection
import android.os.SystemClock
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONObject
import org.webrtc.*
import vn.edu.course.follow.data.ApiException
import vn.edu.course.follow.data.Cloud
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.roundToInt

internal data class StreamInfo(
    val status: String = "Đang thiết lập kết nối…",
    val fps: Int? = null,
    val rtt: Int? = null,
    val hasTrack: Boolean = false
)

internal object WebRtcRuntime {
    private var initialized = false
    @Synchronized fun initialize(context: Context) {
        if (initialized) return
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions.builder(context)
                .setEnableInternalTracer(false).createInitializationOptions()
        )
        initialized = true
    }
}

/** Main thread owns the session. Native callbacks only post events back to this scope. */
internal class ScreenPeer(
    private val context: Context,
    val id: String,
    private val deviceId: String,
    private val sending: Boolean,
    private val stopped: (String?, Boolean) -> Unit
) : PeerConnection.Observer {
    val info = MutableStateFlow(StreamInfo())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main +
        CoroutineExceptionHandler { _, _ -> close("Không thể kết nối. Hãy kiểm tra mạng và cấu hình TURN.") })
    private val ownId = FirebaseAuth.getInstance().currentUser?.uid.orEmpty()
    private var remoteId = ""
    private var quality = 0
    private var deadline = 0L
    private var verified = 0L
    private var disconnected: Long? = null
    private var lastRestart = 0L
    private var generation = 0
    private var nextMessage = 0
    private var negotiated = 0
    private var closed = false
    private val candidates = mutableMapOf<Int, MutableList<IceCandidate>>()
    private var factory: PeerConnectionFactory? = null
    private var egl: EglBase? = null
    private var pc: PeerConnection? = null
    private var source: VideoSource? = null
    private var track: VideoTrack? = null
    private var remoteTrack: VideoTrack? = null
    private val renderers = mutableSetOf<SurfaceViewRenderer>()
    private var texture: SurfaceTextureHelper? = null
    private var capture: ScreenCapturerAndroid? = null
    private var dimensions: Pair<Int, Int>? = null

    fun start(consent: Intent? = null) {
        scope.launch {
            val ready = withTimeoutOrNull(25_000) {
                require(sending == (consent != null))
                if (sending) Cloud.call("acceptScreen", mapOf("sessionId" to id))
                val snap = ScreenRepository.session(id)
                val parent = snap.parentId
                require(ownId == if (sending) deviceId else parent)
                remoteId = if (sending) parent else deviceId
                quality = snap.quality
                verify(snap)
                watchSession()
                val response = Cloud.call("getIceServers", mapOf("sessionId" to id))
                val servers = (response["iceServers"] as List<*>).map {
                    val entry = it as Map<*, *>
                    val urls = (entry["urls"] as List<*>).filterIsInstance<String>()
                    require(urls.isNotEmpty() && urls.all { url ->
                        url.startsWith("stun:") || url.startsWith("turn:") || url.startsWith("turns:")
                    })
                    PeerConnection.IceServer.builder(urls)
                        .setUsername(entry["username"] as? String ?: "")
                        .setPassword(entry["credential"] as? String ?: "").createIceServer()
                }
                verify(ScreenRepository.session(id))
                createPeer(servers)
                disconnected = SystemClock.elapsedRealtime()
                if (consent != null) startCapture(consent)
                watchSignals()
                if (sending) offer()
                true
            }
            if (ready == null) close("Máy chủ phản hồi quá chậm. Vui lòng yêu cầu phiên mới.")
        }
    }

    private fun verify(snap: ScreenSession) {
        require(snap.id == id && snap.deviceId == deviceId && snap.status == "active" &&
            snap.quality == quality && snap.parentId == (if (sending) remoteId else ownId) &&
            FirebaseAuth.getInstance().currentUser?.uid == ownId)
        val remaining = snap.expiresAtMs - System.currentTimeMillis()
        require(remaining > 0)
        val now = SystemClock.elapsedRealtime()
        deadline = minOf(deadline.takeIf { it > 0 } ?: Long.MAX_VALUE, now + remaining.coerceAtMost(1_800_000))
        verified = now
    }

    private fun watchSession() {
        scope.launch {
            ScreenRepository.refreshes(id) { ScreenPolicy.VERIFY_INTERVAL }.collect {
                try {
                    val snap = withTimeoutOrNull(9_000) { ScreenRepository.session(id) }
                    if (snap != null && runCatching { verify(snap) }.isFailure) {
                        close(notifyServer = snap.status != "ended")
                    }
                } catch (failure: IOException) {
                    if (failure is ApiException && failure.denied) close(notifyServer = false)
                    // A transient outage cannot extend the monotonic lease below.
                }
            }
        }
        scope.launch {
            while (isActive) {
                delay(1_000)
                val now = SystemClock.elapsedRealtime()
                val outage = disconnected?.let { now - it } ?: 0L
                if (now >= deadline || now - verified >= ScreenPolicy.NETWORK_GRACE ||
                    outage >= ScreenPolicy.NETWORK_GRACE) {
                    close("Phiên đã hết hạn hoặc mất kết nối.")
                    break
                }
                val current = pc ?: continue
                if (sending && outage > ScreenPolicy.RESTART_AFTER && generation == negotiated &&
                    now - lastRestart > 10_000 && current.signalingState() == PeerConnection.SignalingState.STABLE) {
                    lastRestart = now
                    current.restartIce()
                    launch { offer() }
                }
                current.getStats { report ->
                    val stats = report.statsMap.values
                    val rtp = stats.firstOrNull {
                        it.type == (if (sending) "outbound-rtp" else "inbound-rtp") && it.members["kind"] == "video"
                    }
                    val selected = stats.firstOrNull { it.type == "transport" }?.members?.get("selectedCandidatePairId")
                    val pair = stats.firstOrNull { it.type == "candidate-pair" && it.id == selected }
                    val rtt = (pair?.members?.get("currentRoundTripTime") as? Number)?.toDouble()
                    val fps = (rtp?.members?.get("framesPerSecond") as? Number)?.toInt()
                    scope.launch { info.update { it.copy(fps = fps, rtt = rtt?.times(1000)?.roundToInt()) } }
                }
            }
        }
    }

    private fun createPeer(servers: List<PeerConnection.IceServer>) {
        WebRtcRuntime.initialize(context)
        val gl = EglBase.create().also { egl = it }.eglBaseContext
        val rtcFactory = PeerConnectionFactory.builder()
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(gl, false, true))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(gl))
            .createPeerConnectionFactory().also { factory = it }
        val config = PeerConnection.RTCConfiguration(servers).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
            iceTransportsType = PeerConnection.IceTransportsType.ALL
        }
        pc = requireNotNull(rtcFactory.createPeerConnection(config, this)).also {
            it.setAudioRecording(false)
            it.setAudioPlayout(false)
        }
    }

    private fun startCapture(result: Intent) {
        val rtcFactory = checkNotNull(factory)
        val helper = requireNotNull(SurfaceTextureHelper.create("FollowProjection", egl!!.eglBaseContext))
        texture = helper
        val video = rtcFactory.createVideoSource(true).also { source = it }
        val capturer = ScreenCapturerAndroid(result, object : MediaProjection.Callback() {
            override fun onStop() { scope.launch { close() } }
            override fun onCapturedContentResize(width: Int, height: Int) {
                scope.launch { resize(width, height) }
            }
        }).also { capture = it }
        capturer.initialize(helper, context, video.capturerObserver)
        val metrics = context.resources.displayMetrics
        val size = ScreenPolicy.size(metrics.widthPixels, metrics.heightPixels, quality)
        dimensions = size
        capturer.startCapture(size.first, size.second, 24)
        val local = rtcFactory.createVideoTrack("display", video).also { track = it }
        val encoding = RtpParameters.Encoding(null, true, 1.0).apply {
            maxBitrateBps = ScreenPolicy.bitrate.getValue(quality)
            maxFramerate = 24
        }
        pc!!.addTransceiver(local, RtpTransceiver.RtpTransceiverInit(
            RtpTransceiver.RtpTransceiverDirection.SEND_ONLY, listOf("screen"), listOf(encoding)
        ))
    }

    fun resize(width: Int, height: Int) {
        if (closed || capture == null || width <= 0 || height <= 0) return
        val size = ScreenPolicy.size(width, height, quality)
        if (size == dimensions) return
        dimensions = size
        runCatching { capture?.changeCaptureFormat(size.first, size.second, 24) }
            .onFailure { close("Không thể đổi kích thước màn hình.") }
    }

    private fun watchSignals() {
        val cursor = SignalCursor(remoteId, sending)
        scope.launch {
            ScreenRepository.signaling(id) {
                if (disconnected == null) ScreenPolicy.VERIFY_INTERVAL else 3_000L
            }.collect { message ->
                if (message != null) {
                    cursor.push(message, ::consume)
                } else {
                    try {
                        val rows = withTimeoutOrNull(5_000) { ScreenRepository.signals(id, cursor.afterSeq) }
                        if (rows != null) cursor.consume(rows, ::consume)
                    } catch (failure: IOException) {
                        if (failure is ApiException && failure.denied) close(notifyServer = false)
                    }
                }
            }
        }
    }

    private fun send(type: String, content: JSONObject) {
        if (closed) return
        val payload = content.put("generation", generation).toString()
        check(nextMessage < 500)
        val key = (if (sending) "c" else "p") + nextMessage++
        scope.launch { ScreenRepository.send(id, key, type, payload) }
    }

    private suspend fun offer() {
        val peer = pc ?: return
        generation++
        val description = createSdp(peer, true)
        setSdp(peer, description, true)
        send("offer", JSONObject().put("sdp", description.description))
    }

    private suspend fun consume(message: RemoteSignal) {
        val peer = pc ?: return
        val data = JSONObject(message.data)
        val number = data.getInt("generation")
        if (number < generation || number !in 1..256) return
        when (message.type) {
            "candidate" -> {
                if (number > generation + 1) return
                val mid = data.getString("mid")
                val sdp = data.getString("sdp")
                require(data.getInt("index") == 0 && mid == "0" && sdp.startsWith("candidate:") &&
                    sdp.none { it == '\u0000' || it == '\r' || it == '\n' })
                val candidate = IceCandidate(mid, 0, sdp)
                if (negotiated == number) peer.addIceCandidate(candidate)
                else candidates.getOrPut(number) { mutableListOf() }.add(candidate)
            }
            "answer", "offer" -> {
                val isOffer = message.type == "offer"
                if (isOffer == sending || number <= negotiated || (sending && number != generation)) return
                generation = number
                val sdp = data.getString("sdp")
                require(ScreenPolicy.allowsVideoOnly(sdp, isOffer))
                val type = if (isOffer) SessionDescription.Type.OFFER else SessionDescription.Type.ANSWER
                setSdp(peer, SessionDescription(type, sdp), false)
                if (isOffer) {
                    val answer = createSdp(peer, false)
                    setSdp(peer, answer, true)
                    send("answer", JSONObject().put("sdp", answer.description))
                }
                negotiated = number
                candidates.remove(number)?.forEach { peer.addIceCandidate(it) }
                candidates.keys.removeAll { it < number }
            }
        }
    }

    override fun onIceCandidate(candidate: IceCandidate) {
        scope.launch {
            send("candidate", JSONObject().put("mid", candidate.sdpMid).put("index", candidate.sdpMLineIndex)
                .put("sdp", candidate.sdp))
        }
    }

    override fun onConnectionChange(state: PeerConnection.PeerConnectionState) {
        scope.launch {
            when (state) {
                PeerConnection.PeerConnectionState.CONNECTED -> {
                    disconnected = null
                    info.update { it.copy(status = "Đã kết nối") }
                }
                PeerConnection.PeerConnectionState.FAILED, PeerConnection.PeerConnectionState.DISCONNECTED -> {
                    if (disconnected == null) disconnected = SystemClock.elapsedRealtime()
                    info.update { it.copy(status = "Đang kết nối lại…", fps = null, rtt = null) }
                    renderers.forEach { it.clearImage() }
                }
                PeerConnection.PeerConnectionState.CLOSED -> close()
                else -> Unit
            }
        }
    }

    override fun onTrack(transceiver: RtpTransceiver) {
        val video = transceiver.receiver.track() as? VideoTrack ?: return
        scope.launch {
            if (sending) return@launch
            remoteTrack = video
            info.update { it.copy(hasTrack = true) }
        }
    }

    fun attach(renderer: SurfaceViewRenderer) {
        if (closed) return
        renderer.init(egl!!.eglBaseContext, null)
        renderer.setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FIT)
        renderer.setEnableHardwareScaler(true)
        renderers.add(renderer)
        remoteTrack?.addSink(renderer)
    }

    fun detach(renderer: SurfaceViewRenderer) {
        if (!renderers.remove(renderer)) return
        runCatching { remoteTrack?.removeSink(renderer) }
        renderer.release()
    }

    fun close(reason: String? = null, notifyServer: Boolean = true) {
        if (closed) return
        closed = true
        scope.cancel()
        renderers.toList().forEach { runCatching { detach(it) } }
        runCatching { capture?.stopCapture() }
        runCatching { capture?.dispose() }
        runCatching { pc?.dispose() }
        runCatching { track?.dispose() }
        runCatching { source?.dispose() }
        runCatching { texture?.dispose() }
        runCatching { factory?.dispose() }
        runCatching { egl?.release() }
        capture = null
        remoteTrack = null
        pc = null
        stopped(reason, notifyServer)
    }

    override fun onSignalingChange(state: PeerConnection.SignalingState) = Unit
    override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) = Unit
    override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
    override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) = Unit
    override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>) = Unit
    override fun onAddStream(stream: MediaStream) = Unit
    override fun onRemoveStream(stream: MediaStream) = Unit
    override fun onDataChannel(channel: DataChannel) { channel.close() }
    override fun onRenegotiationNeeded() = Unit
}

private open class SdpAdapter : SdpObserver {
    override fun onCreateSuccess(description: SessionDescription) = Unit
    override fun onCreateFailure(error: String) = Unit
    override fun onSetSuccess() = Unit
    override fun onSetFailure(error: String) = Unit
}

internal suspend fun createSdp(peer: PeerConnection, offer: Boolean): SessionDescription =
    suspendCancellableCoroutine { result ->
        val observer = object : SdpAdapter() {
            override fun onCreateSuccess(description: SessionDescription) { result.resume(description) }
            override fun onCreateFailure(error: String) { result.resumeWithException(IllegalStateException()) }
        }
        if (offer) peer.createOffer(observer, MediaConstraints())
        else peer.createAnswer(observer, MediaConstraints())
    }

internal suspend fun setSdp(peer: PeerConnection, description: SessionDescription, local: Boolean): Unit =
    suspendCancellableCoroutine { result ->
        val observer = object : SdpAdapter() {
            override fun onSetSuccess() { result.resume(Unit) }
            override fun onSetFailure(error: String) { result.resumeWithException(IllegalStateException()) }
        }
        if (local) peer.setLocalDescription(observer, description)
        else peer.setRemoteDescription(observer, description)
    }
