package io.a6.rowingbridge.rower

import kotlinx.coroutines.flow.Flow

/** A rower in range. */
class FoundRower(
    val address: String,
    val name: String,
    val kind: String,
    /** With `patient`, waits for as long as it takes for the rower to come back in range. */
    val connect: suspend (patient: Boolean) -> RowerLink,
)

fun interface RowerFinder {
    /** Emits rowers whenever they are seen, so the same one repeatedly. */
    fun scan(): Flow<FoundRower>
}
