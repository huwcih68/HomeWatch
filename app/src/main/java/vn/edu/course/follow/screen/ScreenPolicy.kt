package vn.edu.course.follow.screen

import kotlin.math.roundToInt

internal object ScreenPolicy {
    val bitrate = linkedMapOf(360 to 650_000, 480 to 1_200_000, 720 to 2_500_000, 1080 to 4_500_000)
    const val VERIFY_INTERVAL = 15_000L
    const val NETWORK_GRACE = 30_000L
    const val RESTART_AFTER = 5_000L

    /** Keep the original aspect ratio, use even encoder dimensions and never upscale. */
    fun size(width: Int, height: Int, quality: Int): Pair<Int, Int> {
        require(quality in bitrate && width > 0 && height > 0)
        val scale = minOf(1.0, quality.toDouble() / minOf(width, height), 2560.0 / maxOf(width, height))
        fun even(value: Int) = ((value * scale / 2).roundToInt() * 2).coerceAtLeast(2)
        return even(width) to even(height)
    }

    fun allowsVideoOnly(sdp: String, isOffer: Boolean): Boolean {
        if (sdp.length !in 1..65536 || '\u0000' in sdp) return false
        val lines = sdp.lineSequence().map { it.trim() }.toList()
        val media = lines.filter { it.startsWith("m=") }
        return media.size == 1 && media.single().startsWith("m=video ") &&
            media.single().split(" ").getOrNull(2) == "UDP/TLS/RTP/SAVPF" &&
            lines.any { it.startsWith("a=fingerprint:") } &&
            lines.filter { it in setOf("a=sendrecv", "a=sendonly", "a=recvonly", "a=inactive") } ==
                listOf(if (isOffer) "a=sendonly" else "a=recvonly")
    }
}
