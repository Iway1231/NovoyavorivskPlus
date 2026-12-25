package com.iway1231.novoyavorivskplus

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.iway1231.novoyavorivskplus.api.ApiClient
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScheduleSummaryTest {
    private val now = LocalDateTime.of(2026, 12, 25, 15, 0)
    private val home = json("""{"id":"electricity","status":"UNKNOWN","date":"2026-12-25","intervals":[],"outages":[]}""")

    private fun json(text: String): JsonObject = JsonParser.parseString(text).asJsonObject
    private fun schedule(group: String, date: String = "2026-12-25") =
        json("""{"type":"GROUP_SCHEDULE","date":"$date","groups":{"2.1":$group}}""")
    private fun summary(status: JsonObject?) =
        scheduleSummary(ukrainian, addressSpecificElectricity(ukrainian, home, status, "Новояворівськ, Зелена, буд. 3", "2.1", now), now)

    @Test fun noOutagesIsSaidOnlyWhenTheScheduleSaysSo() {
        val none = "За графіком відключень не заплановано до кінця доби"
        assertEquals(none, summary(schedule("""{"status":"ON","outages":[]}""")))
        assertEquals(none, summary(schedule("""{"status":"OFF","outages":["08:00-12:00"]}""")))
    }

    @Test fun unknownScheduleIsNotADayWithoutOutages() {
        val unknown = "Немає актуального графіка"
        assertEquals(unknown, summary(null))
        assertEquals(unknown, summary(schedule("""{"status":"UNKNOWN","outages":[]}""")))
        assertEquals(unknown, summary(json("""{"type":"GROUP_SCHEDULE","date":"2026-12-25","groups":{}}""")))
        assertEquals(unknown, summary(schedule("""{"status":"ON","outages":[]}""", date = "2026-12-24")))
    }

    @Test fun partlyReadScheduleSaysThereMayBeMore() {
        assertEquals("Графік прочитано не повністю, можливі ще відключення", summary(schedule("""{"status":"OFF","incomplete":true,"outages":["08:00-12:00"]}""")))
        assertEquals("До відключення: 3 год", summary(schedule("""{"status":"OFF","incomplete":true,"outages":["18:00-22:00"]}""")))
    }

    @Test fun countdownFollowsTheClock() {
        val section = addressSpecificElectricity(ukrainian, home, schedule("""{"status":"OFF","outages":["14:00-18:00"]}"""), "", "2.1", now)
        assertEquals("До ввімкнення: 3 год", scheduleSummary(ukrainian, section, now))
        assertEquals("До ввімкнення: 2 год 59 хв", scheduleSummary(ukrainian, section, now.plusMinutes(1)))
    }

    @Test fun apiAddressIsEncrypted() = assertTrue(ApiClient.BASE_URL.startsWith("https://"))
}
