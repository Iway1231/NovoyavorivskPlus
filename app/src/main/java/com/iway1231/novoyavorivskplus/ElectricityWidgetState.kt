package com.iway1231.novoyavorivskplus

import com.google.gson.JsonObject
import java.time.LocalDate
import java.time.LocalDateTime

/** What the hours ahead allow the widget to say, next to the state itself. */
internal sealed interface WidgetForecast {
    /** Power is due back at [minute]; it may stay off longer unless [isFinal]. */
    data class OffUntil(val minute: Int, val isFinal: Boolean) : WidgetForecast
    /** Lvivoblenergo reports an outage without saying when it ends. */
    data object OffWithoutEnd : WidgetForecast
    data class NextOutage(val from: Int, val to: Int, val isTomorrow: Boolean = false) : WidgetForecast
    data object NoMoreToday : WidgetForecast
    data object Incomplete : WidgetForecast
    data object NoSchedule : WidgetForecast
}

internal data class WidgetState(
    val state: ElectricityState,
    val forecast: WidgetForecast,
    /** When the text stops being true without any new data. */
    val validUntil: LocalDateTime
)

private const val DAY_MINUTES = 24 * 60

/** Outages that overlap or follow each other are one outage for the reader. */
internal fun mergedOutages(card: JsonObject): List<Pair<Int, Int>> {
    val hours = card.get("intervals")?.takeIf { it.isJsonArray }?.asJsonArray
        ?.mapNotNull { if (it.isJsonObject) outageMinutes(it.asJsonObject) else null }
        .orEmpty().sortedBy { it.first }
    val merged = mutableListOf<Pair<Int, Int>>()
    hours.forEach { (from, to) ->
        val last = merged.lastOrNull()
        if (last != null && from <= last.second) merged[merged.lastIndex] = last.first to maxOf(last.second, to)
        else merged += from to to
    }
    return merged
}

/** Works out the widget from the card made by [addressSpecificElectricity] for the same [now]. */
internal fun widgetState(card: JsonObject?, now: LocalDateTime): WidgetState {
    val today = now.toLocalDate()
    val midnight = today.plusDays(1).atStartOfDay()
    if (card == null) return WidgetState(ElectricityState.UNKNOWN, WidgetForecast.NoSchedule, midnight)

    val state = evaluateElectricityState(card.get("status")?.takeIf { it.isJsonPrimitive }?.asString)
    val incomplete = card.get("incomplete")?.takeIf { it.isJsonPrimitive }?.asBoolean == true
    val date: LocalDate? = card.scheduleDate()
    val outages = mergedOutages(card)
    val minute = now.hour * 60 + now.minute
    val current = if (date == today) outages.firstOrNull { minute in it.first until it.second } else null
    val next = if (date == today) outages.firstOrNull { it.first > minute } else null

    val forecast = when {
        // The next day's schedule may go on with an outage that lasts until midnight.
        state == ElectricityState.OFF && current != null ->
            WidgetForecast.OffUntil(current.second, isFinal = !incomplete && current.second < DAY_MINUTES)
        state == ElectricityState.OFF -> WidgetForecast.OffWithoutEnd
        next != null -> WidgetForecast.NextOutage(next.first, next.second)
        state == ElectricityState.ON -> WidgetForecast.NoMoreToday
        date == today.plusDays(1) && outages.isNotEmpty() ->
            outages.first().let { WidgetForecast.NextOutage(it.first, it.second, isTomorrow = true) }
        date == today && incomplete -> WidgetForecast.Incomplete
        else -> WidgetForecast.NoSchedule
    }
    val change = listOfNotNull(current?.second, next?.first).minOrNull()
    return WidgetState(state, forecast, change?.let { today.atStartOfDay().plusMinutes(it.toLong()) } ?: midnight)
}

internal fun minuteText(minute: Int): String = "%02d:%02d".format(minute / 60 % 24, minute % 60)
