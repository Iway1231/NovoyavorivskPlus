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
import java.time.temporal.ChronoUnit

private val REMINDER_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

class OutageNotificationReceiver : BroadcastReceiver() {
    companion object {
        internal const val EXTRA_ADDRESS = "address"
        internal const val EXTRA_START = "start"
        internal const val EXTRA_START_MILLIS = "start_millis"
        internal const val EXTRA_NOTIFICATION_ID = "notification_id"
        internal const val EXTRA_WATER = "water"
        private const val WATER_TAG = "water"
        private const val NO_START = Long.MAX_VALUE

        fun showTest(context: Context) {
            val start = LocalDateTime.now(KYIV_ZONE).truncatedTo(ChronoUnit.MINUTES).plusMinutes(30)
            listOf(false, true).forEach { isWater ->
                context.sendBroadcast(Intent(context, OutageNotificationReceiver::class.java)
                    .putExtra(EXTRA_ADDRESS, context.strings.get(R.string.reminder_test_address))
                    .putExtra(EXTRA_START, start.format(REMINDER_TIME))
                    .putExtra(EXTRA_START_MILLIS, start.atZone(KYIV_ZONE).toInstant().toEpochMilli())
                    .putExtra(EXTRA_NOTIFICATION_ID, 900001)
                    .putExtra(EXTRA_WATER, isWater))
            }
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        // Android may deliver an alarm late, even after the outage has started.
        // Alarms set by version 1.0.3 carry no start in milliseconds.
        val startMillis = intent.getLongExtra(EXTRA_START_MILLIS, NO_START)
        val millisLeft = startMillis - System.currentTimeMillis()
        if (millisLeft <= 0) return
        // The language may have changed since the reminder was planned.
        val localized = context.inAppLanguage()
        val strings = localized.strings
        val isWater = intent.getBooleanExtra(EXTRA_WATER, false)
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channelId = if (isWater) createWaterChannel(manager, strings) else "outage_notifications".also {
            manager.createNotificationChannel(
                NotificationChannel(it, strings.get(R.string.power_outage), NotificationManager.IMPORTANCE_HIGH)
            )
        }
        // The clock time stays right however late the reminder is shown or read.
        val title = strings.get(if (isWater) R.string.water_notification_at else R.string.reminder_title, intent.getStringExtra(EXTRA_START).orEmpty())
        val text = strings.displayAddress(intent.getStringExtra(EXTRA_ADDRESS).orEmpty())
            .ifBlank { strings.get(R.string.reminder_no_address) }
        // Water and electricity may go off at the same moment, so the tag keeps them apart.
        manager.notify(if (isWater) WATER_TAG else null, intent.getIntExtra(EXTRA_NOTIFICATION_ID, 0), Notification.Builder(context, channelId)
            .setCard(localized, if (isWater) OutageKind.WATER else OutageKind.POWER, title, text, millisLeft = millisLeft.takeIf { startMillis != NO_START })
            .setContentIntent(openAppIntent(context))
            .setAutoCancel(true)
            .build())
    }
}

private val REMINDER_LEADS = listOf(30, 20, 10)
private const val WATER_LEAD = 30

/** One notification before an outage, shared by all [places] it starts for. */
internal data class OutageReminder(val start: LocalDateTime, val lead: Int, val places: List<String>, val isWater: Boolean = false) {
    val trigger: LocalDateTime get() = start.minusMinutes(lead.toLong())

    /** Built from the start and the lead, so the same reminder keeps its id. */
    val id: Int get() = (start.atZone(KYIV_ZONE).toEpochSecond() / 60).toInt() * LEAD_SLOTS +
        if (isWater) WATER_SLOT else REMINDER_LEADS.indexOf(lead)

    val startMillis: Long get() = start.atZone(KYIV_ZONE).toInstant().toEpochMilli()

    /** The same for all leads: a later reminder replaces the earlier one with the same text. */
    val notificationId: Int get() = id / LEAD_SLOTS

