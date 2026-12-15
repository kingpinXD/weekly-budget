package com.example.weeklytotals

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.weeklytotals.data.AppDatabase
import com.example.weeklytotals.data.Transaction
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class MigrationTest {

    private val context = ApplicationProvider.getApplicationContext<Application>()

    /** Exact schema Room generated for version 6 (AppDatabase_Impl, identity hash included). */
    private val version6Schema = listOf(
        "CREATE TABLE IF NOT EXISTS `transactions` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `weekStartDate` TEXT NOT NULL, `category` TEXT NOT NULL, `amount` REAL NOT NULL, `isAdjustment` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, `details` TEXT)",
        "CREATE TABLE IF NOT EXISTS `categories` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `displayName` TEXT NOT NULL, `color` TEXT NOT NULL, `isSystem` INTEGER NOT NULL)",
        "CREATE TABLE IF NOT EXISTS `weekly_savings` (`weekStartDate` TEXT NOT NULL, `amount` REAL NOT NULL, PRIMARY KEY(`weekStartDate`))",
        "CREATE TABLE IF NOT EXISTS `split_entries` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `category` TEXT NOT NULL, `amount` REAL NOT NULL, `comment` TEXT NOT NULL, `splitType` TEXT NOT NULL, `createdByEmail` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)",
        "CREATE TABLE IF NOT EXISTS `split_categories` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `displayName` TEXT NOT NULL, `color` TEXT NOT NULL, `isSystem` INTEGER NOT NULL)",
        "CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)",
        "INSERT OR REPLACE INTO room_master_table (id,identity_hash) VALUES(42, '157363a042ce6151260d36ce5b0e2714')"
    )

    @Test
    fun `migration 6 to 7 keeps old rows with no creator`() = runTest {
        val name = "migration-6-7.db"
        context.deleteDatabase(name)
        SQLiteDatabase.openOrCreateDatabase(context.getDatabasePath(name), null).use { v6 ->
            version6Schema.forEach(v6::execSQL)
            v6.execSQL(
                "INSERT INTO transactions (weekStartDate, category, amount, isAdjustment, createdAt, details) " +
                    "VALUES ('2026-11-21', 'GAS', 40.0, 0, 1000, 'Shell')"
            )
            v6.version = 6
        }

        val db = Room.databaseBuilder(context, AppDatabase::class.java, name)
            .addMigrations(AppDatabase.MIGRATION_6_7)
            .allowMainThreadQueries()
            .build()
        try {
            val rows = db.transactionDao().getTransactionsForWeeks(listOf("2026-11-21"))
            assertEquals(
                listOf(
                    Transaction(
                        id = 1,
                        weekStartDate = "2026-11-21",
                        category = "GAS",
                        amount = 40.0,
                        createdAt = 1000L,
                        details = "Shell"
                    )
                ),
                rows
            )
            assertNull(rows.single().createdByEmail)
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
    }
}
