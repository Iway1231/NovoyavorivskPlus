package com.iway1231.novoyavorivskplus

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OutageRemindersTest {
    private fun at(hour: Int, minute: Int = 0) = LocalDateTime.of(2026, 12, 24, hour, minute)

    private fun card(vararg hours: String, date: String = "2026-12-24"): JsonObject {
        val intervals = hours.joinToString(",") {
            val (from, to) = it.split("-")
            """{"from_time":"$from","to_time":"$to","status":"OFF"}"""
        }
        return JsonParser.parseString("""{"date":"$date","intervals":[$intervals]}""").asJsonObject
    }

    @Test fun everyAddressGetsItsReminders() {
        val reminders = planReminders(listOf("Дім" to listOf(card("14:00-18:00")), "Дача" to listOf(card("16:00-18:00"))), at(12))
        assertEquals(listOf(at(13, 30), at(13, 40), at(13, 50)), reminders.filter { it.places == listOf("Дім") }.map { it.trigger })
        assertEquals(listOf(at(15, 30), at(15, 40), at(15, 50)), reminders.filter { it.places == listOf("Дача") }.map { it.trigger })
        assertEquals(6, reminders.size)
    }

    @Test fun addressesWithTheSameStartShareOneReminder() {
        val reminders = planReminders(listOf("Дім" to listOf(card("14:00-18:00")), "Дача" to listOf(card("14:00-16:00"))), at(12))
        assertEquals(3, reminders.size)
        assertTrue(reminders.all { it.places == listOf("Дім", "Дача") })
    }

    @Test fun overlappingAndAdjacentHoursAreOneOutage() {
        val reminders = planReminders(listOf("Дім" to listOf(card("16:00-18:00", "14:00-16:00", "15:00-17:00", "20:00-24:00"))), at(12))
        assertEquals(listOf(at(14), at(20)), reminders.map { it.start }.distinct())
        assertEquals(6, reminders.size)
    }

    @Test fun remindersAreKeptUntilTheOutageStarts() {
        // Android may still hold the alarms of 13:30 and 13:40.
        assertEquals(listOf(30, 20, 10), planReminders(listOf("Дім" to listOf(card("14:00-18:00"))), at(13, 45)).map { it.lead })
        assertTrue(planReminders(listOf("Дім" to listOf(card("14:00-18:00"))), at(14)).isEmpty())
        assertTrue(planReminders(listOf("Дім" to listOf(card("14:00-18:00", date = "2026-12-23"))), at(12)).isEmpty())
        assertTrue(planReminders(listOf("Дім" to listOf(JsonObject())), at(12)).isEmpty())
        // Tomorrow's schedule, including a reminder that falls on today.
        val tomorrow = planReminders(listOf("Дім" to listOf(card("00:00-04:00", date = "2026-12-25"))), at(12))
        assertEquals(at(23, 30), tomorrow.first().trigger)
    }

    @Test fun remindersOfOneOutageShareANotification() {
        val reminders = planReminders(listOf("Дім" to listOf(card("14:00-18:00", "20:00-22:00"))), at(12))
        assertEquals(listOf(3, 3), reminders.groupBy { it.notificationId }.map { it.value.size })
        assertEquals(reminders.map { it.start }.distinct().size, reminders.map { it.notificationId }.distinct().size)
        reminders.forEach { assertEquals(it.start.atZone(KYIV_ZONE).toInstant().toEpochMilli(), it.startMillis) }
    }

    @Test fun idIsStableUniqueAndKeepsTheTime() {
        val reminders = planReminders(listOf("Дім" to listOf(card("14:00-18:00", "20:00-22:00")), "Дача" to listOf(card("14:30-18:00"))), at(12))
        assertEquals(9, reminders.map { it.id }.toSet().size)
        assertEquals(reminders.map { it.id }.toSet(),
            planReminders(listOf("Дача" to listOf(card("14:30-18:00")), "Дім" to listOf(card("14:00-18:00", "20:00-22:00"))), at(12, 10)).map { it.id }.toSet())
        reminders.forEach {
            assertTrue(it.id > 0)
            assertEquals(it.trigger.atZone(KYIV_ZONE).toInstant().toEpochMilli(), OutageReminder.triggerMillis(it.id))
        }
    }

    @Test fun outageAtMidnightHasReminders() {
        val days = listOf(card("14:00-18:00"), card("00:00-04:00", "20:00-23:59", date = "2026-12-25"))
        val triggers = planReminders(listOf("Дім" to days), at(19)).map { it.trigger }
        assertEquals(listOf(at(23, 30), at(23, 40), at(23, 50)), triggers.take(3))
        assertEquals(6, triggers.size)
    }

    @Test fun outageThatGoesOnAfterMidnightDoesNotStartAgain() {
        for (end in listOf("23:59", "24:00")) {
            val days = listOf(card("20:00-$end"), card("00:00-04:00", "12:00-16:00", date = "2026-12-25"))
            assertEquals(listOf(at(20), at(12).plusDays(1)), planReminders(listOf("Дім" to days), at(19)).map { it.start }.distinct())
        }
    }

    private fun json(text: String) = JsonParser.parseString(text).asJsonObject

    private fun startsTomorrow(section: String, tomorrow: String?, group: String, today: JsonObject = card("14:00-18:00")) =
        tomorrowElectricity(ukrainian, json(section), tomorrow?.let(::json), today, "Зелена", group, at(19))
            ?.let { planReminders(listOf("Дім" to listOf(it)), at(19)) }?.map { it.start }?.distinct()

    @Test fun tomorrowOfANaftogazGroupComesFromTheGeneralStatus() {
        val status = """{"type":"GROUP_SCHEDULE","date":"2026-12-25","groups":{"2.1":{"status":"OFF","outages":["00:00-04:00"]}}}"""
        assertEquals(listOf(at(0).plusDays(1)), startsTomorrow("{}", status, "2.1"))
        assertEquals(emptyList<LocalDateTime>(), startsTomorrow("{}", status, "3.1"))
        assertEquals(null, startsTomorrow("{}", null, "2.1"))
        // After midnight the saved schedule is about today, and a newer one wins.
        assertEquals(null, startsTomorrow("{}", status, "2.1", today = card("06:00-08:00", date = "2026-12-25")))
        // An accident of today does not hide the schedule of tomorrow.
        val accident = """{"notices":[{"id":"1","kind":"emergency","start":"2026-12-24T18:00:00+02:00","end":"2026-12-24T21:00:00+02:00","scope":"GROUPS","groups":["2.1"]}]}"""
        assertEquals(listOf(at(0).plusDays(1)), startsTomorrow(accident, status, "2.1"))
    }

    @Test fun tomorrowOfALvivoblenergoAddressComesWithItsSection() {
        val section = """{"date":"2026-12-24","outages":[],"tomorrow":{"date":"2026-12-25","outages":["00:00-02:30"]}}"""
        assertEquals(listOf(at(0).plusDays(1)), startsTomorrow(section, null, "loe:1.1"))
        assertEquals(null, startsTomorrow("""{"date":"2026-12-24","tomorrow":null}""", null, "loe:1.1"))
    }

    private fun scheduled(vararg hours: String, date: String = "2026-12-24") =
        card(*hours, date = date).apply { addProperty("has_schedule", true) }

    @Test fun theCountdownToTheReturnComesHalfAnHourBefore() {
        val cards = listOf("Дім" to listOf(scheduled("14:00-16:00", "16:00-18:00")), "Дача" to listOf(scheduled("17:45-18:00")))
        assertTrue(powerReturns(cards, at(15, 45)).isEmpty())
        assertTrue(powerReturns(cards, at(17, 29)).isEmpty())
        assertEquals(listOf(PowerReturn(at(18), listOf("Дім"))), powerReturns(cards, at(17, 30)))
        // An outage shorter than half an hour has not started before that.
        assertEquals(listOf(PowerReturn(at(18), listOf("Дім", "Дача"))), powerReturns(cards, at(17, 45)))
        assertTrue(powerReturns(cards, at(18)).isEmpty())
        assertEquals(listOf(at(17, 30)), outagePeriods(cards.first().second).map { it.returnTrigger })
    }

    @Test fun anOutageUntilMidnightNeedsTheNextSchedule() {
        val today = scheduled("20:00-24:00")
        assertTrue(powerReturns(listOf("Дім" to listOf(today)), at(23, 45)).isEmpty())
        // The schedule of tomorrow does not cover this group yet.
        assertTrue(powerReturns(listOf("Дім" to listOf(today, card(date = "2026-12-25").apply { addProperty("has_schedule", false) })), at(23, 45)).isEmpty())
        val midnight = LocalDateTime.of(2026, 12, 25, 0, 0)
        assertEquals(midnight, powerReturns(listOf("Дім" to listOf(today, scheduled(date = "2026-12-25"))), at(23, 45)).single().end)
        val next = scheduled("00:00-00:20", date = "2026-12-25")
        assertTrue(powerReturns(listOf("Дім" to listOf(today, next)), at(23, 45)).isEmpty())
        val evening = powerReturns(listOf("Дім" to listOf(today, next)), at(23, 55)).single()
        assertEquals(midnight.plusMinutes(20), evening.end)
        // After midnight only the new day is known, and the notification must stay the same.
        assertEquals(evening.key, powerReturns(listOf("Дім" to listOf(next)), midnight.plusMinutes(5)).single().key)
    }

    @Test fun aGuessedEndHasNoCountdown() {
        val accident = scheduled("14:00-17:00").apply {
            getAsJsonArray("intervals").first().asJsonObject.addProperty("end_known", false)
        }
        assertTrue(powerReturns(listOf("Дім" to listOf(accident)), at(16, 45)).isEmpty())
        assertEquals(listOf(OutagePeriod(at(14), null)), outagePeriods(listOf(accident)))
    }
}
