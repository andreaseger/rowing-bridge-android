package io.a6.rowingbridge

/** Raw frames of a recorded session as (milliseconds since the start, frame). */
fun recording(name: String): List<Pair<Long, String>> {
    val json = checkNotNull(object {}.javaClass.getResource("/recordings/$name")).readText()
    return Regex("\"t\":\\s*(\\d+),\\s*\"d\":\\s*\"([^\"]*)\"")
        .findAll(json)
        .map { it.groupValues[1].toLong() to it.groupValues[2] }
        .toList()
}

const val FROM_ZERO = "smartrow-raw-2025-10-06T11-26-32-060Z.json"
const val MID_ROW = "smartrow-raw-2025-10-08T19-53-01-102Z.json"
