package com.example.weeklytotals

import com.example.weeklytotals.data.SplitBalance
import com.example.weeklytotals.data.SplitEntry
import org.junit.Assert.assertEquals
import org.junit.Test

class SplitBalanceTest {

    private val me = "me@example.com"
    private val them = "them@example.com"

    private fun entry(type: String, amount: Double, by: String) = SplitEntry(
        category = "Misc", amount = amount, comment = "c", splitType = type, createdByEmail = by
    )

    private fun settleUp(amount: Double, by: String, history: List<SplitEntry>): SplitEntry {
        val recorderBalance = SplitBalance.balance(history, by)
        return entry(SplitEntry.TYPE_SETTLEMENT, SplitBalance.settlementAmount(amount, recorderBalance), by)
    }

    @Test
    fun `equal split gives the payer half`() {
        val entries = listOf(entry(SplitEntry.TYPE_EQUAL, 50.0, me))
        assertEquals(25.0, SplitBalance.balance(entries, me), 0.001)
        assertEquals(-25.0, SplitBalance.balance(entries, them), 0.001)
    }

    @Test
    fun `I owe and they owe are relative to the recorder`() {
        val entries = listOf(
            entry(SplitEntry.TYPE_I_OWE, 10.0, me),
            entry(SplitEntry.TYPE_THEY_OWE, 30.0, them)
        )
        assertEquals(-40.0, SplitBalance.balance(entries, me), 0.001)
        assertEquals(40.0, SplitBalance.balance(entries, them), 0.001)
    }

    @Test
    fun `settle-up recorded by the person who owes moves the balance toward zero`() {
        val history = listOf(entry(SplitEntry.TYPE_THEY_OWE, 75.0, them))
        val all = history + settleUp(20.0, me, history)
        assertEquals(-55.0, SplitBalance.balance(all, me), 0.001)
        assertEquals(55.0, SplitBalance.balance(all, them), 0.001)
    }

    @Test
    fun `settle-up recorded by the person who is owed moves the balance toward zero`() {
        val history = listOf(entry(SplitEntry.TYPE_THEY_OWE, 75.0, me))
        val all = history + settleUp(20.0, me, history)
        assertEquals(55.0, SplitBalance.balance(all, me), 0.001)
        assertEquals(-55.0, SplitBalance.balance(all, them), 0.001)
    }

    @Test
    fun `full settle-up by either person clears the balance`() {
        val history = listOf(entry(SplitEntry.TYPE_EQUAL, 150.0, me))
        for (recorder in listOf(me, them)) {
            val all = history + settleUp(75.0, recorder, history)
            assertEquals(0.0, SplitBalance.balance(all, me), 0.001)
        }
    }

    @Test
    fun `settle-up when nothing is owed counts as the recorder paying`() {
        assertEquals(20.0, SplitBalance.settlementAmount(20.0, 0.0), 0.001)
    }

    @Test
    fun `older positive settlements keep their meaning`() {
        val entries = listOf(
            entry(SplitEntry.TYPE_THEY_OWE, 50.0, them),
            entry(SplitEntry.TYPE_SETTLEMENT, 50.0, me)
        )
        assertEquals(0.0, SplitBalance.balance(entries, me), 0.001)
    }

    @Test
    fun `both people always see opposite balances`() {
        val entries = listOf(
            entry(SplitEntry.TYPE_EQUAL, 33.0, me),
            entry(SplitEntry.TYPE_I_OWE, 12.5, them),
            entry(SplitEntry.TYPE_THEY_OWE, 8.0, me),
            entry(SplitEntry.TYPE_SETTLEMENT, -5.0, them)
        )
        assertEquals(0.0, SplitBalance.balance(entries, me) + SplitBalance.balance(entries, them), 0.001)
    }
}
