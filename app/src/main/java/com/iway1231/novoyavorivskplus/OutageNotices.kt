package com.iway1231.novoyavorivskplus

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private val CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
private val DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM")
private const val LATIN_LOOKALIKES = "ABCEHIKMOPTX"
private const val CYRILLIC_LOOKALIKES = "АВСЕНІКМОРТХ"

/** POSSIBLE means that the operator did not say it clearly enough to call this address switched off. */
internal enum class NoticeMatch { NONE, POSSIBLE, CERTAIN }

/** An accident, switching or repair works that the operator announced apart from the schedule. */
internal data class OutageNotice(
    val id: String,
    val kind: String,
    /** A phrase of the operator, always in Ukrainian. */
    val reason: String?,
    val start: LocalDateTime,
    /** Only a guess of the API unless [endKnown]. */
    val end: LocalDateTime,
    val endKnown: Boolean,
    val endEstimated: Boolean,
    val restoredAt: LocalDateTime?,
    val match: NoticeMatch
) {
    fun isOngoing(now: LocalDateTime): Boolean = !now.isBefore(start) && now.isBefore(end)
    fun isOver(now: LocalDateTime): Boolean = restoredAt != null || !now.isBefore(end)

    /** Nobody said when the power would be back, nor that it is back. */
    fun mayStillLast(now: LocalDateTime): Boolean = !endKnown && restoredAt == null && !now.isBefore(end)
}

private fun JsonObject.text(key: String): String? =
    get(key)?.takeIf { it.isJsonPrimitive }?.asString

private fun JsonObject.array(key: String): List<JsonElement> =
    get(key)?.takeIf { it.isJsonArray }?.asJsonArray?.toList().orEmpty()

private fun JsonObject.objects(key: String): List<JsonObject> =
    array(key).mapNotNull { if (it.isJsonObject) it.asJsonObject else null }

private fun JsonObject.flag(key: String): Boolean = text(key).toBoolean()

private fun JsonObject.kyivTime(key: String): LocalDateTime? = text(key)?.let {
    runCatching { OffsetDateTime.parse(it).atZoneSameInstant(KYIV_ZONE).toLocalDateTime() }.getOrNull()
}

/** The notices of an electricity section that concern, or may concern, the saved address. */
internal fun outageNotices(section: JsonObject?, address: String, group: String): List<OutageNotice> {
    if (section == null || group.startsWith(LOE_PREFIX)) return emptyList()
    return section.objects("notices").mapNotNull { notice ->
        val match = noticeMatch(notice, address, group)
        if (match == NoticeMatch.NONE) return@mapNotNull null
        OutageNotice(
            id = notice.text("id") ?: return@mapNotNull null,
            kind = notice.text("kind").orEmpty(),
            reason = notice.text("reason")?.takeIf { it.isNotBlank() },
            start = notice.kyivTime("start") ?: return@mapNotNull null,
            end = notice.kyivTime("end") ?: return@mapNotNull null,
            endKnown = notice.flag("end_known"),
            endEstimated = notice.flag("end_estimated"),
            restoredAt = notice.kyivTime("restored_at"),
            match = match
        )
    }.sortedBy { it.start }
}

private fun noticeMatch(notice: JsonObject, address: String, group: String): NoticeMatch = when (notice.text("scope")) {
    "GROUPS" -> when {
        isExcepted(notice, address, group) -> NoticeMatch.NONE
        notice.array("groups").any { it.isJsonPrimitive && it.asString == group } -> NoticeMatch.CERTAIN
        else -> NoticeMatch.NONE
    }
    "PLACES" -> if (isExcepted(notice, address, group)) NoticeMatch.NONE else placeMatch(notice, address, group)
    "UNKNOWN" -> NoticeMatch.POSSIBLE
    else -> NoticeMatch.NONE
}

internal fun isExcepted(outage: JsonObject, address: String, group: String): Boolean =
    outage.objects("except_entities").any { isEntity(it, address, group) }

