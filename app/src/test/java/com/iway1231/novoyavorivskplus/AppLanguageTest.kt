package com.iway1231.novoyavorivskplus

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class AppLanguageTest {
    private val translations = mapOf("en" to english, "pl" to polish)
    private val cyrillic = Regex("\\p{IsCyrillic}")
    private val address = "Новояворівськ, Зелена, буд. 3"
    private val noon = LocalDateTime.of(2026, 12, 25, 12, 0)

    private fun json(text: String): JsonObject = JsonParser.parseString(text).asJsonObject
    private fun JsonObject.texts() = listOf("title", "subtitle").map { get(it).asString }

    @Test fun everyTextIsTranslatedWithTheSameValues() {
        val value = Regex("%\\d\\$[sd]")
        fun values(text: String) = value.findAll(text).map { it.value }.toSortedSet()
        translations.forEach { (tag, strings) ->
            assertEquals(tag, ukrainian.texts.keys, strings.texts.keys)
            assertEquals(tag, 7, strings.weekdays.size)
            strings.texts.forEach { (name, text) ->
                assertEquals("$tag $name", values(ukrainian.texts.getValue(name)), values(text))
                assertFalse("$tag $name: $text", cyrillic.containsMatchIn(text))
            }
        }
    }

    @Test fun phoneLanguageIsUsedWhenTheAppHasIt() {
        assertEquals(AppLanguage.POLISH, AppLanguage.forPhone(listOf("pl", "uk")))
        assertEquals(AppLanguage.UKRAINIAN, AppLanguage.forPhone(listOf("uk", "en")))
        assertEquals(AppLanguage.ENGLISH, AppLanguage.forPhone(listOf("de", "en")))
        assertEquals(AppLanguage.UKRAINIAN, AppLanguage.forPhone(listOf("de")))
        assertEquals(null, AppLanguage.fromTag(null))
    }

    @Test fun onlyTheWordForBuildingChangesInAnAddress() {
        assertEquals(address, ukrainian.displayAddress(address))
        assertEquals("Новояворівськ, Зелена, 3", english.displayAddress(address))
        assertEquals("Дім, Шкло, 1-го Травня, 2-А, Дача", polish.displayAddress("Дім, Шкло, 1-го Травня, буд. 2-А, Дача"))
    }

    @Test fun languageChangesTheTextsButNotTheState() {
        val status = json(
            """{"type":"PLANNED_OUTAGE","date":"2026-12-25","intervals":[{"from_time":"11:00","to_time":"14:00","status":"OFF",
                "naftogaz":{"group":"2.1"},"addresses":[{"street":"Зелена","buildings":["3"]}]}]}"""
        )
        fun card(strings: Strings, now: LocalDateTime) =
            addressSpecificElectricity(strings, json("""{"id":"electricity"}"""), status, address, "2.1", now)
        assertEquals(listOf("There is an outage now", "Power is off at this address now"), card(english, noon).texts())
        assertEquals(listOf("Prąd powinien być", "Następne wyłączenie: 11:00–14:00"), card(polish, noon.withHour(9)).texts())
        assertEquals("Until power is back: 2 h", scheduleSummary(english, card(english, noon), noon))
        assertEquals("Do wyłączenia: 1 godz. 30 min", scheduleSummary(polish, card(polish, noon), noon.withHour(9).withMinute(30)))
        for (strings in listOf(english, polish)) for (hour in listOf(9, 12, 15)) {
            val expected = card(ukrainian, noon.withHour(hour))
            val actual = card(strings, noon.withHour(hour))
            for (key in listOf("status", "intervals", "date")) assertEquals(expected.get(key), actual.get(key))
            assertEquals(ScheduleChange.NONE, scheduleChange(expected, actual, noon.withHour(hour)))
        }
    }

    @Test fun waterMessagesOfTheApiAreTranslated() {
        val outage = json(
            """{"type":"WATER_OUTAGE","message":"Тимчасове припинення водопостачання","date":"2026-12-26",
                "from_time":"10:00","to_time":"16:00","locations":["Зелена, буд. 3"],"has_outage":false}"""
        )
        assertEquals(listOf("Water should be on", "Outage planned for 26.12: Зелена, 3 • Time: 10:00–16:00"),
            waterSectionFromStatus(english, outage, address, noon)!!.texts())
        assertEquals("Tymczasowa przerwa w dostawie wody",
            waterSectionFromStatus(polish, outage, address, noon.plusDays(1))!!.get("title").asString)
        assertEquals(listOf("Water should be on", "The outage notice is for other addresses: Зелена, 3"),
            waterSectionFromStatus(english, outage, "Шкло", noon)!!.texts())
        assertEquals(listOf("Woda powinna być", "Komunikat o przerwie dotyczy innych adresów: Зелена, 3"),
            waterSectionFromStatus(polish, outage, "Шкло", noon)!!.texts())
        val quiet = json("""{"type":"WATER_STATUS","has_outage":false,"message":"Актуальних повідомлень про відключення води немає"}""")
        assertEquals("There are no current water outage notices", waterSectionFromStatus(english, quiet, address, noon)!!.get("subtitle").asString)
        assertEquals("Нове повідомлення", english.apiText("Нове повідомлення"))
    }

    @Test fun loeGroupIsNamedInEachLanguage() {
        val section = json("""{"source":{"loe":{"gpv":"2.2","gav":"6"}}}""")
        assertEquals("Група ГПВ 2.2 · ГАВ 6", loeGroupTitle(ukrainian, section))
        assertEquals("Group 2.2 · emergency 6", loeGroupTitle(english, section))
        assertEquals("Grupa 2.2 · awaryjna 6", loeGroupTitle(polish, section))
    }
}
