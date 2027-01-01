package io.a6.rowingbridge.ui

import android.media.AudioManager
import android.media.ToneGenerator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import io.a6.rowingbridge.workout.GuideState
import io.a6.rowingbridge.workout.StepKind
import kotlinx.coroutines.delay

/** Plays the countdown, work-start and finish tones when [enabled]; silent if the device has no tone generator. */
@Composable
fun GuidedBeeps(
    state: GuideState,
    enabled: Boolean,
) {
    val player = remember { BeepPlayer() }
    DisposableEffect(player) { onDispose { player.release() } }
    var seenCountdown by rememberSaveable { mutableIntStateOf(state.countdown ?: Int.MAX_VALUE) }
    var seenStep by rememberSaveable { mutableIntStateOf(state.stepIndex) }
    var seenFinished by rememberSaveable { mutableStateOf(state.finished) }
    val currentEnabled by rememberUpdatedState(enabled)
    LaunchedEffect(state.countdown, state.stepIndex, state.finished) {
        val countdown = state.countdown
        val shortBeep = currentEnabled && countdown != null && countdown in 1..3 && countdown < seenCountdown
        seenCountdown = countdown ?: Int.MAX_VALUE
        if (shortBeep) player.short()
        if (state.stepIndex != seenStep) {
            val workBeep = currentEnabled && state.stepIndex > seenStep && state.step.kind == StepKind.WORK
            seenStep = state.stepIndex
            if (workBeep) player.long()
        }
        if (state.finished != seenFinished) {
            val finishBeep = currentEnabled && state.finished
            seenFinished = state.finished
            if (finishBeep) player.double()
        }
    }
}

private class BeepPlayer {
    private val tone =
        try {
            ToneGenerator(AudioManager.STREAM_MUSIC, VOLUME)
        } catch (_: RuntimeException) {
            null
        }

    fun short() {
        tone?.startTone(ToneGenerator.TONE_PROP_BEEP, SHORT_MS)
    }

    fun long() {
        tone?.startTone(ToneGenerator.TONE_PROP_BEEP2, LONG_MS)
    }

    suspend fun double() {
        val generator = tone ?: return
        generator.startTone(ToneGenerator.TONE_PROP_BEEP2, DOUBLE_MS)
        delay(DOUBLE_GAP_MS)
        generator.startTone(ToneGenerator.TONE_PROP_BEEP2, DOUBLE_MS)
    }

    fun release() {
        tone?.release()
    }

    private companion object {
        const val VOLUME = 85
        const val SHORT_MS = 120
        const val LONG_MS = 450
        const val DOUBLE_MS = 220
        const val DOUBLE_GAP_MS = 160L
    }
}
