package com.iway1231.novoyavorivskplus

import com.google.gson.JsonObject
import com.iway1231.novoyavorivskplus.api.ApiClient
import com.iway1231.novoyavorivskplus.api.PowerApi
import java.time.LocalDateTime
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory

class HttpIntegrationTest {
    private lateinit var server: MockWebServer
    private lateinit var api: PowerApi

    @Before fun start() {
        server = MockWebServer()
        server.start()
        val client = OkHttpClient.Builder()
            .retryOnConnectionFailure(false)
            .readTimeout(300, TimeUnit.MILLISECONDS)
            .connectTimeout(300, TimeUnit.MILLISECONDS)
            .build()
        api = Retrofit.Builder().baseUrl(server.url("/")).client(client)
            .addConverterFactory(GsonConverterFactory.create()).build().create(PowerApi::class.java)
    }

    @After fun stop() { server.shutdown() }

    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)
    private fun fetch() = runBlocking {
        ApiClient.withTransientRetry(initialBackoffMs = 1) { api.getPowerStatus() }
    }
    private fun card(status: JsonObject, group: String = "2.2") = addressSpecificElectricity(
        ukrainian, JsonObject(), status, "Новояворівськ, Зелена, буд. 3", group, LocalDateTime.of(2026, 10, 17, 15, 0)
    )

    @Test fun statusGivesTheHoursOfEachGroup() {
        server.enqueue(json("""{"type":"GROUP_SCHEDULE","date":"2026-10-17","groups":{"2.2":{"status":"OFF","outages":["09:00-10:00","14:00-18:00"]},"4.1":{"status":"OFF","outages":["18:00-22:00"]}}}"""))
        val status = fetch()
        assertEquals("/api/v1/status", server.takeRequest().requestUrl!!.encodedPath)
        assertEquals(2, card(status).getAsJsonArray("intervals").size())
        assertEquals("OFF", card(status).get("status").asString)
        assertEquals("ON", card(status, "4.1").get("status").asString)
        assertEquals("UNKNOWN", card(status, "6.1").get("status").asString)
    }

    @Test fun clientErrorsAreNotRetried() {
        for (code in listOf(404, 422)) {
            server.enqueue(MockResponse().setResponseCode(code))
            val before = server.requestCount
            try { fetch(); fail("Expected HTTP $code") } catch (e: HttpException) { assertEquals(code, e.code()) }
            assertEquals(before + 1, server.requestCount)
        }
    }

    @Test fun serverErrorsRetryAndRecover() {
        server.enqueue(MockResponse().setResponseCode(500))
        server.enqueue(MockResponse().setResponseCode(503))
        server.enqueue(json("{}"))
        assertEquals("UNKNOWN", card(fetch()).get("status").asString)
        assertEquals(3, server.requestCount)
    }

    @Test fun retryExhaustion() {
        repeat(3) { server.enqueue(MockResponse().setResponseCode(500)) }
        try { fetch(); fail("Expected HTTP 500") } catch (e: HttpException) { assertEquals(LoadError.SERVER, loadErrorOf(e)) }
        assertEquals(3, server.requestCount)
    }

    @Test fun apiUpdateIsWaitedOut() {
        repeat(6) { server.enqueue(MockResponse().setResponseCode(502)) }
        server.enqueue(json("""{"type":"DAILY_STATUS"}"""))
        var notified = 0
        val status = runBlocking {
            ApiClient.withTransientRetry(initialBackoffMs = 1, onServerRestart = { notified++ }) { api.getPowerStatus() }
        }
        assertEquals("DAILY_STATUS", status.get("type").asString)
        assertEquals(7, server.requestCount)
        assertEquals(1, notified)
    }

    @Test fun waitForAnApiUpdateIsBounded() {
        repeat(10) { server.enqueue(MockResponse().setResponseCode(502)) }
        try {
            runBlocking { ApiClient.withTransientRetry(initialBackoffMs = 1, restartWaitMs = 15) { api.getPowerStatus() } }
            fail("Expected HTTP 502")
        } catch (e: HttpException) { assertEquals(LoadError.SERVER_DOWN, loadErrorOf(e)) }
        // Waits of 1, 2, 4 and 8 ms between five requests.
        assertEquals(5, server.requestCount)
    }

    @Test fun missingScheduleIsNotAFailureAndIsNotRepeated() {
        server.enqueue(json("""{"error":{"code":"schedule_not_published","message":"No schedule"}}""").setResponseCode(503))
        try { fetch(); fail("Expected HTTP 503") } catch (e: HttpException) {
            assertEquals(LoadError.SCHEDULE_NOT_PUBLISHED, loadErrorOf(e))
            assertEquals(LoadError.SCHEDULE_NOT_PUBLISHED, loadErrorOf(e))
        }
        assertEquals(1, server.requestCount)
        assertEquals("UNKNOWN", card(JsonObject()).get("status").asString)
        assertEquals("Немає актуального графіка для цієї адреси", card(JsonObject()).get("subtitle").asString)
    }

    @Test fun eachFailureHasItsOwnExplanation() {
        fun errorOf(response: MockResponse): LoadError {
            server.enqueue(response)
            return try { runBlocking { api.getPowerStatus() }; throw AssertionError("Expected a failure") }
            catch (e: Exception) { loadErrorOf(e) }
        }
        assertEquals(LoadError.SERVER, errorOf(MockResponse().setResponseCode(503)))
        assertEquals(LoadError.UNEXPECTED, errorOf(MockResponse().setResponseCode(404)))
        assertEquals(LoadError.UNEXPECTED, errorOf(json("{broken")))
        assertEquals(LoadError.UNEXPECTED, errorOf(json("")))
        assertEquals(LoadError.TIMEOUT, errorOf(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE)))
        assertEquals(LoadError.NO_CONNECTION, errorOf(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START)))
        assertEquals(LoadError.OFFLINE, loadErrorOf(java.net.UnknownHostException("Unable to resolve host")))
    }

    @Test fun malformedAndEmptyBodiesDoNotBecomeOn() {
        server.enqueue(json("{}"))
        assertTrue(card(fetch()).get("has_outage").isJsonNull)
        server.enqueue(json("{broken"))
        try { fetch(); fail("Expected invalid JSON") } catch (_: Exception) { }
        server.enqueue(json(""))
        try { fetch(); fail("Expected empty response failure") } catch (_: Exception) { }
        assertEquals(3, server.requestCount)
    }

    @Test fun timeoutAndConnectionFailureAreBounded() {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
        server.enqueue(json("""{"type":"DAILY_STATUS"}"""))
        assertEquals("DAILY_STATUS", fetch().get("type").asString)
        assertEquals(3, server.requestCount)
    }

    @Test fun serviceEndpointsRemainIndependent() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(500))
        server.enqueue(json("""{"status":"UNKNOWN"}"""))
        server.enqueue(json("""{"type":"WATER_OUTAGE"}"""))
        try { api.getMobileHome(); fail("Expected failure") } catch (_: HttpException) { }
        assertEquals("UNKNOWN", ApiClient.withTransientRetry { api.getPowerStatus() }.get("status").asString)
        assertEquals("WATER_OUTAGE", ApiClient.withTransientRetry { api.getWaterStatus() }.get("type").asString)
        assertEquals(listOf("/api/v1/mobile/home", "/api/v1/status", "/api/v1/water/status"),
            (1..3).map { server.takeRequest().requestUrl!!.encodedPath })
    }
}
