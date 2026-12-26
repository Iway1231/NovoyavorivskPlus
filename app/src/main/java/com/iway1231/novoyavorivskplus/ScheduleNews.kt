package com.iway1231.novoyavorivskplus

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

private val DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM")

internal enum class ScheduleChange { PUBLISHED, CHANGED, CANCELLED }

/**
 * What changed in the schedule of one saved place on [date]. [hours] are all outages that are
 * still ahead, [added] and [removed] are the parts of them that make the change.
 */
internal data class ScheduleNews(
    val place: String,
    val date: LocalDate,
    val change: ScheduleChange,
    val hours: List<Pair<Int, Int>>,
    val added: List<Pair<Int, Int>> = emptyList(),
    val removed: List<Pair<Int, Int>> = emptyList()
)

private fun JsonObject.hasWholeSchedule(): Boolean? = get("has_schedule")?.takeIf { it.isJsonPrimitive }?.asBoolean

/**
 * Outage hours of the schedule itself, or null if the card does not tell them. An accident is
 * announced on its own, so its hours are not a new schedule. On a day with only an accident
 * the schedule is still to come.
 */
internal fun scheduleHours(card: JsonObject): List<Pair<Int, Int>>? {
    val hours = card.get("intervals")?.takeIf { it.isJsonArray }?.asJsonArray
        ?.mapNotNull { if (it.isJsonObject && !it.asJsonObject.has("notice_id")) outageMinutes(it.asJsonObject) else null }
        .orEmpty()
    return mergeHours(hours).takeIf { it.isNotEmpty() || card.hasWholeSchedule() != false }
}

private fun List<Pair<Int, Int>>.stillAhead(date: LocalDate, now: LocalDateTime): List<Pair<Int, Int>> =
    if (date.isAfter(now.toLocalDate())) this else filter { it.second > now.hour * 60 + now.minute }

/** The parts of these merged hours that are not in [other]. */
internal fun List<Pair<Int, Int>>.minusHours(other: List<Pair<Int, Int>>): List<Pair<Int, Int>> =
    other.fold(this) { rest, (from, to) ->
        rest.flatMap { (start, end) -> listOf(start to minOf(end, from), maxOf(start, to) to end) }.filter { it.first < it.second }
    }

/**
 * Compares the card with the [known] hours of the same day, null if nobody has told them yet.
 * Only the hours that are still ahead or in progress matter: the start or the end of an outage
 * is not a change.
 */
internal fun scheduleNews(place: String, card: JsonObject, known: List<Pair<Int, Int>>?, now: LocalDateTime): ScheduleNews? {
    val date = card.scheduleDate()?.takeUnless { it.isBefore(now.toLocalDate()) } ?: return null
    // Hours may also be missing because they could not be read.
    val isWhole = card.hasWholeSchedule() == true
    val all = scheduleHours(card).orEmpty()
    val hours = all.stillAhead(date, now)
    if (known == null) {
        // Before the next day comes, it also matters that it has no outages.
        val isNews = hours.isNotEmpty() || (isWhole && date.isAfter(now.toLocalDate()))
        return ScheduleNews(place, date, ScheduleChange.PUBLISHED, hours).takeIf { isNews }
    }
    val added = all.minusHours(known).stillAhead(date, now)
    val missing = known.minusHours(all).stillAhead(date, now)
    return when {
        added.isEmpty() && missing.isEmpty() -> null
        hours.isNotEmpty() -> ScheduleNews(place, date, ScheduleChange.CHANGED, hours, added, if (isWhole) missing else emptyList())
        isWhole -> ScheduleNews(place, date, ScheduleChange.CANCELLED, hours)
        else -> null
    }
}

/**
 * The hours of today and tomorrow that each saved place had at the last background refresh.
 * The cache is not enough for this: the app also refreshes it while it is open, and at
 * midnight the schedule of tomorrow becomes the one of today.
 */
internal class SeenSchedules(stored: String?) {
    private val places: JsonObject =
        runCatching { JsonParser.parseString(stored.orEmpty()).asJsonObject }.getOrNull() ?: JsonObject()

    private fun key(place: SavedLocation) = "${place.groupId}::${place.address}"

    fun hours(place: SavedLocation, date: LocalDate): List<Pair<Int, Int>>? = runCatching {
        places.getAsJsonObject(key(place))?.getAsJsonArray(date.toString())?.map { it.asInt }?.chunked(2) { it[0] to it[1] }
    }.getOrNull()

    fun remember(place: SavedLocation, card: JsonObject) {
        val date = card.scheduleDate() ?: return
        val hours = scheduleHours(card) ?: return
        val days = places.getAsJsonObject(key(place)) ?: JsonObject().also { places.add(key(place), it) }
        days.add(date.toString(), JsonArray().apply { hours.forEach { add(it.first); add(it.second) } })
    }

    /** Leaves out the days that are over and the places that were deleted. */
    fun encode(saved: List<SavedLocation>, today: LocalDate): String {
        val kept = JsonObject()
        saved.map(::key).distinct().forEach { key ->
            val days = places.getAsJsonObject(key) ?: return@forEach
            kept.add(key, JsonObject().apply {
                days.entrySet().filter { it.key >= today.toString() }.forEach { add(it.key, it.value) }
            })
        }
        return kept.toString()
    }
}

private fun hoursText(hours: List<Pair<Int, Int>>): String =
    hours.joinToString(", ") { "${minuteText(it.first)}–${minuteText(it.second)}" }

/** The title and the text of a notification about one day: lines for each place, then the reason. */
internal fun scheduleNewsText(strings: Strings, news: List<ScheduleNews>, reason: String?, today: LocalDate): Pair<String, String> {
    val changes = news.map { it.change }.toSet()
    val date = news.first().date
    val isLater = date.isAfter(today)
    val title = when (changes.singleOrNull()) {
        ScheduleChange.PUBLISHED -> if (isLater) R.string.schedule_published_tomorrow else R.string.schedule_published_title
        ScheduleChange.CANCELLED -> if (isLater) R.string.schedule_cancelled_tomorrow else R.string.schedule_cancelled_title
        else -> if (isLater) R.string.schedule_changed_tomorrow else R.string.schedule_changed_title
    }
    // Places with the same hours and changes share the lines.
    val lines = news.groupBy({ Triple(it.hours, it.added, it.removed) }, { it.place }).flatMap { (same, places) ->
        val (hours, added, removed) = same
        val text = when {
            hours.isNotEmpty() -> hoursText(hours)
            isLater -> strings.get(R.string.schedule_no_outages)
            else -> strings.get(R.string.schedule_no_more_outages)
        }
        listOfNotNull(
            "${places.distinct().joinToString(", ")}: $text",
            added.takeIf { it.isNotEmpty() }?.let { strings.get(R.string.schedule_hours_added, hoursText(it)) },
            removed.takeIf { it.isNotEmpty() }?.let { strings.get(R.string.schedule_hours_removed, hoursText(it)) }
        )
    }
    // A new schedule has no reason of its own, only an earlier change would.
    val text = (lines + listOfNotNull(reason.takeIf { changes != setOf(ScheduleChange.PUBLISHED) })).joinToString("\n")
    // The date stays right when the notification is read the next morning.
    return (if (isLater) strings.get(title, date.format(DAY)) else strings.get(title)) to text
}
