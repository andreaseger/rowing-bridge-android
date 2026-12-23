package io.a6.rowingbridge.rower

/**
 * Decodes SmartRow's ASCII frames. Each frame starts with a letter naming its
 * content, then five digits of distance, then the values, then a checksum.
 * See the protocol notes in the rowing-bridge web app repository.
 */
class SmartRowParser {
    // Unknown until the first frame that has them: the rower may still count from earlier.
    private var distance: Int? = null
    private var kcal: Int? = null
    private var strokes: Int? = null
    private var watts = 0
    private var strokeRate = 0
    private var pace = 0
    private var strokeLengthCm = 0
    private var halted = true

    private var curveX: String? = null
    private var curveY: String? = null

    /** Feeds one frame; returns the completed force curve if this frame ended one. */
    fun parse(raw: String): ForceCurve? {
        val frame = raw.replace(CHECKSUM, "").replace(' ', '0')
        val type = frame.firstOrNull() ?: return null
        if (type in 'x'..'z') return parseCurve(type, frame)
        if (type !in 'a'..'f') return null

        // The rower sends zeros between sessions, which must not wipe the totals.
        distance = frame.int(1, 6).orKeepTotal(distance)
        when (type) {
            'a' -> {
                kcal = frame.int(6, 10).orKeepTotal(kcal)
            }

            'b' -> {
                strokeLengthCm = frame.int(11, 14).orKeep(strokeLengthCm)
            }

            'c' -> {
                watts = if (halted) 0 else frame.int(6, 9).orKeep(watts)
            }

            'd' -> {
                strokeRate = if (halted) 0 else frame.int(6, 8) ?: 0
                strokes = frame.int(9, 13).orKeepTotal(strokes)
            }

            'e' -> {
                pace = if (halted) 0 else (frame.int(6, 7) ?: 0) * 60 + (frame.int(7, 9) ?: 0)
            }

            'f' -> {
                halted = '!' in frame
            }
        }
        return null
    }

    fun telemetry(timeMs: Long) =
        Telemetry(
            timeMs = timeMs,
            strokeRate = strokeRate.toDouble(),
            strokes = strokes,
            distanceM = distance?.toDouble(),
            paceSec = pace.toDouble(),
            watts = watts.toDouble(),
            kcal = kcal?.toDouble(),
            strokeLengthM = strokeLengthCm / 100.0,
        )

    private fun parseCurve(
        type: Char,
        frame: String,
    ): ForceCurve? {
        when (type) {
            'x' -> {
                curveX = frame
                curveY = null
            }

            'y' -> {
                curveY = frame.takeIf { curveX != null }
            }

            'z' -> {
                val parts = listOf(curveX ?: return null, curveY ?: return null, frame)
                curveX = null
                curveY = null
                val values = parts.flatMap { part -> List(8) { i -> forceOf(part.getOrNull(6 + i)) } }
                return ForceCurve(values)
            }
        }
        return null
    }

    companion object {
        private val CHECKSUM = Regex("\\s+[A-Za-z]?[0-9A-Fa-f]{2}$")

        private fun forceOf(char: Char?): Int = if (char != null && char in '!'..'V') char - '!' else 0

        private fun String.int(
            from: Int,
            to: Int,
        ): Int? = drop(from).take(to - from).takeWhile { it in '0'..'9' }.toIntOrNull()

        private fun Int?.orKeep(current: Int) = if (this == null || this == 0) current else this

        private fun Int?.orKeepTotal(current: Int?) =
            if (this == null || (this == 0 && current != null)) current else this

        /** V3 rowers scramble the distance digits. */
        fun decryptV3(frame: String): String {
            if (frame.length < 7) return frame
            val digits = frame.substring(1, 6).map { (it.code and 0x0f or 0x30).toChar() }
            return frame[0] + digits.joinToString("") + frame.substring(6)
        }

        /** Answer to the challenge a V3 rower sends before it streams data. */
        fun keylockResponse(challenge: String): ByteArray {
            val refused = byteArrayOf(0x23)
            if (challenge.length < 17) return refused
            val checksum = challenge.substring(1, 15).sumOf { it.code } and 0xff
            if ("%02X".format(checksum) != challenge.substring(15, 17)) return refused
            val key = challenge.substring(11, 15).toIntOrNull(16) ?: return refused
            val answer = "%06x".format(key.toLong() * 17923 / 256).drop(2)
            return "\r$answer\r".toByteArray(Charsets.US_ASCII)
        }
    }
}
