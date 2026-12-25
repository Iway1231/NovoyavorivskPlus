package com.iway1231.novoyavorivskplus

import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId

/** Schedules are published in Kyiv time, whatever zone the phone is set to. */
internal val KYIV_ZONE: ZoneId = ZoneId.of("Europe/Kyiv")

internal fun currentKyivDate(clock: Clock = Clock.systemUTC()): String =
    LocalDate.now(clock.withZone(KYIV_ZONE)).toString()

/** The day to open the schedule on: a cached schedule of a past day must not hide today. */
internal fun initialScheduleDay(scheduleDate: LocalDate?, today: LocalDate): LocalDate =
    scheduleDate?.takeUnless { it.isBefore(today) } ?: today
