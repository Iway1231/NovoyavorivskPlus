package com.iway1231.novoyavorivskplus

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Build
import com.google.gson.JsonObject
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

class OutageNotificationReceiver : BroadcastReceiver() {
    companion object {
        fun showTest(context: Context) {
            val strings = context.strings
            val intent = Intent(context, OutageNotificationReceiver::class.java)
                .putExtra("minutes_before", 10)
                .putExtra("address", strings.get(R.string.reminder_test_address))
                .putExtra("start", strings.get(R.string.reminder_test_time))
                .putExtra("notification_id", 900001)
            context.sendBroadcast(intent)
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        val minutes = intent.getIntExtra("minutes_before", 0)
        // The language may have changed since the reminder was planned.
        val strings = context.inAppLanguage().strings
        val address = strings.displayAddress(intent.getStringExtra("address").orEmpty())
        val start = intent.getStringExtra("start").orEmpty()
        val channelId = "outage_notifications"
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(channelId, strings.get(R.string.power_outage), NotificationManager.IMPORTANCE_HIGH)
            )
        }
        val title = strings.get(R.string.reminder_title)
        val text = if (address.isBlank()) {
            strings.get(R.string.reminder_text, minutes, start)
        } else {
            strings.get(R.string.reminder_text_address, address, minutes, start)
        }
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(context, channelId)
        } else {
            Notification.Builder(context)
        }
        manager.notify(intent.getIntExtra("notification_id", 0), builder
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setDefaults(Notification.DEFAULT_ALL)
            .build())
    }
}

private val REMINDER_LEADS = listOf(30, 20, 10)

/** One notification before an outage, shared by all [places] it starts for. */
internal data class OutageReminder(val start: LocalDateTime, val lead: Int, val places: List<String>) {
    val trigger: LocalDateTime get() = start.minusMinutes(lead.toLong())

    /** Built from the start and the lead, so the same reminder keeps its id. */
    val id: Int get() = (start.atZone(KYIV_ZONE).toEpochSecond() / 60).toInt() * LEAD_SLOTS + REMINDER_LEADS.indexOf(lead)

    companion object {
        private const val LEAD_SLOTS = 4

        fun triggerMillis(id: Int): Long =
            (id / LEAD_SLOTS - (REMINDER_LEADS.getOrNull(id % LEAD_SLOTS) ?: 0)) * 60_000L
    }
}

/** Reminders that are still ahead for every place, given with its electricity card. */
internal fun planReminders(cards: List<Pair<String, JsonObject>>, now: LocalDateTime): List<OutageReminder> =
    cards.flatMap { (place, card) -> outageStarts(card).map { it to place } }
        .groupBy({ it.first }, { it.second })
        .flatMap { (start, places) -> REMINDER_LEADS.map { OutageReminder(start, it, places.distinct()) } }
        .filter { it.trigger.isAfter(now) }

/** Hours that overlap or follow each other are one outage, so only its start counts. */
private fun outageStarts(card: JsonObject): List<LocalDateTime> {
    val date = card.scheduleDate() ?: return emptyList()
    val hours = card.get("intervals")?.takeIf { it.isJsonArray }?.asJsonArray
        ?.mapNotNull { if (it.isJsonObject) outageMinutes(it.asJsonObject) else null }
        .orEmpty().sortedBy { it.first }
    val starts = mutableListOf<Int>()
    var end = -1
    hours.forEach { (from, to) ->
        if (from > end) starts += from
        end = maxOf(end, to)
    }
    return starts.map { date.atStartOfDay().plusMinutes(it.toLong()) }
}

object OutageNotificationScheduler {
    private const val PREF_IDS = "outage_reminder_ids"
    // Versions up to 1.0.3 kept reminders of only one address, with other ids.
    private const val OLD_PREF_IDS = "scheduled_outage_notification_ids"

    /** Plans reminders for all saved addresses from the cached data. */
    @Synchronized
    fun rescheduleAll(context: Context, preferences: SharedPreferences) {
        val power = cachedJson(preferences, "cache_power")
        val now = LocalDateTime.now(KYIV_ZONE)
        val cards = loadSavedLocations(preferences).mapNotNull { location ->
            electricitySection(cachedJson(preferences, "cache_home_${homeCacheId(location.groupId, location.address)}"))
                ?.let { location.nickname to addressSpecificElectricity(context.strings, it, power, location.address, location.groupId, now) }
        }
        val reminders = planReminders(cards, now)
        val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

        val newIds = reminders.map { it.id }.toSet()
        // Android may deliver an alarm a little late, so one whose time has come is left alone.
        val outdated = savedIds(preferences, PREF_IDS)
            .filter { it !in newIds && OutageReminder.triggerMillis(it) > System.currentTimeMillis() }
        (outdated + savedIds(preferences, OLD_PREF_IDS)).forEach { cancel(context, alarm, it) }

        reminders.forEach { reminder ->
            val intent = Intent(context, OutageNotificationReceiver::class.java)
                .putExtra("minutes_before", reminder.lead)
                .putExtra("address", reminder.places.joinToString(", "))
                .putExtra("start", reminder.start.format(DateTimeFormatter.ofPattern("HH:mm")))
                .putExtra("notification_id", reminder.id)
            val pending = PendingIntent.getBroadcast(
                context, reminder.id, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, OutageReminder.triggerMillis(reminder.id), pending)
        }
        preferences.edit().remove(OLD_PREF_IDS).putStringSet(PREF_IDS, newIds.map { it.toString() }.toSet()).apply()
    }

    private fun savedIds(preferences: SharedPreferences, key: String): List<Int> =
        preferences.getStringSet(key, emptySet()).orEmpty().mapNotNull { it.toIntOrNull() }

    private fun cancel(context: Context, alarm: AlarmManager, id: Int) {
        PendingIntent.getBroadcast(
            context, id, Intent(context, OutageNotificationReceiver::class.java),
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )?.let { alarm.cancel(it) }
    }
}
