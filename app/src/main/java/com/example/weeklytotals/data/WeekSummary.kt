package com.example.weeklytotals.data

data class WeekSummary(
    val weekStartDate: String,
    val spent: Double,
    val carriedIn: Double,
    val total: Double,
    val saved: Double,
    val over: Double,
    val categoryTotals: List<CategoryTotal>
) {
    companion object {

        fun of(weekStartDate: String, transactions: List<Transaction>, budget: Double): WeekSummary {
            val entries = transactions.filter { !it.isAdjustment }
            val spent = entries.sumOf { it.amount }
            val carriedIn = transactions.filter { it.isAdjustment }.sumOf { it.amount }
            val total = spent + carriedIn
            val categoryTotals = entries
                .groupBy { it.category }
                .map { (category, txns) -> CategoryTotal(category, txns.sumOf { it.amount }) }
                .sortedByDescending { it.total }
            return WeekSummary(
                weekStartDate = weekStartDate,
                spent = spent,
                carriedIn = carriedIn,
                total = total,
                saved = savings(total, budget),
                over = if (total > budget) total - budget else 0.0,
                categoryTotals = categoryTotals
            )
        }

        /** Leftover budget for a week. A week with nothing spent saves nothing. */
        fun savings(total: Double, budget: Double): Double =
            if (total > 0 && total < budget) budget - total else 0.0
    }
}
