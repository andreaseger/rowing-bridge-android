package io.a6.rowingbridge.rower

/** Decodes FTMS Rower Data (0x2AD1) notifications. */
class FtmsParser {
    // A record may be split over several packets, so values are kept until the next one that has them.
    private var strokeRate = 0.0
    private var strokes: Int? = null
    private var pace: Int? = null
    private var watts: Short? = null

    fun parse(
        packet: ByteArray,
        timeMs: Long,
    ): Telemetry {
        val reader = Reader(packet)
        val flags = reader.uint(2) ?: 0

        // Bit 0 is "more data": the mandatory fields are present when it is *not* set.
        if (flags and 1 == 0) {
            reader.uint(1)?.let { strokeRate = it / 2.0 }
            reader.uint(2)?.let { strokes = it }
        }

        fun field(
            bit: Int,
            size: Int,
        ): Int? = if (flags shr bit and 1 == 1) reader.uint(size) else null

        field(bit = 1, size = 1) // average stroke rate
        val distance = field(bit = 2, size = 3)
        field(bit = 3, size = 2)?.let { pace = it }
        field(bit = 4, size = 2) // average pace
        field(bit = 5, size = 2)?.let { watts = it.toShort() }
        field(bit = 6, size = 2) // average power
        field(bit = 7, size = 2) // resistance
        val kcal = field(bit = 8, size = 2) // the last field used, the rest is skipped

        return Telemetry(
            timeMs = timeMs,
            strokeRate = strokeRate,
            strokes = strokes,
            distanceM = distance?.toDouble(),
            paceSec = pace?.toDouble(),
            watts = watts?.toDouble(),
            kcal = kcal?.toDouble(),
        )
    }

    /** Little-endian reader that returns null from the first field that doesn't fit. */
    private class Reader(
        private val bytes: ByteArray,
    ) {
        private var offset = 0

        fun uint(size: Int): Int? {
            if (offset + size > bytes.size) {
                offset = bytes.size
                return null
            }
            var value = 0
            repeat(size) { value = value or (bytes[offset++].toInt() and 0xff shl 8 * it) }
            return value
        }
    }
}