/** Compares the saved address with the "addresses" and "entities" of a notice or of an interval of the status. */
internal fun placeMatch(outage: JsonObject, address: String, group: String): NoticeMatch {
    if (address.isBlank()) return NoticeMatch.NONE
    val entities = outage.objects("entities")
    if (entities.any { isEntity(it, address, group) }) return NoticeMatch.CERTAIN
    val matches = outage.objects("addresses").map { streetMatch(it, address, group) }
    // A street of a village is saved without the village, so only its group tells that it may be there.
    val mayBeInVillage = entities.any { it.text("type") == "settlement" && it.text("group") == group } &&
        !address.contains(BUILDING_MARK)
    return matches.maxOrNull()?.takeIf { it != NoticeMatch.NONE }
        ?: if (mayBeInVillage) NoticeMatch.POSSIBLE else NoticeMatch.NONE
}

private fun isEntity(entity: JsonObject, address: String, group: String): Boolean {
    val name = normalizeAddress(entity.text("name").orEmpty())
    return name.isNotEmpty() && name == normalizeAddress(address) && (entity.text("group") ?: group) == group
}

private const val BUILDING_MARK = ", буд."

private fun streetMatch(target: JsonObject, address: String, group: String): NoticeMatch {
    val locality = target.text("locality")
    if (locality != null) {
        // The whole village is saved, and the notice names only some of its streets.
        if (normalizeAddress(address) == normalizeAddress(locality)) return NoticeMatch.POSSIBLE
        if (target.text("group") != group) return NoticeMatch.NONE
    }
    val street = address.substringBeforeLast(BUILDING_MARK).substringAfterLast(", ")
    if (!isSameStreet(target.text("street") ?: target.text("name").orEmpty(), street)) return NoticeMatch.NONE
    val buildings = target.array("buildings").mapNotNull { if (it.isJsonPrimitive) buildingKey(it.asString) else null }
    val building = buildingKey(address.substringAfterLast(BUILDING_MARK, ""))
    return when {
        buildings.isEmpty() || building in buildings -> NoticeMatch.CERTAIN
        building.isEmpty() -> NoticeMatch.POSSIBLE
        else -> NoticeMatch.NONE
    }
}

/** Streets are written as "Т. Шевченка", "Тараса Шевченка" or "Шевченка". */
internal fun isSameStreet(first: String, second: String): Boolean {
    val left = streetWords(first)
    val right = streetWords(second)
    if (left.isEmpty() || right.isEmpty() || left.last() != right.last()) return false
    return left.size == 1 || right.size == 1 || left.first().first() == right.first().first()
}

private fun streetWords(value: String): List<String> =
    normalizeAddress(value).split(" ").filter { it.isNotEmpty() && it != "вул" && it != "вулиця" }

/** "9-А", "9а" and "9A" with a Latin letter are the same building. */
private fun buildingKey(value: String): String = value.uppercase(Locale.ROOT)
    .replace(Regex("\\s+"), "")
    .replace(Regex("(?<=\\d)-(?=\\p{L})"), "")
    .map { letter -> LATIN_LOOKALIKES.indexOf(letter).let { if (it < 0) letter else CYRILLIC_LOOKALIKES[it] } }
    .joinToString("")

/** The hours of a certain notice on [day], in the shape of the schedule, or null if it is on other days. */
internal fun OutageNotice.intervalOn(day: LocalDate): JsonObject? {
    if (match != NoticeMatch.CERTAIN || day.isBefore(start.toLocalDate()) || day.isAfter(end.toLocalDate())) return null
    val from = if (start.toLocalDate() == day) start.format(CLOCK) else "00:00"
    val to = if (end.toLocalDate() == day) end.format(CLOCK) else "24:00"
    if (from >= to) return null
    return JsonObject().apply {
        addProperty("from_time", from)
        addProperty("to_time", to)
        addProperty("status", "OFF")
        addProperty("notice_id", id)
        addProperty("end_known", endKnown)
    }
}

internal fun OutageNotice.title(strings: Strings): String = strings.get(
    when (kind) {
        "repair" -> R.string.notice_repair
        "switching" -> R.string.notice_switching
        else -> R.string.notice_emergency
    }
)

