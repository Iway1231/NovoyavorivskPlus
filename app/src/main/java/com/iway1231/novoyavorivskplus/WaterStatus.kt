package com.iway1231.novoyavorivskplus

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Splits an address into words; "16/2А" and "50-річчя" stay whole, "2-А" equals "2А". */
private fun addressWords(value: String): List<String> =
    Regex("[\\p{L}\\p{N}]+(?:[/-][\\p{L}\\p{N}]+)*")
        .findAll(value.lowercase(Locale.ROOT))
        .map { it.value.replace(Regex("(?<=\\d)-(?=\\p{L})"), "") }
        .toList()

/**
 * Checks that the location appears in the address as whole words, so that
 * "буд. 1" does not match "буд. 10".
 */
internal fun isAddressInLocation(address: String, location: String): Boolean {
    val words = addressWords(location)
    return words.isNotEmpty() && addressWords(address).windowed(words.size).any { it == words }
}

/**
 * Operators spell street names differently: "А. Шептицького" and "Шептицького Андрея".
 * The same surname and building may be this address, so water must not be promised there.
 */
internal fun mayBeSameAddress(address: String, location: String): Boolean {
    val words = addressWords(address)
    val street = addressWords(location.substringBefore(", буд.")).lastOrNull { it.length >= 4 } ?: return false
    val building = addressWords(location.substringAfter(", буд.", "")).firstOrNull()
    return street in words && (building == null || building == words.last())
}

/** The places that a notice names; none means the whole community. */
internal fun noticeLocations(notice: JsonObject): List<String> =
    notice.get("locations")?.takeIf { it.isJsonArray }?.asJsonArray
        ?.mapNotNull { it.takeUnless { value -> value.isJsonNull }?.asString }
        .orEmpty()

/** All notices of the answer; older answers, also cached ones, are a single notice themselves. */
internal fun waterNotices(status: JsonObject): List<JsonObject> =
    status.get("notices")?.takeIf { it.isJsonArray }?.asJsonArray
        ?.mapNotNull { it.takeIf { value -> value.isJsonObject }?.asJsonObject }
        .orEmpty().ifEmpty { listOf(status) }

/** The card for an address that no notice names; the outages themselves are not shown as its own. */
private fun waterSectionElsewhere(strings: Strings, status: JsonObject, notices: List<JsonObject>, address: String, now: LocalDateTime): JsonObject {
    val locations = notices.flatMap(::noticeLocations).distinct()
    // An old notice means that the answer is old too.
    val isCurrent = notices.all { notice ->
        val day = runCatching { LocalDate.parse(notice.get("date").asString) }.getOrNull()
        day != null && !day.isBefore(now.toLocalDate())
    }
    val waterExpected = isCurrent && locations.none { mayBeSameAddress(address, it) }
    return JsonObject().apply {
        addProperty("id", "water")
        addProperty("label", strings.get(R.string.service_water))
        addProperty("status", if (waterExpected) "ON" else "UNKNOWN")
        addProperty("title", strings.get(if (waterExpected) R.string.water_expected else R.string.state_unconfirmed))
        addProperty("subtitle", strings.get(R.string.water_elsewhere, locations.joinToString(", ") { strings.displayAddress(it) }))
        add("date", com.google.gson.JsonNull.INSTANCE)
        add("intervals", JsonArray())
        status.get("source")?.let { add("source", it.deepCopy()) }
        status.get("channel")?.let { add("channel", it.deepCopy()) }
    }
}

/**
 * Builds the water card for the address. Outages in different places can overlap, so the API
 * lists all of them in "notices"; older answers, also cached ones, hold a single notice.
 */
internal fun waterSectionFromStatus(
    strings: Strings,
    status: JsonObject?,
    selectedAddress: String = "",
    now: LocalDateTime = LocalDateTime.now(KYIV_ZONE)
): JsonObject? {
    if (status == null) return null
    val notices = waterNotices(status)
    val sections = notices.filter { notice ->
        val locations = noticeLocations(notice)
        locations.isEmpty() || locations.any { isAddressInLocation(selectedAddress, it) }
    }.map { waterSectionFromNotice(strings, it, now) }
    return when {
        // The API puts the most relevant notice first, but a cached order may be out of date.
        sections.isNotEmpty() -> sections.firstOrNull { it.get("status").asString == "OFF" } ?: sections.first()
        // Without a chosen address there is nothing to compare the notices with.
        selectedAddress.isBlank() -> null
        else -> waterSectionElsewhere(strings, status, notices, selectedAddress, now)
    }
}

/** The time as "HH:mm", or with its date when the outage starts or ends on another day. */
private fun wholeOutageTime(notice: JsonObject, key: String, day: LocalDate?, time: String): String {
    val moment = notice.get(key)?.takeUnless { it.isJsonNull }?.asString
        ?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() } ?: return time
    // Midnight ends the day before, which the notice writes as 23:59.
    val date = if (key == "ends_at") moment.minusMinutes(1).toLocalDate() else moment.toLocalDate()
    return if (date == day) time else moment.format(DateTimeFormatter.ofPattern("dd.MM HH:mm"))
}

/** The card for a notice that concerns the address. */
private fun waterSectionFromNotice(strings: Strings, status: JsonObject, now: LocalDateTime): JsonObject {
    val locationValues = noticeLocations(status)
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
            // An outage over several days comes as a part for every day; tell its real start and end.
            val from = if (from == null) null else wholeOutageTime(status, "starts_at", day, from)
            val to = if (to == null) null else wholeOutageTime(status, "ends_at", day, to)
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
