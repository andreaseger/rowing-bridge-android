package io.a6.rowingbridge.session

import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

private const val DASH = "–"

/** "8:27" or "1:02:03" */
fun formatElapsed(seconds: Double): String {
    val total = seconds.toLong().coerceAtLeast(0)
    val hours = total / 3600
    val minutes = total / 60 % 60
    return if (hours > 0) {
        "%d:%02d:%02d".format(Locale.ROOT, hours, minutes, total % 60)
    } else {
        "%d:%02d".format(Locale.ROOT, minutes, total % 60)
    }
}

/** Like [formatElapsed], but rounded instead of cut off. */
fun formatDuration(seconds: Double) = formatElapsed(seconds.roundToLong().toDouble())

/** "2:14.3", or "–:––.–" when unknown */
fun formatPace(seconds: Double): String {
    if (seconds <= 0) return "$DASH:$DASH$DASH.$DASH"
    val tenths = (seconds * 10).roundToInt()
    return "%d:%02d.%d".format(Locale.ROOT, tenths / 600, tenths / 10 % 60, tenths % 10)
}

/** "2:14", or "–:––" when unknown */
fun formatPaceShort(seconds: Double): String = if (seconds > 0) formatDuration(seconds) else "$DASH:$DASH$DASH"

/** "−16.4 s", "+5.2 s" */
fun formatDelta(seconds: Double): String {
    val value = "%.1f".format(Locale.ROOT, abs(seconds))
    val sign =
        when {
            value == "0.0" -> "±"
            seconds < 0 -> "−"
            else -> "+"
        }
    return "$sign$value s"
}

/** "3,247" */
fun formatMeters(meters: Double): String = "%,d".format(Locale.ROOT, meters.toLong())

fun formatInt(value: Double): String = value.roundToInt().toString()

fun formatDecimal(
    value: Double,
    digits: Int = 1,
): String = "%.${digits}f".format(Locale.ROOT, value)
