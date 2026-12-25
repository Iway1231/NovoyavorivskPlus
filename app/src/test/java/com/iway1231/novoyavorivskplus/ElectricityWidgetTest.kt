package com.iway1231.novoyavorivskplus

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Test

class ElectricityWidgetTest {
    private val now = LocalDateTime.of(2026, 12, 25, 15, 0)
    private val midnight = LocalDateTime.of(2026, 12, 26, 0, 0)
    private val home = json("""{"id":"electricity"}""")

    private fun json(text: String): JsonObject = JsonParser.parseString(text).asJsonObject
    private fun schedule(group: String, date: String = "2026-12-25") =
        json("""{"type":"GROUP_SCHEDULE","date":"$date","groups":{"2.1":$group}}""")
    private fun widget(status: JsonObject?, at: LocalDateTime = now) =
        widgetState(addressSpecificElectricity(ukrainian, home, status, "Новояворівськ, Зелена, буд. 3", "2.1", at), at)
    private fun text(state: WidgetState) = ElectricityWidget.forecastText(ukrainian, state.forecast)

    @Test fun outageShowsWhenPowerIsBack() {
        val state = widget(schedule("""{"status":"OFF","outages":["14:00-17:00","17:00-19:30","21:00-22:00"]}"""))
        assertEquals(ElectricityState.OFF, state.state)
        assertEquals("Увімкнуть о 19:30", text(state))
        assertEquals(now.withHour(19).withMinute(30), state.validUntil)
    }

    @Test fun endOfAnOutageIsNotPromisedWhenMoreMayFollow() {
        val untilMidnight = widget(schedule("""{"status":"OFF","outages":["14:00-00:00"]}"""))
        assertEquals("Щонайменше до 00:00", text(untilMidnight))
        assertEquals(midnight, untilMidnight.validUntil)
        assertEquals("Щонайменше до 17:00", text(widget(schedule("""{"status":"OFF","incomplete":true,"outages":["14:00-17:00"]}"""))))
    }

    @Test fun powerShowsTheNextOutage() {
        val status = schedule("""{"status":"ON","outages":["17:00-19:30"]}""")
        val before = widget(status)
        assertEquals(ElectricityState.ON, before.state)
        assertEquals("Відключення 17:00–19:30", text(before))
        assertEquals(now.withHour(17), before.validUntil)
        val after = widget(status, now.withHour(19).withMinute(30))
        assertEquals(ElectricityState.ON, after.state)
        assertEquals("До кінця доби без відключень", text(after))
        assertEquals(midnight, after.validUntil)
    }

    @Test fun unknownIsNeverShownAsPower() {
        val none = "Немає актуального графіка"
        listOf(
            null to none,
            schedule("""{"status":"UNKNOWN","outages":[]}""") to none,
            json("""{"type":"GROUP_SCHEDULE","date":"2026-12-25","groups":{}}""") to none,
            schedule("""{"status":"ON","outages":["17:00-19:00"]}""", date = "2026-12-24") to none,
            schedule("""{"status":"OFF","incomplete":true,"outages":["08:00-12:00"]}""") to "Графік прочитано не повністю",
            schedule("""{"status":"OFF","incomplete":true,"outages":["18:00-20:00"]}""") to "Відключення 18:00–20:00",
            schedule("""{"status":"ON","outages":["08:00-12:00"]}""", date = "2026-12-26") to "Завтра відключення 08:00–12:00"
        ).forEach { (status, expected) ->
            val state = widget(status)
            assertEquals("$status", ElectricityState.UNKNOWN, state.state)
            assertEquals("$status", expected, text(state))
        }
        assertEquals(WidgetState(ElectricityState.UNKNOWN, WidgetForecast.NoSchedule, midnight), widgetState(null, now))
    }

    @Test fun yesterdaysScheduleStopsBeingTrueAtMidnight() {
        val status = schedule("""{"status":"ON","outages":[]}""")
        assertEquals(ElectricityState.ON, widget(status, midnight.minusMinutes(1)).state)
        assertEquals(ElectricityState.UNKNOWN, widget(status, midnight).state)
    }

    @Test fun reportedOutageHasNoEnd() {
        val section = json("""{"id":"electricity","date":"2026-12-25","outages":["18:00-20:00"],"source":{"disconnection_task":true,"loe":{"gpv":"2.2"}}}""")
        val state = widgetState(addressSpecificElectricity(ukrainian, section, null, "Шкло, 1-го Травня, буд. 2", "loe:2.2", now), now)
        assertEquals(ElectricityState.OFF, state.state)
        assertEquals("Час увімкнення невідомий", text(state))
    }

    private fun large(status: JsonObject?, at: LocalDateTime = now) =
        ElectricityWidget.largeTexts(ukrainian, widget(status, at)).let { listOf(it.now, it.nowText, it.next, it.nextText) }

    @Test fun largeWidgetShowsTheHoursNowAndNext() {
        val status = schedule("""{"status":"ON","outages":["10:30-16:00","21:30-23:00"]}""")
        val on = "Світло має бути"
        assertEquals(listOf("10:30 – 16:00", "Зараз є відключення", "16:00 – 21:30", on), large(status))
        assertEquals(listOf("16:00 – 21:30", on, "21:30 – 23:00", "Відключення"), large(status, now.withHour(16)))
        assertEquals(listOf("00:00 – 10:30", on, "10:30 – 16:00", "Відключення"), large(status, now.withHour(9)))
        assertEquals(listOf("23:00 – 00:00", on, null, "До кінця доби без відключень"), large(status, now.withHour(23)))
    }

    @Test fun largeWidgetDoesNotInventHours() {
        val unknown = "Стан невідомий"
        assertEquals(listOf(unknown, "Немає актуального графіка", null, null), large(null))
        assertEquals(listOf("14:00 – 17:00", "Зараз є відключення", null, "Щонайменше до 17:00"),
            large(schedule("""{"status":"OFF","incomplete":true,"outages":["14:00-17:00","20:00-21:00"]}""")))
        assertEquals(listOf(unknown, "Немає даних на зараз", "18:00 – 20:00", "Відключення"),
            large(schedule("""{"status":"OFF","incomplete":true,"outages":["18:00-20:00"]}""")))
        assertEquals(listOf(unknown, "Немає даних на зараз", "08:00 – 12:00", "Відключення завтра"),
            large(schedule("""{"status":"ON","outages":["08:00-12:00"]}""", date = "2026-12-26")))
    }
}
