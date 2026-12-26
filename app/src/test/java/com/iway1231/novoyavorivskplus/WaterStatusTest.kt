package com.iway1231.novoyavorivskplus

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class WaterStatusTest {
    private val noon = LocalDateTime.of(2026, 12, 15, 12, 0)
    private val address = "Новояворівськ, 50-річчя УПА, буд. 5"

    private fun outage(from: String?, to: String?, hasOutage: Boolean?): JsonObject {
        fun quoted(value: String?) = value?.let { "\"$it\"" } ?: "null"
        return JsonParser.parseString(
            """{"type":"WATER_OUTAGE","message":"Тимчасове припинення водопостачання",
                "date":"2026-12-15","from_time":${quoted(from)},"to_time":${quoted(to)},
                "locations":["50-річчя УПА, буд. 5"],"has_outage":$hasOutage}"""
        ).asJsonObject
    }

    private fun statusOf(status: JsonObject, now: LocalDateTime = noon) =
        waterSectionFromStatus(ukrainian, status, address, now)!!.get("status").asString

    @Test fun buildingNumberMustMatchExactly() {
        val location = "Січових Стрільців, буд. 1"
        assertTrue(isAddressInLocation("Новояворівськ, Січових Стрільців, буд. 1", location))
        assertFalse(isAddressInLocation("Новояворівськ, Січових Стрільців, буд. 10", location))
        assertFalse(isAddressInLocation("Новояворівськ, Січових Стрільців, буд. 11", location))
        assertFalse(isAddressInLocation("Новояворівськ, А. Шептицького, буд. 5А", "А. Шептицького, буд. 5"))
        assertFalse(isAddressInLocation("Новояворівськ, Січових Стрільців, буд. 16/2А", "Січових Стрільців, буд. 16"))
    }

    @Test fun wholeStreetAndSettlementMatch() {
        assertTrue(isAddressInLocation("Новояворівськ, Зелена, буд. 3", "Зелена"))
        assertTrue(isAddressInLocation("Прилбичі, Шевченка, буд. 3", "Прилбичі"))
        assertFalse(isAddressInLocation("Новояворівськ, Лісова", "Ліс"))
        assertFalse(isAddressInLocation("", "Зелена"))
        assertFalse(isAddressInLocation(address, " . "))
    }

    @Test fun outageUntilRepairedIsShownAsActive() {
        val section = waterSectionFromStatus(ukrainian, outage(null, null, true), address, noon)!!
        assertEquals("OFF", section.get("status").asString)
        assertTrue(section.get("subtitle").asString.endsWith("Час відновлення невідомий"))
        assertEquals(0, section.getAsJsonArray("intervals").size())
    }

    @Test fun outageWithOnlyAnEndTimeStopsOnTime() {
        assertEquals("OFF", statusOf(outage(null, "17:30", true)))
        assertEquals("UNKNOWN", statusOf(outage(null, "17:30", true), noon.withHour(18)))
    }

    @Test fun missingTimesAreNotAnOutageUnlessTheApiSaysSo() {
        assertEquals("UNKNOWN", statusOf(outage(null, null, null)))
        assertEquals("UNKNOWN", statusOf(outage("10:00", null, null)))
        assertEquals("UNKNOWN", statusOf(outage(null, null, true), noon.plusDays(1)))
        assertEquals("ON", statusOf(outage("15:00", "16:00", false)))
    }

    @Test fun outageWithBothTimesFollowsTheClock() {
        assertEquals("OFF", statusOf(outage("10:00", "16:00", true)))
        assertEquals("UNKNOWN", statusOf(outage("10:00", "16:00", true), noon.withHour(16)))
    }

    private fun elsewhere(status: JsonObject, address: String, now: LocalDateTime = noon) =
        waterSectionFromStatus(ukrainian, status, address, now)!!

    @Test fun outageElsewhereKeepsTheCard() {
        for (status in listOf(outage(null, null, true), outage("10:00", "16:00", true), outage("15:00", "16:00", false))) {
            val section = elsewhere(status, "Новояворівськ, 50-річчя УПА, буд. 3")
            assertEquals("ON", section.get("status").asString)
            assertEquals("Вода має бути", section.get("title").asString)
            assertEquals("Повідомлення про відключення стосується інших адрес: 50-річчя УПА, буд. 5", section.get("subtitle").asString)
            // Nothing of the other address may look like this address's own outage.
            assertEquals(0, section.getAsJsonArray("intervals").size())
            assertTrue(section.get("date").isJsonNull)
            assertFalse(section.has("has_outage"))
        }
    }

    @Test fun waterIsNotPromisedFromAnOldNotice() {
        assertEquals("UNKNOWN", elsewhere(outage(null, null, true), "Прилбичі", noon.plusDays(1)).get("status").asString)
    }

    @Test fun waterIsNotPromisedWhenTheStreetIsOnlySpelledDifferently() {
        val status = outage(null, null, true)
        status.add("locations", JsonParser.parseString("""["А. Шептицького, буд. 5"]"""))
        fun state(address: String) = elsewhere(status, address).get("status").asString
        assertEquals("UNKNOWN", state("Новояворівськ, Шептицького Андрея, буд. 5"))
        assertEquals("ON", state("Новояворівськ, Шептицького Андрея, буд. 7"))
        assertEquals("ON", state("Новояворівськ, Зелена, буд. 5"))
    }

    @Test fun hyphenInTheBuildingNumberDoesNotMatter() {
        assertTrue(isAddressInLocation("Новояворівськ, Січових Стрільців, буд. 9-А", "Січових Стрільців, буд. 9А"))
        assertFalse(isAddressInLocation("Новояворівськ, Січових Стрільців, буд. 9-А", "Січових Стрільців, буд. 9"))
    }

    @Test fun noticeWithPlacesNeedsAChosenAddress() {
        val status = outage(null, null, true)
        assertNull(waterSectionFromStatus(ukrainian, status, "", noon))
        status.remove("locations")
        assertNotNull(waterSectionFromStatus(ukrainian, status, "", noon))
    }

    private fun JsonObject.at(vararg places: String) = apply {
        add("locations", JsonArray().apply { places.forEach(::add) })
    }

    /** The answer as the API builds it: the fields of the first notice and the list of all. */
    private fun answer(vararg notices: JsonObject) = notices.first().deepCopy().apply {
        add("notices", JsonArray().apply { notices.forEach(::add) })
    }

    @Test fun everyAddressGetsItsOwnNotice() {
        val status = answer(outage("10:00", "16:00", true), outage("11:00", "17:00", true).at("Прилбичі"))
        val own = elsewhere(status, address)
        val village = elsewhere(status, "Прилбичі, Шевченка, буд. 3")
        assertEquals("OFF", own.get("status").asString)
        assertEquals("50-річчя УПА, буд. 5 • Час: 10:00–16:00", own.get("subtitle").asString)
        assertEquals("OFF", village.get("status").asString)
        assertEquals("Прилбичі • Час: 11:00–17:00", village.get("subtitle").asString)
    }

    @Test fun addressWithoutANoticeSeesAllTheOtherPlaces() {
        val status = answer(outage("10:00", "16:00", true), outage("11:00", "17:00", true).at("Прилбичі", "50-річчя УПА, буд. 5"))
        val section = elsewhere(status, "Новояворівськ, Зелена, буд. 1")
        assertEquals("ON", section.get("status").asString)
        assertEquals("Повідомлення про відключення стосується інших адрес: 50-річчя УПА, буд. 5, Прилбичі", section.get("subtitle").asString)
        assertNull(waterSectionFromStatus(ukrainian, status, "", noon))
    }

    @Test fun waterIsNotPromisedWhenAnyNoticeMayBeForTheAddress() {
        val status = answer(outage("10:00", "16:00", true), outage(null, null, true).at("А. Шептицького, буд. 5"))
        assertEquals("UNKNOWN", elsewhere(status, "Новояворівськ, Шептицького Андрея, буд. 5").get("status").asString)
    }

    @Test fun currentOutageWinsOverThePlannedOneForTheSameAddress() {
        val planned = outage("09:00", "12:00", false).apply { addProperty("date", "2026-12-17") }
        assertEquals("OFF", statusOf(answer(planned, outage("10:00", "16:00", true))))
        // A notice without places concerns everyone.
        val everywhere = outage("10:00", "16:00", true).apply { remove("locations") }
        assertEquals("OFF", statusOf(answer(planned, everywhere)))
        assertEquals("OFF", waterSectionFromStatus(ukrainian, answer(planned, everywhere), "", noon)!!.get("status").asString)
    }

    @Test fun emptyListMeansNoOutages() {
        val status = noNotice("false", "Актуальних повідомлень про відключення води немає")
        status.add("notices", JsonArray())
        assertEquals("ON", statusOf(status))
    }

    private fun textsOf(status: JsonObject, now: LocalDateTime = noon) = waterSectionFromStatus(ukrainian, status, address, now)!!
        .let { Triple(it.get("status").asString, it.get("title").asString, it.get("subtitle").asString) }

    private fun noNotice(hasOutage: String, message: String) =
        JsonParser.parseString("""{"type":"WATER_STATUS","has_outage":$hasOutage,"message":"$message"}""").asJsonObject

    @Test fun badgeAndTextSayTheSame() {
        assertEquals(Triple("ON", "Вода має бути", "Актуальних повідомлень про відключення води немає"),
            textsOf(noNotice("false", "Актуальних повідомлень про відключення води немає")))
        assertEquals(Triple("UNKNOWN", "Дані недоступні", "Поточний стан не підтверджено"),
            textsOf(noNotice("null", "Дані недоступні")))
        assertEquals("UNKNOWN", statusOf(JsonObject()))
    }

    @Test fun outageAheadIsAnnounced() {
        val ahead = outage("15:00", "16:00", false)
        assertEquals(Triple("ON", "Вода має бути", "Заплановано відключення: 50-річчя УПА, буд. 5 • Час: 15:00–16:00"), textsOf(ahead))
        assertEquals("Заплановано відключення на 15.12: 50-річчя УПА, буд. 5 • Час: 15:00–16:00", textsOf(ahead, noon.minusDays(1)).third)
    }

    @Test fun cachedAnswerDoesNotPromiseWaterDuringTheOutage() {
        val ahead = outage("15:00", "16:00", false)
        assertEquals("OFF", statusOf(ahead, noon.withHour(15)))
        assertEquals("UNKNOWN", statusOf(ahead, noon.withHour(16)))
        assertEquals("UNKNOWN", statusOf(ahead, noon.plusDays(1)))
    }

    @Test fun partOfALongerOutageTellsItsRealStartAndEnd() {
        fun subtitle(from: String, to: String?, starts: String?, ends: String?) =
            waterSectionFromStatus(ukrainian, outage(from, to, true).apply {
                addProperty("starts_at", starts)
                addProperty("ends_at", ends)
            }, address, noon)!!.get("subtitle").asString.substringAfter(" • ")
        assertEquals("Час: 22:00–16.12 06:00", subtitle("22:00", "23:59", "2026-12-15T22:00:00", "2026-12-16T06:00:00"))
        assertEquals("Час: 14.12 22:00–06:00", subtitle("00:00", "06:00", "2026-12-14T22:00:00", "2026-12-15T06:00:00"))
        assertEquals("Час: 10:00–23:59", subtitle("10:00", "23:59", "2026-12-15T10:00:00", "2026-12-16T00:00:00"))
        assertEquals("З 14.12 14:00, час відновлення невідомий", subtitle("00:00", null, "2026-12-14T14:00:00", null))
        assertEquals("Час: 10:00–16:00", subtitle("10:00", "16:00", null, null))
    }
}
