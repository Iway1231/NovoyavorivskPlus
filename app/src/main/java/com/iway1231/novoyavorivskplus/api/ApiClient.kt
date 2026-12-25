package com.iway1231.novoyavorivskplus.api

import android.content.Context
import java.io.IOException
import java.io.EOFException
import com.google.gson.stream.MalformedJsonException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.delay
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.HttpException

object ApiClient {
    /** The only address of the API; it works on mobile data and on the home Wi-Fi alike. */
    internal const val BASE_URL = "https://iway1231-server1.tail04685e.ts.net/"

    private var configuredApi: PowerApi? = null

    fun initialize(@Suppress("UNUSED_PARAMETER") context: Context) {
        if (configuredApi != null) return
        val client = OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
        configuredApi = Retrofit.Builder()
            .baseUrl(BASE_URL)
            .client(client)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(PowerApi::class.java)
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

