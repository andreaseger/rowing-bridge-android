package io.a6.rowingbridge.session

import io.a6.rowingbridge.FROM_ZERO
import io.a6.rowingbridge.recording
import io.a6.rowingbridge.rower.SmartRowParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.GZIPOutputStream

class SessionStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun realSession(): SessionResult {
        val tracker = SessionTracker()
        val parser = SmartRowParser()
        for ((timeMs, frame) in recording(FROM_ZERO)) {
            val curve = parser.parse(frame)
            tracker.add(parser.telemetry(timeMs))
            if (curve != null) tracker.add(curve)
        }
        return tracker.finish()
    }

    @Test
    fun `round trips a real session`() {
        val directory = folder.newFolder()
        val store = SessionStore(directory)
        val result = realSession()
        assertTrue(result.samples.any { it.paceSec == null })

        store.save(SavedSession(result))

        assertEquals(listOf(SavedSession(result)), store.load())
        assertTrue(File(directory, "${result.startedAtMs}.json.gz").isFile)
    }

    @Test
    fun `saving the same session replaces it`() {
        val store = SessionStore(folder.newFolder())
        val result = realSession()

        store.save(SavedSession(result, effort = 3))
        store.save(SavedSession(result.copy(strokes = 1), effort = null))

        assertEquals(listOf(SavedSession(result.copy(strokes = 1))), store.load())
    }

    private fun sessions(count: Int): List<SessionResult> {
        val base = realSession()
        return (0 until count).map { base.copy(startedAtMs = base.startedAtMs + it * 1000L) }
    }

    private fun sizeOfOne(): Long {
        val directory = folder.newFolder()
        SessionStore(directory).save(SavedSession(realSession()))
        return directory.listFiles().orEmpty().sumOf { it.length() }
    }

    @Test
    fun `deletes the oldest sessions once they take too much space`() {
        val store = SessionStore(folder.newFolder(), maxBytes = sizeOfOne() * 7 / 2)
        val results = sessions(5)

        results.take(3).forEach { store.save(SavedSession(it)) }
        assertEquals(3, store.load().size)

        results.drop(3).forEach { store.save(SavedSession(it)) }
        assertEquals(results.takeLast(3).reversed(), store.load().map { it.result })
    }

    @Test
    fun `permanent sessions take space but stay`() {
        val store = SessionStore(folder.newFolder(), maxBytes = sizeOfOne() * 7 / 2)
        val results = sessions(5)

        results.forEachIndexed { index, result -> store.save(SavedSession(result, permanent = index == 0)) }
        store.setEffort(results[0].startedAtMs, 9)

        val saved = store.load()
        assertEquals(listOf(results[4], results[3], results[0]), saved.map { it.result })
        assertEquals(SavedSession(results[0], effort = 9, permanent = true), saved.last())
    }

    @Test
    fun `the newest session stays even without any space`() {
        val store = SessionStore(folder.newFolder(), maxBytes = 0)
        val results = sessions(2)

        results.forEach { store.save(SavedSession(it)) }

        assertEquals(listOf(results[1]), store.load().map { it.result })
    }

    @Test
    fun `loads only as many as asked for`() {
        val store = SessionStore(folder.newFolder())
        val results = sessions(3)
        results.forEach { store.save(SavedSession(it)) }

        assertEquals(listOf(results[2], results[1]), store.load(limit = 2).map { it.result })
    }

    @Test
    fun `skips files that cannot be read or parsed`() {
        val directory = folder.newFolder()
        val store = SessionStore(directory)
        val result = realSession()
        store.save(SavedSession(result))
        File(directory, "1.json.gz").writeText("not gzip")
        File(directory, "2.json.gz").outputStream().use { file ->
            GZIPOutputStream(file).use { it.write("{".toByteArray()) }
        }

        assertEquals(listOf(SavedSession(result)), store.load())
    }

    @Test
    fun `sets and clears effort`() {
        val store = SessionStore(folder.newFolder())
        val result = realSession()
        store.save(SavedSession(result))

        store.setEffort(result.startedAtMs, 7)
        assertEquals(7, store.load().single().effort)

        store.setEffort(result.startedAtMs, null)
        val saved = store.load().single()
        assertNull(saved.effort)
        assertEquals(result, saved.result)
    }

    @Test
    fun `does not save a session shorter than the minimum`() {
        val directory = folder.newFolder()
        val store = SessionStore(directory)
        val result = realSession()

        store.save(SavedSession(result.copy(timeSec = SessionStore.MIN_SESSION_SEC - 0.001)))
        assertTrue(store.load().isEmpty())
        assertTrue(directory.listFiles().orEmpty().isEmpty())

        store.save(SavedSession(result.copy(timeSec = SessionStore.MIN_SESSION_SEC)))
        assertEquals(1, store.load().size)
    }
}
