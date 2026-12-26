package com.iway1231.novoyavorivskplus

import android.content.SharedPreferences
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.iway1231.novoyavorivskplus.api.PowerApi
import kotlinx.coroutines.CancellationException
import java.time.LocalDate
import java.time.LocalDateTime

/** A reported outage has no end time, so an old report must not keep the card OFF. */
private const val LOE_ACTIVE_OUTAGE_MAX_AGE_MS = 60 * 60 * 1000L
private val HOURS = Regex("^\\s*(\\d{1,2}:\\d{2})\\s*-\\s*(\\d{1,2}:\\d{2})\\s*$")

/** OFF and ON say what the schedule promises for this minute, not a measured state. */
internal enum class ElectricityState { ON, OFF, UNKNOWN }

/** Other types tell only about single outages, not about the hours of the day. */
private val SCHEDULE_TYPES = setOf("DAILY_STATUS", "GROUP_SCHEDULE")

internal fun evaluateElectricityState(
    apiActualStatus: String? = null
): ElectricityState {
    val normalizedActual = apiActualStatus?.trim()?.uppercase()
    if (normalizedActual == "OFF") return ElectricityState.OFF
    if (normalizedActual == "ON") return ElectricityState.ON
    return ElectricityState.UNKNOWN
}

internal fun intervalMinuteValue(value: String?): Int? {
    if (value.isNullOrBlank()) return null
    val parts = value.split(":")
    if (parts.size != 2) return null
    val hours = parts[0].toIntOrNull() ?: return null
    val minutes = parts[1].toIntOrNull() ?: return null
    if (hours !in 0..24 || minutes !in 0..59 || (hours == 24 && minutes != 0)) return null
    return hours * 60 + minutes
}

private fun JsonObject.text(key: String): String? =
    get(key)?.takeIf { it.isJsonPrimitive }?.asString

private fun JsonObject.array(key: String): List<JsonElement> =
    get(key)?.takeIf { it.isJsonArray }?.asJsonArray?.toList().orEmpty()

internal fun JsonObject.scheduleDate(): LocalDate? =
    text("date")?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

private fun minuteOf(now: LocalDateTime): Int = now.hour * 60 + now.minute

/** True if the outage that ends at [end] has no announced end, and the time is only a guess. */
internal fun isEndUnknown(card: JsonObject, end: Int): Boolean = card.array("intervals").any {
    it.isJsonObject && it.asJsonObject.text("end_known") == "false" && outageMinutes(it.asJsonObject)?.second == end
}

/** Start and end minutes of an outage, or null for anything else. */
internal fun outageMinutes(interval: JsonObject): Pair<Int, Int>? {
    if (interval.text("status").equals("ON", ignoreCase = true)) return null
    val start = intervalMinuteValue(interval.text("from_time")) ?: return null
    val end = intervalMinuteValue(interval.text("to_time")) ?: return null
    return if (end > start) start to end else null
}

/**
 * Builds the electricity card of a saved address from the general status.
 * All hours of the day are kept for the schedule, and only the interval in
 * progress makes the card OFF.
 */
