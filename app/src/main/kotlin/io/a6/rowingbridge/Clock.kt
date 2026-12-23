package io.a6.rowingbridge

import android.os.SystemClock

private val bootTimeMs = System.currentTimeMillis() - SystemClock.elapsedRealtime()

/** Wall clock that can't jump during a session. */
fun nowMs() = bootTimeMs + SystemClock.elapsedRealtime()
