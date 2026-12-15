package com.example.weeklytotals

import android.app.Application
import androidx.arch.core.executor.testing.InstantTaskExecutorRule
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.weeklytotals.data.AppDatabase
import com.example.weeklytotals.data.BudgetPreferences
import com.example.weeklytotals.data.Transaction
import com.example.weeklytotals.data.TransactionDao
import com.example.weeklytotals.data.WeeklySavings
import com.example.weeklytotals.data.WeeklySavingsDao
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Tests for the savings/overage carry-over logic in checkWeekRollover().
 *
 * Verifies:
 * 1. Savings is added exactly once per week (no double counting)
 * 2. The per-week DAO guard (getSavingsForWeek) prevents re-processing
 * 3. Multiple app opens in the same week don't duplicate carry-over
 * 4. Over-budget weeks insert amount=0.0 as a processed flag
 * 5. Savings synced from Firebase prevents recalculation
 * 6. Bootstrap backfills all historical weeks correctly
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SavingsCarryOverTest {

    @get:Rule
    val instantExecutorRule = InstantTaskExecutorRule()

    private lateinit var db: AppDatabase
    private lateinit var dao: TransactionDao
    private lateinit var weeklySavingsDao: WeeklySavingsDao

    private val budget = BudgetPreferences.FIXED_BUDGET // 650.0

    private val week1Start = "2024-01-06"
    private val week2Start = "2024-01-13"
    private val week3Start = "2024-01-20"

    @Before
    fun setup() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dao = db.transactionDao()
        weeklySavingsDao = db.weeklySavingsDao()
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun getWeekTotal(weekStart: String): Double {
        val cursor = db.openHelper.readableDatabase.query(
            "SELECT COALESCE(SUM(amount), 0.0) FROM transactions WHERE weekStartDate = ?",
            arrayOf<Any>(weekStart)
        )
        cursor.moveToFirst()
        val total = cursor.getDouble(0)
        cursor.close()
        return total
    }

    /**
     * Mirrors the checkWeekRollover() logic.
     * Per-week DAO row acts as the boolean guard.
     */
    private suspend fun simulateCheckWeekRollover(previousWeekStart: String, currentWeekStart: String) {
        val previousTotal = getWeekTotal(previousWeekStart)

        // Carry over overage as adjustment
        if (previousTotal > budget) {
            val overage = previousTotal - budget
            val adjustment = Transaction(
                weekStartDate = currentWeekStart,
                category = "ADJUSTMENT",
                amount = overage,
                isAdjustment = true
            )
            dao.insertAdjustmentIfNotExists(adjustment)
        }

        // Accumulate savings: per-week row acts as the boolean guard
        if (weeklySavingsDao.getSavingsForWeek(previousWeekStart) == null) {
            val savingsAmount = if (previousTotal > 0 && previousTotal < budget) {
                budget - previousTotal
            } else {
                0.0 // over budget or zero spending — still insert to mark as processed
            }
            weeklySavingsDao.upsert(WeeklySavings(weekStartDate = previousWeekStart, amount = savingsAmount))
        }
    }

    // ── Basic savings carry-over ─────────────────────────────────────────

    @Test
    fun `savings added exactly once when under budget`() = runTest {
        dao.insert(Transaction(weekStartDate = week1Start, category = "GAS", amount = 500.0, createdAt = 1000L))

        simulateCheckWeekRollover(week1Start, week2Start)

        assertEquals(150.0, weeklySavingsDao.getTotalSavingsSync(), 0.01)
    }

    @Test
    fun `no savings when over budget`() = runTest {
        dao.insert(Transaction(weekStartDate = week1Start, category = "GAS", amount = 700.0, createdAt = 1000L))

        simulateCheckWeekRollover(week1Start, week2Start)

        // Row should exist with amount=0.0 (processed flag)
        val record = weeklySavingsDao.getSavingsForWeek(week1Start)
        assertNotNull("Record should exist as processed flag", record)
        assertEquals(0.0, record!!.amount, 0.01)
        assertEquals(0.0, weeklySavingsDao.getTotalSavingsSync(), 0.01)
    }

    @Test
    fun `no savings when previous week has zero spending`() = runTest {
        simulateCheckWeekRollover(week1Start, week2Start)

        // Row should exist with amount=0.0 (processed flag)
        val record = weeklySavingsDao.getSavingsForWeek(week1Start)
        assertNotNull("Record should exist as processed flag", record)
        assertEquals(0.0, record!!.amount, 0.01)
        assertEquals(0.0, weeklySavingsDao.getTotalSavingsSync(), 0.01)
    }

    // ── Double counting prevention ───────────────────────────────────────

    @Test
    fun `savings NOT doubled when rollover runs twice in same week`() = runTest {
        dao.insert(Transaction(weekStartDate = week1Start, category = "GAS", amount = 500.0, createdAt = 1000L))

        simulateCheckWeekRollover(week1Start, week2Start)
        simulateCheckWeekRollover(week1Start, week2Start)

        assertEquals(
            "Guard must prevent double counting: savings should be \$150, not \$300",
            150.0,
            weeklySavingsDao.getTotalSavingsSync(),
            0.01
        )
    }

    @Test
    fun `savings NOT doubled when app opened five times in same week`() = runTest {
        dao.insert(Transaction(weekStartDate = week1Start, category = "GAS", amount = 400.0, createdAt = 1000L))

        // Simulate opening the app 5 times during the same week
        repeat(5) {
            simulateCheckWeekRollover(week1Start, week2Start)
        }

        assertEquals(
            "Savings should be \$250 regardless of how many times the app is opened",
            250.0,
            weeklySavingsDao.getTotalSavingsSync(),
            0.01
        )
    }

    @Test
    fun `overage adjustment NOT duplicated when rollover runs twice`() = runTest {
        dao.insert(Transaction(weekStartDate = week1Start, category = "GAS", amount = 700.0, createdAt = 1000L))

        simulateCheckWeekRollover(week1Start, week2Start)
        simulateCheckWeekRollover(week1Start, week2Start)

        // Should only have one adjustment of $50
        val adjustment = dao.getAdjustmentForWeek(week2Start)
        assertNotNull("Adjustment should exist", adjustment)
        assertEquals(50.0, adjustment!!.amount, 0.01)

        // Verify no duplicate adjustments via raw count
        val cursor = db.openHelper.readableDatabase.query(
            "SELECT COUNT(*) FROM transactions WHERE weekStartDate = ? AND isAdjustment = 1",
            arrayOf<Any>(week2Start)
        )
        cursor.moveToFirst()
        val count = cursor.getInt(0)
        cursor.close()
        assertEquals("Should have exactly 1 adjustment, not 2", 1, count)
    }

    // ── Multi-week accumulation ──────────────────────────────────────────

    @Test
    fun `savings accumulates correctly across multiple weeks`() = runTest {
        // Week 1: spent $500 → savings = $150
        dao.insert(Transaction(weekStartDate = week1Start, category = "GAS", amount = 500.0, createdAt = 1000L))
        simulateCheckWeekRollover(week1Start, week2Start)
        assertEquals(150.0, weeklySavingsDao.getTotalSavingsSync(), 0.01)

        // Week 2: spent $400 → savings = $250
        dao.insert(Transaction(weekStartDate = week2Start, category = "GAS", amount = 400.0, createdAt = 2000L))
        simulateCheckWeekRollover(week2Start, week3Start)

        assertEquals(
            "Total savings should be \$150 + \$250 = \$400",
            400.0,
            weeklySavingsDao.getTotalSavingsSync(),
            0.01
        )
    }

    @Test
    fun `each week processed exactly once across multi-week accumulation`() = runTest {
        // Week 1: spent $600 → savings = $50
        dao.insert(Transaction(weekStartDate = week1Start, category = "GAS", amount = 600.0, createdAt = 1000L))
        simulateCheckWeekRollover(week1Start, week2Start)
        simulateCheckWeekRollover(week1Start, week2Start) // duplicate — should be no-op

        // Week 2: spent $550 → savings = $100
        dao.insert(Transaction(weekStartDate = week2Start, category = "GAS", amount = 550.0, createdAt = 2000L))
        simulateCheckWeekRollover(week2Start, week3Start)
        simulateCheckWeekRollover(week2Start, week3Start) // duplicate — should be no-op
        simulateCheckWeekRollover(week2Start, week3Start) // triple — should be no-op

        assertEquals(
            "Total savings should be \$50 + \$100 = \$150, no duplicates",
            150.0,
            weeklySavingsDao.getTotalSavingsSync(),
            0.01
        )
    }

    // ── Per-week record as boolean guard ──────────────────────────────────

    @Test
    fun `over-budget week inserts amount 0 record as processed flag`() = runTest {
        dao.insert(Transaction(weekStartDate = week1Start, category = "GAS", amount = 800.0, createdAt = 1000L))

        simulateCheckWeekRollover(week1Start, week2Start)

        val record = weeklySavingsDao.getSavingsForWeek(week1Start)
        assertNotNull("Row should exist even for over-budget week", record)
        assertEquals("Amount should be 0 for over-budget", 0.0, record!!.amount, 0.01)

        // Running again should not change anything
        simulateCheckWeekRollover(week1Start, week2Start)
        assertEquals(0.0, weeklySavingsDao.getTotalSavingsSync(), 0.01)
    }

    @Test
    fun `savings synced from Firebase prevents recalculation`() = runTest {
        dao.insert(Transaction(weekStartDate = week1Start, category = "GAS", amount = 500.0, createdAt = 1000L))

        // Simulate Firebase sync having already inserted a savings record
        weeklySavingsDao.upsert(WeeklySavings(weekStartDate = week1Start, amount = 150.0))

        simulateCheckWeekRollover(week1Start, week2Start)

        // Should still be $150 — guard prevented recalculation
        assertEquals(150.0, weeklySavingsDao.getTotalSavingsSync(), 0.01)

        // Verify only one record exists
        val allSavings = weeklySavingsDao.getAllSavingsSync()
        assertEquals("Should have exactly 1 savings record", 1, allSavings.size)
    }

    // ── Bootstrap backfill ──────────────────────────────────────────────

    @Test
    fun `bootstrap backfills all historical weeks correctly`() = runTest {
        val currentWeekStart = week3Start

        // Historical transactions in week 1 and week 2
        dao.insert(Transaction(weekStartDate = week1Start, category = "GAS", amount = 400.0, createdAt = 1000L))
        dao.insert(Transaction(weekStartDate = week2Start, category = "GAS", amount = 300.0, createdAt = 2000L))

        // Simulate bootstrap: for each past week with no savings record, calculate and insert
        val allTransactions = getAllLocalTransactions()
        val weekTotals = allTransactions
            .filter { it.weekStartDate != currentWeekStart }
            .groupBy { it.weekStartDate }
            .mapValues { (_, txns) -> txns.sumOf { it.amount } }

        for ((week, total) in weekTotals) {
            if (weeklySavingsDao.getSavingsForWeek(week) == null) {
                val savingsAmount = if (total > 0 && total < budget) budget - total else 0.0
                weeklySavingsDao.upsert(WeeklySavings(weekStartDate = week, amount = savingsAmount))
            }
        }

        // Week 1: $650 - $400 = $250, Week 2: $650 - $300 = $350
        assertEquals(250.0, weeklySavingsDao.getSavingsForWeek(week1Start)!!.amount, 0.01)
        assertEquals(350.0, weeklySavingsDao.getSavingsForWeek(week2Start)!!.amount, 0.01)
        assertEquals(600.0, weeklySavingsDao.getTotalSavingsSync(), 0.01)
    }

    @Test
    fun `bootstrap skips weeks already synced from Firebase`() = runTest {
        val currentWeekStart = week3Start

        // Historical transactions
        dao.insert(Transaction(weekStartDate = week1Start, category = "GAS", amount = 400.0, createdAt = 1000L))
        dao.insert(Transaction(weekStartDate = week2Start, category = "GAS", amount = 300.0, createdAt = 2000L))

        // Week 1 already synced from Firebase with slightly different amount (e.g., different device)
        weeklySavingsDao.upsert(WeeklySavings(weekStartDate = week1Start, amount = 200.0))

        // Simulate bootstrap
        val allTransactions = getAllLocalTransactions()
        val weekTotals = allTransactions
            .filter { it.weekStartDate != currentWeekStart }
            .groupBy { it.weekStartDate }
            .mapValues { (_, txns) -> txns.sumOf { it.amount } }

        for ((week, total) in weekTotals) {
            if (weeklySavingsDao.getSavingsForWeek(week) == null) {
                val savingsAmount = if (total > 0 && total < budget) budget - total else 0.0
                weeklySavingsDao.upsert(WeeklySavings(weekStartDate = week, amount = savingsAmount))
            }
        }

        // Week 1 should retain Firebase value ($200), not recalculate ($250)
        assertEquals(200.0, weeklySavingsDao.getSavingsForWeek(week1Start)!!.amount, 0.01)
        // Week 2 should be backfilled
        assertEquals(350.0, weeklySavingsDao.getSavingsForWeek(week2Start)!!.amount, 0.01)
        // Total = $200 + $350 = $550
        assertEquals(550.0, weeklySavingsDao.getTotalSavingsSync(), 0.01)
    }

    // ── Spend (negative-amount) entries ──────────────────────────────────
    //
    // The `weekly_savings` table doubles as a withdrawals ledger: a synthetic
    // row with a non-week key (e.g. "spend-2026-05-05") and a negative
    // `amount` records money taken out of the running savings pot. The total
    // shown in Settings is just SUM(amount), so a -900 row should subtract
    // cleanly. These tests pin the contract so a future schema change to an
    // unsigned type would fail loudly here instead of silently rejecting the
    // spend on the device.

    @Test
    fun `negative savings amount round-trips through dao`() = runTest {
        val spend = WeeklySavings(weekStartDate = "tv-2026-05-05", amount = -900.0)
        weeklySavingsDao.upsert(spend)

        val stored = weeklySavingsDao.getSavingsForWeek("tv-2026-05-05")
        assertNotNull(stored)
        assertEquals(-900.0, stored!!.amount, 0.0001)
    }

    @Test
    fun `total savings subtracts negative spend rows`() = runTest {
        weeklySavingsDao.upsert(WeeklySavings(weekStartDate = week1Start, amount = 1000.0))
        weeklySavingsDao.upsert(WeeklySavings(weekStartDate = week2Start, amount = 500.0))
        weeklySavingsDao.upsert(WeeklySavings(weekStartDate = "tv-2026-05-05", amount = -900.0))

        // 1000 + 500 - 900 = 600
        assertEquals(600.0, weeklySavingsDao.getTotalSavingsSync(), 0.0001)
    }

    @Test
    fun `total can go negative when spend exceeds savings`() = runTest {
        weeklySavingsDao.upsert(WeeklySavings(weekStartDate = week1Start, amount = 100.0))
        weeklySavingsDao.upsert(WeeklySavings(weekStartDate = "tv-2026-05-05", amount = -900.0))

        assertEquals(-800.0, weeklySavingsDao.getTotalSavingsSync(), 0.0001)
    }

    @Test
    fun `multiple spend rows accumulate`() = runTest {
        weeklySavingsDao.upsert(WeeklySavings(weekStartDate = week1Start, amount = 2000.0))
        weeklySavingsDao.upsert(WeeklySavings(weekStartDate = "tv-2026-05-05", amount = -900.0))
        weeklySavingsDao.upsert(WeeklySavings(weekStartDate = "tv-2026-05-12", amount = -150.0))

        // 2000 - 900 - 150 = 950
        assertEquals(950.0, weeklySavingsDao.getTotalSavingsSync(), 0.0001)
    }

    @Test
    fun `repeated upsert of same spend key is idempotent`() = runTest {
        weeklySavingsDao.upsert(WeeklySavings(weekStartDate = week1Start, amount = 1000.0))

        // Simulate the sync listener firing multiple times (or push-all loops re-pushing)
        // — same key, same value. Total must not drift.
        repeat(5) {
            weeklySavingsDao.upsert(WeeklySavings(weekStartDate = "tv-2026-05-05", amount = -900.0))
        }

        val all = weeklySavingsDao.getAllSavingsSync().filter { it.weekStartDate == "tv-2026-05-05" }
        assertEquals("only one row per primary key", 1, all.size)
        assertEquals(100.0, weeklySavingsDao.getTotalSavingsSync(), 0.0001)
    }

    // ── Helper ────────────────────────────────────────────────────────────

    private fun getAllLocalTransactions(): List<Transaction> {
        val cursor = db.openHelper.readableDatabase.query(
            "SELECT id, weekStartDate, category, amount, isAdjustment, createdAt, details FROM transactions"
        )
        val results = mutableListOf<Transaction>()
        while (cursor.moveToNext()) {
            results.add(
                Transaction(
                    id = cursor.getLong(0),
                    weekStartDate = cursor.getString(1),
                    category = cursor.getString(2),
                    amount = cursor.getDouble(3),
                    isAdjustment = cursor.getInt(4) == 1,
                    createdAt = cursor.getLong(5),
                    details = if (cursor.isNull(6)) null else cursor.getString(6)
                )
            )
        }
        cursor.close()
        return results
    }
}
