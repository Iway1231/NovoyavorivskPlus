package com.iway1231.novoyavorivskplus

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.time.LocalDate
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WaterOutagesTest {
    private val home = SavedLocation("6.1", "50-річчя УПА, буд. 5", "Дім")
    private val work = SavedLocation("3.1", "Зелена, буд. 3", "Робота")
    private fun at(day: Int, hour: Int, minute: Int = 0) = LocalDateTime.of(2026, 12, day, hour, minute)

    private fun part(day: Int, from: String?, to: String?, starts: String?, ends: String?, vararg places: String = arrayOf("50-річчя УПА, буд. 5")): String {
        fun quoted(value: String?) = value?.let { "\"$it\"" } ?: "null"
        return """{"type":"WATER_OUTAGE","date":"2026-12-$day","from_time":${quoted(from)},"to_time":${quoted(to)},
            "starts_at":${quoted(starts)},"ends_at":${quoted(ends)},"locations":[${places.joinToString(",") { "\"$it\"" }}]}"""
    }

    private fun status(vararg parts: String): JsonObject =
        JsonParser.parseString("""{"notices":[${parts.joinToString(",")}]}""").asJsonObject

    private val tomorrow = status(part(30, "09:00", "17:00", "2026-12-30T09:00:00", "2026-12-30T17:00:00"))

    private fun news(status: JsonObject, now: LocalDateTime, announced: List<String> = emptyList(), vararg places: SavedLocation = arrayOf(home)) =
        waterNews(places.map { it to waterOutages(status, it.address) }, announced, now)

    @Test fun onlyTheNamedAddressIsTold() {
        assertEquals(listOf(WaterOutage(LocalDate.of(2026, 12, 30), at(30, 9), at(30, 17), true)), waterOutages(tomorrow, home.address))
        assertTrue(waterOutages(tomorrow, work.address).isEmpty())
        assertTrue(waterOutages(tomorrow, "50-річчя УПА, буд. 50").isEmpty())
        assertTrue(waterOutages(tomorrow, "").isEmpty())
        assertTrue(waterOutages(null, home.address).isEmpty())
        assertTrue(waterOutages(JsonParser.parseString("""{"type":"WATER_STATUS","has_outage":false,"notices":[]}""").asJsonObject, home.address).isEmpty())
    }

    @Test fun anOutageOverMidnightIsOne() {
        val status = status(
            part(29, "22:00", "23:59", "2026-12-29T22:00:00", "2026-12-30T06:00:00"),
            part(30, "00:00", "06:00", "2026-12-29T22:00:00", "2026-12-30T06:00:00")
        )
        val outage = waterOutages(status, home.address).single()
        assertEquals(at(29, 22) to at(30, 6), outage.start to outage.end)
        assertEquals("Дім\n22:00–30.12, 06:00", waterNewsText(ukrainian, news(status, at(29, 12)).single(), at(29, 12)).text)
    }

    @Test fun anUnknownStartGivesNoReminder() {
        // The second day of an outage whose start nobody announced.
        val status = status(part(30, "00:00", "17:00", null, "2026-12-30T17:00:00"))
        assertEquals(null, waterOutages(status, home.address).single().start)
        assertTrue(planWaterReminders(listOf("Дім" to waterOutages(status, home.address)), at(29, 12)).isEmpty())
    }

    @Test fun theReminderComesHalfAnHourBefore() {
        val outages = waterOutages(tomorrow, home.address)
        val reminder = planWaterReminders(listOf("Дім" to outages, "Мама" to outages), at(29, 12)).single()
        assertEquals(at(30, 8, 30), reminder.trigger)
        assertEquals(listOf("Дім", "Мама"), reminder.places)
        assertEquals(reminder.trigger.atZone(KYIV_ZONE).toInstant().toEpochMilli(), OutageReminder.triggerMillis(reminder.id))
        // Electricity that goes off at the same moment keeps its own alarms.
        assertFalse(reminder.id in listOf(30, 20, 10).map { OutageReminder(at(30, 9), it, listOf("Дім")).id })
        assertTrue(planWaterReminders(listOf("Дім" to outages), at(30, 9)).isEmpty())
        assertTrue(planWaterReminders(listOf("Дім" to outages.map { it.copy(isCertain = false) }), at(29, 12)).isEmpty())
    }

    @Test fun eachOutageIsAnnouncedOnce() {
        val first = news(tomorrow, at(29, 12)).single()
        assertTrue(news(tomorrow, at(29, 13), first.keys).isEmpty())
        assertTrue(news(tomorrow, at(30, 17)).isEmpty())
        // Longer hours are news, and so is an address that was not told yet.
        val longer = status(part(30, "09:00", "20:00", "2026-12-30T09:00:00", "2026-12-30T20:00:00"))
        assertEquals(1, news(longer, at(29, 13), first.keys).size)
        assertEquals(listOf("Мама"), news(tomorrow, at(29, 13), first.keys, home, home.copy(address = "Новояворівськ, ${home.address}", nickname = "Мама")).single().places)
    }

    @Test fun anOutageUntilRepairedIsNotAnnouncedAgainTheNextDay() {
        val first = news(status(part(29, null, null, null, null)), at(29, 12)).single()
        assertTrue(news(status(part(30, null, null, null, null)), at(30, 1), first.keys).isEmpty())
        assertEquals("Відключення води" to "Дім\nЧас відновлення невідомий", waterNewsText(ukrainian, first, at(29, 12)).let { it.title to it.text })
    }

    @Test fun newerPostCorrectsTheEnd() {
        val status = status(
            part(30, "09:00", "20:00", "2026-12-30T09:00:00", "2026-12-30T20:00:00"),
            part(30, "09:00", "17:00", "2026-12-30T09:00:00", "2026-12-30T17:00:00")
        )
        assertEquals(at(30, 20), waterOutages(status, home.address).single().end)
    }

    @Test fun textsNameTheDayAndTheHours() {
        val item = news(tomorrow, at(29, 12)).single()
        assertEquals(WaterNewsText("Відключення води 30.12 о 09:00", "Дім\n30.12, 09:00–17:00", "Дім · до 17:00"), waterNewsText(ukrainian, item, at(29, 12)))
        assertEquals(WaterNewsText("Відключення води о 09:00", "Дім\n09:00–17:00", "Дім · до 17:00"), waterNewsText(ukrainian, item, at(30, 7)))
        assertEquals("Water outage on 30.12 at 09:00", waterNewsText(english, item, at(29, 12)).title)
        assertEquals("Wyłączenie wody 30.12 o 09:00", waterNewsText(polish, item, at(29, 12)).title)
    }

    @Test fun severalDaysShareOneNotification() {
        val status = status(
            part(29, "09:00", "17:00", "2026-12-29T09:00:00", "2026-12-29T17:00:00"),
            part(30, "22:00", "23:59", "2026-12-30T22:00:00", "2026-12-31T00:00:00")
        )
        assertEquals("Дім\n09:00–17:00\n30.12, 22:00–24:00", waterNewsText(ukrainian, news(status, at(29, 7)).single(), at(29, 7)).text)
    }

    @Test fun aDifferentlySpelledStreetIsOnlyPossible() {
        val status = status(part(30, "09:00", "17:00", "2026-12-30T09:00:00", "2026-12-30T17:00:00", "А. Шептицького, буд. 5"))
        val outages = waterOutages(status, "Новояворівськ, Шептицького Андрея, буд. 5")
        assertFalse(outages.single().isCertain)
        val text = waterNewsText(ukrainian, WaterNews(listOf("Дім"), outages, emptyList()), at(29, 12)).text
        assertTrue(text.endsWith(ukrainian.get(R.string.notice_possible)))
    }
}
