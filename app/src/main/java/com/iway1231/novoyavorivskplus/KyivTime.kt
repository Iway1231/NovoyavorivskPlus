package com.iway1231.novoyavorivskplus

import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId

/**
 * Schedules are published in Kyiv time, whatever zone the phone is set to.
 * The old spelling is on purpose: "Europe/Kyiv" exists only in time zone data
 * from August 2022 on, and older phones crash on it. New data has both names.
 */
internal val KYIV_ZONE: ZoneId = ZoneId.of("Europe/Kiev")

internal fun currentKyivDate(clock: Clock = Clock.systemUTC()): String =
    LocalDate.now(clock.withZone(KYIV_ZONE)).toString()

/** The day to open the schedule on: a cached schedule of a past day must not hide today. */
internal fun initialScheduleDay(scheduleDate: LocalDate?, today: LocalDate): LocalDate =
    scheduleDate?.takeUnless { it.isBefore(today) } ?: today

/** The days to choose from: the week of [day], or the seven days up to [tomorrow] when its schedule is already in the next week. */
internal fun scheduleDays(day: LocalDate, tomorrow: LocalDate?): List<LocalDate> {
    val monday = day.minusDays((day.dayOfWeek.value - 1).toLong())
    val first = tomorrow?.minusDays(6)?.takeIf { it.isAfter(monday) } ?: monday
    return (0L..6L).map { first.plusDays(it) }
}
