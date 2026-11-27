package com.example.weeklytotals.data

object Rollover {

    /** The adjustment carrying last week's overage into [weekStartDate], or null when last week stayed within budget. */
    fun adjustment(weekStartDate: String, previousTotal: Double, budget: Double): Transaction? {
        if (previousTotal <= budget) return null
        return Transaction(
            weekStartDate = weekStartDate,
            category = "ADJUSTMENT",
            amount = previousTotal - budget,
            isAdjustment = true,
            createdAt = WeekCalculator().adjustmentCreatedAt(weekStartDate)
        )
    }
}
