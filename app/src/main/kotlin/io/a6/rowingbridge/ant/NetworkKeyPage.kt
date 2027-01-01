package io.a6.rowingbridge.ant

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Garmin's page with the ANT+ network key. The key itself must not be part of this app or its repository. */
object NetworkKeyPage {
    const val URL = "https://developer.garmin.com/ant-program/ant-ant-plus/network-keys/"
    const val TERMS_URL = "https://developer.garmin.com/ant-program/licensing/adopter-agreement/"

    private const val TIMEOUT_MS = 15_000
    private val TAG = Regex("<[^>]*>")

    // The page also lists 128-bit keys and the keys of other networks.
    private val ANT_PLUS_KEY =
        Regex(
            """ANT\+ network key\s+is shown below:\s*64-bit key systems:\s*""" +
                """(0x[0-9a-f]{2}(?:,\s*0x[0-9a-f]{2}){7})(?!\s*,)""",
            RegexOption.IGNORE_CASE,
        )

    /** Throws [IOException] if the page can't be loaded or doesn't show the key where it is expected. */
    suspend fun fetch(): String =
        runInterruptible(Dispatchers.IO) {
            val connection = URL(URL).openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = TIMEOUT_MS
                connection.readTimeout = TIMEOUT_MS
                if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                    throw IOException("HTTP ${connection.responseCode}")
                }
                val html = connection.inputStream.bufferedReader().use { it.readText() }
                findKey(html) ?: throw IOException("No ANT+ network key on the page")
            } finally {
                connection.disconnect()
            }
        }

    fun findKey(html: String): String? =
        ANT_PLUS_KEY
            .find(html.replace(TAG, " "))
            ?.let { AntConfig.parseNetworkKey(it.groupValues[1]) }
}