    companion object {
        private const val LEAD_SLOTS = 4
        // The last slot, which electricity leaves free.
        private const val WATER_SLOT = 3

        fun triggerMillis(id: Int): Long =
            (id / LEAD_SLOTS - (REMINDER_LEADS.getOrNull(id % LEAD_SLOTS) ?: WATER_LEAD)) * 60_000L
    }
}

/**
 * Reminders of every outage that has not started yet, for all places given with
 * their electricity cards of today and tomorrow. Some may be past their trigger: Android can still be
 * holding such an alarm.
 */
internal fun planReminders(cards: List<Pair<String, List<JsonObject>>>, now: LocalDateTime): List<OutageReminder> =
    cards.flatMap { (place, days) -> outageStarts(days).map { it to place } }
        .groupBy({ it.first }, { it.second })
        .flatMap { (start, places) -> REMINDER_LEADS.map { OutageReminder(start, it, places.distinct()) } }
        .filter { it.start.isAfter(now) }

/** One reminder before every water outage whose start is known, shared by all places it starts for. */
internal fun planWaterReminders(outages: List<Pair<String, List<WaterOutage>>>, now: LocalDateTime): List<OutageReminder> =
    outages.flatMap { (place, found) -> found.filter { it.isCertain }.mapNotNull { it.start }.map { it to place } }
        .groupBy({ it.first }, { it.second })
        .map { (start, places) -> OutageReminder(start, WATER_LEAD, places.distinct(), isWater = true) }
        .filter { it.start.isAfter(now) }

/** Hours that overlap or follow each other are one outage, so only its start counts. */
private fun outageStarts(days: List<JsonObject>): List<LocalDateTime> {
    val hours = days.flatMap { card ->
        val midnight = card.scheduleDate()?.atStartOfDay() ?: return@flatMap emptyList()
        card.get("intervals")?.takeIf { it.isJsonArray }?.asJsonArray
            ?.mapNotNull { if (it.isJsonObject) outageMinutes(it.asJsonObject) else null }
            .orEmpty()
            // The operator writes the end of the day as 23:59, and the outage may go on after midnight.
            .map { (from, to) -> midnight.plusMinutes(from.toLong()) to midnight.plusMinutes(if (to == 24 * 60 - 1) 24 * 60L else to.toLong()) }
    }.sortedBy { it.first }
    val starts = mutableListOf<LocalDateTime>()
    var end: LocalDateTime? = null
    hours.forEach { (from, to) ->
        if (end?.let { from.isAfter(it) } != false) starts += from
        end = maxOf(end ?: to, to)
    }
    return starts
}

object OutageNotificationScheduler {
    private const val PREF_IDS = "outage_reminder_ids"
    // Versions up to 1.0.3 kept reminders of only one address, with other ids.
    private const val OLD_PREF_IDS = "scheduled_outage_notification_ids"

