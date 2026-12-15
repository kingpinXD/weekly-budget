package com.example.weeklytotals

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.viewModelScope
import com.example.weeklytotals.data.AppDatabase
import com.example.weeklytotals.data.SplitBalance
import com.example.weeklytotals.data.SplitCategory
import com.example.weeklytotals.data.SplitCategoryDao
import com.example.weeklytotals.data.SplitEntry
import com.example.weeklytotals.data.SplitEntryDao
import com.example.weeklytotals.data.SplitSyncManager
import com.example.weeklytotals.data.Users
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class SplitViewModel(application: Application) : AndroidViewModel(application) {

    private val entryDao: SplitEntryDao
    private val categoryDao: SplitCategoryDao
    private val syncManager = SplitSyncManager.getInstance(application)

    val currentUserEmail: String = FirebaseAuth.getInstance().currentUser?.email ?: ""

    val otherUserName: String = Users.otherName(currentUserEmail)

    val entries: LiveData<List<SplitEntry>>
    val categories: LiveData<List<SplitCategory>>

    init {
        val db = AppDatabase.getInstance(application)
        entryDao = db.splitEntryDao()
        categoryDao = db.splitCategoryDao()
        entries = entryDao.getAllEntries()
        categories = categoryDao.getAllCategories()
        syncManager.startListening()
    }

    /** Positive = other owes me; negative = I owe them. */
    fun computeBalance(entries: List<SplitEntry>): Double =
        SplitBalance.balance(entries, currentUserEmail)

    fun formatBalanceLabel(balance: Double): String {
        val app = getApplication<Application>()
        val absBalance = Math.abs(balance)
        return when {
            balance > 0.005 -> app.getString(R.string.split_balance_get, absBalance, otherUserName)
            balance < -0.005 -> app.getString(R.string.split_balance_owe, absBalance, otherUserName)
            else -> app.getString(R.string.split_balance_settled)
        }
    }

    fun addEntry(categoryName: String, amount: Double, comment: String, splitType: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val entry = SplitEntry(
                category = categoryName,
                amount = amount,
                comment = comment,
                splitType = splitType,
                createdByEmail = currentUserEmail
            )
            entryDao.insert(entry)
            syncManager.pushEntry(entry)
        }
    }

    fun updateEntry(entry: SplitEntry) {
        viewModelScope.launch(Dispatchers.IO) {
            entryDao.update(entry)
            syncManager.pushEntry(entry)
        }
    }

    fun deleteEntry(entry: SplitEntry) {
        viewModelScope.launch(Dispatchers.IO) {
            entryDao.delete(entry)
            syncManager.deleteEntry(entry)
        }
    }

    fun settleUp(amount: Double, comment: String, myBalance: Double) {
        viewModelScope.launch(Dispatchers.IO) {
            val entry = SplitEntry(
                category = "SETTLEMENT",
                amount = SplitBalance.settlementAmount(amount, myBalance),
                comment = comment,
                splitType = SplitEntry.TYPE_SETTLEMENT,
                createdByEmail = currentUserEmail
            )
            entryDao.insert(entry)
            syncManager.pushEntry(entry)
        }
    }
}