internal fun addressSpecificElectricity(
    strings: Strings,
    groupSection: JsonObject,
    status: JsonObject?,
    selectedAddress: String,
    selectedGroup: String,
    now: LocalDateTime = LocalDateTime.now(KYIV_ZONE)
): JsonObject {
    val result = groupSection.deepCopy()
    result.add("intervals", JsonArray())
    result.add("outages", JsonArray())
    result.add("details", JsonArray())
    // The answer below comes from the general status, not from this section.
    result.remove("source_available")
    result.remove("notices")
    if (selectedGroup.startsWith(LOE_PREFIX)) return loeElectricity(strings, groupSection, result, now)
    val notices = outageNotices(groupSection, selectedAddress, selectedGroup)
    result.add("notice_texts", noticeTexts(strings, notices, now))
    if (status == null && notices.isEmpty()) {
        result.addProperty("status", "UNKNOWN")
        result.addProperty("title", strings.get(R.string.outage_check_failed))
        result.addProperty("subtitle", strings.get(R.string.address_data_unavailable))
        return result
    }

    val general = status ?: JsonObject()
    val today = now.toLocalDate()
    // An accident is known even on a day without a schedule.
    val date = if (notices.any { it.intervalOn(today) != null }) today else general.scheduleDate()
    val noticeIds = notices.map { it.id }.toSet()
    val scheduled = if (general.scheduleDate() != date) emptyList() else
        (groupIntervals(general, selectedAddress, selectedGroup) + findAddressOutages(general, selectedAddress, selectedGroup))
            .filter { it.text("notice_id") !in noticeIds }
    val intervals = (scheduled + notices.mapNotNull { notice -> date?.let { notice.intervalOn(it) } })
        .distinctBy { it.text("from_time") to it.text("to_time") }
    val apiActualStatus = listOf("actual_status", "current_status", "power_status", "status")
        .mapNotNull { general.text(it) }
        .firstOrNull { it.equals("ON", ignoreCase = true) || it.equals("OFF", ignoreCase = true) }
    val expected = when {
        notices.any { it.match == NoticeMatch.CERTAIN && it.isOngoing(now) } -> ElectricityState.OFF
        apiActualStatus != null -> evaluateElectricityState(apiActualStatus)
        else -> evaluateScheduledState(general, intervals, selectedGroup, now)
    }
    // The schedule knows nothing about an accident that may concern this address or may not be over.
    val unconfirmed = expected != ElectricityState.OFF &&
        notices.any { (it.match == NoticeMatch.POSSIBLE && it.isOngoing(now)) || it.mayStillLast(now) }
    val state = if (unconfirmed) ElectricityState.UNKNOWN else expected

    val incomplete = isIncomplete(general, selectedGroup)
    result.addProperty("unconfirmed", unconfirmed)
    result.addProperty("has_schedule", general.text("type") in SCHEDULE_TYPES && coversGroup(general, selectedGroup) && general.scheduleDate() == date)
    if (general.scheduleDate() == today) scheduleChangeText(strings, general, now)?.let { result.addProperty("change_text", it) }
    result.addProperty("status", state.name)
    result.addProperty("incomplete", incomplete)
    when (state) {
        ElectricityState.OFF -> {
            result.addProperty("has_outage", true)
            result.addProperty("title", strings.get(R.string.outage_now))
            result.addProperty("subtitle", strings.get(R.string.outage_now_address))
        }
        ElectricityState.ON -> {
            result.addProperty("has_outage", false)
            result.addProperty("title", strings.get(R.string.power_expected))
            result.addProperty("subtitle", nextOutageText(strings, intervals, now))
        }
        ElectricityState.UNKNOWN -> {
            result.add("has_outage", JsonNull.INSTANCE)
            result.addProperty("title", strings.get(R.string.state_unconfirmed))
            result.addProperty(
                "subtitle",
                when {
                    unconfirmed -> strings.get(R.string.notice_unconfirmed)
                    incomplete && general.scheduleDate() == today -> strings.get(R.string.schedule_incomplete)
                    else -> strings.get(R.string.schedule_missing_address)
                }
            )
        }
    }
    if (date == null) result.add("date", JsonNull.INSTANCE) else result.addProperty("date", date.toString())
    result.add("intervals", JsonArray().apply { intervals.forEach { add(it.deepCopy()) } })
    return result
}

internal const val CACHE_TOMORROW = "cache_power_tomorrow"

/** Saves tomorrow's schedule for the reminders. A failure keeps the saved one. */
internal suspend fun refreshTomorrowStatus(preferences: SharedPreferences, api: PowerApi) {
    val answer = try {
        api.getTomorrowPowerStatus()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        return
    }
    val status = answer.get("status")?.takeIf { it.isJsonObject }
    preferences.edit().apply { if (status != null) putString(CACHE_TOMORROW, status.toString()) else remove(CACHE_TOMORROW) }.apply()
}

/**
 * The next day of a saved address, or null when its schedule is not known. The newer card of
 * [today] wins when the saved schedule is already about the same day.
 */
