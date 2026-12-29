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
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.concurrent.atomic.AtomicBoolean

/** Refreshes every saved group while the UI is closed. A failed request is left in
 * the cache and the next alarm retries it, so temporary API downtime is harmless. */
class BackgroundRefreshReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action == AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED || intent?.action == ACTION_POWER_RETURN) {
            // Replaces the planned reminders with exact ones, or shows the countdown to the
            // return of the power. Both need no network.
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
        const val ACTION_POWER_RETURN = "com.iway1231.novoyavorivskplus.POWER_RETURN"
        private const val PREF_SEEN_SCHEDULES = "seen_schedules"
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
            val oldTomorrow = cachedJson(preferences, CACHE_TOMORROW)
            if (locations.isNotEmpty()) refreshTomorrowStatus(preferences, ApiClient.api)
            val tomorrow = cachedJson(preferences, CACHE_TOMORROW)
            val water = if (locations.isEmpty()) null else runCatching { ApiClient.api.getWaterStatus() }.getOrNull()
            if (water != null) preferences.edit().putString("cache_water", water.toString())
                .putLong("cache_water_time", System.currentTimeMillis()).apply()
            val changes = mutableMapOf<Pair<String, LocalDate>, MutableList<ScheduleNews>>()
            val seen = SeenSchedules(preferences.getString(PREF_SEEN_SCHEDULES, null))
            val places = saved.ifEmpty { locations }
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
                places.filter { homeCacheId(it.groupId, it.address) == cacheId }.forEach { place ->
                    val now = LocalDateTime.now(KYIV_ZONE)
                    fun card(home: JsonObject?, status: JsonObject?) = electricitySection(home)
                        ?.let { addressSpecificElectricity(strings, it, status, place.address, place.groupId, now) }
                    val name = place.address.ifBlank { null }?.let { place.displayName(strings) }
                        ?: strings.get(R.string.group_title, place.groupId)
                    val oldCard = if (oldPower == null && !place.isLoe) null else card(old, oldPower)
                    val section = electricitySection(fresh)
                    val card = card(fresh, power ?: oldPower)
                    val nextCard = if (section == null || card == null) null
                        else tomorrowElectricity(strings, section, tomorrow, card, place.address, place.groupId, now)
                    listOfNotNull(card, nextCard).forEach { day ->
                        val date = day.scheduleDate() ?: return@forEach
                        val cached = oldCard?.takeIf { it.scheduleDate() == date }?.let(::scheduleHours)
                        // Whoever has opened the app has seen the changes of today there, but maybe not those of tomorrow.
                        val known = if (date.isAfter(now.toLocalDate())) seen.hours(place, date) ?: cached else cached ?: seen.hours(place, date)
                        scheduleNews(name, day, known, now)?.let { news ->
                            changes.getOrPut((if (place.isLoe) "loe" else "naftogaz") to date) { mutableListOf() } += news
                        }
                        seen.remember(place, day)
                    }
                    if (saved.isNotEmpty()) notices += name to outageNotices(electricitySection(fresh), place.address, place.groupId)
                }
            }
            // Also after a failure or a reboot: the cached hours are still valid.
            OutageNotificationScheduler.rescheduleAll(context, preferences)
            ElectricityWidget.updateAll(context)
            val today = LocalDate.now(KYIV_ZONE)
            changes.forEach { (key, news) ->
                val (operator, date) = key
                val (status, oldStatus) = if (date.isAfter(today)) tomorrow to oldTomorrow else power to oldPower
                // An older reason explains an older change.
                val reason = changeReason(status).takeIf { status?.get("change") != oldStatus?.get("change") }
                notifySchedule(context, operator, date, news, reason.takeIf { operator == "naftogaz" }, today)
            }
            // Without the permission the schedule of tomorrow would be lost, so it waits.
            if ((context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).areNotificationsEnabled()) {
                preferences.edit().putString(PREF_SEEN_SCHEDULES, seen.encode(places, today)).apply()
            }
            OutageNoticeNotifications.announce(context, preferences, notices)
            if (water != null) WaterNotifications.announce(context, preferences, saved.map { it to waterOutages(water, it.address) })
            // Last, so that GitHub never delays the schedules.
            AppUpdate.check(preferences)
            AppUpdate.notifyOnce(context, preferences)
        }

        /** All addresses of one operator share one notification for each day. */
        private fun notifySchedule(context: Context, operator: String, date: LocalDate, news: List<ScheduleNews>, reason: String?, today: LocalDate) {
            val localized = context.inAppLanguage()
            val strings = localized.strings
            val channelId = "schedule_$operator"
            val operatorName = if (operator == "loe") strings.get(R.string.operator_loe) else strings.get(R.string.operator_naftogaz)
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(NotificationChannel(channelId, strings.get(R.string.new_schedules_channel, operatorName), NotificationManager.IMPORTANCE_DEFAULT))
            val (title, text) = scheduleNewsText(strings, news, reason, today)
            val id = operator.hashCode() and 0x7fffffff
            manager.cancel(today.minusDays(1).toString(), id)
            // The date keeps today and tomorrow apart, also after tomorrow has come.
            manager.notify(date.toString(), id, Notification.Builder(context, channelId)
                .setCard(localized, OutageKind.POWER, title, text)
                .setContentIntent(openAppIntent(context))
                .setAutoCancel(true).build())
        }
    }
}
