package com.example.weeklytotals

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.weeklytotals.data.AppDatabase
import com.example.weeklytotals.data.Transaction
import com.example.weeklytotals.data.firebaseFields
import com.example.weeklytotals.data.parseRemoteTransaction
import com.example.weeklytotals.data.updatedFromRemote
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class TransactionCreatorTest {

    private val anu = "sar.anwesha@gmail.com"
    private val tanu = "tanmay.bhattacharya.smit@gmail.com"

    private val row = Transaction(
        id = 7,
        weekStartDate = "2026-11-21",
        category = "GAS",
        amount = 40.0,
        createdAt = 1000L,
        createdByEmail = anu
    )

    @Test
    fun `room keeps the creator`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val id = db.transactionDao().insert(row.copy(id = 0))
            val stored = db.transactionDao().getTransactionsForWeeks(listOf("2026-11-21")).single()
            assertEquals(row.copy(id = id), stored)
        } finally {
            db.close()
        }
    }

    @Test
    fun `firebase fields include the creator when set`() {
        assertEquals(anu, firebaseFields(row)["createdByEmail"])
    }

    @Test
    fun `firebase fields omit the creator when unknown`() {
        assertFalse(firebaseFields(row.copy(createdByEmail = null)).containsKey("createdByEmail"))
    }

    @Test
    fun `parse reads the creator`() {
        assertEquals(row.copy(id = 0), parseRemoteTransaction(firebaseFields(row)))
    }

    @Test
    fun `parse leaves the creator null on an old node`() {
        assertNull(parseRemoteTransaction(firebaseFields(row.copy(createdByEmail = null)))!!.createdByEmail)
    }

    @Test
    fun `parse skips a node without an amount`() {
        assertNull(parseRemoteTransaction(firebaseFields(row) - "amount"))
    }

    @Test
    fun `remote without creator does not clear the local one`() {
        assertNull(updatedFromRemote(row, row.copy(createdByEmail = null)))
    }

    @Test
    fun `remote with a different creator updates the row`() {
        assertEquals(row.copy(createdByEmail = tanu), updatedFromRemote(row, row.copy(createdByEmail = tanu)))
    }

    @Test
    fun `remote with a new creator fills an unknown local one`() {
        assertEquals(row, updatedFromRemote(row.copy(createdByEmail = null), row))
    }

    @Test
    fun `remote change without creator keeps the local creator`() {
        val updated = updatedFromRemote(row, row.copy(amount = 55.0, createdByEmail = null))
        assertEquals(row.copy(amount = 55.0), updated)
    }

    @Test
    fun `identical remote needs no update`() {
        assertNull(updatedFromRemote(row, row))
    }
}