internal fun tomorrowElectricity(
    strings: Strings,
    section: JsonObject,
    tomorrow: JsonObject?,
    today: JsonObject,
    address: String,
    group: String,
    now: LocalDateTime
): JsonObject? {
    val card = if (group.startsWith(LOE_PREFIX)) {
        val schedule = section.get("tomorrow")?.takeIf { it.isJsonObject }?.asJsonObject ?: return null
        JsonObject().apply {
            schedule.get("date")?.let { add("date", it) }
            add("intervals", JsonArray().apply { hoursToIntervals(schedule.array("outages")).forEach(::add) })
        }
    } else {
        // The notices of the section are about today; tomorrow's outages have their own in the status.
        val withoutNotices = section.deepCopy().apply { remove("notices") }
        addressSpecificElectricity(strings, withoutNotices, tomorrow ?: return null, address, group, now)
    }
    return card.takeIf { it.scheduleDate() != null && it.scheduleDate() != today.scheduleDate() }
}

private fun nextOutageText(strings: Strings, intervals: List<JsonObject>, now: LocalDateTime): String {
    val next = intervals.filter { (outageMinutes(it)?.first ?: -1) > minuteOf(now) }
        .minByOrNull { outageMinutes(it)!!.first }
    return if (next != null) strings.get(R.string.next_outage, next.text("from_time").orEmpty(), next.text("to_time").orEmpty())
    else strings.get(R.string.no_outages_until_midnight)
}

/**
 * The group as Lvivoblenergo gives it now, or null when it did not answer. The
 * saved one is missing if the request failed while the address was being added.
 */
internal fun loeGroupTitle(strings: Strings, section: JsonObject?): String? {
    val groups = loeGroups(section) ?: return null
    val gpv = groups.text("gpv") ?: return strings.get(R.string.group_missing)
    return strings.get(R.string.group_title, loeGroupLabel(strings, gpv, groups.text("gav")))
}

/** The hourly (ГПВ) and emergency (ГАВ) outage groups that are known, or an empty text. */
internal fun loeGroupLabel(strings: Strings, gpv: String?, gav: String?): String = listOfNotNull(
    gpv?.takeIf { it.isNotBlank() }?.let { strings.get(R.string.group_hourly, it) },
    gav?.takeIf { it.isNotBlank() }?.let { strings.get(R.string.group_emergency, it) }
).joinToString(" · ")

private fun loeGroups(section: JsonObject?): JsonObject? =
    section?.get("source")?.takeIf { it.isJsonObject }?.asJsonObject
        ?.get("loe")?.takeIf { it.isJsonObject }?.asJsonObject

/**
 * Builds the card of a Lvivoblenergo address from its own section: the general
 * status is published by Naftogaz and says nothing about these addresses.
 * The section may come from the cache, so the state is worked out for [now].
 */
