package com.iway1231.novoyavorivskplus

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.iway1231.novoyavorivskplus.api.PowerApi
import java.time.LocalDate
import java.time.LocalDateTime
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory

class LoeAddressTest {
    private val address = "Шкло, 1-го Травня, буд. 2-А"

    private fun json(text: String): JsonObject = JsonParser.parseString(text).asJsonObject
    private fun at(hour: Int, minute: Int = 0) = LocalDateTime.of(2026, 12, 24, hour, minute)
    private fun millis(time: LocalDateTime) = time.atZone(KYIV_ZONE).toInstant().toEpochMilli()

    /** The electricity section of /mobile/home for operator=loe. */
    private fun section(
        status: String = "ON", date: String? = "2026-12-24", outages: String = """["08:00-10:00","20:00-00:00"]""",
        task: Boolean = false, extra: String = ""
    ) = json(
        """{"id":"electricity","status":"$status","title":"Світло має бути","date":${date?.let { "\"$it\"" }},
            "outages":$outages,"intervals":$outages,"source_available":true,
            "source":{"operator":"loe","disconnection_task":$task$extra}}"""
    )
    private fun card(section: JsonObject, now: LocalDateTime, status: JsonObject? = null) =
        addressSpecificElectricity(ukrainian, section, status, address, "loe:2.2", now)
    private fun JsonObject.state() = get("status").asString

    @Test fun savedAddressIsSplitIntoApiParameters() {
        assertEquals(LoeAddress("Шкло", "1-го Травня", "2-А"), parseLoeAddress(address))
        assertEquals(LoeAddress("Старичі", "Лесі Українки, бічна", "7"), parseLoeAddress(loeAddressText("Старичі", "Лесі Українки, бічна", "7")))
        assertNull(parseLoeAddress("Шкло"))
        assertNull(parseLoeAddress("Шкло, буд. 1"))
    }

    @Test fun requestCarriesTheAddress() {
        val server = MockWebServer()
        server.start()
        try {
            val api = Retrofit.Builder().baseUrl(server.url("/"))
                .addConverterFactory(GsonConverterFactory.create()).build().create(PowerApi::class.java)
            repeat(2) { server.enqueue(MockResponse().setBody("{}")) }
            runBlocking { api.getHomeFor("loe:2.2", address); api.getHomeFor("2.1", "Новояворівськ, Зелена, буд. 3") }
            val loe = server.takeRequest().requestUrl!!
            assertEquals(setOf("operator", "city", "street", "building"), loe.queryParameterNames)
            assertEquals("loe", loe.queryParameter("operator"))
            assertEquals("1-го Травня", loe.queryParameter("street"))
            assertEquals("2-А", loe.queryParameter("building"))
            assertEquals("operator=naftogaz&group=2.1", server.takeRequest().requestUrl!!.query)
        } finally {
            server.shutdown()
        }
    }

    @Test fun quotedStreetReachesTheApiUnchanged() {
        val server = MockWebServer()
        server.start()
        try {
            val api = Retrofit.Builder().baseUrl(server.url("/"))
                .addConverterFactory(GsonConverterFactory.create()).build().create(PowerApi::class.java)
            server.enqueue(MockResponse().setBody("{}"))
            runBlocking { api.getHomeFor("loe:unknown", loeAddressText("Вигадане", "\"Тестовий сад\"", "12-Ж")) }
            val url = server.takeRequest().requestUrl!!
            assertEquals("\"Тестовий сад\"", url.queryParameter("street"))
            assertEquals("12-Ж", url.queryParameter("building"))
        } finally {
            server.shutdown()
        }
    }

    @Test fun addressesOfOneGroupHaveSeparateAnswers() {
        assertNotEquals(homeCacheId("loe:2.2", address), homeCacheId("loe:2.2", "Шкло, 1-го Травня, буд. 3"))
        assertEquals("naftogaz_2_1", homeCacheId("2.1", address))
    }

    @Test fun stateFollowsTheScheduleOfTheAddress() {
        assertEquals("ON", card(section(), at(7, 59)).state())
        assertEquals("OFF", card(section(), at(8)).state())
        assertEquals("Наступне відключення: 20:00–24:00", card(section(), at(10)).get("subtitle").asString)
        assertEquals("OFF", card(section(), at(23, 59)).state())
        assertEquals(2, card(section(), at(12)).getAsJsonArray("intervals").size())
    }

