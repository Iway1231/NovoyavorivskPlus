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
        val reminders = planReminders(listOf("Дім" to card("14:00-18:00"), "Дача" to card("16:00-18:00")), at(12))
        assertEquals(listOf(at(13, 30), at(13, 40), at(13, 50)), reminders.filter { it.places == listOf("Дім") }.map { it.trigger })
        assertEquals(listOf(at(15, 30), at(15, 40), at(15, 50)), reminders.filter { it.places == listOf("Дача") }.map { it.trigger })
        assertEquals(6, reminders.size)
    }

    @Test fun addressesWithTheSameStartShareOneReminder() {
        val reminders = planReminders(listOf("Дім" to card("14:00-18:00"), "Дача" to card("14:00-16:00")), at(12))
        assertEquals(3, reminders.size)
        assertTrue(reminders.all { it.places == listOf("Дім", "Дача") })
    }

    @Test fun overlappingAndAdjacentHoursAreOneOutage() {
        val reminders = planReminders(listOf("Дім" to card("16:00-18:00", "14:00-16:00", "15:00-17:00", "20:00-24:00")), at(12))
        assertEquals(listOf(at(14), at(20)), reminders.map { it.start }.distinct())
        assertEquals(6, reminders.size)
    }

    @Test fun remindersAreKeptUntilTheOutageStarts() {
        // Android may still hold the alarms of 13:30 and 13:40.
        assertEquals(listOf(30, 20, 10), planReminders(listOf("Дім" to card("14:00-18:00")), at(13, 45)).map { it.lead })
        assertTrue(planReminders(listOf("Дім" to card("14:00-18:00")), at(14)).isEmpty())
        assertTrue(planReminders(listOf("Дім" to card("14:00-18:00", date = "2026-12-23")), at(12)).isEmpty())
        assertTrue(planReminders(listOf("Дім" to JsonObject()), at(12)).isEmpty())
        // Tomorrow's schedule, including a reminder that falls on today.
        val tomorrow = planReminders(listOf("Дім" to card("00:00-04:00", date = "2026-12-25")), at(12))
        assertEquals(at(23, 30), tomorrow.first().trigger)
    }

    @Test fun remindersOfOneOutageShareANotification() {
        val reminders = planReminders(listOf("Дім" to card("14:00-18:00", "20:00-22:00")), at(12))
        assertEquals(listOf(3, 3), reminders.groupBy { it.notificationId }.map { it.value.size })
        assertEquals(reminders.map { it.start }.distinct().size, reminders.map { it.notificationId }.distinct().size)
        reminders.forEach { assertEquals(it.start.atZone(KYIV_ZONE).toInstant().toEpochMilli(), it.startMillis) }
    }

    @Test fun idIsStableUniqueAndKeepsTheTime() {
        val reminders = planReminders(listOf("Дім" to card("14:00-18:00", "20:00-22:00"), "Дача" to card("14:30-18:00")), at(12))
        assertEquals(9, reminders.map { it.id }.toSet().size)
        assertEquals(reminders.map { it.id }.toSet(),
            planReminders(listOf("Дача" to card("14:30-18:00"), "Дім" to card("14:00-18:00", "20:00-22:00")), at(12, 10)).map { it.id }.toSet())
        reminders.forEach {
            assertTrue(it.id > 0)
            assertEquals(it.trigger.atZone(KYIV_ZONE).toInstant().toEpochMilli(), OutageReminder.triggerMillis(it.id))
        }
    }
}
