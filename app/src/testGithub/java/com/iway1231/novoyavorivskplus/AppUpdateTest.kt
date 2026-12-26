package com.iway1231.novoyavorivskplus

import com.google.gson.JsonParser
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateTest {
    private fun version(json: String) = releaseVersion(JsonParser.parseString(json).asJsonObject)

    @Test fun versionsAreComparedAsNumbers() {
        assertTrue(isNewerVersion("1.0.4", "1.0.3"))
        assertTrue(isNewerVersion("v1.0.10", "1.0.9"))
        assertTrue(isNewerVersion("1.1", "1.0.9"))
        assertFalse(isNewerVersion("1.0.3", "1.0.3"))
        assertFalse(isNewerVersion("1.0", "1.0.0"))
        assertFalse(isNewerVersion("1.0.1", "1.0.3"))
        assertFalse(isNewerVersion("1.0.4-beta", "1.0.3"))
        assertFalse(isNewerVersion("", "1.0.3"))
    }

    @Test fun releaseIsOfferedOnlyWithAnApk() {
        assertEquals("1.0.4", version("""{"tag_name":"v1.0.4","assets":[{"name":"notes.txt"},{"name":"NovoyavorivskPlus-1.0.4.apk"}]}"""))
        assertNull(version("""{"tag_name":"v1.0.4","assets":[{"name":"notes.txt"}]}"""))
        assertNull(version("""{"tag_name":"v1.0.4","assets":[]}"""))
        assertNull(version("""{"tag_name":"v1.0.4"}"""))
        assertNull(version("""{"tag_name":"nightly","assets":[{"name":"app.apk"}]}"""))
        assertNull(version("""{"tag_name":null,"assets":[{"name":"app.apk"}]}"""))
        assertNull(version("{}"))
    }

    @Test fun checkWaitsForItsTimeButNotForAWrongClock() {
        val now = 1_800_000_000_000L
        assertTrue(isUpdateCheckDue(0L, now))
        assertTrue(isUpdateCheckDue(now, now))
        assertFalse(isUpdateCheckDue(now + CHECK_RETRY_MS, now))
        assertFalse(isUpdateCheckDue(now + CHECK_INTERVAL_MS, now))
        assertTrue(isUpdateCheckDue(now + CHECK_INTERVAL_MS + 1, now))
    }

    @Test fun latestReleaseIsRead() {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(MockResponse().setBody("""{"tag_name":"v1.0.4","assets":[{"name":"a.apk"}]}"""))
            val release = runBlocking { releaseApi(server.url("/").toString()).getLatestRelease() }
            assertEquals("1.0.4", releaseVersion(release))
            assertEquals("/repos/Iway1231/NovoyavorivskPlus/releases/latest", server.takeRequest().path)
        } finally { server.shutdown() }
    }
}
