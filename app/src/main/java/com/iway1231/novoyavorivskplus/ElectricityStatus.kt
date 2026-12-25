package com.iway1231.novoyavorivskplus

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import java.time.LocalDate
import java.time.LocalDateTime

private const val LOE_PREFIX = "loe:"
internal const val INCOMPLETE_SCHEDULE_NOTE = "Графік прочитано не повністю, можливі ще відключення"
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

private fun JsonObject.scheduleDate(): LocalDate? =
    text("date")?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

private fun minuteOf(now: LocalDateTime): Int = now.hour * 60 + now.minute

/** Start and end minutes of an outage, or null for anything else. */
private fun outageMinutes(interval: JsonObject): Pair<Int, Int>? {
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
    if (status == null) {
        result.addProperty("status", "UNKNOWN")
        result.addProperty("title", "Не вдалося перевірити відключення")
        result.addProperty("subtitle", "Адресні дані тимчасово недоступні")
        return result
    }

    val scheduled = if (selectedGroup.startsWith(LOE_PREFIX)) {
        loeScheduleIntervals(groupSection, status, selectedGroup)
    } else {
        groupIntervals(status, selectedGroup)
    }
    val intervals = (findAddressOutages(status, selectedAddress, selectedGroup) + scheduled)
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
            result.addProperty("title", "Зараз є відключення")
            result.addProperty("subtitle", "Для вибраної адреси зараз триває відключення")
        }
        ElectricityState.ON -> {
            val next = intervals.filter { (outageMinutes(it)?.first ?: -1) > minuteOf(now) }
                .minByOrNull { outageMinutes(it)!!.first }
            result.addProperty("has_outage", false)
            result.addProperty("title", "Світло має бути")
            result.addProperty(
                "subtitle",
                if (next != null) "Наступне відключення: ${next.text("from_time")}–${next.text("to_time")}"
                else "За графіком відключень не заплановано до кінця доби"
            )
        }
        ElectricityState.UNKNOWN -> {
            result.add("has_outage", JsonNull.INSTANCE)
            result.addProperty("title", "Поточний стан не підтверджено")
            result.addProperty(
                "subtitle",
                if (incomplete && status.scheduleDate() == now.toLocalDate()) INCOMPLETE_SCHEDULE_NOTE
                else "Немає актуального графіка для цієї адреси"
            )
        }
    }
    result.add("date", status.text("date")?.takeIf { it.isNotBlank() }?.let { status.get("date").deepCopy() } ?: JsonNull.INSTANCE)
    result.add("intervals", JsonArray().apply { intervals.forEach { add(it.deepCopy()) } })
    return result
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
    // The general status is published by Naftogaz and does not cover LOE groups.
    if (selectedGroup.startsWith(LOE_PREFIX)) return ElectricityState.UNKNOWN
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
        addProperty("to_time", match.groupValues[2])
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

/** Converts the current LOE schedule shapes into the interval shape used by WeeklySchedule. */
private fun loeScheduleIntervals(section: JsonObject, status: JsonObject?, selectedGroup: String): List<JsonObject> {
    if (!selectedGroup.startsWith("loe:")) return emptyList()
    val raw = section.get("outages")?.takeIf { it.isJsonArray }?.asJsonArray?.toList()
        ?: status?.get("groups")?.takeIf { it.isJsonObject }
            ?.asJsonObject?.get(selectedGroup.removePrefix("loe:"))
            ?.takeIf { it.isJsonObject }?.asJsonObject
            ?.get("outages")?.takeIf { it.isJsonArray }?.asJsonArray?.toList()
        ?: emptyList()
    return hoursToIntervals(raw)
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
