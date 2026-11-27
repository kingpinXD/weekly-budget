package com.example.weeklytotals

import com.example.weeklytotals.data.CategoryTotal
import com.example.weeklytotals.data.Transaction
import com.example.weeklytotals.data.WeekCalculator
import com.example.weeklytotals.data.WeekSummary
import org.junit.Assert.assertEquals
import org.junit.Test

class WeekSummaryTest {

    private val budget = 650.0
    private val week = "2026-11-21"

    private fun entry(category: String, amount: Double) =
        Transaction(weekStartDate = week, category = category, amount = amount)

    private fun adjustment(amount: Double) =
        Transaction(weekStartDate = week, category = "ADJUSTMENT", amount = amount, isAdjustment = true)

    @Test
    fun `under budget saves the difference`() {
        val summary = WeekSummary.of(week, listOf(entry("FOOD", 300.0), entry("GAS", 100.0)), budget)

        assertEquals(400.0, summary.spent, 0.001)
        assertEquals(0.0, summary.carriedIn, 0.001)
        assertEquals(400.0, summary.total, 0.001)
        assertEquals(250.0, summary.saved, 0.001)
        assertEquals(0.0, summary.over, 0.001)
    }

    @Test
    fun `over budget saves nothing and reports the overage`() {
        val summary = WeekSummary.of(week, listOf(entry("FOOD", 700.0)), budget)

        assertEquals(0.0, summary.saved, 0.001)
        assertEquals(50.0, summary.over, 0.001)
    }

    @Test
    fun `exactly at budget saves nothing and is not over`() {
        val summary = WeekSummary.of(week, listOf(entry("FOOD", 650.0)), budget)

        assertEquals(0.0, summary.saved, 0.001)
        assertEquals(0.0, summary.over, 0.001)
    }

    @Test
    fun `carried-in adjustment counts toward the total but not toward spent`() {
        val summary = WeekSummary.of(week, listOf(adjustment(80.0), entry("FOOD", 500.0)), budget)

        assertEquals(500.0, summary.spent, 0.001)
        assertEquals(80.0, summary.carriedIn, 0.001)
        assertEquals(580.0, summary.total, 0.001)
        assertEquals(70.0, summary.saved, 0.001)
        assertEquals(listOf(CategoryTotal("FOOD", 500.0)), summary.categoryTotals)
    }

    @Test
    fun `refund reduces spent`() {
        val summary = WeekSummary.of(week, listOf(entry("FOOD", 300.0), entry("REFUND", -50.0)), budget)

        assertEquals(250.0, summary.spent, 0.001)
        assertEquals(400.0, summary.saved, 0.001)
    }

    @Test
    fun `empty week saves nothing`() {
        val summary = WeekSummary.of(week, emptyList(), budget)

        assertEquals(0.0, summary.total, 0.001)
        assertEquals(0.0, summary.saved, 0.001)
        assertEquals(0.0, summary.over, 0.001)
        assertEquals(emptyList<CategoryTotal>(), summary.categoryTotals)
    }

    @Test
    fun `category totals are grouped and largest first`() {
        val summary = WeekSummary.of(
            week,
            listOf(
                entry("GAS", 40.0),
                entry("FOOD", 100.0),
                entry("REFUND", -20.0),
                entry("GAS", 30.0),
                entry("FOOD", 25.0)
            ),
            budget
        )

        assertEquals(
            listOf(
                CategoryTotal("FOOD", 125.0),
                CategoryTotal("GAS", 70.0),
                CategoryTotal("REFUND", -20.0)
            ),
            summary.categoryTotals
        )
    }

    @Test
    fun `previousWeeks crosses a month boundary newest first`() {
        assertEquals(
            listOf("2026-11-21", "2026-11-14", "2026-11-07", "2026-10-31"),
            WeekCalculator().previousWeeks("2026-11-28", 4)
        )
    }

    @Test
    fun `previousWeeks crosses a year boundary`() {
        assertEquals(
            listOf("2026-01-03", "2025-12-27", "2025-12-20", "2025-12-13"),
            WeekCalculator().previousWeeks("2026-01-10", 4)
        )
    }
}
