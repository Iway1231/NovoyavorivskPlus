package com.iway1231.novoyavorivskplus.api

import android.content.Context
import java.io.IOException
import java.io.EOFException
import com.google.gson.stream.MalformedJsonException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.delay
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.HttpException

object ApiClient {
    private const val REMOTE_URL = "https://iway1231-server1.tail04685e.ts.net/"
    const val LOCAL_URL = "http://192.168.0.112:8000/"

    private var configuredApi: PowerApi? = null

    fun initialize(@Suppress("UNUSED_PARAMETER") context: Context) {
        if (configuredApi != null) return
        val client = OkHttpClient.Builder()
            .connectTimeout(2, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .followRedirects(false)
            .followSslRedirects(false)
            .addInterceptor(AutoFallbackInterceptor())
            .build()
        configuredApi = Retrofit.Builder()
            .baseUrl(LOCAL_URL)
            .client(client)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(PowerApi::class.java)
    }

    internal class AutoFallbackInterceptor(
        private val primaryHost: String = "192.168.0.112",
        private val fallbackUrl: okhttp3.HttpUrl = okhttp3.HttpUrl.get(REMOTE_URL),
        private val onProceed: () -> Unit = {}
    ) : Interceptor {
        override fun intercept(chain: Interceptor.Chain): okhttp3.Response {
            val request = chain.request()
            onProceed()
            return try {
                chain.proceed(request)
            } catch (localError: IOException) {
                if (request.method() != "GET" && request.method() != "HEAD") throw localError
                if (request.url().host() != primaryHost) throw localError
                val target = request.url().newBuilder()
                    .scheme(fallbackUrl.scheme())
                    .host(fallbackUrl.host())
                    .port(fallbackUrl.port())
                    .build()
                onProceed()
                chain.proceed(request.newBuilder().url(target).build())
            }
        }
    }

    val api: PowerApi
        get() = configuredApi ?: error("ApiClient has not been initialized")

    suspend fun <T> withTransientRetry(
        maxAttempts: Int = 3,
        initialBackoffMs: Long = 250,
        request: suspend () -> T
    ): T {
        var attempt = 0
        var backoff = initialBackoffMs
        while (true) {
            try {
                return request()
            } catch (error: Exception) {
                attempt++
                val retryable = (error is IOException && error !is EOFException && error !is MalformedJsonException) ||
                    (error as? HttpException)?.code()?.let { it in 500..599 } == true
                if (!retryable || attempt >= maxAttempts) throw error
                delay(backoff)
                backoff = (backoff * 2).coerceAtMost(2_000)
            }
        }
    }
}

