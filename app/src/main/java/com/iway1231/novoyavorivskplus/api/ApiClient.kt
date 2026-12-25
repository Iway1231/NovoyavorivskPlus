package com.iway1231.novoyavorivskplus.api

import android.content.Context
import java.io.IOException
import java.io.EOFException
import com.google.gson.JsonParser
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

    /**
     * Repeats a request that failed for a short time. While the API is being
     * updated its host answers 502 for about 15 seconds, so that answer is waited
     * out for up to [restartWaitMs]; [onServerRestart] is called when the wait begins.
     */
    suspend fun <T> withTransientRetry(
        maxAttempts: Int = 3,
        initialBackoffMs: Long = 250,
        restartWaitMs: Long = 30_000,
        onServerRestart: () -> Unit = {},
        request: suspend () -> T
    ): T {
        var failures = 0
        var restartWaited = 0L
        var backoff = initialBackoffMs
        while (true) {
            try {
                return request()
            } catch (error: Exception) {
                if ((error as? HttpException)?.code() == 502) {
                    if (restartWaited >= restartWaitMs) throw error
                    if (restartWaited == 0L) onServerRestart()
                    restartWaited += backoff
                } else {
                    failures++
                    if (!isTransient(error) || failures >= maxAttempts) throw error
                }
                delay(backoff)
                backoff = (backoff * 2).coerceAtMost(3_000)
            }
        }
    }

    private fun isTransient(error: Exception): Boolean = when (error) {
        is EOFException, is MalformedJsonException -> false
        is IOException -> true
        is HttpException -> error.code() in 500..599 && !error.isScheduleNotPublished()
        else -> false
    }
}

/** The API answers 503 with this code when there is no schedule for today yet. */
internal fun HttpException.isScheduleNotPublished(): Boolean = code() == 503 && runCatching {
    // peek() leaves the body readable for the next caller.
    val body = response()?.errorBody()?.source()?.peek()?.readUtf8()
    JsonParser.parseString(body).asJsonObject.getAsJsonObject("error").get("code").asString == "schedule_not_published"
}.getOrDefault(false)
