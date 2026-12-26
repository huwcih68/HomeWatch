package vn.edu.course.follow.screen

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.webrtc.*

/** Real native negotiation on one Android device, without projection, sensors or a signaling server. */
@RunWith(AndroidJUnit4::class)
class NativeNegotiationTest {
    @Test fun negotiateVideoOnly() = runBlocking {
        WebRtcRuntime.initialize(InstrumentationRegistry.getInstrumentation().targetContext)
        val factory = PeerConnectionFactory.builder()
            .setVideoEncoderFactory(SoftwareVideoEncoderFactory())
            .setVideoDecoderFactory(SoftwareVideoDecoderFactory())
            .createPeerConnectionFactory()
        val source = factory.createVideoSource(true)
        val track = factory.createVideoTrack("display", source)
        val sender = createPeer(factory)
        val receiver = createPeer(factory)
        try {
            withTimeout(15_000) {
                val encoding = RtpParameters.Encoding(null, true, 1.0).apply {
                    maxBitrateBps = ScreenPolicy.bitrate.getValue(720)
                    maxFramerate = 24
                }
                sender.addTransceiver(track, RtpTransceiver.RtpTransceiverInit(
                    RtpTransceiver.RtpTransceiverDirection.SEND_ONLY, listOf("screen"), listOf(encoding)
                ))
                val offer = createSdp(sender, true)
                assertTrue(ScreenPolicy.allowsVideoOnly(offer.description, true))
                setSdp(sender, offer, true)
                setSdp(receiver, offer, false)
                val answer = createSdp(receiver, false)
                assertTrue(ScreenPolicy.allowsVideoOnly(answer.description, false))
                setSdp(receiver, answer, true)
                setSdp(sender, answer, false)
            }
        } finally {
            sender.dispose()
            receiver.dispose()
            track.dispose()
            source.dispose()
            factory.dispose()
        }
    }

    private fun createPeer(factory: PeerConnectionFactory): PeerConnection {
        val config = PeerConnection.RTCConfiguration(emptyList()).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
        }
        return requireNotNull(factory.createPeerConnection(config, Observer())).apply {
            setAudioRecording(false)
            setAudioPlayout(false)
        }
    }

    private class Observer : PeerConnection.Observer {
        override fun onIceCandidate(candidate: IceCandidate) = Unit
        override fun onSignalingChange(state: PeerConnection.SignalingState) = Unit
        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) = Unit
        override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
        override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) = Unit
        override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>) = Unit
        override fun onAddStream(stream: MediaStream) = Unit
        override fun onRemoveStream(stream: MediaStream) = Unit
        override fun onDataChannel(channel: DataChannel) = Unit
        override fun onRenegotiationNeeded() = Unit
    }
}
