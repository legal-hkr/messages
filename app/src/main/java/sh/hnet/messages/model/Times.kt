package sh.hnet.messages.model

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** How a time is written in the list (SPEC §5.2.1): today the time, within six days the weekday, else the date, with the year when it isn't this year's. */
enum class ListTime { TIME, WEEKDAY, DATE, DATE_WITH_YEAR }

/** How a day separator names its day (SPEC §4.1). */
enum class DayName { TODAY, YESTERDAY, WEEKDAY, DATE, DATE_WITH_YEAR }

/** Which of the forms applies; the words and patterns are the UI's. No Android, tested on the JVM. */
object Times {
    fun listTime(millis: Long, now: Long, zone: ZoneId): ListTime {
        val day = day(millis, zone)
        val today = day(now, zone)
        val days = ChronoUnit.DAYS.between(day, today)
        return when {
            days <= 0L -> ListTime.TIME
            days <= 6L -> ListTime.WEEKDAY
            day.year == today.year -> ListTime.DATE
            else -> ListTime.DATE_WITH_YEAR
        }
    }

    fun dayName(day: LocalDate, today: LocalDate): DayName {
        val days = ChronoUnit.DAYS.between(day, today)
        return when {
            days <= 0L -> DayName.TODAY
            days == 1L -> DayName.YESTERDAY
            days <= 6L -> DayName.WEEKDAY
            day.year == today.year -> DayName.DATE
            else -> DayName.DATE_WITH_YEAR
        }
    }

    fun day(millis: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()
}
