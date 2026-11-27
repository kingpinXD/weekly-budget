package com.example.weeklytotals

import com.example.weeklytotals.util.EntryTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class EntryTimeTest {

    private val toronto = TimeZone.getTimeZone("America/Toronto")

    private fun at(year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int = 0, zone: TimeZone = toronto): Long =
        Calendar.getInstance(zone).apply {
            clear()
            set(year, month - 1, day, hour, minute, second)
        }.timeInMillis

    private fun format(createdAt: Long, now: Long, locale: Locale = Locale.US, is24h: Boolean = false, zone: TimeZone = toronto) =
        EntryTime.format(createdAt, locale, zone, is24h, now).replace(' ', ' ').replace(' ', ' ')

    private val evening = at(2026, 11, 26, 18, 0)

    @Test
    fun `today in 12 hour time`() {
        assertEquals("Today · 2:14 PM", format(at(2026, 11, 26, 14, 14), evening))
    }

    @Test
    fun `today in 24 hour time`() {
        assertEquals("Today · 14:14", format(at(2026, 11, 26, 14, 14), evening, is24h = true))
    }

    @Test
    fun `yesterday shows the word yesterday`() {
        assertEquals("Yesterday · 11:59 PM", format(at(2026, 11, 25, 23, 59), evening))
    }

    @Test
    fun `midnight belongs to the new day`() {
        val justAfterMidnight = at(2026, 11, 26, 0, 1)
        assertEquals("Today · 12:00 AM", format(at(2026, 11, 26, 0, 0), justAfterMidnight))
        assertEquals("Today · 00:00", format(at(2026, 11, 26, 0, 0), justAfterMidnight, is24h = true))
        assertEquals("Yesterday · 11:59 PM", format(at(2026, 11, 25, 23, 59, 59), justAfterMidnight))
    }

    @Test
    fun `two days ago shows weekday and date without year`() {
        assertEquals("Sun, Nov 22 · 11:20 AM", format(at(2026, 11, 22, 11, 20), evening))
    }

    @Test
    fun `yesterday across a year boundary`() {
        assertEquals("Yesterday · 10:00 PM", format(at(2025, 12, 31, 22, 0), at(2026, 1, 1, 9, 0)))
    }

    @Test
    fun `older entry from last year shows the year`() {
        assertEquals("Tue, Dec 30, 2025 · 10:00 PM", format(at(2025, 12, 30, 22, 0), at(2026, 1, 1, 9, 0)))
    }

    @Test
    fun `uk locale uses its own order and clock`() {
        assertEquals("Sun, 22 Nov · 11:20", format(at(2026, 11, 22, 11, 20), evening, Locale.UK, is24h = true))
        assertEquals("Today · 2:14 pm", format(at(2026, 11, 26, 14, 14), evening, Locale.UK))
        assertEquals("Tue, 30 Dec 2025 · 22:00", format(at(2025, 12, 30, 22, 0), at(2026, 1, 1, 9, 0), Locale.UK, is24h = true))
    }

    @Test
    fun `day is decided in the given time zone`() {
        val utc = TimeZone.getTimeZone("UTC")
        val createdAt = at(2026, 11, 26, 3, 0, zone = utc)
        val now = at(2026, 11, 26, 12, 0, zone = utc)
        assertEquals("Today · 3:00 AM", format(createdAt, now, zone = utc))
        assertEquals("Yesterday · 10:00 PM", format(createdAt, now, zone = toronto))
    }

    @Test
    fun `other locales produce text containing the minute`() {
        val createdAt = at(2026, 11, 20, 9, 37)
        for (locale in listOf(Locale.FRANCE, Locale.GERMANY, Locale.JAPAN, Locale("hi", "IN"), Locale.CHINA)) {
            for (is24h in listOf(true, false)) {
                val text = format(createdAt, evening, locale, is24h)
                assertTrue("$locale $is24h: $text", text.isNotBlank() && text.contains("37"))
            }
        }
    }
}
