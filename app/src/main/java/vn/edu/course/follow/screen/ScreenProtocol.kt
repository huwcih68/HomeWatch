package vn.edu.course.follow.screen

internal data class ScreenSession(
    val id: String,
    val deviceId: String,
    val parentId: String,
    val status: String,
    val quality: Int,
    val expiresAtMs: Long
) {
    fun belongsTo(uid: String?, selectedChild: String?): Boolean =
        if (selectedChild == null) uid == deviceId else uid == parentId && selectedChild == deviceId

    companion object {
        fun parse(expectedId: String, fields: Map<String, Any?>): ScreenSession {
            require(fields["sessionId"] == expectedId && expectedId.isNotBlank())
            val device = fields["deviceId"] as String
            val parent = fields["parentId"] as String
            require(device.isNotBlank() && parent.isNotBlank() && device != parent)
            val status = fields["status"] as String
            require(status == "active" || status == "requested" || status == "ended")
            val quality = (fields["quality"] as Number).toInt()
            require(quality in ScreenPolicy.bitrate)
            return ScreenSession(expectedId, device, parent, status, quality, (fields["expiresAtMs"] as Number).toLong())
        }
    }
}

internal data class RemoteSignal(val seq: Long, val type: String, val data: String)

/** Only an ordered REST catch-up can advance the cursor. A WSS push may arrive ahead of a gap. */
internal class SignalCursor(private val remoteId: String, private val sending: Boolean) {
    var afterSeq = 0L
        private set
    private val processed = mutableSetOf<String>()

    suspend fun consume(rows: List<*>, handle: suspend (RemoteSignal) -> Unit) {
        require(rows.size <= 500)
        for (row in rows) {
            val fields = row as Map<*, *>
            val seq = (fields["seq"] as Number).toLong()
            if (seq <= afterSeq) continue
            push(fields, handle)
            afterSeq = seq
        }
    }

    suspend fun push(fields: Map<*, *>, handle: suspend (RemoteSignal) -> Unit) {
        val seq = (fields["seq"] as Number).toLong()
        require(seq > 0 && fields["senderId"] == remoteId)
        val key = fields["messageId"] as String
        val prefix = if (sending) 'p' else 'c'
        val index = key.drop(1).toIntOrNull() ?: -1
        require(index in 0..499 && key == prefix.toString() + index)
        if (key in processed) return
        val type = fields["type"] as String
        val data = fields["data"] as String
        require(type == "candidate" || type == if (sending) "answer" else "offer")
        require(data.length in 1..(if (type == "candidate") 4096 else 65536))
        require(processed.size < 500)
        handle(RemoteSignal(seq, type, data))
        processed.add(key)
    }
}
