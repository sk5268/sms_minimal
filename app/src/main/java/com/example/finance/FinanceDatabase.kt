package com.example.finance

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Finance v2 lives in a new file, `finance_v2.db`. Version 2 adds the bank-debit queue, 3 the per-payment bearer, 4 the Bike tab (odometer and service dates),
 * 5 remembering which debit emails were moved to Deleted Items.
 *
 * The v1 ledger (`finance.db`, auto-parsed from bank SMS) is deliberately not migrated:
 * the owner chose a fresh start, so the old file is deleted the first time v2 opens.
 */
@Database(
    entities = [
        PersonEntity::class,
        ForOptionEntity::class,
        CategoryEntity::class,
        PaymentMethodEntity::class,
        VehicleEntity::class,
        ExpenseEntity::class,
        DayStatusEntity::class,
        StatementEntity::class,
        HintDismissalEntity::class,
        BankDebitEntity::class,
        MerchantRuleEntity::class,
        SourceMethodEntity::class
    ],
    version = 5,
    exportSchema = false
)
abstract class FinanceDatabase : RoomDatabase() {
    abstract fun financeDao(): FinanceDao

    companion object {
        const val NAME = "finance_v2.db"
        private const val LEGACY_NAME = "finance.db"

        internal val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `bank_debits` (`id` TEXT NOT NULL, `source` TEXT NOT NULL, " +
                        "`amountPaise` INTEGER NOT NULL, `occurredAt` INTEGER NOT NULL, `spentOn` TEXT NOT NULL, " +
                        "`payee` TEXT, `status` TEXT NOT NULL, `expenseId` TEXT, PRIMARY KEY(`id`))"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_bank_debits_status` ON `bank_debits` (`status`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_bank_debits_expenseId` ON `bank_debits` (`expenseId`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `merchant_rules` (`merchant` TEXT NOT NULL, `forId` INTEGER, " +
                        "`categoryId` INTEGER, `notSpend` INTEGER NOT NULL, PRIMARY KEY(`merchant`))"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `source_methods` (`source` TEXT NOT NULL, `methodId` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`source`))"
                )
            }
        }

        internal val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `expenses` ADD COLUMN `bearerId` INTEGER")
                // Old payments keep the bearer they had, which came from their For option.
                db.execSQL("UPDATE `expenses` SET `bearerId` = (SELECT `personId` FROM `for_options` WHERE `id` = `expenses`.`forId`)")
                db.execSQL("ALTER TABLE `merchant_rules` ADD COLUMN `bearerId` INTEGER")
            }
        }

        internal val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `vehicles` ADD COLUMN `odometerKm` REAL")
                db.execSQL("ALTER TABLE `vehicles` ADD COLUMN `lastOilDate` TEXT")
                db.execSQL("ALTER TABLE `vehicles` ADD COLUMN `lastOilKm` REAL")
                db.execSQL("ALTER TABLE `vehicles` ADD COLUMN `oilIntervalKm` INTEGER NOT NULL DEFAULT 5000")
                db.execSQL("ALTER TABLE `vehicles` ADD COLUMN `nextOilKm` REAL")
                db.execSQL("ALTER TABLE `vehicles` ADD COLUMN `serviceDueDate` TEXT")
                db.execSQL("ALTER TABLE `expenses` ADD COLUMN `odometerKm` REAL")
            }
        }

        internal val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `bank_debits` ADD COLUMN `mailTrashed` INTEGER NOT NULL DEFAULT 0")
            }
        }

        @Volatile
        private var instance: FinanceDatabase? = null

        fun getInstance(context: Context): FinanceDatabase {
            return instance ?: synchronized(this) {
                instance ?: run {
                    val appContext = context.applicationContext
                    if (appContext.getDatabasePath(LEGACY_NAME).exists()) {
                        appContext.deleteDatabase(LEGACY_NAME)
                    }
                    Room.databaseBuilder(appContext, FinanceDatabase::class.java, NAME)
                        .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
                        .build()
                        .also { instance = it }
                }
            }
        }

        /** Tests only: an in-memory database that is never shared. */
        fun inMemory(context: Context): FinanceDatabase =
            Room.inMemoryDatabaseBuilder(context.applicationContext, FinanceDatabase::class.java)
                .allowMainThreadQueries()
                .build()
    }
}
