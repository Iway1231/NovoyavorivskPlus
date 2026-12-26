package com.iway1231.novoyavorivskplus

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import com.google.gson.JsonObject
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.GET

/** New versions are published as GitHub releases; drafts and pre-releases are not "latest". */
internal interface ReleaseApi {
    @GET("repos/Iway1231/NovoyavorivskPlus/releases/latest")
    suspend fun getLatestRelease(): JsonObject
}

internal fun releaseApi(baseUrl: String): ReleaseApi = Retrofit.Builder()
    .baseUrl(baseUrl)
    .client(OkHttpClient.Builder().callTimeout(10, TimeUnit.SECONDS).build())
    .addConverterFactory(GsonConverterFactory.create())
    .build()
    .create(ReleaseApi::class.java)

/** "v1.0.10" -> [1, 0, 10]; null when it is not a plain version number. */
private fun versionParts(version: String): List<Int>? =
    version.trim().removePrefix("v").split(".").map { it.toIntOrNull() ?: return null }

internal fun isNewerVersion(candidate: String, installed: String): Boolean {
    val new = versionParts(candidate) ?: return false
    val old = versionParts(installed) ?: return false
    for (i in 0 until maxOf(new.size, old.size)) {
        val difference = new.getOrElse(i) { 0 }.compareTo(old.getOrElse(i) { 0 })
        if (difference != 0) return difference > 0
    }
    return false
}

/** The version of a release, or null while it has no APK that people could download. */
internal fun releaseVersion(release: JsonObject): String? {
    val hasApk = release.get("assets")?.takeIf { it.isJsonArray }?.asJsonArray?.any { asset ->
        asset.isJsonObject && asset.asJsonObject.get("name")?.takeIf { it.isJsonPrimitive }?.asString
            ?.endsWith(".apk", ignoreCase = true) == true
    } == true
    if (!hasApk) return null
    return release.get("tag_name")?.takeIf { it.isJsonPrimitive }?.asString?.trim()?.removePrefix("v")
        ?.takeIf { versionParts(it) != null }
}

/** Also true when the phone's clock was moved back, so a check is never put off for longer than [CHECK_INTERVAL_MS]. */
internal fun isUpdateCheckDue(nextCheck: Long, now: Long): Boolean =
    now >= nextCheck || nextCheck - now > CHECK_INTERVAL_MS

internal const val CHECK_INTERVAL_MS = 24 * 60 * 60 * 1000L
internal const val CHECK_RETRY_MS = 60 * 60 * 1000L

/** Tells people about a new version. It only opens the release page and installs nothing. */
internal object AppUpdate {
    private const val RELEASE_PAGE = "https://github.com/Iway1231/NovoyavorivskPlus/releases/latest"
    private const val PREF_LATEST = "update_latest_version"
    private const val PREF_NEXT_CHECK = "update_next_check"
    private const val PREF_NOTIFIED = "update_notified_version"
    private const val PREF_HIDDEN = "update_hidden_version"
    private const val CHANNEL_ID = "app_updates"
    private const val NOTIFICATION_ID = 7102

    private val api by lazy { releaseApi("https://api.github.com/") }

    /** Asks GitHub once a day, or an hour after a failure. */
    suspend fun check(preferences: SharedPreferences) {
        val now = System.currentTimeMillis()
        if (!isUpdateCheckDue(preferences.getLong(PREF_NEXT_CHECK, 0L), now)) return
        try {
            val version = releaseVersion(api.getLatestRelease())
            preferences.edit().putString(PREF_LATEST, version)
                .putLong(PREF_NEXT_CHECK, now + if (version != null) CHECK_INTERVAL_MS else CHECK_RETRY_MS).apply()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            preferences.edit().putLong(PREF_NEXT_CHECK, now + CHECK_RETRY_MS).apply()
        }
    }

    /** The version to offer on the home screen, or null. */
    fun versionToOffer(context: Context, preferences: SharedPreferences): String? =
        newerVersion(context, preferences)?.takeIf { it != preferences.getString(PREF_HIDDEN, null) }

    /** "Not now" for this version: the next one is offered again. */
    fun hide(context: Context, preferences: SharedPreferences, version: String) {
        preferences.edit().putString(PREF_HIDDEN, version).apply()
        notificationManager(context).cancel(NOTIFICATION_ID)
    }

    /** Each version is announced once, and not if it was hidden on the home screen. */
    fun notifyOnce(context: Context, preferences: SharedPreferences) {
        val version = versionToOffer(context, preferences) ?: return
        if (version == preferences.getString(PREF_NOTIFIED, null)) return
        val manager = notificationManager(context)
        // Without the permission the notification would be lost, so it waits.
        if (!manager.areNotificationsEnabled()) return
        val strings = context.inAppLanguage().strings
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, strings.get(R.string.update_channel), NotificationManager.IMPORTANCE_DEFAULT)
        )
        manager.notify(NOTIFICATION_ID, Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(strings.get(R.string.update_available, version))
            .setContentText(strings.get(R.string.update_notification_text))
            .setContentIntent(PendingIntent.getActivity(context, NOTIFICATION_ID, releasePageIntent(), PendingIntent.FLAG_IMMUTABLE))
            .setAutoCancel(true)
            .build())
        preferences.edit().putString(PREF_NOTIFIED, version).apply()
    }

    fun releasePageIntent(): Intent =
        Intent(Intent.ACTION_VIEW, Uri.parse(RELEASE_PAGE)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    private fun newerVersion(context: Context, preferences: SharedPreferences): String? {
        val installed = context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: return null
        return preferences.getString(PREF_LATEST, null)?.takeIf { isNewerVersion(it, installed) }
    }

    private fun notificationManager(context: Context) =
        context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
}
