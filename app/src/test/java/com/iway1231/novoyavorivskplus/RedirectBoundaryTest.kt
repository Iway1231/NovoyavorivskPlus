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
