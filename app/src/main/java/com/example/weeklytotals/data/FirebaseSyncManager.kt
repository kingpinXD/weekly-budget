package com.example.weeklytotals.data

import android.content.Context
import android.util.Log
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.MutableData
import com.google.firebase.database.Transaction as FirebaseTransaction
import com.google.firebase.database.ValueEventListener
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.consumeEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

class FirebaseSyncManager(context: Context) {

    private val db = FirebaseDatabase.getInstance()
    private val rootRef: DatabaseReference = db.getReference("weekly_totals")
    private val transactionsRef: DatabaseReference = rootRef.child("transactions")
    private val categoriesRef: DatabaseReference = rootRef.child("categories")
    private val savingsRef: DatabaseReference = rootRef.child("savings")

    private val appDb = AppDatabase.getInstance(context)
    private val transactionDao = appDb.transactionDao()
    private val categoryDao = appDb.categoryDao()
    private val weeklySavingsDao = appDb.weeklySavingsDao()
    private val scope = CoroutineScope(Dispatchers.IO)

    // Flags to prevent infinite sync loops.
    // When we write to Room from a Firebase listener, we set these so the observer
    // does not push the same change back to Firebase.
    @Volatile
    private var suppressTransactionSync = false
    @Volatile
    private var suppressCategorySync = false
    @Volatile
    private var suppressSavingsSync = false

    private val transactionSyncChannel = Channel<DataSnapshot>(Channel.CONFLATED)
    private val categorySyncChannel = Channel<DataSnapshot>(Channel.CONFLATED)
    private val savingsSyncChannel = Channel<DataSnapshot>(Channel.CONFLATED)

    /** Completes after the first onDataChange from the transaction listener. */
    val initialTransactionSyncComplete = CompletableDeferred<Unit>()

    /** Completes after the first onDataChange from the savings listener. */
    val initialSavingsSyncComplete = CompletableDeferred<Unit>()

    init {
        // Process transaction snapshots serially — prevents duplicate inserts
        // from concurrent coroutines seeing stale WAL snapshots.
        scope.launch {
            transactionSyncChannel.consumeEach { snapshot ->
                suppressTransactionSync = true
                try {
                    syncTransactionsFromFirebase(snapshot)
                } finally {
                    suppressTransactionSync = false
                    initialTransactionSyncComplete.complete(Unit)
                }
            }
        }
        scope.launch {
            categorySyncChannel.consumeEach { snapshot ->
                suppressCategorySync = true
                try {
                    syncCategoriesFromFirebase(snapshot)
                } finally {
                    suppressCategorySync = false
                }
            }
        }
        scope.launch {
            savingsSyncChannel.consumeEach { snapshot ->
                if (UserRole.isAdmin()) {
                    initialSavingsSyncComplete.complete(Unit)
                    return@consumeEach
                }
                suppressSavingsSync = true
                try {
                    syncSavingsFromFirebase(snapshot)
                } finally {
                    suppressSavingsSync = false
                    initialSavingsSyncComplete.complete(Unit)
                }
            }
        }
    }