private fun loeElectricity(strings: Strings, section: JsonObject, result: JsonObject, now: LocalDateTime): JsonObject {
    val source = section.get("source")?.takeIf { it.isJsonObject }?.asJsonObject
    val updatedAt = section.text("_cache_updated_at")?.toLongOrNull()
    val isRecent = updatedAt == null ||
        now.atZone(KYIV_ZONE).toInstant().toEpochMilli() - updatedAt < LOE_ACTIVE_OUTAGE_MAX_AGE_MS
    val reportedOutage = source?.text("disconnection_task").toBoolean()
    val intervals = hoursToIntervals(section.array("outages"))
    val isToday = section.scheduleDate() == now.toLocalDate()
    // Without hours only the API knows whether the group is in the schedule. A
    // reported outage makes the status OFF even when it is not.
    val coversGroup = intervals.isNotEmpty() ||
        (!reportedOutage && evaluateElectricityState(section.text("status")) != ElectricityState.UNKNOWN)
    val offBySchedule = isToday &&
        intervals.any { interval -> outageMinutes(interval)?.let { minuteOf(now) in it.first until it.second } == true }
    val state = when {
        (reportedOutage && isRecent) || offBySchedule -> ElectricityState.OFF
        isToday && coversGroup -> ElectricityState.ON
        else -> ElectricityState.UNKNOWN
    }
    result.addProperty("status", state.name)
    result.addProperty("has_schedule", isToday && coversGroup)
    when (state) {
        ElectricityState.OFF -> {
            result.addProperty("has_outage", true)
            result.addProperty("title", strings.get(R.string.outage_now))
            result.addProperty(
                "subtitle",
                if (offBySchedule) strings.get(R.string.outage_now_address)
                else strings.get(R.string.outage_unscheduled)
            )
        }
        ElectricityState.ON -> {
            result.addProperty("has_outage", false)
            result.addProperty("title", strings.get(R.string.power_expected))
            result.addProperty("subtitle", nextOutageText(strings, intervals, now))
        }
        ElectricityState.UNKNOWN -> {
            result.add("has_outage", JsonNull.INSTANCE)
            val (title, subtitle) = when {
                section.text("source_available") == "false" ->
                    strings.get(R.string.outage_check_failed) to strings.get(R.string.loe_data_unavailable)
                source?.text("error") != null ->
                    strings.get(R.string.address_not_found) to strings.get(R.string.readd_address)
                loeGroups(section)?.let { it.text("gpv") == null } == true ->
                    strings.get(R.string.state_unconfirmed) to strings.get(R.string.loe_no_hourly_group)
                else -> strings.get(R.string.state_unconfirmed) to strings.get(R.string.schedule_missing_address)
            }
            result.addProperty("title", title)
            result.addProperty("subtitle", subtitle)
        }
    }
    // A date without a schedule of this group would read as a day without outages.
    if (!coversGroup) result.add("date", JsonNull.INSTANCE)
    result.add("intervals", JsonArray().apply { intervals.forEach { add(it) } })
    return result
}

/**
 * Keeps the hours that are already known when Lvivoblenergo did not answer, so
 * a short failure does not remove today's schedule and its reminders.
 */
internal fun keepKnownLoeSchedule(fresh: JsonObject, old: JsonObject?, today: LocalDate = LocalDate.now(KYIV_ZONE)) {
    val source = fresh.get("source")?.takeIf { it.isJsonObject }?.asJsonObject
    val oldDate = old?.scheduleDate() ?: return
    if (fresh.scheduleDate() != null || source?.text("error") != null || oldDate.isBefore(today)) return
    val outages = old.array("outages")
    val oldStatus = old.text("status")
    if (outages.isEmpty() && oldStatus != "ON") return
    fresh.add("date", old.get("date").deepCopy())
    fresh.add("outages", JsonArray().apply { outages.forEach { add(it.deepCopy()) } })
    if (outages.isEmpty() && fresh.text("status") != "OFF") fresh.addProperty("status", "ON")
    old.get("tomorrow")?.let { fresh.add("tomorrow", it.deepCopy()) }
}

private fun evaluateScheduledState(
    status: JsonObject,
    intervals: List<JsonObject>,
    selectedGroup: String,
    now: LocalDateTime
): ElectricityState {
    // A cached schedule of another day says nothing about this moment.
    if (status.scheduleDate() != now.toLocalDate()) return ElectricityState.UNKNOWN
    if (intervals.any { interval -> outageMinutes(interval)?.let { minuteOf(now) in it.first until it.second } == true }) {
        return ElectricityState.OFF
    }
    return if (coversGroup(status, selectedGroup)) ElectricityState.ON else ElectricityState.UNKNOWN
}

private fun coversGroup(status: JsonObject, group: String): Boolean = when (status.text("type")) {
    "DAILY_STATUS", "PLANNED_OUTAGE" -> true
    // The API marks a group it could not read from the schedule as UNKNOWN.
    "GROUP_SCHEDULE" -> groupSchedule(status, group)
        ?.let { !it.text("status").equals("UNKNOWN", ignoreCase = true) && !isIncomplete(status, group) }
        ?: false
    else -> false
}

private fun groupSchedule(status: JsonObject, group: String): JsonObject? =
    status.get("groups")?.takeIf { it.isJsonObject }?.asJsonObject
        ?.get(group)?.takeIf { it.isJsonObject }?.asJsonObject