    @Test fun naftogazScheduleDoesNotChangeTheCard() {
        val naftogaz = json("""{"type":"GROUP_SCHEDULE","status":"OFF","date":"2026-12-25","groups":{"2.2":{"status":"OFF","outages":["12:00-13:00"]}}}""")
        assertEquals(card(section(), at(12)), card(section(), at(12), naftogaz))
    }

    @Test fun dayWithoutOutagesIsOn() {
        val card = card(section(outages = "[]"), at(12))
        assertEquals("ON", card.state())
        assertEquals("2026-12-24", card.get("date").asString)
    }

    @Test fun nothingIsPromisedWithoutACurrentSchedule() {
        assertEquals("UNKNOWN", card(section(), at(9).plusDays(1)).state())
        assertEquals("UNKNOWN", card(section(status = "UNKNOWN", date = null, outages = "[]"), at(9)).state())
        // The day is published, but this group is not in it.
        val missing = card(section(status = "UNKNOWN", outages = "[]"), at(9))
        assertEquals("UNKNOWN", missing.state())
        assertTrue(missing.get("date").isJsonNull)
    }

    @Test fun failuresAreExplained() {
        val down = json("""{"id":"electricity","status":"UNKNOWN","source_available":false,"outages":[],"source":{}}""")
        assertEquals("Не вдалося перевірити відключення", card(down, at(9)).get("title").asString)
        val unknown = section(status = "UNKNOWN", date = null, outages = "[]", extra = ""","error":"building_not_found"""")
        assertEquals("Адресу не знайдено", card(unknown, at(9)).get("title").asString)
    }

    @Test fun groupComesFromTheAnswer() {
        assertEquals("Група ГПВ 2.2 · ГАВ 6", loeGroupTitle(ukrainian, section(extra = ""","loe":{"gpv":"2.2","gav":"6"}""")))
        assertEquals("Група ГПВ 2.2", loeGroupTitle(ukrainian, section(extra = ""","loe":{"gpv":"2.2","gav":null}""")))
        assertNull(loeGroupTitle(ukrainian, section()))
        assertNull(loeGroupTitle(ukrainian, null))

        val withoutGroup = section(status = "UNKNOWN", outages = "[]", extra = ""","loe":{"gpv":null,"gav":"6"}""")
        assertEquals("Адреса без групи ГПВ", loeGroupTitle(ukrainian, withoutGroup))
        assertTrue(card(withoutGroup, at(9)).get("subtitle").asString.contains("не вказує"))
    }

    @Test fun reportedOutageIsShownWhileItIsRecent() {
        val reported = section(status = "OFF", outages = "[]", task = true).apply { addProperty("_cache_updated_at", millis(at(12))) }
        assertEquals("OFF", card(reported, at(12, 10)).state())
        assertEquals("UNKNOWN", card(reported, at(14)).state())
        val withHours = section(status = "OFF", task = true).apply { addProperty("_cache_updated_at", millis(at(12))) }
        assertEquals("ON", card(withHours, at(14)).state())
    }

    @Test fun shortFailureKeepsTheKnownSchedule() {
        val today = LocalDate.of(2026, 12, 24)
        fun failed(extra: String = "") = section(status = "UNKNOWN", date = null, outages = "[]", extra = extra)
        val kept = failed().also { keepKnownLoeSchedule(it, section(), today) }
        assertEquals("OFF", card(kept, at(9)).state())
        assertEquals(ScheduleChange.NONE, scheduleChange(card(section(), at(9)), card(kept, at(9)), at(9)))
        assertEquals("ON", card(failed().also { keepKnownLoeSchedule(it, section(outages = "[]"), today) }, at(9)).state())
        // Yesterday's hours, a reported outage without hours and a wrong address give nothing to keep.
        assertEquals("UNKNOWN", card(failed().also { keepKnownLoeSchedule(it, section(), today.plusDays(1)) }, at(9)).state())
        assertEquals("UNKNOWN", card(failed().also { keepKnownLoeSchedule(it, section("OFF", outages = "[]", task = true), today) }, at(9)).state())
        assertEquals("UNKNOWN", card(failed(""","error":"city_not_found"""").also { keepKnownLoeSchedule(it, section(), today) }, at(9)).state())
        // A new answer always wins.
        val fresh = section(outages = """["12:00-13:00"]""")
        keepKnownLoeSchedule(fresh, section(), today)
        assertEquals("ON", card(fresh, at(9)).state())
    }
}
