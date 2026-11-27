package com.example.weeklytotals.data

/**
 * Split balance maths. A positive balance means the other person owes the viewer.
 *
 * A settlement's amount is signed: positive when its recorder paid, negative when its recorder
 * received. Older entries are all positive. The same formula reads both, so a phone on an older
 * app version computes the same balance.
 */
object SplitBalance {

    fun effect(entry: SplitEntry, viewerEmail: String): Double {
        val sign = if (entry.createdByEmail == viewerEmail) 1.0 else -1.0
        return when (entry.splitType) {
            SplitEntry.TYPE_EQUAL -> sign * entry.amount / 2.0
            SplitEntry.TYPE_I_OWE -> -sign * entry.amount
            SplitEntry.TYPE_THEY_OWE -> sign * entry.amount
            SplitEntry.TYPE_SETTLEMENT -> sign * entry.amount
            else -> 0.0
        }
    }

    fun balance(entries: List<SplitEntry>, viewerEmail: String): Double =
        entries.sumOf { effect(it, viewerEmail) }

    /** The amount to store for a settle-up of [amount], given the recorder's balance before it. */
    fun settlementAmount(amount: Double, recorderBalance: Double): Double =
        if (recorderBalance > 0.005) -amount else amount
}
