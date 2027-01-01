package io.a6.rowingbridge.ant

/** ANT serial protocol (ANT Message Protocol and Usage, rev 5.1). */
object AntMessage {
    const val UNASSIGN_CHANNEL = 0x41
    const val ASSIGN_CHANNEL = 0x42
    const val CHANNEL_PERIOD = 0x43
    const val SEARCH_TIMEOUT = 0x44
    const val CHANNEL_FREQUENCY = 0x45
    const val NETWORK_KEY = 0x46
    const val TX_POWER = 0x47
    const val SYSTEM_RESET = 0x4a
    const val OPEN_CHANNEL = 0x4b
    const val CLOSE_CHANNEL = 0x4c
    const val BROADCAST_DATA = 0x4e
    const val ACKNOWLEDGED_DATA = 0x4f
    const val CHANNEL_ID = 0x51
    const val LOW_PRIORITY_SEARCH_TIMEOUT = 0x63

    private const val SYNC = 0xa4

    /** Wraps a message as sync, length, id, payload, checksum. */
    fun encode(
        id: Int,
        vararg payload: Int,
    ): ByteArray {
        val frame = intArrayOf(SYNC, payload.size, id, *payload)
        val checksum = frame.fold(0) { sum, byte -> sum xor byte }
        return (frame + checksum).map(Int::toByte).toByteArray()
    }

    /** Splits the USB byte stream back into messages; damaged ones are dropped. */
    class Decoder {
        private var pending = intArrayOf()

        fun feed(
            bytes: ByteArray,
            onMessage: (id: Int, payload: IntArray) -> Unit,
        ) {
            pending += bytes.map { it.toInt() and 0xff }
            var offset = 0
            while (pending.size - offset >= 4) {
                if (pending[offset] != SYNC) {
                    offset++
                    continue
                }
                val end = offset + 4 + pending[offset + 1]
                if (end > pending.size) break
                if ((offset until end).fold(0) { sum, i -> sum xor pending[i] } != 0) {
                    offset++
                    continue
                }
                onMessage(pending[offset + 2], pending.copyOfRange(offset + 3, end - 1))
                offset = end
            }
            pending = pending.copyOfRange(offset, pending.size)
        }
    }
}
