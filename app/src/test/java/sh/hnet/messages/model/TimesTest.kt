package sh.hnet.messages.model

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

class TimesTest {
    private val zone = ZoneId.of("Europe/Warsaw")
    private val now = LocalDateTime.of(2026, 11, 29, 12, 0).atZone(zone).toInstant().toEpochMilli()

    private fun at(year: Int, month: Int, day: Int, hour: Int = 9) = LocalDateTime.of(year, month, day, hour, 0).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun listTimes() {
        assertEquals(ListTime.TIME, Times.listTime(at(2026, 11, 29, 0), now, zone))
        assertEquals(ListTime.WEEKDAY, Times.listTime(at(2026, 11, 28, 23), now, zone))
        assertEquals(ListTime.WEEKDAY, Times.listTime(at(2026, 11, 23), now, zone))
        assertEquals(ListTime.DATE, Times.listTime(at(2026, 11, 22), now, zone))
        assertEquals(ListTime.DATE, Times.listTime(at(2026, 1, 1), now, zone))
        assertEquals(ListTime.DATE_WITH_YEAR, Times.listTime(at(2025, 12, 31), now, zone))
    }

    @Test
    fun dayNames() {
        val today = LocalDate.of(2026, 11, 29)
        assertEquals(DayName.TODAY, Times.dayName(today, today))
        assertEquals(DayName.YESTERDAY, Times.dayName(today.minusDays(1), today))
        assertEquals(DayName.WEEKDAY, Times.dayName(today.minusDays(6), today))
        assertEquals(DayName.DATE, Times.dayName(today.minusDays(7), today))
        assertEquals(DayName.DATE_WITH_YEAR, Times.dayName(LocalDate.of(2025, 11, 29), today))
    }
}
