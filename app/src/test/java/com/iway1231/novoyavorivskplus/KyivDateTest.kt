package com.iway1231.novoyavorivskplus

import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

class KyivDateTest {
    @Test fun midnightUsesKyivRegardlessOfClockZone() {
        val instant = Instant.parse("2026-10-17T21:00:00Z")
        for (zone in listOf("America/New_York", "Asia/Tokyo", "UTC")) {
            assertEquals("2026-10-18", currentKyivDate(Clock.fixed(instant, ZoneId.of(zone))))
        }
    }

    @Test fun dateChangesAtKyivMidnight() {
        val before = Clock.fixed(Instant.parse("2026-10-17T20:59:59Z"), ZoneId.of("UTC"))
        val after = Clock.fixed(Instant.parse("2026-10-17T21:00:00Z"), ZoneId.of("UTC"))
        assertEquals("2026-10-17", currentKyivDate(before))
        assertEquals("2026-10-18", currentKyivDate(after))
    }

    @Test fun scheduleOpensOnTodayUnlessItIsForALaterDay() {
        val today = LocalDate.of(2026, 12, 25)
        assertEquals(today, initialScheduleDay(LocalDate.of(2026, 12, 23), today))
        assertEquals(today, initialScheduleDay(null, today))
        assertEquals(today, initialScheduleDay(today, today))
        assertEquals(today.plusDays(1), initialScheduleDay(today.plusDays(1), today))
    }

    @Test fun zoneNameIsKnownToOldPhones() = assertEquals("Europe/Kiev", KYIV_ZONE.id)
}
