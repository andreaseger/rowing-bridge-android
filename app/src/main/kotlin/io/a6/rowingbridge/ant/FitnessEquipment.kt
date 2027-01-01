package io.a6.rowingbridge.ant

import kotlin.math.roundToInt

/** Identity this device announces, plus the ANT+ network key. */
data class AntConfig(
    /** Watches recognize the rower by it. Every installation draws its own, see [randomDeviceNumber]. */
    val deviceNumber: Int = 13555,
    val manufacturerId: Int = MANUFACTURER_DEVELOPMENT,
    /** Each manufacturer numbers its own products. */
    val productId: Int = 1,
    val hwRevision: Int = 1,
    val swMain: Int = 1,
    val swSupplemental: Int = 0,
    /** 16 hex characters. */
    val networkKey: String = PUBLIC_KEY,
) {
    val hasNetworkKey get() = networkKey != PUBLIC_KEY

    companion object {
        const val PUBLIC_KEY = "0000000000000000"

        /** For devices whose maker has no ID of its own; the FIT SDK lists the others. */
        const val MANUFACTURER_DEVELOPMENT = 255

        val DEVICE_NUMBERS = 1..0xffff // 0 is the wildcard when searching

        fun randomDeviceNumber(): Int = DEVICE_NUMBERS.random()

        /** Accepts "0123456789abcdef" as well as Garmin's "0x01, 0x23, ..." notation; null if invalid. */
        fun parseNetworkKey(input: String): String? =
            input
                .replace(Regex("0[xX]|[\\s,:;-]"), "")
                .lowercase()
                .takeIf { it.matches(Regex("[0-9a-f]{16}")) }
    }
}

enum class EquipmentState(
    val code: Int,
) {
    READY(2),
    IN_USE(3),
    FINISHED(4),
}

/** What the rower is doing right now, in the terms of the ANT+ profile. */
data class EquipmentData(
    val state: EquipmentState = EquipmentState.READY,
    val elapsedSec: Double = 0.0,
    val distanceM: Double = 0.0,
    val paceSec: Double = 0.0,
    val strokeRate: Double = 0.0,
    val strokes: Int = 0,
    val watts: Double = 0.0,
    val strokeLengthM: Double = 0.0,
)

/** Data pages of the ANT+ Fitness Equipment profile (rev 5.0) for a rower. */
object Pages {
    const val GENERAL = 16
    const val SETTINGS = 17
    const val ROWER = 22
    const val CAPABILITIES = 54
    const val MANUFACTURER = 80
    const val PRODUCT = 81

    private const val EQUIPMENT_ROWER = 22

    /** Builds a page of 8 bytes, or null if this device doesn't offer it. */
    fun build(
        page: Int,
        data: EquipmentData,
        config: AntConfig,
        serial: Int,
    ): IntArray? {
        val state = data.state.code shl 4
        return when (page) {
            GENERAL -> {
                val speed = encodeSpeed(data.paceSec)
                intArrayOf(
                    page,
                    EQUIPMENT_ROWER,
                    (data.elapsedSec * 4).toInt() and 0xff,
                    data.distanceM.toInt() and 0xff,
                    speed.low,
                    speed.high,
                    0xff, // no heart rate
                    state or 0x04, // distance is valid
                )
            }

            SETTINGS -> {
                val strokeLength = (data.strokeLengthM * 100).roundToInt()
                intArrayOf(
                    page,
                    0xff,
                    0xff,
                    if (strokeLength in 1..254) strokeLength else 0xff,
                    0xff, // no incline
                    0x7f,
                    0xff, // no resistance level
                    state,
                )
            }

            ROWER -> {
                val watts = data.watts.toInt().coerceIn(0, 0xfffe)
                intArrayOf(
                    page,
                    0xff,
                    0xff,
                    data.strokes and 0xff,
                    data.strokeRate.toInt().coerceIn(0, 254),
                    watts.low,
                    watts.high,
                    state or 0x01, // stroke count is valid
                )
            }

            CAPABILITIES -> {
                intArrayOf(page, 0xff, 0xff, 0xff, 0xff, 0xff, 0xff, 0x00)
            }

            MANUFACTURER -> {
                intArrayOf(
                    page,
                    0xff,
                    0xff,
                    config.hwRevision,
                    config.manufacturerId.low,
                    config.manufacturerId.high,
                    config.productId.low,
                    config.productId.high,
                )
            }

            PRODUCT -> {
                intArrayOf(
                    page,
                    0xff,
                    config.swSupplemental,
                    config.swMain,
                    serial.low,
                    serial.high,
                    (serial shr 16).low,
                    (serial shr 16).high,
                )
            }

            else -> {
                null
            }
        }
    }

    /** Which page goes out at a given 4 Hz tick. */
    fun scheduled(tick: Int): Int {
        // Announce who we are early, so watches pair quickly.
        if (tick < 8) return GENERAL
        if (tick < 12) return MANUFACTURER
        if (tick < 16) return PRODUCT
        return when (tick % 132) {
            64, 65 -> {
                MANUFACTURER
            }

            130, 131 -> {
                PRODUCT
            }

            else -> {
                when (tick % 4) {
                    0, 1 -> GENERAL
                    2 -> ROWER
                    else -> SETTINGS
                }
            }
        }
    }

    private fun encodeSpeed(paceSec: Double): Int {
        val millimetersPerSecond = if (paceSec > 0) (500_000 / paceSec).toInt() else 0
        return if (millimetersPerSecond in 1..0xfffe) millimetersPerSecond else 0xffff
    }

    private val Int.low get() = this and 0xff
    private val Int.high get() = this shr 8 and 0xff
}
