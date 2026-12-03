package sh.hnet.messages.model

import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScheduleTest {
    private val zone = ZoneId.of("Europe/Warsaw")
    private fun at(date: String, time: String = "15:30") = ZonedDateTime.of(LocalDate.parse(date), LocalTime.parse(time), zone)

    @Test
    fun tomorrowMorning() {
        assertEquals(at("2026-12-04", "08:00"), Schedule.tomorrow(at("2026-12-03")))
    }

    @Test
    fun nextWorkingDay() {
        // Thursday: tomorrow is Friday, a working day – no second row
        assertNull(Schedule.nextWorkingDay(at("2026-12-03")))
        // Friday and Saturday: Monday
        assertEquals(at("2026-12-07", "08:00"), Schedule.nextWorkingDay(at("2026-12-04")))
        assertEquals(at("2026-12-07", "08:00"), Schedule.nextWorkingDay(at("2026-12-05")))
        // Sunday: tomorrow is Monday
        assertNull(Schedule.nextWorkingDay(at("2026-12-06")))
    }

    @Test
    fun onlyTheFuture() {
        val now = at("2026-12-03", "15:30").toInstant().toEpochMilli()
        assertNull(Schedule.pick(LocalDate.parse("2026-12-03"), LocalTime.parse("15:00"), zone, now))
        assertEquals(at("2026-12-03", "16:00").toInstant().toEpochMilli(), Schedule.pick(LocalDate.parse("2026-12-03"), LocalTime.parse("16:00"), zone, now))
    }
}
