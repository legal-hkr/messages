package sh.hnet.messages.ui.components

import android.content.Context
import android.icu.text.DateFormat
import android.text.format.DateFormat as SystemDateFormat
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date
import java.util.Locale
import sh.hnet.messages.R
import sh.hnet.messages.model.DayName
import sh.hnet.messages.model.ListTime
import sh.hnet.messages.model.Times

/** The time of day in the phone's 12- or 24-hour format. */
fun timeOfDay(context: Context, millis: Long): String = SystemDateFormat.getTimeFormat(context).format(Date(millis))

private fun skeleton(pattern: String, locale: Locale, millis: Long): String = DateFormat.getInstanceForSkeleton(pattern, locale).format(Date(millis))

/** A time as the list writes it (SPEC §5.2.1): today the time, within six days the weekday, else "Nov 24", another year's "Nov 24, 2025". */
@Composable
fun listTime(millis: Long, now: Long = System.currentTimeMillis()): String {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    return when (Times.listTime(millis, now, ZoneId.systemDefault())) {
        ListTime.TIME -> timeOfDay(context, millis)
        ListTime.WEEKDAY -> skeleton("EEE", locale, millis)
        ListTime.DATE -> skeleton("MMMd", locale, millis)
        ListTime.DATE_WITH_YEAR -> skeleton("yMMMd", locale, millis)
    }
}

/** A day separator's words (SPEC §4.1): Today, Yesterday, the weekday within the week, else the date, with the year when it isn't this year's. */
@Composable
fun dayLabel(day: LocalDate, today: LocalDate = LocalDate.now()): String {
    val locale = LocalConfiguration.current.locales[0]
    val millis = day.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
    return when (Times.dayName(day, today)) {
        DayName.TODAY -> stringResource(R.string.label_today)
        DayName.YESTERDAY -> stringResource(R.string.label_yesterday)
        DayName.WEEKDAY -> skeleton("EEEE", locale, millis).replaceFirstChar { it.titlecase(locale) }
        DayName.DATE -> skeleton("MMMMd", locale, millis)
        DayName.DATE_WITH_YEAR -> skeleton("yMMMMd", locale, millis)
    }
}

/** A date and time in full ("Mon, Nov 30, 8:00"), for expiries and details. */
@Composable
fun dateTime(millis: Long): String {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    return skeleton("EEEMMMd", locale, millis) + ", " + timeOfDay(context, millis)
}
