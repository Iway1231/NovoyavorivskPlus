package com.iway1231.novoyavorivskplus

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.BroadcastReceiver
import com.google.gson.JsonObject
import com.iway1231.novoyavorivskplus.api.ApiClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.LocalDateTime
import java.util.concurrent.atomic.AtomicBoolean

/** Refreshes every saved group while the UI is closed. A failed request is left in
 * the cache and the next alarm retries it, so temporary API downtime is harmless. */
class BackgroundRefreshReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action == AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED) {
            // Replaces the planned reminders with exact ones, without the network.
            OutageNotificationScheduler.rescheduleAll(context, context.getSharedPreferences("settings", Context.MODE_PRIVATE))
            return
        }
        if (intent?.action == Intent.ACTION_BOOT_COMPLETED || intent?.action == ACTION_REFRESH || intent?.action == null) {
            schedule(context)
            val pending = goAsync()
            val finished = AtomicBoolean(false)
            CoroutineScope(Dispatchers.IO).launch {
                try { refresh(context.applicationContext) } finally {
                    if (finished.compareAndSet(false, true)) pending.finish()
                }
            }
        }
    }

    companion object {
        const val ACTION_REFRESH = "com.iway1231.novoyavorivskplus.REFRESH_CACHE"
        private const val INTERVAL_MS = 10 * 60 * 1000L

        fun schedule(context: Context) {
            val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val intent = Intent(context, BackgroundRefreshReceiver::class.java).setAction(ACTION_REFRESH)
            val pending = PendingIntent.getBroadcast(
                context, 7101, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            alarm.cancel(pending)
            alarm.setInexactRepeating(AlarmManager.ELAPSED_REALTIME_WAKEUP, INTERVAL_MS, INTERVAL_MS, pending)
        }

        private suspend fun refresh(context: Context) {
            ApiClient.initialize(context)
            val preferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
            val saved = loadSavedLocations(preferences)
            val defaultGroup = preferences.getString("naftogaz_group", "").orEmpty()
            val locations = (saved + SavedLocation(defaultGroup, "").takeIf { defaultGroup.isNotBlank() })
                .filterNotNull().distinctBy { homeCacheId(it.groupId, it.address) }
            runCatching {
                val freshGroups = ApiClient.api.getNaftogazGroups()
                preferences.edit().putString("cache_groups", freshGroups.joinToString(prefix = "[", postfix = "]") { it.toString() })
                    .putLong("cache_groups_time", System.currentTimeMillis()).apply()
            }
            val strings = context.inAppLanguage().strings
            val oldPower = cachedJson(preferences, "cache_power")
            val power = runCatching { ApiClient.api.getPowerStatus() }.getOrNull()
            if (power != null) preferences.edit().putString("cache_power", power.toString())
                .putLong("cache_power_time", System.currentTimeMillis()).apply()
            if (power != null || oldPower != null) refreshTomorrowStatus(preferences, ApiClient.api)
            val water = if (locations.isEmpty()) null else runCatching { ApiClient.api.getWaterStatus() }.getOrNull()
            if (water != null) preferences.edit().putString("cache_water", water.toString())
                .putLong("cache_water_time", System.currentTimeMillis()).apply()
            val changes = mutableMapOf<String, MutableList<ScheduleNews>>()
            val notices = mutableListOf<Pair<String, List<OutageNotice>>>()
            locations.forEach { location ->
                val (group, address) = location
                val cacheId = homeCacheId(group, address)
                val key = "cache_home_$cacheId"
                val old = cachedJson(preferences, key)
                val fresh = runCatching { ApiClient.api.getHomeFor(group, address) }.getOrNull() ?: return@forEach
                mergeWaterSection(strings, fresh, water, address)
                val now = System.currentTimeMillis()
                electricitySection(fresh)?.let { section ->
                    if (location.isLoe) keepKnownLoeSchedule(section, electricitySection(old))
                    section.addProperty("_cache_updated_at", now)
                }
                preferences.edit().remove("cache_home_old_$cacheId").putString(key, fresh.toString())
                    .putLong("cache_home_time_$cacheId", now).apply()
                // Addresses of one Naftogaz group share the answer, but not the outages of single buildings.
                saved.ifEmpty { listOf(location) }.filter { homeCacheId(it.groupId, it.address) == cacheId }.forEach { place ->
                    fun card(home: JsonObject?, status: JsonObject?) = electricitySection(home)
                        ?.let { addressSpecificElectricity(strings, it, status, place.address, place.groupId) }
                    val name = place.address.ifBlank { null }?.let { place.displayName(strings) }
                        ?: strings.get(R.string.group_title, place.groupId)
                    val card = card(fresh, power ?: oldPower)
                    val change = scheduleChange(if (oldPower == null && !place.isLoe) null else card(old, oldPower), card)
                    if (card != null && change != ScheduleChange.NONE) {
                        val hours = remainingScheduleHours(card, LocalDateTime.now(KYIV_ZONE))
                        changes.getOrPut(if (place.isLoe) "loe" else "naftogaz") { mutableListOf() } += ScheduleNews(name, change, hours)
                    }
                    if (saved.isNotEmpty()) notices += name to outageNotices(electricitySection(fresh), place.address, place.groupId)
                }
            }
            // Also after a failure or a reboot: the cached hours are still valid.
            OutageNotificationScheduler.rescheduleAll(context, preferences)
            ElectricityWidget.updateAll(context)
            // An older reason explains an older change.
            val reason = changeReason(power).takeIf { power?.get("change") != oldPower?.get("change") }
            changes.forEach { (operator, news) ->
                notifySchedule(context, operator, news, reason.takeIf { operator == "naftogaz" })
            }
            OutageNoticeNotifications.announce(context, preferences, notices)
            // Last, so that GitHub never delays the schedules.
            AppUpdate.check(preferences)
            AppUpdate.notifyOnce(context, preferences)
        }

        /** All addresses of one operator share one notification. */
        private fun notifySchedule(context: Context, operator: String, news: List<ScheduleNews>, reason: String?) {
            val strings = context.inAppLanguage().strings
            val channelId = "schedule_$operator"
            val operatorName = if (operator == "loe") strings.get(R.string.operator_loe) else strings.get(R.string.operator_naftogaz)
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(NotificationChannel(channelId, strings.get(R.string.new_schedules_channel, operatorName), NotificationManager.IMPORTANCE_DEFAULT))
            val (title, text) = scheduleNewsText(strings, news, reason)
            manager.notify((operator.hashCode() and 0x7fffffff), Notification.Builder(context, channelId)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setContentIntent(openAppIntent(context))
                .setAutoCancel(true).build())
        }
    }
}