    /** Plans reminders for all saved addresses from the cached data. */
    @Synchronized
    fun rescheduleAll(context: Context, preferences: SharedPreferences) {
        val power = cachedJson(preferences, "cache_power")
        val tomorrow = cachedJson(preferences, CACHE_TOMORROW)
        val now = LocalDateTime.now(KYIV_ZONE)
        val locations = loadSavedLocations(preferences)
        val water = cachedJson(preferences, "cache_water")
        val cards = locations.mapNotNull { location ->
            electricitySection(cachedJson(preferences, "cache_home_${homeCacheId(location.groupId, location.address)}"))
                ?.let { section ->
                    val today = addressSpecificElectricity(context.strings, section, power, location.address, location.groupId, now)
                    location.nickname to listOfNotNull(today, tomorrowElectricity(context.strings, section, tomorrow, today, location.address, location.groupId, now))
                }
        }
        val reminders = planReminders(cards, now) +
            planWaterReminders(locations.map { it.nickname to waterOutages(water, it.address) }, now)
        val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

        val newIds = reminders.map { it.id }.toSet()
        // Also cancels a late alarm of an outage that is no longer in the schedule.
        val outdated = savedIds(preferences, PREF_IDS).filter { it !in newIds }
        (outdated + savedIds(preferences, OLD_PREF_IDS)).forEach { cancel(context, alarm, it) }

        reminders.filter { it.trigger.isAfter(now) }.forEach { reminder ->
            val intent = Intent(context, OutageNotificationReceiver::class.java)
                .putExtra(OutageNotificationReceiver.EXTRA_ADDRESS, reminder.places.joinToString(", "))
                .putExtra(OutageNotificationReceiver.EXTRA_START, reminder.start.format(REMINDER_TIME))
                .putExtra(OutageNotificationReceiver.EXTRA_START_MILLIS, reminder.startMillis)
                .putExtra(OutageNotificationReceiver.EXTRA_NOTIFICATION_ID, reminder.notificationId)
                .putExtra(OutageNotificationReceiver.EXTRA_WATER, reminder.isWater)
            val pending = PendingIntent.getBroadcast(
                context, reminder.id, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            setAlarm(alarm, OutageReminder.triggerMillis(reminder.id), pending)
        }
        preferences.edit().remove(OLD_PREF_IDS).putStringSet(PREF_IDS, newIds.map { it.toString() }.toSet()).apply()
    }

    /** False when Android may delay reminders until the user allows exact alarms in its settings. */
    fun canBeExact(context: Context): Boolean =
        canBeExact(context.getSystemService(Context.ALARM_SERVICE) as AlarmManager)

    private fun canBeExact(alarm: AlarmManager): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarm.canScheduleExactAlarms()

    private fun setAlarm(alarm: AlarmManager, triggerMillis: Long, pending: PendingIntent) {
        if (canBeExact(alarm)) {
            try {
                alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMillis, pending)
                return
            } catch (_: SecurityException) {
                // The permission was taken away just now: a late reminder is better than none.
            }
        }
        alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMillis, pending)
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

/** Opens the app as the launcher does, so that an open screen is not started again. */
internal fun openAppIntent(context: Context): PendingIntent = PendingIntent.getActivity(
    context, 7103,
    Intent(context, MainActivity::class.java).setAction(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
)

/** Tells about accidents, switching and repair works, and about power that is back after them. */
internal object OutageNoticeNotifications {
    private const val PREF_ANNOUNCED = "announced_outage_notices"
    private const val CHANNEL_ID = "outage_notices"
    private const val NOTIFICATION_ID = 7104
    private const val REMEMBERED = 100

    fun announce(context: Context, preferences: SharedPreferences, found: List<Pair<String, List<OutageNotice>>>) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        // Without the permission the notification would be lost, so it waits.
        if (!manager.areNotificationsEnabled()) return
        val announced = preferences.getString(PREF_ANNOUNCED, "").orEmpty().split("\n").filter { it.isNotEmpty() }
        val now = LocalDateTime.now(KYIV_ZONE)
        val news = noticeNews(found, announced, now)
        if (news.isEmpty()) return
        val localized = context.inAppLanguage()
        val strings = localized.strings
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, strings.get(R.string.notice_channel), NotificationManager.IMPORTANCE_HIGH)
        )
        news.forEach { item ->
            val (title, text) = noticeNewsText(strings, item, now)
            // The end of an outage takes the place of the notification about its start.
            manager.notify(item.notice.id, NOTIFICATION_ID, Notification.Builder(context, CHANNEL_ID)
                .setCard(localized, OutageKind.POWER, title, text)
                .setContentIntent(openAppIntent(context))
                .setAutoCancel(true)
                .build())
        }
        preferences.edit().putString(PREF_ANNOUNCED, (announced + news.map { it.key }).takeLast(REMEMBERED).joinToString("\n")).apply()
    }
}

/** The title and the text of a notification about an outage outside the schedule. */
internal fun noticeNewsText(strings: Strings, news: NoticeNews, now: LocalDateTime): Pair<String, String> {
    val places = news.places.joinToString(", ")
    val hours = news.notice.hours(strings, now.toLocalDate())
    if (news.isRestored) return hours to places
    val possible = strings.get(R.string.notice_possible).takeIf { news.notice.match == NoticeMatch.POSSIBLE }
    return news.notice.title(strings) to listOfNotNull("$places: $hours", news.notice.reason, possible).joinToString("\n")
}
