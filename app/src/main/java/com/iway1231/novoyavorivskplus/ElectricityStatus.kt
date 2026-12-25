package com.iway1231.novoyavorivskplus

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import java.time.LocalDate
import java.time.LocalDateTime

/** A reported outage has no end time, so an old report must not keep the card OFF. */
private const val LOE_ACTIVE_OUTAGE_MAX_AGE_MS = 60 * 60 * 1000L
private val HOURS = Regex("^\\s*(\\d{1,2}:\\d{2})\\s*-\\s*(\\d{1,2}:\\d{2})\\s*$")

/** OFF and ON say what the schedule promises for this minute, not a measured state. */
internal enum class ElectricityState { ON, OFF, UNKNOWN }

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
    if (selectedGroup.startsWith(LOE_PREFIX)) return loeElectricity(strings, groupSection, result, now)
    if (status == null) {
        result.addProperty("status", "UNKNOWN")
        result.addProperty("title", strings.get(R.string.outage_check_failed))
        result.addProperty("subtitle", strings.get(R.string.address_data_unavailable))
        return result
    }

    val intervals = (findAddressOutages(status, selectedAddress, selectedGroup) + groupIntervals(status, selectedGroup))
        .distinctBy { it.text("from_time") to it.text("to_time") }
    val apiActualStatus = listOf("actual_status", "current_status", "power_status", "status")
        .mapNotNull { status.text(it) }
        .firstOrNull { it.equals("ON", ignoreCase = true) || it.equals("OFF", ignoreCase = true) }
    val state = if (apiActualStatus != null) {
        evaluateElectricityState(apiActualStatus)
    } else {
        evaluateScheduledState(status, intervals, selectedGroup, now)
    }

    val incomplete = isIncomplete(status, selectedGroup)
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
                if (incomplete && status.scheduleDate() == now.toLocalDate()) strings.get(R.string.schedule_incomplete)
                else strings.get(R.string.schedule_missing_address)
            )
        }
    }
    result.add("date", status.text("date")?.takeIf { it.isNotBlank() }?.let { status.get("date").deepCopy() } ?: JsonNull.INSTANCE)
    result.add("intervals", JsonArray().apply { intervals.forEach { add(it.deepCopy()) } })
    return result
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
    val coversGroup = when (status.text("type")) {
        "DAILY_STATUS", "PLANNED_OUTAGE" -> true
        // The API marks a group it could not read from the schedule as UNKNOWN.
        "GROUP_SCHEDULE" -> groupSchedule(status, selectedGroup)
            ?.let { !it.text("status").equals("UNKNOWN", ignoreCase = true) && !isIncomplete(status, selectedGroup) }
            ?: false
        else -> false
    }
    return if (coversGroup) ElectricityState.ON else ElectricityState.UNKNOWN
}

private fun groupSchedule(status: JsonObject, group: String): JsonObject? =
    status.get("groups")?.takeIf { it.isJsonObject }?.asJsonObject
        ?.get(group)?.takeIf { it.isJsonObject }?.asJsonObject

/** The API could read only some hours of this group, so there may be more outages. */
private fun isIncomplete(status: JsonObject, group: String): Boolean =
    groupSchedule(status, group)?.text("incomplete").equals("true", ignoreCase = true)

/** Scheduled hours of a Naftogaz group and its outages that name no address. */
private fun groupIntervals(status: JsonObject, group: String): List<JsonObject> {
    val hours = hoursToIntervals(groupSchedule(status, group)?.array("outages").orEmpty())
    val wholeGroup = status.array("intervals").filter { it.isJsonObject }.map { it.asJsonObject }.filter { interval ->
        val naftogaz = interval.get("naftogaz")?.takeIf { it.isJsonObject }?.asJsonObject
        naftogaz != null && interval.array("addresses").isEmpty() && interval.array("entities").isEmpty() &&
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

private fun findAddressOutages(status: JsonObject?, selectedAddress: String, selectedGroup: String): List<JsonObject> {
    if (status == null || selectedAddress.isBlank()) return emptyList()
    val intervals = status.get("intervals")?.takeIf { it.isJsonArray }?.asJsonArray ?: return emptyList()
    val selectedStreet = selectedAddress
        .substringAfter(", ", selectedAddress)
        .substringBeforeLast(", буд.")
        .trim()
    val normalizedStreet = normalizeAddress(selectedStreet)
    val selectedBuilding = Regex("буд\\.?\\s*([^, ]+)", RegexOption.IGNORE_CASE)
        .find(selectedAddress)?.groupValues?.getOrNull(1)

    return intervals.mapNotNull { element ->
        if (!element.isJsonObject) return@mapNotNull null
        val interval = element.asJsonObject
        val targets = interval.get("addresses")?.takeIf { it.isJsonArray }?.asJsonArray
        val addressMatch = targets?.any { targetElement ->
            if (!targetElement.isJsonObject) return@any false
            val target = targetElement.asJsonObject
            val targetText = listOf("street", "name", "city", "settlement")
                .mapNotNull { key -> target.get(key)?.takeUnless { it.isJsonNull }?.asString }
                .joinToString(" ")
            val normalizedTarget = normalizeAddress(targetText)
            if (normalizedStreet.isBlank() || !normalizedTarget.contains(normalizedStreet)) return@any false
            val buildings = target.get("buildings")?.takeIf { it.isJsonArray }?.asJsonArray
                ?.mapNotNull { it.takeUnless { value -> value.isJsonNull }?.asString }
                .orEmpty()
            buildings.isEmpty() || selectedBuilding == null || buildings.any { it.equals(selectedBuilding, ignoreCase = true) }
        } ?: false

        val entityMatch = interval.get("entities")?.takeIf { it.isJsonArray }?.asJsonArray?.any { entityElement ->
            if (!entityElement.isJsonObject) return@any false
            val entity = entityElement.asJsonObject
            val name = entity.get("name")?.takeUnless { it.isJsonNull }?.asString.orEmpty()
            normalizeAddress(name).contains(normalizedStreet)
        } == true

        val groups = status.get("groups")?.takeIf { it.isJsonArray }?.asJsonArray
        val groupMatch = interval.get("address_scope")?.takeUnless { it.isJsonNull }?.asString == "GROUPS" &&
            groups?.any { it.isJsonPrimitive && it.asString == selectedGroup } == true
        if (addressMatch || entityMatch || groupMatch) interval else null
    }
}

internal enum class ScheduleChange { NONE, PUBLISHED, CHANGED }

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
    fun remainingHours(section: JsonObject): Set<Pair<Int, Int>> = section.array("intervals")
        .mapNotNull { if (it.isJsonObject) outageMinutes(it.asJsonObject) else null }
        .filter { date.isAfter(now.toLocalDate()) || it.second > minuteOf(now) }
        .toSet()

    val hours = remainingHours(new)
    return when {
        date.isBefore(now.toLocalDate()) || hours.isEmpty() -> ScheduleChange.NONE
        old?.scheduleDate() != date -> ScheduleChange.PUBLISHED
        remainingHours(old) == hours -> ScheduleChange.NONE
        else -> ScheduleChange.CHANGED
    }
}
