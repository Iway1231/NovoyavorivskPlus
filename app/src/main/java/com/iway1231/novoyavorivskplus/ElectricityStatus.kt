package com.iway1231.novoyavorivskplus

import com.google.gson.JsonObject

/**
 * Evaluates the current state from the API intervals without changing the
 * schedule that is shown to the user. A planned interval is active only on
 * its date and in the half-open range [from, to).
 */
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
