package com.iway1231.novoyavorivskplus

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.time.LocalDate
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The change between two cards, when only the older one is known. */
internal fun scheduleChange(old: JsonObject?, new: JsonObject, now: LocalDateTime): ScheduleChange? =
    scheduleNews("Дім", new, old?.takeIf { it.scheduleDate() == new.scheduleDate() }?.let(::scheduleHours), now)?.change

class ScheduleNewsTest {
    private val today = LocalDate.of(2026, 12, 24)
    private val tomorrow = today.plusDays(1)
    private val home = SavedLocation("2.1", "Зелена", "Дім")

    private fun at(hour: Int, minute: Int = 0) = LocalDateTime.of(2026, 12, 24, hour, minute)
    private fun h(from: Int, to: Int) = from * 60 to to * 60

    private fun card(vararg hours: String, date: LocalDate = today, whole: Boolean = true): JsonObject {
        val intervals = hours.joinToString(",") {
            val (from, to) = it.split("-")
            """{"from_time":"$from","to_time":"$to","status":"OFF"}"""
        }
        return JsonParser.parseString("""{"date":"$date","has_schedule":$whole,"intervals":[$intervals]}""").asJsonObject
    }

    private fun news(old: JsonObject?, new: JsonObject, now: LocalDateTime = at(12)) = scheduleNews("Дім", new, old?.let(::scheduleHours), now)
    private fun text(news: ScheduleNews?, reason: String? = null, strings: Strings = ukrainian) = scheduleNewsText(strings, listOf(news!!), reason, today)

    @Test fun addedHoursAreNamed() {
        val news = news(card("14:00-18:00"), card("14:00-20:00", "22:00-24:00"))
        assertEquals(listOf(h(18, 20), h(22, 24)), news?.added)
        assertEquals("Увага: графік змінився" to "Дім: 14:00–20:00, 22:00–00:00\nДодано: 18:00–20:00, 22:00–00:00\nЗа командою НЕК", text(news, "За командою НЕК"))
        // Without outages before, everything is new.
        assertEquals(listOf(h(18, 20)), news(card(), card("18:00-20:00"))?.added)
    }

    @Test fun movedHoursAreBothAddedAndRemoved() {
        assertEquals("Дім: 16:00–20:00\nДодано: 18:00–20:00\nПрибрано: 14:00–16:00", text(news(card("14:00-18:00"), card("16:00-20:00"))).second)
        // The hole in the middle of an outage.
        assertEquals("Дім: 14:00–15:00, 16:00–18:00\nПрибрано: 15:00–16:00", text(news(card("14:00-18:00"), card("14:00-15:00", "16:00-18:00"))).second)
    }

    @Test fun onlyHoursAheadAreNamed() {
        // At 13:00 the outage of 10:00-12:00 was over, and now it goes on until 16:00.
        assertEquals(listOf(h(12, 16)), news(card("10:00-12:00"), card("10:00-16:00"), at(13))?.added)
        assertNull(news(card("08:00-10:00"), card("06:00-11:00"), at(12)))
        assertNull(news(card("14:00-16:00", "16:00-18:00"), card("14:00-18:00")))
    }

    @Test fun hoursThatCouldNotBeReadAreNotCalledRemoved() {
        val news = news(card("14:00-18:00", "20:00-22:00"), card("14:00-18:00", whole = false))
        assertEquals(emptyList<Pair<Int, Int>>(), news?.removed)
        assertNull(news(card("14:00-18:00"), card(whole = false)))
    }

    @Test fun scheduleOfTomorrowIsAnnouncedWithItsDate() {
        assertEquals("З’явився графік на завтра, 25.12" to "Дім: 00:00–04:00, 12:00–16:00",
            text(news(null, card("00:00-04:00", "12:00-16:00", date = tomorrow), at(21)), "стара причина"))
        assertEquals("З’явився графік на завтра, 25.12" to "Дім: відключень не заплановано", text(news(null, card(date = tomorrow), at(21))))
        // Nothing is known about this group, or it is about today, when only outages matter.
        assertNull(news(null, card(date = tomorrow, whole = false), at(21)))
        assertNull(news(null, card(), at(12)))
    }

