package vn.edu.course.follow.screen

import org.junit.Assert.*
import org.junit.Test

class ScreenPolicyTest {
    @Test fun qualityFollowsRotationWithoutUpscaling() {
        assertEquals(720 to 1600, ScreenPolicy.size(1080, 2400, 720))
        assertEquals(1600 to 720, ScreenPolicy.size(2400, 1080, 720))
        assertEquals(640 to 360, ScreenPolicy.size(640, 360, 1080))
        ScreenPolicy.bitrate.keys.forEach { requested ->
            val (w, h) = ScreenPolicy.size(1440, 3120, requested)
            assertEquals(requested, w)
            assertEquals(0, h % 2)
            assertTrue(h <= 2560)
        }
    }

    @Test fun invalidSizesAndUnknownPresetsRejected() {
        assertTrue(runCatching { ScreenPolicy.size(0, 1920, 480) }.isFailure)
        assertTrue(runCatching { ScreenPolicy.size(720, 1280, 2160) }.isFailure)
    }

    private val offer = "v=0\r\nm=video 9 UDP/TLS/RTP/SAVPF 96\r\na=fingerprint:sha-256 AB:CD\r\na=sendonly\r\n"

    @Test fun singleEncryptedVideoSectionWithDirectionalTracks() {
        assertTrue(ScreenPolicy.allowsVideoOnly(offer, true))
        assertTrue(ScreenPolicy.allowsVideoOnly(offer.replace("sendonly", "recvonly"), false))
        assertFalse(ScreenPolicy.allowsVideoOnly(offer, false))
        assertFalse(ScreenPolicy.allowsVideoOnly(offer.replace("sendonly", "sendrecv"), true))
        assertFalse(ScreenPolicy.allowsVideoOnly(offer.replace("UDP/TLS/RTP/SAVPF", "RTP/AVP"), true))
        assertFalse(ScreenPolicy.allowsVideoOnly(offer.replace("fingerprint", "other"), true))
    }

    @Test fun blocksDataChannelsAudioAndSecondVideoTrack() {
        listOf("m=application 9 UDP/DTLS/SCTP webrtc-datachannel", "m=audio 9 UDP/TLS/RTP/SAVPF 111",
            "m=video 9 UDP/TLS/RTP/SAVPF 97", "a=recvonly").forEach {
            assertFalse(ScreenPolicy.allowsVideoOnly(offer + it, true))
        }
    }
}