/** What changed in the schedule of one saved place, with the hours that are still ahead. */
internal data class ScheduleNews(val place: String, val change: ScheduleChange, val hours: List<Pair<Int, Int>>)

/** The title and the text of a schedule notification: a line for each place, then the reason. */
internal fun scheduleNewsText(strings: Strings, news: List<ScheduleNews>, reason: String?): Pair<String, String> {
    val changes = news.map { it.change }.toSet()
    val title = when (changes.singleOrNull()) {
        ScheduleChange.PUBLISHED -> R.string.schedule_published_title
        ScheduleChange.CANCELLED -> R.string.schedule_cancelled_title
        else -> R.string.schedule_changed_title
    }
    // Places with the same hours share a line.
    val lines = news.groupBy({ it.hours }, { it.place }).map { (hours, places) ->
        val text = if (hours.isEmpty()) strings.get(R.string.schedule_no_more_outages)
        else hours.joinToString(", ") { "${minuteText(it.first)}–${minuteText(it.second)}" }
        "${places.distinct().joinToString(", ")}: $text"
    }
    // A new schedule has no reason of its own, only an earlier change would.
    return strings.get(title) to (lines + listOfNotNull(reason.takeIf { changes != setOf(ScheduleChange.PUBLISHED) })).joinToString("\n")
}
