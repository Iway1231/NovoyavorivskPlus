package com.iway1231.novoyavorivskplus

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Splits an address into words; "16/2А" and "50-річчя" stay whole. */
private fun addressWords(value: String): List<String> =
    Regex("[\\p{L}\\p{N}]+(?:[/-][\\p{L}\\p{N}]+)*")
        .findAll(value.lowercase(Locale.ROOT))
        .map { it.value }
        .toList()

/**
 * Checks that the location appears in the address as whole words, so that
 * "буд. 1" does not match "буд. 10".
 */
internal fun isAddressInLocation(address: String, location: String): Boolean {
    val words = addressWords(location)
    return words.isNotEmpty() && addressWords(address).windowed(words.size).any { it == words }
}

internal fun waterSectionFromStatus(
    strings: Strings,
    status: JsonObject?,
    selectedAddress: String = "",
    now: LocalDateTime = LocalDateTime.now(ZoneId.of("Europe/Kyiv"))
): JsonObject? {
    if (status == null) return null
    val locationValues = status.get("locations")?.takeIf { it.isJsonArray }?.asJsonArray
        ?.mapNotNull { it.takeUnless { value -> value.isJsonNull }?.asString }
        .orEmpty()
    if (locationValues.isNotEmpty() && locationValues.none { isAddressInLocation(selectedAddress, it) }) return null
    val date = status.get("date")?.takeUnless { it.isJsonNull }?.asString
    val from = status.get("from_time")?.takeUnless { it.isJsonNull }?.asString
    val to = status.get("to_time")?.takeUnless { it.isJsonNull }?.asString
    val message = status.get("message")?.takeUnless { it.isJsonNull }?.asString?.let(strings::apiText)
        ?: strings.get(R.string.water_outage)
    val locations = locationValues.joinToString(", ") { strings.displayAddress(it) }
    val type = status.get("type")?.takeUnless { it.isJsonNull }?.asString.orEmpty()
    val explicitHasOutage = status.get("has_outage")?.takeUnless { it.isJsonNull }?.asBoolean
    val start = intervalMinuteValue(from)
    val end = intervalMinuteValue(to)
    val day = date?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    val isToday = day == now.toLocalDate()
    val isOutageNotice = type.equals("WATER_OUTAGE", ignoreCase = true)
    val minuteNow = now.hour * 60 + now.minute
    // Without both times only the API knows whether the outage is going on.
    val timesAreKnown = start != null && end != null
    val active = isToday && isOutageNotice && (timesAreKnown || explicitHasOutage == true) &&
        minuteNow in (start ?: 0) until (end ?: (24 * 60))
    // The answer may come from the cache, so "no outage" holds only until the outage starts.
    val isAhead = day != null && (day.isAfter(now.toLocalDate()) || (isToday && start != null && minuteNow < start))
    val resolvedStatus = when {
        active -> "OFF"
        explicitHasOutage == false && (!isOutageNotice || isAhead) -> "ON"
        else -> "UNKNOWN"
    }
    return JsonObject().apply {
        addProperty("id", "water")
        addProperty("label", strings.get(R.string.service_water))
        addProperty("status", resolvedStatus)
        // No notice of an outage is a promise, not a measured state.
        addProperty("title", if (resolvedStatus == "ON") strings.get(R.string.water_expected) else message)
        addProperty("subtitle", if (resolvedStatus == "ON" && !isOutageNotice) message else buildString {
            if (resolvedStatus == "ON") {
                append(
                    if (day != null && !isToday) strings.get(R.string.water_planned_on, day.format(DateTimeFormatter.ofPattern("dd.MM")))
                    else strings.get(R.string.water_planned)
                )
                if (locations.isNotBlank()) append(": ")
            }
            if (locations.isNotBlank()) append(locations)
            val time = when {
                from != null && to != null -> strings.get(R.string.water_time, from, to)
                to != null -> strings.get(R.string.water_until, to)
                from != null -> strings.get(R.string.water_from, from)
                active -> strings.get(R.string.water_end_unknown)
                else -> null
            }
            if (time != null) {
                if (isNotEmpty()) append(" • ")
                append(time)
            }
            if (isEmpty()) append(strings.get(R.string.state_unconfirmed))
        })
        if (date == null) add("date", com.google.gson.JsonNull.INSTANCE) else addProperty("date", date)
        add("intervals", JsonArray().apply {
            if (start != null && end != null && end > start) {
                add(JsonObject().apply {
                    addProperty("from_time", from)
                    addProperty("to_time", to)
                    addProperty("status", "OFF")
                })
            }
        })
        status.get("source")?.let { add("source", it.deepCopy()) }
        status.get("channel")?.let { add("channel", it.deepCopy()) }
        status.get("confidence")?.let { add("confidence", it.deepCopy()) }
        status.get("locations")?.let { add("locations", it.deepCopy()) }
        status.get("has_outage")?.let { add("has_outage", it.deepCopy()) }
    }
}

internal fun mergeWaterSection(strings: Strings, home: JsonObject, waterStatus: JsonObject?, selectedAddress: String = ""): JsonObject {
    val water = waterSectionFromStatus(strings, waterStatus, selectedAddress)
    val sections = home.getAsJsonArray("sections") ?: JsonArray().also { home.add("sections", it) }
    val index = sections.indexOfFirst { it.isJsonObject && it.asJsonObject.get("id")?.asString == "water" }
    if (water == null) {
        if (index >= 0) sections.remove(index)
    } else if (index >= 0) sections[index] = water else sections.add(water)
    return home
}