/** The API could read only some hours of this group, so there may be more outages. */
private fun isIncomplete(status: JsonObject, group: String): Boolean =
    groupSchedule(status, group)?.text("incomplete").equals("true", ignoreCase = true)

/** Scheduled hours of a Naftogaz group and its outages that name no address. */
private fun groupIntervals(status: JsonObject, address: String, group: String): List<JsonObject> {
    val hours = hoursToIntervals(groupSchedule(status, group)?.array("outages").orEmpty())
    val wholeGroup = status.array("intervals").filter { it.isJsonObject }.map { it.asJsonObject }.filter { interval ->
        val naftogaz = interval.get("naftogaz")?.takeIf { it.isJsonObject }?.asJsonObject
        naftogaz != null && interval.array("addresses").isEmpty() && interval.array("entities").isEmpty() &&
            !isExcepted(interval, address, group) &&
            (naftogaz.text("group") == group || naftogaz.array("groups").any { it.isJsonPrimitive && it.asString == group })
    }
    return hours + wholeGroup
}

/** Turns "20:00-23:00" into the interval shape used by WeeklySchedule. */
private fun hoursToIntervals(hours: List<JsonElement>): List<JsonObject> = hours.mapNotNull { value ->
    val match = value.takeIf { it.isJsonPrimitive }?.asString?.let(HOURS::matchEntire) ?: return@mapNotNull null
    JsonObject().apply {
        addProperty("from_time", match.groupValues[1])
        // Midnight at the end of an outage is the end of this day.
        addProperty("to_time", match.groupValues[2].let { if (it == "00:00") "24:00" else it })
        addProperty("status", "OFF")
    }
}

/** Outages of the status that name this address. */
private fun findAddressOutages(status: JsonObject, address: String, group: String): List<JsonObject> =
    status.array("intervals").filter { it.isJsonObject }.map { it.asJsonObject }
        .filter { placeMatch(it, address, group) == NoticeMatch.CERTAIN && !isExcepted(it, address, group) }

internal enum class ScheduleChange { NONE, PUBLISHED, CHANGED, CANCELLED }

/**
 * Outage hours of the schedule itself that are still ahead or in progress. An accident
 * is announced on its own, so its hours are not a new schedule.
 */
internal fun remainingScheduleHours(card: JsonObject, now: LocalDateTime): List<Pair<Int, Int>> {
    val date = card.scheduleDate() ?: return emptyList()
    if (date.isBefore(now.toLocalDate())) return emptyList()
    return card.array("intervals")
        .mapNotNull { if (it.isJsonObject && !it.asJsonObject.has("notice_id")) outageMinutes(it.asJsonObject) else null }
        .filter { date.isAfter(now.toLocalDate()) || it.second > minuteOf(now) }
        .distinct().sortedBy { it.first }
}

/**
 * Compares only the outage hours that are still ahead or in progress. The start
 * or end of an outage, a new title or a cache timestamp is not a change.
 */
internal fun scheduleChange(
    old: JsonObject?,
    new: JsonObject?,
    now: LocalDateTime = LocalDateTime.now(KYIV_ZONE)
): ScheduleChange {
    val date = new?.scheduleDate() ?: return ScheduleChange.NONE
    if (date.isBefore(now.toLocalDate())) return ScheduleChange.NONE
    val hours = remainingScheduleHours(new, now)
    // On a day with only an accident or repair works the schedule is still to come.
    val known = old?.takeIf { it.scheduleDate() == date }?.let { remainingScheduleHours(it, now) }
        ?.takeIf { it.isNotEmpty() || old.text("has_schedule") != "false" }
    return when {
        known == hours -> ScheduleChange.NONE
        hours.isNotEmpty() -> if (known == null) ScheduleChange.PUBLISHED else ScheduleChange.CHANGED
        // Hours may also be missing because they could not be read.
        !known.isNullOrEmpty() && new.text("has_schedule") == "true" -> ScheduleChange.CANCELLED
        else -> ScheduleChange.NONE
    }
}
