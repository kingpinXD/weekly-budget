package com.example.weeklytotals

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.viewModelScope
import com.example.weeklytotals.data.AppDatabase
import com.example.weeklytotals.data.BudgetPreferences
import com.example.weeklytotals.data.CategoryDao
import com.example.weeklytotals.data.CategoryEntity
import com.example.weeklytotals.data.Transaction
import com.example.weeklytotals.data.FirebaseSyncManager
import com.example.weeklytotals.data.Rollover
import com.example.weeklytotals.data.TransactionDao
import com.example.weeklytotals.data.UserRole
import com.example.weeklytotals.data.WeekCalculator
import com.example.weeklytotals.data.WeekSummary
import com.example.weeklytotals.data.WeeklySavings
import com.example.weeklytotals.data.WeeklySavingsDao
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val dao: TransactionDao
    private val categoryDao: CategoryDao
    private val weeklySavingsDao: WeeklySavingsDao
    private val weekCalculator = WeekCalculator()
    private val budgetPreferences = BudgetPreferences(application)
    private val syncManager = FirebaseSyncManager.getInstance(application)
    private val currentUserEmail: String? = FirebaseAuth.getInstance().currentUser?.email

    val weekStartDate: String = weekCalculator.getCurrentWeekStart()
    val weekName: String = weekCalculator.getWeekName(weekStartDate)
    val budget: Double get() = budgetPreferences.getBudget()

    val transactions: LiveData<List<Transaction>>
    val weekTotal: LiveData<Double>
    val categories: LiveData<List<CategoryEntity>>

    init {
        val db = AppDatabase.getInstance(application)
        dao = db.transactionDao()
        categoryDao = db.categoryDao()
        weeklySavingsDao = db.weeklySavingsDao()
        transactions = dao.getTransactionsForWeek(weekStartDate)
        weekTotal = dao.getTotalForWeek(weekStartDate)
        categories = categoryDao.getAllCategories()
        syncManager.startListening()
        checkWeekRollover()
    }

    fun addTransaction(categoryName: String, amount: Double, details: String? = null) {
        viewModelScope.launch(Dispatchers.IO) {
            val effectiveAmount = if (categoryName == "REFUND") -amount else amount
            val transaction = Transaction(
                weekStartDate = weekStartDate,
                category = categoryName,
                amount = effectiveAmount,
                details = details?.takeIf { it.isNotBlank() },
                createdByEmail = currentUserEmail
            )
            dao.insert(transaction)
            syncManager.pushTransaction(transaction)
        }
    }

    fun updateTransaction(transaction: Transaction) {
        viewModelScope.launch(Dispatchers.IO) {
            dao.update(transaction)
            syncManager.pushTransaction(transaction)
        }
    }

    fun deleteTransaction(transaction: Transaction) {
        viewModelScope.launch(Dispatchers.IO) {
            dao.delete(transaction)
            syncManager.deleteTransaction(transaction)
        }
    }

    private fun checkWeekRollover() {
        viewModelScope.launch(Dispatchers.IO) {
            // Auto-heal any duplicate transactions from prior sync bugs
            val removed = dao.deduplicateByCreatedAt()
            if (removed > 0) {
                Log.d("MainViewModel", "Removed $removed duplicate transactions")
            }

            // Wait for Firebase transaction + savings sync so we calculate from up-to-date data.
            // Timeout after 5s to avoid hanging if offline.
            withTimeoutOrNull(5000L) {
                syncManager.initialTransactionSyncComplete.await()
            }
            withTimeoutOrNull(5000L) {
                syncManager.initialSavingsSyncComplete.await()
            }

            val previousWeekStart = weekCalculator.getPreviousWeekStart(weekStartDate)
            val previousTotal = getPreviousWeekTotal(previousWeekStart)

            // Carry over previous week's overage. Firebase decides which phone creates it;
            // the wait for the server must not hold up the savings recalculation below.
            val adjustment = Rollover.adjustment(weekStartDate, previousTotal, budget)
            if (adjustment != null && !dao.hasAdjustmentForWeek(weekStartDate)) {
                launch {
                    if (syncManager.createAdjustmentIfAbsent(adjustment)) {
                        dao.insertAdjustmentIfNotExists(adjustment)
                    }
                }
            }

            // Only the savings owner recalculates and pushes savings.
            // The other phone reads savings from Firebase via the listener.
            if (UserRole.isAdmin()) {
                recalculateAllSavings()
            }
        }
    }

    private suspend fun recalculateAllSavings() {
        val allTransactions = getAllLocalTransactions()

        // Group by weekStartDate, excluding the current week
        val weekTotals = allTransactions
            .filter { it.weekStartDate != weekStartDate }
            .groupBy { it.weekStartDate }
            .mapValues { (_, txns) -> txns.sumOf { it.amount } }

        for ((week, total) in weekTotals) {
            val savingsAmount = WeekSummary.savings(total, budget)

            val existing = weeklySavingsDao.getSavingsForWeek(week)
            if (existing == null || existing.amount != savingsAmount) {
                val record = WeeklySavings(weekStartDate = week, amount = savingsAmount)
                weeklySavingsDao.upsert(record)
                syncManager.pushSavings(record)
                Log.d("MainViewModel", "Savings updated for $week: $savingsAmount (was ${existing?.amount})")
            }
        }
    }

    private fun getAllLocalTransactions(): List<Transaction> {
        val db = AppDatabase.getInstance(getApplication())
        val cursor = db.openHelper.readableDatabase.query(
            "SELECT id, weekStartDate, category, amount, isAdjustment, createdAt, details, createdByEmail FROM transactions"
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
                    details = if (cursor.isNull(6)) null else cursor.getString(6),
                    createdByEmail = if (cursor.isNull(7)) null else cursor.getString(7)
                )
            )
        }
        cursor.close()
        return results
    }

    private fun getPreviousWeekTotal(previousWeekStart: String): Double {
        val db = AppDatabase.getInstance(getApplication())
        val cursor = db.openHelper.readableDatabase.query(
            "SELECT COALESCE(SUM(amount), 0.0) FROM transactions WHERE weekStartDate = ?",
            arrayOf<Any>(previousWeekStart)
        )
        var total = 0.0
        if (cursor.moveToFirst()) {
            total = cursor.getDouble(0)
        }
        cursor.close()
        return total
    }
}
