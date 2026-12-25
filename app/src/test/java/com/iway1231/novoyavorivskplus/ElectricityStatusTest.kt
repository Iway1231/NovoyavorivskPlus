package com.iway1231.novoyavorivskplus

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class ElectricityStatusTest {
    @Test fun plannedScheduleWithoutActualStatusIsUnknown() {
        assertEquals(ElectricityState.UNKNOWN, evaluateElectricityState())
    }

    @Test fun actualApiStatusIsUsedOnlyWhenExplicitlyProvided() {
        assertEquals(ElectricityState.ON, evaluateElectricityState("ON"))
        assertEquals(ElectricityState.OFF, evaluateElectricityState("OFF"))
    }

    @Test fun missingApiDataIsUnknown() {
        assertEquals(ElectricityState.UNKNOWN, evaluateElectricityState(null))
    }

    private val address = "Новояворівськ, Зелена, буд. 3"
    private val home = json("""{"id":"electricity","status":"OFF","outages":["20:00-23:00"],"intervals":[]}""")
    private val schedule = json(
        """{"type":"GROUP_SCHEDULE","date":"2026-12-24","intervals":null,"groups":{
            "2.1":{"status":"OFF","outages":["08:00-10:00","20:00-23:00"]},"2.2":{"status":"ON","outages":[]}}}"""
    )

    private fun json(text: String): JsonObject = JsonParser.parseString(text).asJsonObject
    private fun at(hour: Int, minute: Int = 0) = LocalDateTime.of(2026, 12, 24, hour, minute)
    private fun card(now: LocalDateTime, status: JsonObject? = schedule, group: String = "2.1") =
        addressSpecificElectricity(ukrainian, home, status, address, group, now)
    private fun JsonObject.state() = get("status").asString

    @Test fun savedAddressFollowsItsGroupSchedule() {
        assertEquals("OFF", card(at(9)).state())
        assertEquals("ON", card(at(10)).state())
        assertEquals("ON", card(at(19, 59)).state())
        assertEquals("OFF", card(at(20)).state())
        assertEquals("ON", card(at(23)).state())
        assertEquals("ON", card(at(9), group = "2.2").state())
    }

    @Test fun wholeDayStaysInTheSchedule() {
        val section = card(at(12))
        assertEquals("2026-12-24", section.get("date").asString)
        assertEquals(listOf("08:00", "20:00"), section.getAsJsonArray("intervals").map { it.asJsonObject.get("from_time").asString })
        assertEquals("Наступне відключення: 20:00–23:00", section.get("subtitle").asString)
    }

    @Test fun missingOrForeignScheduleDoesNotConfirmPower() {
        assertEquals("UNKNOWN", card(at(9), status = null).state())
        assertEquals("UNKNOWN", card(at(9).plusDays(1)).state())
        assertEquals("UNKNOWN", card(at(9), group = "9.9").state())
        assertEquals("UNKNOWN", card(at(9), group = "loe:2.1").state())
    }

    @Test fun groupThatApiCouldNotReadIsUnknown() {
        val unread = json(
            """{"type":"GROUP_SCHEDULE","date":"2026-12-24","intervals":null,"groups":{"2.1":{"status":"UNKNOWN","outages":[]}}}"""
        )
        assertEquals("UNKNOWN", card(at(9), unread).state())
        assertEquals(ScheduleChange.NONE, scheduleChange(card(at(9)), card(at(9), unread), at(9)))
        assertEquals(ScheduleChange.NONE, scheduleChange(card(at(9), unread), card(at(9), unread), at(9)))

        // A separate outage of the same group is still shown.
        unread.add("intervals", json("""{"i":[{"from_time":"13:00","to_time":"14:00","status":"OFF","naftogaz":{"group":"2.1"}}]}""").get("i"))
        assertEquals("OFF", card(at(13), unread).state())
        assertEquals("UNKNOWN", card(at(14), unread).state())
    }

    @Test fun partlyReadGroupIsUnknownOutsideItsKnownHours() {
        val partly = json(
            """{"type":"GROUP_SCHEDULE","date":"2026-12-24","intervals":null,"groups":{
                "2.1":{"status":"OFF","outages":["08:00-10:00"],"incomplete":true},
                "2.2":{"status":"OFF","outages":["08:00-10:00"],"incomplete":false}}}"""
        )
        assertEquals("OFF", card(at(9), partly).state())
        assertEquals("UNKNOWN", card(at(12), partly).state())
        assertEquals("Графік прочитано не повністю, можливі ще відключення", card(at(12), partly).get("subtitle").asString)
        assertTrue(card(at(9), partly).get("incomplete").asBoolean)
        assertEquals("ON", card(at(12), partly, group = "2.2").state())
    }

    @Test fun dayWithoutOutagesIsOn() {
        assertEquals("ON", card(at(9), json("""{"type":"DAILY_STATUS","date":"2026-12-24","groups":null}""")).state())
    }

    @Test fun plannedOutageAppliesToItsGroupUnlessItNamesAddresses() {
        fun planned(extra: String) = json(
            """{"type":"PLANNED_OUTAGE","date":"2026-12-24","intervals":[
                {"from_time":"13:00","to_time":"14:00","status":"OFF","naftogaz":{"groups":["2.1","2.2"]}$extra}]}"""
        )
        assertEquals("OFF", card(at(13), planned("")).state())
        assertEquals("ON", card(at(14), planned("")).state())
        assertEquals("ON", card(at(13), planned(""), group = "3.1").state())
        assertEquals("ON", card(at(13), planned(""","addresses":[{"street":"Лісова","buildings":["1"]}]""")).state())
        assertEquals("OFF", card(at(13), planned(""","addresses":[{"street":"Зелена","buildings":["3"]}]""")).state())
    }

    @Test fun startAndEndOfAnOutageAreNotScheduleChanges() {
        for (hour in listOf(8, 10, 12, 20)) {
            val before = card(at(hour).minusMinutes(5)).apply { addProperty("_cache_updated_at", 1L) }
            assertEquals(ScheduleChange.NONE, scheduleChange(before, card(at(hour)), at(hour)))
        }
    }

    @Test fun newAndChangedHoursAreReported() {
        val changed = json(schedule.toString().replace("20:00-23:00", "21:00-23:00"))
        assertEquals(ScheduleChange.CHANGED, scheduleChange(card(at(12)), card(at(12), changed), at(12)))
        assertEquals(ScheduleChange.PUBLISHED, scheduleChange(null, card(at(12)), at(12)))
        val yesterday = json(schedule.toString().replace("2026-12-24", "2026-12-23"))
        assertEquals(ScheduleChange.PUBLISHED, scheduleChange(card(at(1), yesterday), card(at(1)), at(1)))
        // Hours that have passed do not matter any more.
        val pastOnly = json(schedule.toString().replace("08:00-10:00", "09:00-11:00"))
        assertEquals(ScheduleChange.NONE, scheduleChange(card(at(12)), card(at(12), pastOnly), at(12)))
        assertTrue(scheduleChange(card(at(23)), card(at(23)), at(23)) == ScheduleChange.NONE)
    }
}
