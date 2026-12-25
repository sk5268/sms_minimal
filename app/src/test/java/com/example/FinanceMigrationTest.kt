package com.example

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.finance.BankDebitEntity
import com.example.finance.FinanceDatabase
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A phone with a version 1 ledger must keep every row when a newer version opens it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FinanceMigrationTest {

    private val version1 = listOf(
        "CREATE TABLE IF NOT EXISTS `people` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `isSelf` INTEGER NOT NULL, `sortOrder` INTEGER NOT NULL, `archived` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL)",
        "CREATE TABLE IF NOT EXISTS `for_options` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `personId` INTEGER NOT NULL, `colorArgb` INTEGER NOT NULL, `sortOrder` INTEGER NOT NULL, `archived` INTEGER NOT NULL)",
        "CREATE INDEX IF NOT EXISTS `index_for_options_personId` ON `for_options` (`personId`)",
        "CREATE TABLE IF NOT EXISTS `categories` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `colorArgb` INTEGER NOT NULL, `kind` TEXT NOT NULL, `sortOrder` INTEGER NOT NULL, `archived` INTEGER NOT NULL)",
        "CREATE TABLE IF NOT EXISTS `payment_methods` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `type` TEXT NOT NULL, `statementDay` INTEGER, `isSettlementCard` INTEGER NOT NULL, `sortOrder` INTEGER NOT NULL, `archived` INTEGER NOT NULL)",
        "CREATE TABLE IF NOT EXISTS `vehicles` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `ownerPersonId` INTEGER NOT NULL, `archived` INTEGER NOT NULL)",
        "CREATE INDEX IF NOT EXISTS `index_vehicles_ownerPersonId` ON `vehicles` (`ownerPersonId`)",
        "CREATE TABLE IF NOT EXISTS `expenses` (`id` TEXT NOT NULL, `amountPaise` INTEGER NOT NULL, `spentOn` TEXT NOT NULL, `methodId` INTEGER NOT NULL, `forId` INTEGER NOT NULL, `categoryId` INTEGER NOT NULL, `vehicleId` INTEGER, `tripKm` REAL, `litres` REAL, `pricePerLitre` REAL, `note` TEXT, `hintKey` TEXT, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, `deletedAt` INTEGER, PRIMARY KEY(`id`))",
        "CREATE INDEX IF NOT EXISTS `index_expenses_spentOn` ON `expenses` (`spentOn`)",
        "CREATE INDEX IF NOT EXISTS `index_expenses_methodId` ON `expenses` (`methodId`)",
        "CREATE INDEX IF NOT EXISTS `index_expenses_forId` ON `expenses` (`forId`)",
        "CREATE INDEX IF NOT EXISTS `index_expenses_categoryId` ON `expenses` (`categoryId`)",
        "CREATE INDEX IF NOT EXISTS `index_expenses_hintKey` ON `expenses` (`hintKey`)",
        "CREATE TABLE IF NOT EXISTS `day_status` (`date` TEXT NOT NULL, `status` TEXT NOT NULL, `closedAt` INTEGER NOT NULL, PRIMARY KEY(`date`))",
        "CREATE TABLE IF NOT EXISTS `statements` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `methodId` INTEGER NOT NULL, `cycleStart` TEXT NOT NULL, `cycleEnd` TEXT NOT NULL, `billAmountPaise` INTEGER, `settledAt` INTEGER, `note` TEXT)",
        "CREATE UNIQUE INDEX IF NOT EXISTS `index_statements_methodId_cycleStart` ON `statements` (`methodId`, `cycleStart`)",
        "CREATE TABLE IF NOT EXISTS `hint_dismissals` (`hintKey` TEXT NOT NULL, `dismissedAt` INTEGER NOT NULL, PRIMARY KEY(`hintKey`))",
        "CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)",
        "INSERT OR REPLACE INTO room_master_table (id,identity_hash) VALUES(42, '83ebd4fc23f8a0eb021e5154c6b3358a')"
    )

    @Test
    fun upgradeKeepsExpensesAndAddsTheQueue() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        // Its own file: the app's database is a singleton other tests may already hold open.
        val name = "migration_test.db"
        context.deleteDatabase(name)
        val file = context.getDatabasePath(name).apply { parentFile?.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            version1.forEach(db::execSQL)
            db.execSQL(
                "INSERT INTO expenses (id, amountPaise, spentOn, methodId, forId, categoryId, createdAt, updatedAt) " +
                    "VALUES ('old', 4200, '2026-12-01', 1, 1, 1, 0, 0)"
            )
            db.execSQL("INSERT INTO for_options (id, name, personId, colorArgb, sortOrder, archived) VALUES (1, 'Home', 2, 0, 0, 0)")
            db.version = 1
        }

        val upgraded = Room.databaseBuilder(context, FinanceDatabase::class.java, name)
            .addMigrations(
                FinanceDatabase.MIGRATION_1_2, FinanceDatabase.MIGRATION_2_3, FinanceDatabase.MIGRATION_3_4,
                FinanceDatabase.MIGRATION_4_5
            )
            .build()
        val dao = upgraded.financeDao()
        assertEquals(4200L, dao.getExpense("old")?.amountPaise)
        assertEquals(2L, dao.getExpense("old")?.bearerId)
        dao.insertDebits(listOf(BankDebitEntity("m1", "SBI CC 1111", 100, 0, "2026-12-08", "SHOP")))
        assertEquals(listOf("m1"), dao.pendingDebits().map { it.id })
        // Version 4: the Bike tab's columns exist and default sensibly for rows that predate them.
        dao.insertVehicle(com.example.finance.VehicleEntity(name = "Bike", ownerPersonId = 1))
        val bike = dao.getVehicles().single()
        assertEquals(5000, bike.oilIntervalKm)
        assertEquals(null, bike.odometerKm)
        assertEquals(null, dao.getExpense("old")?.odometerKm)
        // Version 5: a debit already on the phone starts as not moved.
        assertEquals(false, dao.getDebit("m1")?.mailTrashed)
        upgraded.close()
    }
}
