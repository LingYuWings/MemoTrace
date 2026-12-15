package com.lingyuwings.memotrace.ui

import android.content.res.Resources
import android.icu.text.DateTimePatternGenerator
import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import com.lingyuwings.memotrace.R
import java.time.DateTimeException
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle

/** The journal stores wall times at the place of capture. Locale changes affect presentation only. */
internal class JournalDates(private val resources: Resources, use24Hour: Boolean) {
    private val locale = resources.configuration.locales[0]
    private val patterns = DateTimePatternGenerator.getInstance(locale)
    private fun formatter(skeleton: String) = DateTimeFormatter.ofPattern(patterns.getBestPattern(skeleton), locale)

    private val fullDate = formatter("yMMMd")
    private val shortDate = formatter("MMMd")
    private val clock = formatter(if (use24Hour) "Hm" else "hm")
    private val preciseClock = formatter(if (use24Hour) "Hms" else "hms")

    fun date(day: LocalDate): String = fullDate.format(day)
    fun monthDay(day: LocalDate): String = shortDate.format(day)
    fun dateTime(value: LocalDateTime): String = date(value.toLocalDate()) + " " + clock.format(value)

    fun heading(day: LocalDate, omitYear: Boolean = false): String = resources.getString(
        R.string.day_heading,
        if (omitYear) monthDay(day) else date(day),
        day.dayOfWeek.getDisplayName(TextStyle.SHORT, locale),
    )

    fun galleryHeading(day: LocalDate, today: LocalDate): String = when (day) {
        today -> resources.getString(R.string.album_today)
        today.minusDays(1) -> resources.getString(R.string.album_yesterday)
        else -> heading(day, omitYear = day.year == today.year)
    }

    fun range(first: LocalDate?, last: LocalDate?): String? {
        val start = first ?: last ?: return null
        val end = last ?: start
        return when {
            start == end -> date(start)
            start.year != end.year -> date(start) + " – " + date(end)
            locale.language == "zh" -> date(start) + " – " + monthDay(end)
            else -> monthDay(start) + " – " + date(end)
        }
    }

    fun capture(text: String?, includeWeekday: Boolean = false, seconds: Boolean = false): String? {
        val stamp = text?.trim() ?: return null
        val day = parsePhotoDate(stamp) ?: return null
        val label = if (includeWeekday) heading(day) else date(day)
        if (stamp.length < 16 || stamp[10] != ' ') return label
        val time = try {
            LocalTime.parse(stamp.substring(11, if (stamp.length >= 19) 19 else 16))
        } catch (_: DateTimeException) {
            return label
        }
        val formatted = if (seconds && stamp.length >= 19) preciseClock.format(time) else clock.format(time)
        return label + (if (includeWeekday) " · " else " ") + formatted
    }
}

@Composable
internal fun rememberJournalDates(): JournalDates {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    return remember(context, configuration) { JournalDates(context.resources, DateFormat.is24HourFormat(context)) }
}
