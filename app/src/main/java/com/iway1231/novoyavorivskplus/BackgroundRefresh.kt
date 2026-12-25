package com.iway1231.novoyavorivskplus

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.BroadcastReceiver
import android.os.Build
import com.iway1231.novoyavorivskplus.api.ApiClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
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
            val water = if (locations.isEmpty()) null else runCatching { ApiClient.api.getWaterStatus() }.getOrNull()
            if (water != null) preferences.edit().putString("cache_water", water.toString())
                .putLong("cache_water_time", System.currentTimeMillis()).apply()
            val changes = mutableMapOf<String, ScheduleChange>()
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
                val electricity = electricitySection(fresh)?.let {
                    addressSpecificElectricity(strings, it, power ?: oldPower, address, group)
                }
                val previous = if (oldPower == null && !location.isLoe) null else electricitySection(old)?.let {
                    addressSpecificElectricity(strings, it, oldPower, address, group)
                }
                val change = scheduleChange(previous, electricity)
                val operator = if (location.isLoe) "loe" else "naftogaz"
                // Several addresses of one operator share one notification.
                if (change != ScheduleChange.NONE && changes[operator] != ScheduleChange.CHANGED) changes[operator] = change
            }
            // Also after a failure or a reboot: the cached hours are still valid.
            OutageNotificationScheduler.rescheduleAll(context, preferences)
            ElectricityWidget.updateAll(context)
            changes.forEach { (operator, change) ->
                notifySchedule(context, operator, scheduleWasChanged = change == ScheduleChange.CHANGED)
            }
            // Last, so that GitHub never delays the schedules.
            AppUpdate.check(preferences)
            AppUpdate.notifyOnce(context, preferences)
        }

        private fun notifySchedule(context: Context, operator: String, scheduleWasChanged: Boolean) {
            val strings = context.inAppLanguage().strings
            val channelId = "schedule_$operator"
            val title = if (operator == "loe") strings.get(R.string.operator_loe) else strings.get(R.string.operator_naftogaz)
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                manager.createNotificationChannel(NotificationChannel(channelId, strings.get(R.string.new_schedules_channel, title), NotificationManager.IMPORTANCE_DEFAULT))
            }
            val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) Notification.Builder(context, channelId)
            else Notification.Builder(context)
            manager.notify((operator.hashCode() and 0x7fffffff), builder
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(if (scheduleWasChanged) strings.get(R.string.schedule_changed_title) else strings.get(R.string.schedule_published_title))
                .setContentText(if (scheduleWasChanged) strings.get(R.string.schedule_changed_text, title) else strings.get(R.string.schedule_published_text, title))
                .setAutoCancel(true).build())
        }
    }
}
