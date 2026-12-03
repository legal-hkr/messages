package sh.hnet.messages.model

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** The schedule menu's ready times (SPEC §5.13): tomorrow at 8:00, and the next working day at 8:00 when that isn't tomorrow. Pure, tested on the JVM. */
object Schedule {
    private val MORNING: LocalTime = LocalTime.of(8, 0)

    /** Tomorrow, 8:00. */
    fun tomorrow(now: ZonedDateTime): ZonedDateTime = now.toLocalDate().plusDays(1).atTime(MORNING).atZone(now.zone)

    /** The next working day (Monday to Friday) after today, 8:00; null when that is tomorrow (the menu shows it once). */
    fun nextWorkingDay(now: ZonedDateTime): ZonedDateTime? {
        var day: LocalDate = now.toLocalDate().plusDays(1)
        while (day.dayOfWeek == DayOfWeek.SATURDAY || day.dayOfWeek == DayOfWeek.SUNDAY) day = day.plusDays(1)
        if (day == now.toLocalDate().plusDays(1)) return null
        return day.atTime(MORNING).atZone(now.zone)
    }

    /** A picked date and time as a moment, or null when it isn't in the future (SPEC §5.13: past times not allowed). */
    fun pick(date: LocalDate, time: LocalTime, zone: ZoneId, now: Long): Long? = date.atTime(time).atZone(zone).toInstant().toEpochMilli().takeIf { it > now }

    /** How late a message may go and still count as on time (LOGIKA §13: "Sent late" after that). */
    const val LATE_MS = 5 * 60_000L
}
