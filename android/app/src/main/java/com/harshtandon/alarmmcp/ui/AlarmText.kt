package com.harshtandon.alarmmcp.ui

import android.icu.text.MeasureFormat
import android.icu.util.Measure
import android.icu.util.MeasureUnit
import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.harshtandon.alarmmcp.R
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** The time in the phone's zone and its 12- or 24-hour format. */
internal fun localTime(instant: Instant, clock: PhoneClock): String =
  instant.atZone(clock.zone).format(localizedFormat(if (clock.is24Hour) "Hm" else "hm"))

/** The weekday and date, led by Today or Tomorrow, with the year only when it is not this one. */
@Composable
internal fun dayAndDate(date: LocalDate, clock: PhoneClock): String {
  val today = clock.now.atZone(clock.zone).toLocalDate()
  val text =
    date.format(localizedFormat(if (date.year == today.year) "EEEEMMMMd" else "EEEEMMMMdy"))
  return when (date) {
    today -> stringResource(R.string.today, text)
    today.plusDays(1) -> stringResource(R.string.tomorrow, text)
    else -> text
  }
}

/**
 * The days, hours and minutes between the times the clock shows now and at the alarm, so an alarm at
 * 7:00 is one hour away for as long as the clock shows 6:00. A snoozed alarm can ring partway
 * through a minute. It is one minute away until it rings.
 */
internal fun timeUntil(alarmAt: Instant, now: Instant): String {
  val minutes =
    Duration.between(now.truncatedTo(ChronoUnit.MINUTES), alarmAt.truncatedTo(ChronoUnit.MINUTES))
      .toMinutes()
      .coerceAtLeast(1)
  val parts =
    listOf(
        Measure(minutes / (24 * 60), MeasureUnit.DAY),
        Measure(minutes / 60 % 24, MeasureUnit.HOUR),
        Measure(minutes % 60, MeasureUnit.MINUTE),
      )
      .filter { it.number.toLong() > 0 }
  return MeasureFormat.getInstance(Locale.getDefault(), MeasureFormat.FormatWidth.WIDE)
    .formatMeasures(*parts.toTypedArray())
}

private fun localizedFormat(fields: String): DateTimeFormatter {
  val locale = Locale.getDefault()
  return DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, fields), locale)
}
