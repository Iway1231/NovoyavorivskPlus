package com.iway1231.novoyavorivskplus

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class OutageNoticesTest {
    private val schedule = json(
        """{"type":"GROUP_SCHEDULE","date":"2026-12-24","intervals":null,"groups":{
            "2.1":{"status":"OFF","outages":["18:00-20:00"]},"2.2":{"status":"ON","outages":[]}}}"""
    )
    private val accident = notice(""""scope":"GROUPS","groups":["2.1"]""")
    private val college = """"scope":"PLACES","addresses":[{"street":"т шевченка","buildings":["24","26","28","9A"]}]"""

    private fun json(text: String): JsonObject = JsonParser.parseString(text).asJsonObject
    private fun at(hour: Int, minute: Int = 0) = LocalDateTime.of(2026, 12, 24, hour, minute)

    private fun notice(
        target: String, kind: String = "emergency", start: String = "2026-12-24T09:00:00+02:00", end: String = "2026-12-24T12:00:00+02:00",
        endKnown: Boolean = false, estimated: Boolean = !endKnown, restored: String? = null, id: String = "nya/1"
    ) = """{"id":"$id","kind":"$kind","reason":"У зв’язку з аварією","start":"$start","end":"$end","end_known":$endKnown,
        "end_estimated":$estimated,"restored_at":${restored?.let { "\"$it\"" }},$target}"""

    private fun home(vararg notices: String) =
        json("""{"id":"electricity","status":"UNKNOWN","outages":[],"notices":[${notices.joinToString(",")}]}""")

    private fun card(
        now: LocalDateTime, home: JsonObject, status: JsonObject? = schedule, address: String = "Т. Шевченка, буд. 24", group: String = "2.1"
    ) = addressSpecificElectricity(ukrainian, home, status, address, group, now)

    private fun JsonObject.state() = get("status").asString
    private fun JsonObject.hours() = getAsJsonArray("intervals").map { it.asJsonObject.get("from_time").asString + "-" + it.asJsonObject.get("to_time").asString }
    private fun match(target: String, address: String, group: String = "1.2") =
        outageNotices(home(notice(target)), address, group).firstOrNull()?.match ?: NoticeMatch.NONE

    @Test fun accidentIsShownEvenWithoutASchedule() {
        for (status in listOf(null, JsonObject(), json(schedule.toString().replace("12-24", "12-23")))) {
            val card = card(at(10), home(accident), status)
            assertEquals("OFF", card.state())
            assertEquals("2026-12-24", card.get("date").asString)
            assertEquals(listOf("09:00-12:00"), card.hours())
            val shown = cardNotices(card).single()
            assertEquals("Аварійне відключення", shown.title)
            assertEquals("з 09:00, час увімкнення невідомий", shown.hours)
            assertEquals("У зв’язку з аварією", shown.reason)
        }
        assertEquals("Не вдалося перевірити відключення", card(at(10), home(), null).get("title").asString)
    }

    @Test fun accidentAddsToTheScheduleOfItsGroupOnly() {
        assertEquals(listOf("18:00-20:00", "09:00-12:00"), card(at(10), home(accident)).hours())
        assertEquals("ON", card(at(10), home(accident), group = "2.2").state())
        assertTrue(cardNotices(card(at(10), home(accident), group = "2.2")).isEmpty())
        assertTrue(outageNotices(home(accident), "Львів, Зелена, буд. 1", "loe:2.1").isEmpty())
        // The status repeats the outage; it must not appear twice with other hours.
        val status = json(schedule.toString().replace("\"intervals\":null", """"intervals":[{"from_time":"09:00","to_time":"12:30",
            "status":"OFF","notice_id":"nya/1","naftogaz":{"group":"2.1"}}]"""))
        assertEquals(listOf("18:00-20:00", "09:00-12:00"), card(at(10), home(accident), status).hours())
        assertEquals(listOf("18:00-20:00", "09:00-12:30"), card(at(10), home(), status).hours())
    }

    @Test fun powerIsNotPromisedWhenNobodyKnowsTheEnd() {
        assertEquals(WidgetForecast.OffWithoutEnd, widgetState(card(at(10), home(accident)), at(10)).forecast)
        assertEquals("Зараз є відключення", scheduleSummary(ukrainian, card(at(10), home(accident)), at(10)))
        // Midnight ends only the day of the schedule, not the accident.
        val evening = card(at(22), home(accident.replace("T09", "T21").replace("24T12", "25T00")))
        assertEquals(listOf("18:00-20:00", "21:00-24:00"), evening.hours())
        assertEquals("Зараз є відключення", scheduleSummary(ukrainian, evening, at(22)))
        assertEquals(WidgetForecast.OffWithoutEnd, widgetState(evening, at(22)).forecast)
        val later = card(at(13), home(accident))
        assertEquals("UNKNOWN", later.state())
        assertEquals("Можливе відключення поза графіком", later.get("subtitle").asString)

        val restored = notice(""""scope":"GROUPS","groups":["2.1"]""", end = "2026-12-24T09:40:00+02:00", endKnown = true, restored = "2026-12-24T09:40:00+02:00")
        assertEquals("ON", card(at(10), home(restored)).state())
        assertEquals("Світло відновлено о 09:40", cardNotices(card(at(10), home(restored))).single().hours)
    }

    @Test fun unclearNoticeLeavesTheStateUnconfirmed() {
        val unclear = home(notice(""""scope":"UNKNOWN""""))
        assertEquals("UNKNOWN", card(at(10), unclear).state())
        assertEquals("OFF", card(at(18), unclear).state())
        assertEquals(listOf("18:00-20:00"), card(at(10), unclear).hours())
        assertTrue(cardNotices(card(at(10), unclear)).single().isPossible)
        assertTrue(cardNotices(card(at(10), home(notice(""""scope":"OTHER"""")))).isEmpty())
    }

    @Test fun repairWorksConcernOnlyTheListedBuildings() {
        assertEquals(NoticeMatch.CERTAIN, match(college, "Т. Шевченка, буд. 24"))
        assertEquals(NoticeMatch.CERTAIN, match(college, "Т. Шевченка, буд. 9-А"))
        assertEquals(NoticeMatch.CERTAIN, match(college, "Новояворівськ, Тараса Шевченка, буд. 26"))
        assertEquals(NoticeMatch.NONE, match(college, "Т. Шевченка, буд. 2"))
        assertEquals(NoticeMatch.NONE, match(college, "С. Бандери, буд. 24"))
        assertEquals(NoticeMatch.POSSIBLE, match(college, "Т. Шевченка"))
        val street = """"scope":"PLACES","addresses":[{"street":"і франка","buildings":[]}]"""
        assertEquals(NoticeMatch.CERTAIN, match(street, "Івана Франка, буд. 1"))
        assertEquals(NoticeMatch.NONE, match(street, ""))
    }

    @Test fun villageStreetIsNotTheStreetOfTheTown() {
        val village = """"scope":"PLACES","addresses":[{"street":"лісова","buildings":[],"locality":"шкло","group":"1.2"}]"""
        assertEquals(NoticeMatch.CERTAIN, match(village, "Лісова"))
        assertEquals(NoticeMatch.NONE, match(village, "Лісова, буд. 5", group = "3.2"))
        assertEquals(NoticeMatch.POSSIBLE, match(village, "Шкло"))
    }

    @Test fun placesAreComparedByTheirWholeName() {
        val place = """"scope":"PLACES","entities":[{"type":"residential_area","name":"Житловий масив «Дачі»","group":"1.2"}]"""
        assertEquals(NoticeMatch.CERTAIN, match(place, "Житловий масив «Дачі»"))
        assertEquals(NoticeMatch.NONE, match(place, "Житловий масив «Дачі 2»"))
        val except = """"scope":"GROUPS","groups":["3.1"],"except_entities":[{"name":"Житловий масив К-4","group":"3.1"}]"""
        assertEquals(NoticeMatch.NONE, match(except, "Житловий масив К-4", "3.1"))
        assertEquals(NoticeMatch.CERTAIN, match(except, "Львівська, буд. 1", "3.1"))
    }

    @Test fun hoursNameTheDayWhenItIsNotToday() {
        fun hours(start: String, end: String, estimated: Boolean = false) =
            outageNotices(home(notice(college, start = start, end = end, endKnown = true, estimated = estimated)), "Т. Шевченка, буд. 24", "2.1")
                .single().hours(ukrainian, at(8).toLocalDate())
        assertEquals("09:00–13:00", hours("2026-12-24T09:00:00+02:00", "2026-12-24T13:00:00+02:00"))
        assertEquals("28.12, 09:00–13:00", hours("2026-12-28T09:00:00+02:00", "2026-12-28T13:00:00+02:00"))
        assertEquals("22:00 – орієнтовно 25.12, 02:00", hours("2026-12-24T22:00:00+02:00", "2026-12-25T02:00:00+02:00", estimated = true))
        val overnight = home(notice(college, start = "2026-12-24T22:00:00+02:00", end = "2026-12-25T02:00:00+02:00", endKnown = true))
        assertEquals(listOf("18:00-20:00", "22:00-24:00"), card(at(10), overnight).hours())
        assertEquals(listOf("00:00-02:00"), card(at(1).plusDays(1), overnight).hours())
    }

    @Test fun eachNoticeAndItsEndAreAnnouncedOnce() {
        fun found(vararg notices: String) = listOf("Дім" to "2.1", "Робота" to "2.1", "Дача" to "2.2").map { (name, group) ->
            name to outageNotices(home(*notices), "Т. Шевченка, буд. 24", group)
        }
        val first = noticeNews(found(accident), emptyList(), at(10)).single()
        assertEquals(listOf("Дім", "Робота"), first.places)
        assertEquals(
            "Аварійне відключення" to "Дім, Робота: з 09:00, час увімкнення невідомий\nУ зв’язку з аварією",
            noticeNewsText(ukrainian, first, at(10))
        )
        assertTrue(noticeNews(found(accident), listOf(first.key), at(10)).isEmpty())
        assertTrue(noticeNews(found(accident), emptyList(), at(12)).isEmpty())

        val restored = notice(""""scope":"GROUPS","groups":["2.1"]""", end = "2026-12-24T10:20:00+02:00", endKnown = true, restored = "2026-12-24T10:20:00+02:00")
        assertTrue(noticeNews(found(restored), emptyList(), at(11)).isEmpty())
        val end = noticeNews(found(restored), listOf(first.key), at(11)).single()
        assertEquals("Світло відновлено о 10:20" to "Дім, Робота", noticeNewsText(ukrainian, end, at(11)))
        assertTrue(noticeNews(found(restored), listOf(first.key, end.key), at(11)).isEmpty())
    }

    @Test fun accidentIsNotAChangeOfTheSchedule() {
        val plain = card(at(10), home())
        assertEquals(ScheduleChange.NONE, scheduleChange(plain, card(at(10), home(accident)), at(10)))
        assertEquals(ScheduleChange.NONE, scheduleChange(card(at(10), home(accident)), plain, at(10)))
        // The first schedule of a day that began with an accident is a new one.
        assertEquals(ScheduleChange.PUBLISHED, scheduleChange(card(at(10), home(accident), null), plain, at(10)))
    }

    @Test fun cancelledScheduleIsReported() {
        val free = json(schedule.toString().replace("""["18:00-20:00"]""", "[]"))
        assertEquals(ScheduleChange.CANCELLED, scheduleChange(card(at(10), home()), card(at(10), home(), free), at(10)))
        assertEquals(ScheduleChange.CANCELLED, scheduleChange(card(at(10), home()), card(at(10), home(accident), json("""{"type":"DAILY_STATUS","date":"2026-12-24"}""")), at(10)))
        // The outage has simply ended, or its hours could not be read.
        assertEquals(ScheduleChange.NONE, scheduleChange(card(at(20), home()), card(at(20), home(), free), at(20)))
        val unread = json(free.toString().replace(""""status":"OFF"""", """"status":"UNKNOWN""""))
        assertEquals(ScheduleChange.NONE, scheduleChange(card(at(10), home()), card(at(10), home(), unread), at(10)))
        assertEquals(ScheduleChange.NONE, scheduleChange(card(at(10), home()), card(at(10), home(), json("""{"type":"PLANNED_OUTAGE","date":"2026-12-24"}""")), at(10)))
    }

    @Test fun scheduleNotificationNamesHoursAndReason() {
        val evening = listOf(18 * 60 to 20 * 60, 22 * 60 to 24 * 60)
        val news = listOf(
            ScheduleNews("Дім", ScheduleChange.CHANGED, evening), ScheduleNews("Робота", ScheduleChange.CHANGED, evening),
            ScheduleNews("Дача", ScheduleChange.CANCELLED, emptyList())
        )
        assertEquals(
            "Увага: графік змінився" to "Дім, Робота: 18:00–20:00, 22:00–00:00\nДача: відключень більше немає\nЗа командою НЕК",
            scheduleNewsText(ukrainian, news, "За командою НЕК")
        )
        assertEquals("Відключення скасовано", scheduleNewsText(ukrainian, news.takeLast(1), null).first)
        assertEquals("З’явився новий графік" to "Дім: 18:00–20:00, 22:00–00:00",
            scheduleNewsText(ukrainian, listOf(ScheduleNews("Дім", ScheduleChange.PUBLISHED, evening)), "стара причина"))
    }

    @Test fun cardTellsWhenAndWhyTheScheduleChanged() {
        fun changed(cancelled: Boolean, reason: String) = card(at(15), home(), json(schedule.toString().dropLast(1) +
            ""","change":{"published_at":"2026-12-24T14:05:00+02:00","cancelled":$cancelled,"reason":$reason}}""")).get("change_text")?.asString
        assertEquals("Графік змінено о 14:05. За командою НЕК", changed(false, "\"За командою НЕК\""))
        assertEquals("Відключення скасовано о 14:05", changed(true, "null"))
        assertNull(card(at(15), home()).get("change_text"))
        assertFalse(card(at(15), home()).has("notices"))
    }
}
