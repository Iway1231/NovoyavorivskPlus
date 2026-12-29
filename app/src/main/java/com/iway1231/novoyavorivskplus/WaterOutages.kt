package com.iway1231.novoyavorivskplus

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.SharedPreferences
import com.google.gson.JsonObject
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter

private val CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
private val DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM")

/** A water outage at a saved address, whole even if the API gives it in parts for every day. */
internal data class WaterOutage(
    /** The day of the notice; tells more only when the start is unknown. */
    val day: LocalDate,
    val start: LocalDateTime?,
    val end: LocalDateTime?,
    /** False if the notice may mean this address, but spells the street differently. */
    val isCertain: Boolean
) {
    /** Stays the same on every day of a longer outage. */
    val id: Any get() = start ?: end ?: day

    fun isOver(now: LocalDateTime): Boolean = if (end != null) !now.isBefore(end) else day.isBefore(now.toLocalDate())
}

/** The outages of the water status that concern, or may concern, the saved address. */
internal fun waterOutages(status: JsonObject?, address: String): List<WaterOutage> {
    if (status == null || address.isBlank()) return emptyList()
    return waterNotices(status).mapNotNull { notice ->
        if (!notice.text("type").equals("WATER_OUTAGE", ignoreCase = true)) return@mapNotNull null
        val day = notice.text("date")?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return@mapNotNull null
        val locations = noticeLocations(notice)
        val isCertain = locations.isEmpty() || locations.any { isAddressInLocation(address, it) }
        if (!isCertain && locations.none { mayBeSameAddress(address, it) }) return@mapNotNull null
        fun at(key: String) = notice.text(key)?.let { runCatching { day.atTime(LocalTime.parse(it)) }.getOrNull() }
        WaterOutage(
            day = day,
            // An empty "starts_at" means that nobody announced the start, even if the part of this day has one.
            start = if (notice.has("starts_at")) notice.moment("starts_at") else at("from_time"),
            end = notice.moment("ends_at") ?: at("to_time"),
            isCertain = isCertain
        )
    }
        // The API puts newer posts first, and they correct the end of older ones.
        .sortedByDescending { it.isCertain }
        .distinctBy { it.id }
        .sortedBy { it.start ?: it.day.atStartOfDay() }
}

private fun JsonObject.text(key: String): String? = get(key)?.takeIf { it.isJsonPrimitive }?.asString

private fun JsonObject.moment(key: String): LocalDateTime? =
    text(key)?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() }

/** New outages for one notification, with the [keys] that mark them as announced. */
internal data class WaterNews(val places: List<String>, val outages: List<WaterOutage>, val keys: List<String>)

private fun announcedKey(address: String, id: Any, end: LocalDateTime?) = "$address|$id|${end ?: "?"}"

/** Every outage is announced once for each address, and again if its hours change. */
internal fun waterNews(found: List<Pair<SavedLocation, List<WaterOutage>>>, announced: Collection<String>, now: LocalDateTime): List<WaterNews> =
    found.mapNotNull { (location, outages) ->
        val new = outages.filter { outage ->
            if (outage.isOver(now)) return@filter false
            // Without hours the API moves the notice to the next day until the repair.
            val ids = if (outage.id == outage.day) listOf(outage.day, outage.day.minusDays(1)) else listOf(outage.id)
            ids.none { announcedKey(location.address, it, outage.end) in announced }
        }
        if (new.isEmpty()) null else WaterNews(
            listOf(location.nickname), new, new.map { announcedKey(location.address, it.id, it.end) }
        )
    }
        .groupBy { it.outages }
        .map { (outages, news) -> WaterNews(news.flatMap { it.places }.distinct(), outages, news.flatMap { it.keys }) }

internal data class WaterNewsText(val title: String, val text: String, val shortText: String)

