package io.a6.rowingbridge.workout

data class Tuning(
    val percent: Int,
    val reason: String,
)

fun intervals(type: WorkoutType): Boolean =
    when (type) {
        WorkoutType.STEADY, WorkoutType.RATE_LADDER -> false
        else -> true
    }

fun tuning(
    record: WorkoutRecord,
    effort: Int?,
    maxHeartRate: Int? = null,
): Tuning {
    val work = record.steps.filter { it.kind == StepKind.WORK }
    val complete = work.count { it.complete }
    if (record.plannedWorkSteps > 0 && complete * 10 < record.plannedWorkSteps * 6) {
        return Tuning(0, STOPPED_EARLY)
    }
    val judged = work.filter { it.inChannel != null }
    if (judged.isEmpty()) return Tuning(0, "There were too few strokes to tell")
    val total = judged.sumOf { it.endSec - it.startSec }
    val held =
        judged.sumOf { (it.endSec - it.startSec) * heldShare(it) } / total
    val level =
        when {
            held >= 0.75 -> Held.STAYED
            held < 0.5 -> Held.MISSED
            else -> Held.MOSTLY
        }
    val heart =
        if (effort == null && maxHeartRate != null && level != Held.MISSED) {
            heartFeel(record, maxHeartRate)
        } else {
            null
        }
    val feel = effort?.let { feel(record.type, it) } ?: heart
    return Tuning(adjust(level, feel), reason(level, feel, heart != null))
}

fun planTuningLine(tuning: Tuning): String =
    if (tuning.percent == 0) {
        "Same as last time. ${tuning.reason}."
    } else {
        "${tuningChange(tuning)} than last time. ${tuning.reason}."
    }

fun finishTuningLine(tuning: Tuning): String =
    if (tuning.percent == 0) {
        "Next time the same. ${tuning.reason}."
    } else {
        "Next time ${tuningChange(tuning)}. ${tuning.reason}."
    }

private enum class Held { STAYED, MOSTLY, MISSED }

private enum class Felt { EASY, RIGHT, HARD }

private fun tuningChange(tuning: Tuning): String =
    when {
        tuning.percent > 0 -> "${tuning.percent}% harder"
        tuning.percent < 0 -> "${-tuning.percent}% easier"
        else -> "the same"
    }

private fun heldShare(step: StepRecord): Double {
    val inChannel = step.inChannel ?: 0.0
    val above = if (step.judgedBy == Measure.POWER) step.above ?: 0.0 else 0.0
    return inChannel + above
}

private fun feel(
    type: WorkoutType,
    effort: Int,
): Felt {
    val (easyMax, rightMax) = if (intervals(type)) 5 to 8 else 3 to 6
    return when {
        effort <= easyMax -> Felt.EASY
        effort <= rightMax -> Felt.RIGHT
        else -> Felt.HARD
    }
}

private fun adjust(
    held: Held,
    felt: Felt?,
): Int =
    when (held) {
        Held.STAYED -> {
            when (felt) {
                Felt.EASY -> 4
                Felt.RIGHT -> 2
                Felt.HARD -> 0
                null -> 0
            }
        }

        Held.MOSTLY -> {
            when (felt) {
                Felt.EASY -> 2
                Felt.RIGHT -> 0
                Felt.HARD -> -2
                null -> 0
            }
        }

        Held.MISSED -> {
            when (felt) {
                Felt.EASY -> 0
                Felt.RIGHT -> -2
                Felt.HARD -> -5
                null -> -2
            }
        }
    }

private fun heartFeel(
    record: WorkoutRecord,
    maxHeartRate: Int,
): Felt? {
    if (maxHeartRate <= 0) return null
    val work = record.steps.filter { it.kind == StepKind.WORK }
    val share =
        if (intervals(record.type)) {
            val rates = work.filter { it.complete }.mapNotNull { it.maxHeartRate }
            if (rates.isEmpty()) null else rates.sumOf { it.toDouble() / maxHeartRate } / rates.size
        } else {
            val rated = work.filter { it.avgHeartRate != null && it.endSec > it.startSec }
            val total = rated.sumOf { it.endSec - it.startSec }
            if (rated.isEmpty() || total <= 0.0) {
                null
            } else {
                rated.sumOf { (it.endSec - it.startSec) * (it.avgHeartRate ?: 0) / maxHeartRate.toDouble() } / total
            }
        } ?: return null
    val (easyMax, rightMax) = if (intervals(record.type)) 0.80 to 0.90 else 0.70 to 0.80
    return when {
        share < easyMax -> Felt.EASY
        share < rightMax -> Felt.RIGHT
        else -> null
    }
}

private fun reason(
    held: Held,
    felt: Felt?,
    heart: Boolean = false,
): String =
    when (held) {
        Held.STAYED -> {
            when (felt) {
                Felt.EASY -> if (heart) "You held it and your heart rate stayed low" else "You held it and it felt easy"
                Felt.RIGHT -> if (heart) "You held it and your heart rate was fine" else "You held it and it felt right"
                Felt.HARD -> "You held it, but it was very hard"
                null -> "You held it"
            }
        }

        Held.MOSTLY -> {
            when (felt) {
                Felt.EASY -> {
                    if (heart) {
                        "You mostly held it and your heart rate stayed low"
                    } else {
                        "You mostly held it and it felt easy"
                    }
                }

                Felt.RIGHT -> {
                    if (heart) "You mostly held it" else "You mostly held it and it felt right"
                }

                Felt.HARD -> {
                    "It was hard to hold"
                }

                null -> {
                    "You mostly held it"
                }
            }
        }

        Held.MISSED -> {
            when (felt) {
                Felt.EASY -> "It was hard to hold, but it felt easy"
                Felt.RIGHT -> "It was hard to hold"
                Felt.HARD -> "It was hard to hold, and it felt very hard"
                null -> "It was hard to hold"
            }
        }
    }

private const val STOPPED_EARLY = "You stopped early, so the targets stay"
