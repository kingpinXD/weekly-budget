package com.example.weeklytotals

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.weeklytotals.data.AppDatabase
import com.example.weeklytotals.data.SplitEntry
import com.example.weeklytotals.data.Transaction
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class CreatedAtTest {

    private lateinit var db: AppDatabase

    @Before
    fun setup() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Application>(), AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun assertNow(createdAt: Long) {
        assertTrue("createdAt $createdAt is not within 1 s of now", abs(System.currentTimeMillis() - createdAt) < 1000)
    }

    @Test
    fun `new transaction gets the current time and keeps it in the database`() = runTest {
        val transaction = Transaction(weekStartDate = "2026-11-21", category = "GAS", amount = 10.0)
        assertNow(transaction.createdAt)

        db.transactionDao().insert(transaction)

        assertEquals(1, db.transactionDao().countByCreatedAt(transaction.createdAt))
    }

    @Test
    fun `new split entry gets the current time and keeps it in the database`() = runTest {
        val entry = SplitEntry(category = "MISC", amount = 10.0, comment = "c", splitType = SplitEntry.TYPE_EQUAL, createdByEmail = "")
        assertNow(entry.createdAt)

        db.splitEntryDao().insert(entry)

        assertEquals(entry.copy(id = 1), db.splitEntryDao().getEntryByCreatedAt(entry.createdAt))
    }
}
