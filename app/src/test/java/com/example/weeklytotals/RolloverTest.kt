package com.example.weeklytotals

import com.example.weeklytotals.data.Rollover
import com.example.weeklytotals.data.WeekCalculator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.util.TimeZone

class RolloverTest {

    private val budget = 650.0
    private val weekStart = "2026-11-28"
    private val expectedCreatedAt = Instant.parse("2026-11-28T00:00:00Z").toEpochMilli()

    @Test
    fun `adjustmentCreatedAt is UTC midnight of the week start in any time zone`() {
        assertEquals(1795824000000L, expectedCreatedAt)
        val original = TimeZone.getDefault()
        try {
            for (zone in listOf("Asia/Kolkata", "America/Toronto")) {
                TimeZone.setDefault(TimeZone.getTimeZone(zone))
                assertEquals(zone, expectedCreatedAt, WeekCalculator().adjustmentCreatedAt(weekStart))
            }
        } finally {
            TimeZone.setDefault(original)
        }
    }

    @Test
    fun `adjustment has the same createdAt whenever it is computed`() {
        val first = Rollover.adjustment(weekStart, 700.0, budget)
        Thread.sleep(5)
        val second = Rollover.adjustment(weekStart, 700.0, budget)

        assertNotNull(first)
        assertEquals(expectedCreatedAt, first!!.createdAt)
        assertEquals(first.createdAt, second!!.createdAt)
    }

    @Test
    fun `no adjustment when previous week is exactly at budget`() {
        assertNull(Rollover.adjustment(weekStart, budget, budget))
    }

    @Test
    fun `no adjustment when previous week is under budget`() {
        assertNull(Rollover.adjustment(weekStart, 400.0, budget))
    }

    @Test
    fun `adjustment carries the overage into the new week`() {
        val adjustment = Rollover.adjustment(weekStart, 712.5, budget)!!

        assertEquals(62.5, adjustment.amount, 0.001)
        assertEquals(weekStart, adjustment.weekStartDate)
        assertEquals("ADJUSTMENT", adjustment.category)
        assertTrue(adjustment.isAdjustment)
    }
}