    companion object {
        private const val TAG = "FirebaseSyncManager"

        @Volatile
        private var INSTANCE: FirebaseSyncManager? = null

        fun getInstance(context: Context): FirebaseSyncManager {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: FirebaseSyncManager(context.applicationContext).also { INSTANCE = it }
            }
        }
    }

    // ── Transaction sync ────────────────────────────────────────────────

    fun pushTransaction(transaction: Transaction) {
        if (suppressTransactionSync) return
        val key = transaction.createdAt.toString()
        transactionsRef.child(key).setValue(firebaseFields(transaction))
            .addOnFailureListener { e -> Log.e(TAG, "Failed to push transaction", e) }
    }

    /**
     * Writes [adjustment] only if nothing is stored under its key yet. The server decides, so
     * when two phones roll over at once only one write commits. Offline, this waits for the
     * connection. Local events are off so the listener never sees an uncommitted write.
     * @return true if this call created the node.
     */
    suspend fun createAdjustmentIfAbsent(adjustment: Transaction): Boolean =
        suspendCancellableCoroutine { cont ->
            val fields = firebaseFields(adjustment)
            transactionsRef.child(adjustment.createdAt.toString()).runTransaction(
                object : FirebaseTransaction.Handler {
                    override fun doTransaction(currentData: MutableData): FirebaseTransaction.Result {
                        if (currentData.value != null) return FirebaseTransaction.abort()
                        currentData.value = fields
                        return FirebaseTransaction.success(currentData)
                    }

                    override fun onComplete(error: DatabaseError?, committed: Boolean, currentData: DataSnapshot?) {
                        if (error != null) Log.e(TAG, "Failed to create adjustment", error.toException())
                        cont.resume(committed)
                    }
                },
                false
            )
        }

    private fun firebaseFields(transaction: Transaction): Map<String, Any?> {
        val data = mutableMapOf<String, Any?>(
            "weekStartDate" to transaction.weekStartDate,
            "category" to transaction.category,
            "amount" to transaction.amount,
            "isAdjustment" to transaction.isAdjustment,
            "createdAt" to transaction.createdAt
        )
        if (transaction.details != null) {
            data["details"] = transaction.details
        }
        return data
    }

    fun deleteTransaction(transaction: Transaction) {
        if (suppressTransactionSync) return
        val key = transaction.createdAt.toString()
        transactionsRef.child(key).removeValue()
            .addOnFailureListener { e -> Log.e(TAG, "Failed to delete transaction from Firebase", e) }
    }

    fun startTransactionListener() {
        transactionsRef.addValueEventListener(object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                transactionSyncChannel.trySend(snapshot)
            }

            override fun onCancelled(error: DatabaseError) {
                Log.e(TAG, "Transaction listener cancelled", error.toException())
                initialTransactionSyncComplete.complete(Unit)
            }
        })
    }

    private suspend fun syncTransactionsFromFirebase(snapshot: DataSnapshot) {
        // Build a set of createdAt timestamps from Firebase
        val remoteTransactions = mutableMapOf<Long, Map<String, Any?>>()
        for (child in snapshot.children) {
            val createdAt = when (val raw = child.child("createdAt").value) {
                is Long -> raw
                is Double -> raw.toLong()
                else -> continue
            }
            remoteTransactions[createdAt] = mapOf(
                "weekStartDate" to (child.child("weekStartDate").value as? String ?: continue),
                "category" to (child.child("category").value as? String ?: continue),
                "amount" to (child.child("amount").value?.let { toDouble(it) } ?: continue),
                "isAdjustment" to (child.child("isAdjustment").value as? Boolean ?: false),
                "createdAt" to createdAt,
                "details" to (child.child("details").value as? String)
            )
        }

        // Get all local transactions across all weeks using a raw query
        val localTransactions = getAllLocalTransactions()
        val localByCreatedAt = localTransactions.associateBy { it.createdAt }

        // Insert or update transactions from Firebase that are missing or different locally
        for ((createdAt, data) in remoteTransactions) {
            val local = localByCreatedAt[createdAt]
            val weekStartDate = data["weekStartDate"] as String
            val category = data["category"] as String
            val amount = data["amount"] as Double
            val isAdjustment = data["isAdjustment"] as Boolean
            val details = data["details"] as? String

            if (local == null) {
                if (isAdjustment) {
                    val existingAdjustment = transactionDao.getAdjustmentForWeek(weekStartDate)
                    if (existingAdjustment != null) {
                        transactionDao.update(
                            existingAdjustment.copy(
                                amount = amount,
                                createdAt = createdAt
                            )
                        )
                    } else {
                        transactionDao.insert(
                            Transaction(
                                weekStartDate = weekStartDate,
                                category = category,
                                amount = amount,
                                isAdjustment = isAdjustment,
                                createdAt = createdAt,
                                details = details
                            )
                        )
                    }
                } else {
                    if (transactionDao.countByCreatedAt(createdAt) == 0) {
                        transactionDao.insert(
                            Transaction(
                                weekStartDate = weekStartDate,
                                category = category,
                                amount = amount,
                                isAdjustment = isAdjustment,
                                createdAt = createdAt,
                                details = details
                            )
                        )
                    }
                }
            } else if (local.weekStartDate != weekStartDate ||
                local.category != category ||
                local.amount != amount ||
                local.isAdjustment != isAdjustment ||
                local.details != details
            ) {
                transactionDao.update(
                    local.copy(
                        weekStartDate = weekStartDate,
                        category = category,
                        amount = amount,
                        isAdjustment = isAdjustment,
                        details = details
                    )
                )
            }
        }

        // Collect weeks that have adjustments in Firebase, so we don't
        // accidentally delete a local adjustment whose createdAt was just re-aligned.
        val remoteAdjustmentWeeks = remoteTransactions.values
            .filter { it["isAdjustment"] as? Boolean == true }
            .mapTo(mutableSetOf()) { it["weekStartDate"] as String }

        // Delete local transactions that are not in Firebase
        // Skip if Firebase is empty — avoids race condition on first sync / fresh DB
        if (remoteTransactions.isNotEmpty()) {
            for (local in localTransactions) {
                if (local.createdAt !in remoteTransactions) {
                    // Don't delete a local adjustment if Firebase still has one
                    // for the same week (its createdAt may have been re-aligned above)
                    if (local.isAdjustment && local.weekStartDate in remoteAdjustmentWeeks) {
                        continue
                    }
                    transactionDao.delete(local)
                }
            }
        }
    }

    private fun getAllLocalTransactions(): List<Transaction> {
        val cursor = appDb.openHelper.readableDatabase.query(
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

    // ── Category sync ───────────────────────────────────────────────────

    fun pushCategory(category: CategoryEntity) {
        if (suppressCategorySync) return
        val data = mapOf(
            "name" to category.name,
            "displayName" to category.displayName,
            "color" to category.color,
            "isSystem" to category.isSystem
        )
        categoriesRef.child(category.name).setValue(data)
            .addOnFailureListener { e -> Log.e(TAG, "Failed to push category", e) }
    }

    fun deleteCategory(category: CategoryEntity) {
        if (suppressCategorySync) return
        categoriesRef.child(category.name).removeValue()
            .addOnFailureListener { e -> Log.e(TAG, "Failed to delete category from Firebase", e) }
    }

    fun startCategoryListener() {
        categoriesRef.addValueEventListener(object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                categorySyncChannel.trySend(snapshot)
            }

            override fun onCancelled(error: DatabaseError) {
                Log.e(TAG, "Category listener cancelled", error.toException())
            }
        })
    }

    private suspend fun syncCategoriesFromFirebase(snapshot: DataSnapshot) {
        val remoteCategories = mutableMapOf<String, Map<String, Any?>>()
        for (child in snapshot.children) {
            val name = child.child("name").value as? String ?: continue
            remoteCategories[name] = mapOf(
                "name" to name,
                "displayName" to (child.child("displayName").value as? String ?: name),
                "color" to (child.child("color").value as? String ?: "#607D8B"),
                "isSystem" to (child.child("isSystem").value as? Boolean ?: false)
            )
        }

        val localCategories = categoryDao.getAllCategoriesSync()
        val localByName = localCategories.associateBy { it.name }

        // Insert or update remote categories locally
        for ((name, data) in remoteCategories) {
            val local = localByName[name]
            val displayName = data["displayName"] as String
            val color = data["color"] as String
            val isSystem = data["isSystem"] as Boolean

            if (local == null) {
                categoryDao.insert(
                    CategoryEntity(
                        name = name,
                        displayName = displayName,
                        color = color,
                        isSystem = isSystem
                    )
                )
            } else if (local.displayName != displayName ||
                local.color != color ||
                local.isSystem != isSystem
            ) {
                categoryDao.update(
                    local.copy(
                        displayName = displayName,
                        color = color,
                        isSystem = isSystem
                    )
                )
            }
        }

        // Delete local categories not in Firebase
        // Skip if Firebase is empty — avoids race condition on first sync / fresh DB
        // Never delete default seeded categories — they may not have been pushed yet
        if (remoteCategories.isNotEmpty()) {
            for (local in localCategories) {
                if (local.name !in remoteCategories && local.name !in AppDatabase.DEFAULT_CATEGORY_NAMES) {
                    categoryDao.delete(local)
                }
            }
        }
    }

    // ── Savings sync ──────────────────────────────────────────────────────

    fun pushSavings(savings: WeeklySavings) {
        if (suppressSavingsSync) return
        if (!UserRole.isAdmin()) return
        savingsRef.child(savings.weekStartDate).setValue(savings.amount)
            .addOnFailureListener { e -> Log.e(TAG, "Failed to push savings", e) }
    }

    fun deleteSavingsEntry(weekStartDate: String) {
        savingsRef.child(weekStartDate).removeValue()
            .addOnFailureListener { e -> Log.e(TAG, "Failed to delete savings entry", e) }
    }

    fun startSavingsListener() {
        savingsRef.addValueEventListener(object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                savingsSyncChannel.trySend(snapshot)
            }

            override fun onCancelled(error: DatabaseError) {
                Log.e(TAG, "Savings listener cancelled", error.toException())
                initialSavingsSyncComplete.complete(Unit)
            }
        })
    }

    private suspend fun syncSavingsFromFirebase(snapshot: DataSnapshot) {
        val remoteSavings = mutableMapOf<String, Double>()
        for (child in snapshot.children) {
            val weekStart = child.key ?: continue
            val amount = child.value?.let { toDouble(it) } ?: continue
            remoteSavings[weekStart] = amount
        }

        val localSavings = weeklySavingsDao.getAllSavingsSync()
        val localByWeek = localSavings.associateBy { it.weekStartDate }

        // Insert or update remote savings locally
        for ((weekStart, amount) in remoteSavings) {
            val local = localByWeek[weekStart]
            if (local == null) {
                weeklySavingsDao.upsert(WeeklySavings(weekStartDate = weekStart, amount = amount))
            } else if (local.amount != amount) {
                weeklySavingsDao.upsert(WeeklySavings(weekStartDate = weekStart, amount = amount))
            }
        }

        // Delete local savings not in Firebase (only if Firebase has data)
        if (remoteSavings.isNotEmpty()) {
            for (local in localSavings) {
                if (local.weekStartDate !in remoteSavings) {
                    // Use raw delete since we only have upsert/deleteAll
                    appDb.openHelper.writableDatabase.execSQL(
                        "DELETE FROM weekly_savings WHERE weekStartDate = ?",
                        arrayOf(local.weekStartDate)
                    )
                }
            }
        }
    }

    // ── Initial upload ──────────────────────────────────────────────────

    /**
     * Push all local data to Firebase. Called once at startup so that if this device
     * has data and Firebase is empty, it populates the remote.
     */
    fun pushAllLocalData() {
        scope.launch {
            // Push all local transactions
            val transactions = getAllLocalTransactions()
            for (t in transactions) {
                pushTransaction(t)
            }

            // Push all local categories
            val categories = categoryDao.getAllCategoriesSync()
            for (c in categories) {
                pushCategory(c)
            }

            // Push all local savings
            val savings = weeklySavingsDao.getAllSavingsSync()
            for (s in savings) {
                pushSavings(s)
            }
        }
    }

    // ── Start all listeners ─────────────────────────────────────────────

    fun startListening() {
        pushAllLocalData()
        startTransactionListener()
        startCategoryListener()
        startSavingsListener()
    }

    // ── Reset ─────────────────────────────────────────────────────────

    /**
     * Clears all data from Firebase RTDB (transactions, categories, budget).
     * Other synced devices will pick up the deletion via their listeners.
     */
    fun clearAllData(onComplete: (() -> Unit)? = null) {
        rootRef.removeValue()
            .addOnSuccessListener { onComplete?.invoke() }
            .addOnFailureListener { e ->
                Log.e(TAG, "Failed to clear Firebase data", e)
                onComplete?.invoke()
            }
    }

    // ── Utility ─────────────────────────────────────────────────────────

    private fun toDouble(value: Any): Double {
        return when (value) {
            is Double -> value
            is Long -> value.toDouble()
            is Float -> value.toDouble()
            is Int -> value.toDouble()
            is String -> value.toDoubleOrNull() ?: 0.0
            else -> 0.0
        }
    }
}
