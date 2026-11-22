package com.example.finance

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

/**
 * Finance v2 lives in a new file, `finance_v2.db`, starting at version 1.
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
        HintDismissalEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class FinanceDatabase : RoomDatabase() {
    abstract fun financeDao(): FinanceDao

    companion object {
        const val NAME = "finance_v2.db"
        private const val LEGACY_NAME = "finance.db"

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
