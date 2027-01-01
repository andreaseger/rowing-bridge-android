package io.a6.rowingbridge.session

enum class Metric { PACE, SPM, WATTS, HEART_RATE }

enum class HighlightKind { FASTEST_SPLIT, PEAK_POWER, MAX_RATE, STEADY }

/** Something worth pointing out about a session, with the place where it happened. */
data class Highlight(
    val kind: HighlightKind,
    val title: String,
    val value: String,
    val unit: String,
    val details: List<String>,
    val metric: Metric,
    val timeSec: ClosedFloatingPointRange<Double>,
    val distanceM: ClosedFloatingPointRange<Double>,
)

fun SessionResult.highlights(): List<Highlight> =
    listOfNotNull(
        fastestSplit?.let { split ->
            val startSec = splits.takeWhile { it.index < split.index }.sumOf { it.timeSec }
            Highlight(
                kind = HighlightKind.FASTEST_SPLIT,
                title = "Fastest split",
                value = formatPace(split.paceSec),
                unit = "/500m",
                details =
                    listOf(
                        "${split.fromM}–${split.toM.toInt()} m · ${formatDelta(split.paceSec - avgPaceSec)} vs avg",
                        "${formatDecimal(split.spm)} spm · ${formatInt(split.watts)} W",
                    ),
                metric = Metric.PACE,
                timeSec = startSec..startSec + split.timeSec,
                distanceM = split.fromM.toDouble()..split.toM,
            )
        },
        maxWatts?.let { peak ->
            Highlight(
                kind = HighlightKind.PEAK_POWER,
                title = "Peak power",
                value = formatInt(peak.value),
                unit = "W",
                details =
                    listOfNotNull(
                        peak.place(),
                        if (avgWatts > 0) "${formatDecimal(peak.value / avgWatts)}× your average" else null,
                    ),
                metric = Metric.WATTS,
                timeSec = peak.timeSec - 4..peak.timeSec + 4,
                distanceM = peak.distanceM..peak.distanceM,
            )
        },
        maxSpm?.let { peak ->
            Highlight(
                kind = HighlightKind.MAX_RATE,
                title = "Max stroke rate",
                value = formatInt(peak.value),
                unit = "spm",
                details =
                    listOf(
                        peak.place(),
                        "avg ${formatDecimal(avgSpm)} · σ ${formatDecimal(spmDeviation)} spm",
                    ),
                metric = Metric.SPM,
                timeSec = peak.timeSec - 4..peak.timeSec + 4,
                distanceM = peak.distanceM..peak.distanceM,
            )
        },
        steady?.let { stretch ->
            Highlight(
                kind = HighlightKind.STEADY,
                title = "Longest steady stretch",
                value = formatDuration(stretch.toSec - stretch.fromSec),
                unit = "min",
                details =
                    listOf(
                        "${formatDuration(stretch.fromSec)}–${formatDuration(stretch.toSec)} · " +
                            "${formatInt(stretch.toM - stretch.fromM)} m",
                        "${formatPaceShort(stretch.paceSec)} /500m ± $STEADY_TOLERANCE_SEC s",
                    ),
                metric = Metric.PACE,
                timeSec = stretch.fromSec..stretch.toSec,
                distanceM = stretch.fromM..stretch.toM,
            )
        },
    )

private fun Peak.place() = "at ${formatDuration(timeSec)} (${distanceM.toInt()} m)"
