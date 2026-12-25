package com.iway1231.novoyavorivskplus

import android.content.SharedPreferences
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.iway1231.novoyavorivskplus.api.PowerApi

internal const val LOE_PREFIX = "loe:"

internal data class SavedLocation(val groupId: String, val address: String, val nickname: String = address, val groupLabel: String = groupId) {
    val isLoe: Boolean get() = groupId.startsWith(LOE_PREFIX)
}

internal data class LoeAddress(val city: String, val street: String, val building: String)

internal fun loeAddressText(city: String, street: String, building: String): String = "$city, $street, буд. $building"

/** Splits an address saved by [loeAddressText] into the parts the API asks for. */
internal fun parseLoeAddress(address: String): LoeAddress? {
    val city = address.substringBefore(", ", "").trim()
    val rest = address.substringAfter(", ", "")
    val street = rest.substringBeforeLast(", буд. ", "").trim()
    val building = rest.substringAfterLast(", буд. ", "").trim()
    return LoeAddress(city, street, building).takeIf { city.isNotEmpty() && street.isNotEmpty() && building.isNotEmpty() }
}

/**
 * Naftogaz publishes one answer per group, while Lvivoblenergo can switch off a
 * single address, so each of its addresses has an answer of its own.
 */
internal fun homeCacheId(groupId: String, address: String): String =
    if (groupId.startsWith(LOE_PREFIX)) "loe_$address" else "naftogaz_" + groupId.replace(".", "_")

internal suspend fun PowerApi.getHomeFor(groupId: String, address: String): JsonObject {
    if (!groupId.startsWith(LOE_PREFIX)) return getMobileHome(operator = "naftogaz", group = groupId)
    val parts = parseLoeAddress(address)
    return getMobileHome(operator = "loe", group = null, city = parts?.city, street = parts?.street, building = parts?.building)
}

internal fun loadSavedLocations(preferences: SharedPreferences): List<SavedLocation> {
    val parsed = decodeLocations(preferences.getString("saved_locations", "").orEmpty())
    // An empty list means that the last address was removed, so the old one must not come back.
    if (parsed.isNotEmpty() || preferences.contains("saved_locations")) return parsed
    val oldAddress = preferences.getString("selected_address", "").orEmpty()
    val oldGroup = preferences.getString("naftogaz_group", "").orEmpty()
    return if (oldAddress.isNotBlank() && oldGroup.isNotBlank()) listOf(SavedLocation(oldGroup, oldAddress, oldAddress, oldGroup)) else emptyList()
}

internal fun saveLocations(preferences: SharedPreferences, locations: List<SavedLocation>) {
    preferences.edit().putString("saved_locations", encodeLocations(locations)).apply()
}

internal fun encodeLocations(locations: List<SavedLocation>): String =
    locations.joinToString("||") { "${it.groupId}::${escapeSeparators(it.address)}::${escapeSeparators(it.nickname)}" }

/** Also reads the entries of versions up to 1.0.3, which were saved without escaping. */
internal fun decodeLocations(stored: String): List<SavedLocation> = stored.split("||").mapNotNull { item ->
    val parts = item.split("::", limit = 4)
    if (parts.size < 2 || parts[0].isBlank() || parts[1].isBlank()) return@mapNotNull null
    val address = unescapeSeparators(parts[1])
    SavedLocation(
        groupId = parts[0],
        address = address,
        nickname = unescapeSeparators(parts.getOrNull(2).orEmpty()).ifBlank { address },
        groupLabel = parts.getOrNull(3).orEmpty().ifBlank { parts[0] }
    )
}

// A name typed by the user may hold the characters that separate the saved entries.
private fun escapeSeparators(value: String): String =
    value.replace("%", "%25").replace(":", "%3A").replace("|", "%7C")

private fun unescapeSeparators(value: String): String =
    value.replace("%7C", "|").replace("%3A", ":").replace("%25", "%")

/** Adds an address, or moves it to the end with the name it already has. */
internal fun List<SavedLocation>.withAddress(groupId: String, address: String, groupLabel: String): List<SavedLocation> {
    val nickname = firstOrNull { it.address == address }?.nickname ?: address
    return filterNot { it.address == address } + SavedLocation(groupId, address, nickname, groupLabel)
}

internal fun cachedJson(preferences: SharedPreferences, key: String): JsonObject? =
    runCatching { preferences.getString(key, null)?.let { JsonParser.parseString(it).asJsonObject } }.getOrNull()

internal fun electricitySection(home: JsonObject?): JsonObject? =
    home?.getAsJsonArray("sections")?.firstOrNull {
        it.isJsonObject && it.asJsonObject.get("id")?.asString == "electricity"
    }?.asJsonObject