    @Test fun changeOfTomorrowIsAnnounced() {
        val evening = card("08:00-12:00", date = tomorrow)
        // The hour of today says nothing about the hours of tomorrow.
        assertEquals("Увага: змінився графік на завтра, 25.12" to "Дім: 08:00–14:00\nДодано: 12:00–14:00",
            text(news(evening, card("08:00-14:00", date = tomorrow), at(23))))
        assertEquals("Скасовано відключення на завтра, 25.12" to "Дім: відключень не заплановано\nПричина", text(news(evening, card(date = tomorrow), at(23)), "Причина"))
        assertNull(news(evening, evening, at(23)))
    }

    @Test fun placesShareLinesOnlyWithTheSameChange() {
        val evening = listOf(h(18, 20), h(22, 24))
        val news = listOf(
            ScheduleNews("Дім", today, ScheduleChange.CHANGED, evening, added = listOf(h(22, 24))),
            ScheduleNews("Робота", today, ScheduleChange.CHANGED, evening, added = listOf(h(22, 24))),
            ScheduleNews("Дача", today, ScheduleChange.CANCELLED, emptyList())
        )
        assertEquals(
            "Увага: графік змінився" to "Дім, Робота: 18:00–20:00, 22:00–00:00\nДодано: 22:00–00:00\nДача: відключень більше немає\nЗа командою НЕК",
            scheduleNewsText(ukrainian, news, "За командою НЕК", today)
        )
        assertEquals("Відключення скасовано", scheduleNewsText(ukrainian, news.takeLast(1), null, today).first)
        assertEquals("З’явився новий графік" to "Дім: 18:00–20:00", text(news(null, card("18:00-20:00")), "стара причина"))
    }

    @Test fun otherLanguagesHaveTheSameNews() {
        val news = news(card("08:00-12:00", date = tomorrow), card("10:00-14:00", date = tomorrow))
        assertEquals("Attention: tomorrow’s schedule has changed, 25.12" to "Дім: 10:00–14:00\nAdded: 12:00–14:00\nRemoved: 08:00–10:00", text(news, strings = english))
        assertEquals("Uwaga: zmienił się harmonogram na jutro, 25.12" to "Дім: 10:00–14:00\nDodano: 12:00–14:00\nUsunięto: 08:00–10:00", text(news, strings = polish))
    }

    @Test fun scheduleSeenInTheEveningIsNotNewAfterMidnight() {
        val card = card("08:00-12:00", date = tomorrow)
        val evening = SeenSchedules(null).apply { remember(home, card) }
        val morning = SeenSchedules(evening.encode(listOf(home), today))
        val midnight = at(0, 5).plusDays(1)
        assertNull(scheduleNews("Дім", card, morning.hours(home, tomorrow), midnight))
        val longer = scheduleNews("Дім", card("08:00-14:00", date = tomorrow), morning.hours(home, tomorrow), midnight)
        assertEquals("Увага: графік змінився" to "Дім: 08:00–14:00\nДодано: 12:00–14:00", scheduleNewsText(ukrainian, listOf(longer!!), null, tomorrow))
    }

    @Test fun seenSchedulesKeepOnlySavedPlacesAndDaysAhead() {
        val dacha = home.copy(address = "Курортна")
        val seen = SeenSchedules("not json").apply {
            remember(home, card("08:00-12:00", "14:00-24:00"))
            remember(home, card(date = tomorrow))
            remember(dacha, card("08:00-12:00"))
            // Unread hours do not replace the known ones.
            remember(home, card(whole = false))
        }
        assertEquals(listOf(h(8, 12), h(14, 24)), SeenSchedules(seen.encode(listOf(home, dacha), today)).hours(home, today))
        val later = SeenSchedules(seen.encode(listOf(home), tomorrow))
        assertNull(later.hours(home, today))
        assertEquals(emptyList<Pair<Int, Int>>(), later.hours(home, tomorrow))
        assertNull(later.hours(dacha, today))
    }

    @Test fun tomorrowCanBeChosenEvenOnSunday() {
        val sunday = LocalDate.of(2026, 12, 27)
        assertEquals(LocalDate.of(2026, 12, 21), scheduleDays(sunday, null).first())
        assertEquals(sunday.minusDays(5) to sunday.plusDays(1), scheduleDays(sunday, sunday.plusDays(1)).let { it.first() to it.last() })
        assertEquals(scheduleDays(today, null), scheduleDays(today, tomorrow))
    }
}
