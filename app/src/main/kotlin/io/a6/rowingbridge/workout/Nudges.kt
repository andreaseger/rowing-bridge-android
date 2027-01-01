package io.a6.rowingbridge.workout

enum class NudgeKind { SLIPPING, LAST_PUSH, JUST_FINISH }

data class Nudge(
    val kind: NudgeKind,
    val number: Int,
)