internal fun waterNewsText(strings: Strings, news: WaterNews, now: LocalDateTime): WaterNewsText {
    val today = now.toLocalDate()
    val start = news.outages.first().start
    // The date stays right when the notification is read the next morning, unlike "tomorrow".
    val title = when {
        start == null -> strings.get(R.string.water_notification)
        start.toLocalDate() == today -> strings.get(R.string.water_notification_at, start.format(CLOCK))
        else -> strings.get(R.string.water_notification_on, start.format(DAY), start.format(CLOCK))
    }
    val places = news.places.joinToString(", ") { strings.displayAddress(it) }
    val hours = news.outages.map { it.hours(strings, today) }
    val possible = strings.get(R.string.notice_possible).takeIf { news.outages.none { it.isCertain } }
    // The title already has the start of a single outage.
    val only = news.outages.singleOrNull()
    val short = if (only?.start != null && only.end != null) {
        strings.get(R.string.water_until, only.end.text(only.start.toLocalDate())).replaceFirstChar { it.lowercase() }
    } else hours.joinToString("; ")
    return WaterNewsText(title, (listOf(places) + hours + listOfNotNull(possible)).joinToString("\n"), "$places · $short")
}

/** The clock time, with the date unless it is [day]; the midnight after [day] is its 24:00. */
private fun LocalDateTime.text(day: LocalDate): String = when {
    toLocalDate() == day -> format(CLOCK)
    this == day.plusDays(1).atStartOfDay() -> "24:00"
    else -> "${format(DAY)}, ${format(CLOCK)}"
}

private fun WaterOutage.hours(strings: Strings, today: LocalDate): String {
    val from = start?.let { if (it.toLocalDate() == today) it.format(CLOCK) else "${it.format(DAY)}, ${it.format(CLOCK)}" }
    return when {
        start != null && end != null -> "$from–${end.text(start.toLocalDate())}"
        end != null -> strings.get(R.string.water_until, end.text(today))
        from != null -> strings.get(R.string.water_from, from)
        else -> strings.get(R.string.water_end_unknown)
    }
}

internal fun createWaterChannel(manager: NotificationManager, strings: Strings): String {
    val id = "water_outages"
    manager.createNotificationChannel(
        NotificationChannel(id, strings.get(R.string.water_notification), NotificationManager.IMPORTANCE_HIGH)
    )
    return id
}

/** Tells about water outages as soon as the water utility announces them. */
internal object WaterNotifications {
    private const val PREF_ANNOUNCED = "announced_water_outages"
    private const val NOTIFICATION_ID = 7105
    private const val REMEMBERED = 100

    fun announce(context: Context, preferences: SharedPreferences, found: List<Pair<SavedLocation, List<WaterOutage>>>) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        // Without the permission the notification would be lost, so it waits.
        if (!manager.areNotificationsEnabled()) return
        val announced = preferences.getString(PREF_ANNOUNCED, "").orEmpty().split("\n").filter { it.isNotEmpty() }
        val now = LocalDateTime.now(KYIV_ZONE)
        val news = waterNews(found, announced, now)
        if (news.isEmpty()) return
        val localized = context.inAppLanguage()
        val channelId = createWaterChannel(manager, localized.strings)
        news.forEach { item ->
            val (title, text, shortText) = waterNewsText(localized.strings, item, now)
            val builder = Notification.Builder(context, channelId)
                .setCard(localized, OutageKind.WATER, title, text, shortText)
                .setContentIntent(openAppIntent(context))
                .setAutoCancel(true)
            // Once the water is back, the notification would only mislead.
            val ends = item.outages.map { it.end }
            if (null !in ends) builder.setTimeoutAfter(java.time.Duration.between(now, ends.filterNotNull().max()).toMillis())
            // Changed hours of an outage take the place of the old ones.
            manager.notify("${item.places}|${item.outages.first().id}", NOTIFICATION_ID, builder.build())
        }
        preferences.edit().putString(PREF_ANNOUNCED, (announced + news.flatMap { it.keys }).takeLast(REMEMBERED).joinToString("\n")).apply()
    }
}
