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
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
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
            PowerReturnNotifications.show(context, PowerReturn(start, listOf(context.strings.get(R.string.reminder_test_address))))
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
private const val RETURN_LEAD = 30L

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
    cards.flatMap { (place, days) -> outagePeriods(days).map { it.start to place } }
        .groupBy({ it.first }, { it.second })
        .flatMap { (start, places) -> REMINDER_LEADS.map { OutageReminder(start, it, places.distinct()) } }
        .filter { it.start.isAfter(now) }

/** One reminder before every water outage whose start is known, shared by all places it starts for. */
internal fun planWaterReminders(outages: List<Pair<String, List<WaterOutage>>>, now: LocalDateTime): List<OutageReminder> =
    outages.flatMap { (place, found) -> found.filter { it.isCertain }.mapNotNull { it.start }.map { it to place } }
        .groupBy({ it.first }, { it.second })
        .map { (start, places) -> OutageReminder(start, WATER_LEAD, places.distinct(), isWater = true) }
        .filter { it.start.isAfter(now) }

/** The end is null when nobody has told when the power will be back. */
internal data class OutagePeriod(val start: LocalDateTime, val end: LocalDateTime?) {
    /** When to start counting down to the return; a short outage is counted from its start. */
    val returnTrigger: LocalDateTime? get() = end?.let { maxOf(start, it.minusMinutes(RETURN_LEAD)) }
}

/** Hours that overlap or follow each other are one outage. */
internal fun outagePeriods(days: List<JsonObject>): List<OutagePeriod> {
    val hours = days.flatMap { card ->
        val midnight = card.scheduleDate()?.atStartOfDay() ?: return@flatMap emptyList()
        card.get("intervals")?.takeIf { it.isJsonArray }?.asJsonArray
            ?.mapNotNull { if (it.isJsonObject) outageMinutes(it.asJsonObject) else null }
            .orEmpty()
            // The operator writes the end of the day as 23:59, and the outage may go on after midnight.
            .map { (from, to) -> midnight.plusMinutes(from.toLong()) to midnight.plusMinutes(if (to == 24 * 60 - 1) 24 * 60L else to.toLong()) }
    }.sortedBy { it.first }
    val periods = mutableListOf<Pair<LocalDateTime, LocalDateTime>>()
    hours.forEach { (from, to) ->
        val last = periods.lastOrNull()
        if (last == null || from.isAfter(last.second)) periods += from to to
        else periods[periods.lastIndex] = last.first to maxOf(last.second, to)
    }
    return periods.map { (start, end) -> OutagePeriod(start, end.takeIf { isEndKnown(days, it) }) }
}

private fun isEndKnown(days: List<JsonObject>, end: LocalDateTime): Boolean {
    fun day(date: LocalDate) = days.firstOrNull { it.scheduleDate() == date }
    if (end.toLocalTime() == LocalTime.MIDNIGHT) {
        // The outage may go on after midnight, which only the schedule of the next day tells.
        if (day(end.toLocalDate())?.get("has_schedule")?.asBoolean != true) return false
        val before = day(end.toLocalDate().minusDays(1)) ?: return true
        return !isEndUnknown(before, 24 * 60) && !isEndUnknown(before, 24 * 60 - 1)
    }
    return day(end.toLocalDate())?.let { !isEndUnknown(it, end.hour * 60 + end.minute) } ?: true
}

/** Places whose power is off now and is expected back soon, at [end]. */
internal data class PowerReturn(val end: LocalDateTime, val places: List<String>) {
    /** Not the start: after midnight the schedule of the new day may tell it differently. */
    val key: String get() = "$end|${places.joinToString(", ")}"
}

internal fun powerReturns(cards: List<Pair<String, List<JsonObject>>>, now: LocalDateTime): List<PowerReturn> =
    cards.mapNotNull { (place, days) ->
        outagePeriods(days).firstOrNull { it.end != null && !now.isBefore(it.returnTrigger) && now.isBefore(it.end) }?.end?.let { it to place }
    }
        .groupBy({ it.first }, { it.second })
        .map { (end, places) -> PowerReturn(end, places.distinct()) }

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
        // The countdown to the return is due without any answer of the server, so the phone wakes up for it.
        val returnDue = PendingIntent.getBroadcast(
            context, 7106, Intent(context, BackgroundRefreshReceiver::class.java).setAction(BackgroundRefreshReceiver.ACTION_POWER_RETURN),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val nextReturn = cards.flatMap { (_, days) -> outagePeriods(days) }.mapNotNull { it.returnTrigger }.filter { it.isAfter(now) }.minOrNull()
        if (nextReturn == null) alarm.cancel(returnDue)
        else setAlarm(alarm, nextReturn.atZone(KYIV_ZONE).toInstant().toEpochMilli(), returnDue)
        PowerReturnNotifications.update(context, preferences, powerReturns(cards, now))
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

/** Counts down the last half hour before the power is back. */
internal object PowerReturnNotifications {
    private const val PREF_SHOWN = "shown_power_returns"
    private const val CHANNEL_ID = "power_return"
    private const val NOTIFICATION_ID = 7106

    /** Shows each time once, so a dismissed notification stays away, and removes a time that no longer holds. */
    fun update(context: Context, preferences: SharedPreferences, returns: List<PowerReturn>) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (!manager.areNotificationsEnabled()) return
        val shown = preferences.getStringSet(PREF_SHOWN, emptySet()).orEmpty()
        val keys = returns.map { it.key }.toSet()
        if (shown == keys) return
        (shown - keys).forEach { manager.cancel(it, NOTIFICATION_ID) }
        returns.filter { it.key !in shown }.forEach { show(context, it) }
        preferences.edit().putStringSet(PREF_SHOWN, keys).apply()
    }

    fun show(context: Context, item: PowerReturn) {
        val millisLeft = item.end.atZone(KYIV_ZONE).toInstant().toEpochMilli() - System.currentTimeMillis()
        if (millisLeft <= 0) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val localized = context.inAppLanguage()
        val strings = localized.strings
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, strings.get(R.string.power_return), NotificationManager.IMPORTANCE_DEFAULT)
        )
        val places = item.places.joinToString(", ") { strings.displayAddress(it) }
        manager.notify(item.key, NOTIFICATION_ID, Notification.Builder(context, CHANNEL_ID)
            .setCard(
                localized, OutageKind.POWER, strings.get(R.string.power_return_at, item.end.format(REMINDER_TIME)),
                "$places\n${strings.get(R.string.power_return_source)}", places, millisLeft, R.string.until_power_return
            )
            .setContentIntent(openAppIntent(context))
            .setAutoCancel(true)
            .build())
    }
}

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
