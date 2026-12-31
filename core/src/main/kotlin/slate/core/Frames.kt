package slate.core

/** One Zoom packet: `[command][length][payload]`. */
class Frame(val command: Int, val payload: IntArray) {
    fun toBytes(): ByteArray = ByteArray(payload.size + 2).also { out ->
        out[0] = command.toByte()
        out[1] = payload.size.toByte()
        payload.forEachIndexed { i, v -> out[i + 2] = v.toByte() }
    }

    override fun equals(other: Any?) =
        other is Frame && command == other.command && payload.contentEquals(other.payload)

    override fun hashCode() = 31 * command + payload.contentHashCode()
    override fun toString() = toBytes().hex()

    companion object {
        fun of(command: Int, vararg payload: Int) = Frame(command, payload)
    }
}

fun ByteArray.hex(): String = joinToString(" ") { "%02X".format(it) }

/** Splits notifications into packets. A packet may span or share notifications. */
class FrameParser {
    private var pending = ByteArray(0)

    fun reset() { pending = ByteArray(0) }

    fun feed(bytes: ByteArray): List<Frame> {
        // Commands always have the top bit set. If a fresh notification starts with a command and
        // the leftover cannot be completed by it, a fragment was lost: drop the leftover.
        if (pending.size >= 2 && bytes.isNotEmpty() && bytes[0] < 0) pending = ByteArray(0)
        val data = pending + bytes
        val frames = mutableListOf<Frame>()
        var i = 0
        while (i < data.size) {
            if (data[i] >= 0) { i++; continue } // not a command byte: resynchronise
            if (i + 1 >= data.size) break
            val length = data[i + 1].toInt() and 0xFF
            if (i + 2 + length > data.size) break
            frames += Frame(
                data[i].toInt() and 0xFF,
                IntArray(length) { k -> data[i + 2 + k].toInt() and 0xFF },
            )
            i += 2 + length
        }
        pending = data.copyOfRange(i.coerceAtMost(data.size), data.size)
        return frames
    }
}
