package com.iway1231.novoyavorivskplus

import com.iway1231.novoyavorivskplus.api.ApiClient
import com.iway1231.novoyavorivskplus.api.PowerApi
import java.net.ServerSocket
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory

class MultiBaseUrlTest {
    private lateinit var primary: MockWebServer
    private lateinit var secondary: MockWebServer

    @Before fun start() {
        primary = MockWebServer().apply { start() }
        secondary = MockWebServer().apply { start() }
    }

    @After fun stop() {
        primary.shutdown()
        secondary.shutdown()
    }

    private fun api(port: Int = primary.port): PowerApi {
        val base = primary.url("/").newBuilder().port(port).build()
        val client = OkHttpClient.Builder().retryOnConnectionFailure(false)
            .connectTimeout(200, TimeUnit.MILLISECONDS).readTimeout(200, TimeUnit.MILLISECONDS)
            .addInterceptor(ApiClient.AutoFallbackInterceptor(base.host, secondary.url("/"))).build()
        return Retrofit.Builder().baseUrl(base).client(client)
            .addConverterFactory(GsonConverterFactory.create()).build().create(PowerApi::class.java)
    }

    private fun response(code: Int = 200, body: String = "{}") =
        MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body)

    private fun closedPort(): Int = ServerSocket(0).use { it.localPort }

    @Test fun unavailablePrimaryUsesSecondary() = runBlocking {
        secondary.enqueue(response(body = """{"value":"secondary"}"""))
        val client = api(closedPort())
        val result = ApiClient.withTransientRetry(initialBackoffMs = 1) { client.getPowerStatus() }
        assertEquals("secondary", result.get("value").asString)
        assertEquals(1, secondary.requestCount)
    }

    @Test fun http500RetriesPrimaryWithoutSwitching() = runBlocking {
        primary.enqueue(response(500))
        primary.enqueue(response(body = """{"value":"primary"}"""))
        secondary.enqueue(response())
        val client = api()
        assertEquals("primary", ApiClient.withTransientRetry(initialBackoffMs = 1) { client.getPowerStatus() }.get("value").asString)
        assertEquals(2, primary.requestCount)
        assertEquals(0, secondary.requestCount)
    }

    @Test fun unavailableAddressesAreBounded() {
        val port = closedPort()
        val client = api(port)
        secondary.shutdown()
        try {
            runBlocking { ApiClient.withTransientRetry(initialBackoffMs = 1) { client.getPowerStatus() } }
            fail("Expected connection failure")
        } catch (_: java.io.IOException) { }
    }

    @Test fun serverErrorsExhaustWithoutSwitching() {
        repeat(3) { primary.enqueue(response(503)) }
        try {
            runBlocking { ApiClient.withTransientRetry(initialBackoffMs = 1) { api().getPowerStatus() } }
            fail("Expected HTTP 503")
        } catch (e: HttpException) { assertEquals(503, e.code()) }
        assertEquals(3, primary.requestCount)
        assertEquals(0, secondary.requestCount)
    }

    @Test fun clientErrorsAndInvalidJsonDoNotSwitch() {
        for (code in listOf(404, 422)) {
            primary.enqueue(response(code))
            try {
                runBlocking { ApiClient.withTransientRetry(initialBackoffMs = 1) { api().getPowerStatus() } }
                fail("Expected HTTP error")
            } catch (e: HttpException) { assertEquals(code, e.code()) }
        }
        primary.enqueue(response(body = "{broken"))
        try {
            runBlocking { ApiClient.withTransientRetry(initialBackoffMs = 1) { api().getPowerStatus() } }
            fail("Expected JSON error")
        } catch (_: Exception) { }
        assertEquals(3, primary.requestCount)
        assertEquals(0, secondary.requestCount)
    }

    @Test fun secondaryFailureThenRecovery() = runBlocking {
        secondary.enqueue(response(503))
        secondary.enqueue(response(body = """{"value":"recovered"}"""))
        val client = api(closedPort())
        val result = ApiClient.withTransientRetry(initialBackoffMs = 1) { client.getPowerStatus() }
        assertEquals("recovered", result.get("value").asString)
        assertEquals(2, secondary.requestCount)
    }

    @Test fun postDoesNotSwitchAddresses() {
        val base = primary.url("/").newBuilder().port(closedPort()).build()
        val client = OkHttpClient.Builder().retryOnConnectionFailure(false)
            .connectTimeout(200, TimeUnit.MILLISECONDS)
            .addInterceptor(ApiClient.AutoFallbackInterceptor(base.host, secondary.url("/"))).build()
        val request = okhttp3.Request.Builder().url(base)
            .post(okhttp3.RequestBody.create(null, "test")).build()
        try {
            client.newCall(request).execute().close()
            fail("Expected connection failure")
        } catch (_: java.io.IOException) { }
        assertEquals(0, secondary.requestCount)
    }
}
