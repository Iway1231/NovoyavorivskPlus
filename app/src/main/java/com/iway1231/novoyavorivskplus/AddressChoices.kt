package com.iway1231.novoyavorivskplus

import com.google.gson.JsonObject
import java.util.Locale

internal val buildingComparator = compareBy<String> { value ->
    value.trim().takeWhile { it.isDigit() }.toIntOrNull() ?: Int.MAX_VALUE
}.thenBy { it.trim().lowercase(Locale.ROOT) }

/**
 * A settlement, or a street with its buildings, that can be added as an address. The operator
 * lists some places in several groups; then only the user knows which one is right.
 */
internal data class AddressChoice(
    val groupIds: List<String>,
    val label: String,
    val buildings: List<String>,
    val buildingGroups: Map<String, List<String>> = emptyMap()
) {
    fun groupsOf(building: String): List<String> = buildingGroups[building] ?: groupIds
}

/** The Naftogaz addresses of all groups, one choice for each street or settlement. */
internal fun addressChoices(groups: List<JsonObject>): List<AddressChoice> =
    groups.flatMap { group ->
        val groupId = group.get("id")?.takeUnless { it.isJsonNull }?.asString ?: return@flatMap emptyList()
        val addresses = group.getAsJsonArray("addresses")
        if (addresses == null || addresses.size() == 0) {
            // Some Naftogaz groups are published only by settlement and do
            // not have street/building addresses. Keep those settlements in
            // the picker so their group and schedule can still be shown.
            val places = sequenceOf("settlements", "cities", "locations", "places")
                .flatMap { key ->
                    val value = group.get(key)?.takeIf { it.isJsonArray }?.asJsonArray
                    (value?.asSequence() ?: emptySequence()).mapNotNull { item ->
                        when {
                            item.isJsonPrimitive -> item.asString
                            item.isJsonObject -> item.asJsonObject.get("name")?.takeUnless { it.isJsonNull }?.asString
                                ?: item.asJsonObject.get("city")?.takeUnless { it.isJsonNull }?.asString
                                ?: item.asJsonObject.get("settlement")?.takeUnless { it.isJsonNull }?.asString
                            else -> null
                        }
                    }
                }.toList().ifEmpty {
                    listOfNotNull(
                        group.get("settlement")?.takeUnless { it.isJsonNull }?.asString,
                        group.get("city")?.takeUnless { it.isJsonNull }?.asString
                    )
                }.map { place -> AddressChoice(groupIds = listOf(groupId), label = place.trim(), buildings = emptyList()) }
            places
        } else addresses.mapNotNull { element ->
            if (!element.isJsonObject) return@mapNotNull null
            val address = element.asJsonObject
            val rawName = address.get("name")?.takeUnless { it.isJsonNull }?.asString.orEmpty()
            if (rawName.isBlank()) return@mapNotNull null
            val type = address.get("type")?.takeUnless { it.isJsonNull }?.asString.orEmpty()
            val isSettlement = type.equals("settlement", ignoreCase = true)
            val place = if (isSettlement) rawName else address.get("city")?.takeUnless { it.isJsonNull }?.asString
                ?: address.get("settlement")?.takeUnless { it.isJsonNull }?.asString
                ?: "Новояворівськ"
            val name = if (isSettlement) "" else rawName
            val buildings = address.get("buildings")?.takeUnless { it.isJsonNull }
                ?.takeIf { it.isJsonArray }?.asJsonArray
                ?.mapNotNull { it.takeUnless { value -> value.isJsonNull }?.asString }.orEmpty()
            AddressChoice(
                groupIds = listOf(groupId),
                label = listOf(place, name).filter { it.isNotBlank() }.distinct().joinToString(", "),
                buildings = buildings,
                buildingGroups = buildings.associateWith { listOf(groupId) }
            )
        }
    }.groupBy { it.label }
        .map { (label, sameAddress) ->
            AddressChoice(
                groupIds = sameAddress.filter { it.buildings.isEmpty() }.flatMap { it.groupIds }.distinct()
                    .ifEmpty { sameAddress.flatMap { it.groupIds }.distinct() },
                label = label,
                buildings = sameAddress.flatMap { it.buildings }.distinct().sortedWith(buildingComparator),
                buildingGroups = sameAddress.flatMap { it.buildingGroups.entries }
                    .groupBy({ it.key }, { it.value }).mapValues { (_, groups) -> groups.flatten().distinct() }
            )
        }
        .sortedBy { it.label.lowercase() }