/** When the outage is, with the date unless it is today. */
internal fun OutageNotice.hours(strings: Strings, today: LocalDate): String {
    fun moment(value: LocalDateTime, sameDay: LocalDate) =
        if (value.toLocalDate() == sameDay) value.format(CLOCK) else "${value.format(DAY)}, ${value.format(CLOCK)}"
    val from = moment(start, today)
    restoredAt?.let { return strings.get(R.string.notice_restored_at, moment(it, today)) }
    if (!endKnown) return strings.get(R.string.notice_end_unknown, from)
    val to = moment(end, start.toLocalDate())
    return if (endEstimated) strings.get(R.string.notice_hours_estimated, from, to) else "$from–$to"
}

internal data class NoticeText(val title: String, val hours: String, val reason: String?, val isPossible: Boolean, val isOngoing: Boolean, val isOver: Boolean)

/** Keeps the ready texts in the card, next to the state that they explain. */
internal fun noticeTexts(strings: Strings, notices: List<OutageNotice>, now: LocalDateTime): JsonArray = JsonArray().apply {
    notices.forEach { notice ->
        add(JsonObject().apply {
            addProperty("title", notice.title(strings))
            addProperty("hours", notice.hours(strings, now.toLocalDate()))
            notice.reason?.let { addProperty("reason", it) }
            addProperty("possible", notice.match == NoticeMatch.POSSIBLE)
            addProperty("ongoing", notice.isOngoing(now) && !notice.isOver(now))
            addProperty("over", notice.isOver(now))
        })
    }
}

internal fun cardNotices(card: JsonObject?): List<NoticeText> = card?.objects("notice_texts").orEmpty().map {
    NoticeText(it.text("title").orEmpty(), it.text("hours").orEmpty(), it.text("reason"), it.flag("possible"), it.flag("ongoing"), it.flag("over"))
}

/** "Schedule changed at 14:05", with the reason if the post gave one. */
internal fun scheduleChangeText(strings: Strings, status: JsonObject, now: LocalDateTime): String? {
    val change = status.get("change")?.takeIf { it.isJsonObject }?.asJsonObject ?: return null
    val at = change.kyivTime("published_at")?.takeIf { it.toLocalDate() == now.toLocalDate() }
    val title = when {
        change.flag("cancelled") -> if (at != null) strings.get(R.string.schedule_cancelled_at, at.format(CLOCK)) else strings.get(R.string.schedule_cancelled_title)
        at != null -> strings.get(R.string.schedule_changed_at, at.format(CLOCK))
        else -> strings.get(R.string.schedule_changed_short)
    }
    return listOfNotNull(title, changeReason(status)).joinToString(". ")
}

internal fun changeReason(status: JsonObject?): String? =
    status?.get("change")?.takeIf { it.isJsonObject }?.asJsonObject?.text("reason")?.takeIf { it.isNotBlank() }

/** A notification about one notice, for all saved places it concerns. */
internal data class NoticeNews(val notice: OutageNotice, val places: List<String>, val isRestored: Boolean) {
    /** Remembered on the phone, so that each notice is announced once and its end once more. */
    val key: String get() = if (isRestored) restoredKey(notice.id) else notice.id
}

private fun restoredKey(id: String) = "$id#restored"

/**
 * What to announce now. An outage that is already over when the phone first sees it is
 * not news, and its end matters only to those who were told about its start.
 */
internal fun noticeNews(found: List<Pair<String, List<OutageNotice>>>, announced: Collection<String>, now: LocalDateTime): List<NoticeNews> =
    found.flatMap { (place, notices) -> notices.map { it to place } }
        .groupBy { it.first.id }
        .mapNotNull { (id, matches) ->
            // An address that is surely switched off should not be told "maybe".
            val best = matches.maxOf { it.first.match }
            val notice = matches.first { it.first.match == best }.first
            val places = matches.filter { it.first.match == best }.map { it.second }.distinct()
            when {
                notice.restoredAt != null ->
                    NoticeNews(notice, places, isRestored = true).takeIf { id in announced && it.key !in announced }
                notice.isOver(now) || id in announced -> null
                else -> NoticeNews(notice, places, isRestored = false)
            }
        }
