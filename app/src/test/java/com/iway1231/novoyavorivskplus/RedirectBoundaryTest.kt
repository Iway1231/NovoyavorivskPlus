package com.iway1231.novoyavorivskplus

import com.iway1231.novoyavorivskplus.api.ApiClient
import com.iway1231.novoyavorivskplus.api.PowerApi
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory

class RedirectBoundaryTest {
    @Test fun fallbackCountsAttemptsAndProceedCalls() {
        val primary = MockWebServer().apply { start() }
        val secondary = MockWebServer().apply { start() }
        val attempts = AtomicInteger()
        val proceeds = AtomicInteger()
        try {
            primary.shutdown()
            secondary.enqueue(MockResponse().setResponseCode(503))
            secondary.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody("{}"))
            val fallback = ApiClient.AutoFallbackInterceptor(primary.url("/").host, secondary.url("/")) { proceeds.incrementAndGet() }
            val client = OkHttpClient.Builder().retryOnConnectionFailure(false).followRedirects(false)
                .connectTimeout(200, TimeUnit.MILLISECONDS)
                .addInterceptor { chain ->
                    // Count each proceed made by the fallback interceptor via its callback.
                    fallback.intercept(chain)
                }.build()
            val api = Retrofit.Builder().baseUrl(primary.url("/")).client(client)
                .addConverterFactory(GsonConverterFactory.create()).build().create(PowerApi::class.java)
            runBlocking {
                ApiClient.withTransientRetry(initialBackoffMs = 1) {
                    attempts.incrementAndGet()
                    api.getPowerStatus()
                }
            }
            assertEquals(2, attempts.get())
            assertEquals(4, proceeds.get())
            assertEquals(2, secondary.requestCount)
            assertEquals(0, primary.requestCount)
        } finally { secondary.shutdown() }
    }
    @Test fun redirectAndLoopAreBoundedByOkHttp() {
        val server = MockWebServer()
        server.start()
        val attempts = AtomicInteger()
        val proceeds = AtomicInteger()
        try {
            val client = OkHttpClient.Builder().followRedirects(false).retryOnConnectionFailure(false)
                .callTimeout(2, TimeUnit.SECONDS)
                .addInterceptor(Interceptor { chain ->
                    proceeds.incrementAndGet()
                    chain.proceed(chain.request())
                }).build()
            val api = Retrofit.Builder().baseUrl(server.url("/")).client(client)
                .addConverterFactory(GsonConverterFactory.create()).build().create(PowerApi::class.java)
            for (code in listOf(302, 307)) {
                server.enqueue(MockResponse().setResponseCode(code).setHeader("Location", "/api/v1/status"))
                try {
                    runBlocking {
                        ApiClient.withTransientRetry(initialBackoffMs = 1) {
                            attempts.incrementAndGet()
                            api.getPowerStatus()
                        }
                    }
                    fail("Redirect should be returned as HTTP error")
                } catch (e: retrofit2.HttpException) { assertEquals(code, e.code()) }
            }
            assertEquals(2, attempts.get())
            assertEquals(2, proceeds.get())
            assertEquals(2, server.requestCount)
        } finally { server.shutdown() }
    }
}
