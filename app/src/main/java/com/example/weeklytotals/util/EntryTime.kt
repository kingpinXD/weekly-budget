package com.example.weeklytotals.util

import android.content.Context
import android.icu.text.DisplayContext
import android.icu.text.RelativeDateTimeFormatter
import android.icu.util.ULocale
import android.text.format.DateFormat
import com.example.weeklytotals.data.Users
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

object EntryTime {

    fun format(context: Context, createdAt: Long): String = format(
        createdAt,
        context.resources.configuration.locales[0],
        TimeZone.getDefault(),
        DateFormat.is24HourFormat(context),
        System.currentTimeMillis()
    )

    fun format(createdAt: Long, locale: Locale, timeZone: TimeZone, is24h: Boolean, now: Long): String {
        val today = startOfDay(now, timeZone)
        val entryDay = startOfDay(createdAt, timeZone)
        val yesterday = (today.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -1) }

        val day = when (entryDay.timeInMillis) {
            today.timeInMillis -> relativeDay(locale, RelativeDateTimeFormatter.Direction.THIS)
            yesterday.timeInMillis -> relativeDay(locale, RelativeDateTimeFormatter.Direction.LAST)
            else -> {
                val sameYear = entryDay.get(Calendar.YEAR) == today.get(Calendar.YEAR)
                pattern(locale, timeZone, if (sameYear) "EEEMMMd" else "yMMMEd").format(Date(createdAt))
            }
        }
        val time = pattern(locale, timeZone, if (is24h) "Hmm" else "hmma").format(Date(createdAt))
        return "$day · $time"
    }

    /** Appends who added the entry, e.g. "Today · 4:00 PM · Anu"; unknown creators add nothing. */
    fun withCreator(time: String, createdByEmail: String?): String =
        Users.nameFor(createdByEmail)?.let { "$time · $it" } ?: time

    private fun startOfDay(millis: Long, timeZone: TimeZone): Calendar =
        Calendar.getInstance(timeZone).apply {
            timeInMillis = millis
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }

    private fun pattern(locale: Locale, timeZone: TimeZone, skeleton: String) =
        SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, skeleton), locale).apply {
            this.timeZone = timeZone
        }

    private fun relativeDay(locale: Locale, direction: RelativeDateTimeFormatter.Direction): String =
        RelativeDateTimeFormatter.getInstance(
            ULocale.forLocale(locale),
            null,
            RelativeDateTimeFormatter.Style.LONG,
            DisplayContext.CAPITALIZATION_FOR_BEGINNING_OF_SENTENCE
        ).format(direction, RelativeDateTimeFormatter.AbsoluteUnit.DAY)
}
