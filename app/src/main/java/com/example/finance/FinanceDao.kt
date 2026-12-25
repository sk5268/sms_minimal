package com.example.finance

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface FinanceDao {

    // --- Setup -----------------------------------------------------------------------------

    @Query("SELECT * FROM people ORDER BY sortOrder, id")
    fun observePeople(): Flow<List<PersonEntity>>

    @Query("SELECT * FROM people ORDER BY sortOrder, id")
    suspend fun getPeople(): List<PersonEntity>

    @Query("SELECT * FROM for_options ORDER BY sortOrder, id")
    fun observeForOptions(): Flow<List<ForOptionEntity>>

    @Query("SELECT * FROM for_options ORDER BY sortOrder, id")
    suspend fun getForOptions(): List<ForOptionEntity>

    @Query("SELECT * FROM categories ORDER BY sortOrder, id")
    fun observeCategories(): Flow<List<CategoryEntity>>

    @Query("SELECT * FROM categories ORDER BY sortOrder, id")
    suspend fun getCategories(): List<CategoryEntity>

    @Query("SELECT * FROM payment_methods ORDER BY sortOrder, id")
    fun observeMethods(): Flow<List<PaymentMethodEntity>>

    @Query("SELECT * FROM payment_methods ORDER BY sortOrder, id")
    suspend fun getMethods(): List<PaymentMethodEntity>

    @Query("SELECT * FROM vehicles ORDER BY id")
    fun observeVehicles(): Flow<List<VehicleEntity>>

    @Query("SELECT * FROM vehicles ORDER BY id")
    suspend fun getVehicles(): List<VehicleEntity>

    @Query("SELECT * FROM vehicles WHERE id = :id")
    suspend fun getVehicle(id: Long): VehicleEntity?

    @Insert
    suspend fun insertPerson(person: PersonEntity): Long

    @Insert
    suspend fun insertForOption(option: ForOptionEntity): Long

    @Insert
    suspend fun insertCategory(category: CategoryEntity): Long

    @Insert
    suspend fun insertMethod(method: PaymentMethodEntity): Long

    @Insert
    suspend fun insertVehicle(vehicle: VehicleEntity): Long

    @Update suspend fun updatePerson(person: PersonEntity)
    @Update suspend fun updateForOption(option: ForOptionEntity)
    @Update suspend fun updateCategory(category: CategoryEntity)
    @Update suspend fun updateMethod(method: PaymentMethodEntity)
    @Update suspend fun updateVehicle(vehicle: VehicleEntity)

    @Query("UPDATE payment_methods SET isSettlementCard = (id = :methodId)")
    suspend fun setSettlementCard(methodId: Long)

    // --- Expenses --------------------------------------------------------------------------

    @Query("SELECT * FROM expenses WHERE deletedAt IS NULL ORDER BY spentOn DESC, createdAt DESC")
    fun observeExpenses(): Flow<List<ExpenseEntity>>

    /** Includes soft-deleted rows, so the cloud copy can learn about deletions. */
    @Query("SELECT * FROM expenses")
    suspend fun allExpensesIncludingDeleted(): List<ExpenseEntity>

    @Query("SELECT * FROM expenses WHERE id = :id LIMIT 1")
    suspend fun getExpense(id: String): ExpenseEntity?

    @Upsert
    suspend fun upsertExpense(expense: ExpenseEntity)

    @Query("UPDATE expenses SET deletedAt = :now, updatedAt = :now WHERE id = :id")
    suspend fun softDeleteExpense(id: String, now: Long)

    @Query("UPDATE expenses SET deletedAt = NULL, updatedAt = :now WHERE id = :id")
    suspend fun restoreExpense(id: String, now: Long)

    /** Fuel fills for one vehicle, oldest first, for mileage maths. */
    @Query("""
        SELECT e.* FROM expenses e JOIN categories c ON c.id = e.categoryId
        WHERE e.deletedAt IS NULL AND e.vehicleId = :vehicleId AND c.kind = 'FUEL'
        ORDER BY e.spentOn, e.createdAt
    """)
    suspend fun fuelFills(vehicleId: Long): List<ExpenseEntity>

    // --- Days, statements -----------------------------------------------------------------

    @Query("SELECT * FROM day_status")
    fun observeDayStatus(): Flow<List<DayStatusEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun setDayStatus(status: DayStatusEntity)

    @Query("SELECT * FROM day_status")
    suspend fun getDayStatus(): List<DayStatusEntity>

    @Query("DELETE FROM day_status WHERE date = :date")
    suspend fun reopenDay(date: String)

    @Query("SELECT * FROM expenses WHERE deletedAt IS NULL AND spentOn >= :from")
    suspend fun expensesSince(from: String): List<ExpenseEntity>

    @Query("SELECT * FROM statements WHERE methodId = :methodId AND cycleStart = :cycleStart LIMIT 1")
    suspend fun getStatement(methodId: Long, cycleStart: String): StatementEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertStatement(statement: StatementEntity): Long

    @Query("SELECT * FROM statements ORDER BY cycleStart DESC")
    fun observeStatements(): Flow<List<StatementEntity>>

    // --- Bank debits -------------------------------------------------------------------------

    @Query("SELECT * FROM bank_debits WHERE status = 'NEW' ORDER BY occurredAt DESC")
    fun observePendingDebits(): Flow<List<BankDebitEntity>>

    @Query("SELECT * FROM bank_debits WHERE status = 'NEW' ORDER BY occurredAt DESC")
    suspend fun pendingDebits(): List<BankDebitEntity>

    @Query("SELECT id FROM bank_debits")
    suspend fun debitIds(): List<String>

    @Query("SELECT * FROM bank_debits WHERE id = :id LIMIT 1")
    suspend fun getDebit(id: String): BankDebitEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertDebits(debits: List<BankDebitEntity>)

    @Update suspend fun updateDebit(debit: BankDebitEntity)

    @Query("SELECT expenseId FROM bank_debits WHERE status = 'SORTED' AND expenseId IS NOT NULL")
    suspend fun linkedExpenseIds(): List<String>

    /** Only these emails may be moved out of the inbox: sorted into a payment, and not moved before. */
    @Query("SELECT id FROM bank_debits WHERE status = 'SORTED' AND expenseId IS NOT NULL AND mailTrashed = 0")
    suspend fun sortedMailIds(): List<String>

    @Query("UPDATE bank_debits SET mailTrashed = 1 WHERE id = :id")
    suspend fun markMailTrashed(id: String)

    /** A deleted payment's debit goes back in the queue; it keeps the link so Undo can restore both. */
    @Query("UPDATE bank_debits SET status = 'NEW' WHERE expenseId = :expenseId AND status = 'SORTED'")
    suspend fun requeueDebit(expenseId: String)

    @Query("UPDATE bank_debits SET status = 'SORTED' WHERE expenseId = :expenseId AND status = 'NEW'")
    suspend fun relinkDebit(expenseId: String)

    @Query("SELECT * FROM merchant_rules")
    fun observeMerchantRules(): Flow<List<MerchantRuleEntity>>

    @Query("SELECT * FROM merchant_rules")
    suspend fun getMerchantRules(): List<MerchantRuleEntity>

    @Upsert suspend fun upsertMerchantRule(rule: MerchantRuleEntity)

    @Query("DELETE FROM merchant_rules WHERE merchant = :merchant")
    suspend fun deleteMerchantRule(merchant: String)

    @Query("SELECT * FROM source_methods")
    fun observeSourceMethods(): Flow<List<SourceMethodEntity>>

    @Upsert suspend fun upsertSourceMethod(link: SourceMethodEntity)

    // --- Reset -----------------------------------------------------------------------------

    @Query("DELETE FROM expenses") suspend fun clearExpenses()
    @Query("DELETE FROM day_status") suspend fun clearDayStatus()
    @Query("DELETE FROM statements") suspend fun clearStatements()
    @Query("DELETE FROM hint_dismissals") suspend fun clearHintDismissals()
    @Query("DELETE FROM bank_debits") suspend fun clearDebits()
    @Query("DELETE FROM merchant_rules") suspend fun clearMerchantRules()
    @Query("DELETE FROM source_methods") suspend fun clearSourceMethods()
    @Query("DELETE FROM vehicles") suspend fun clearVehicles()
    @Query("DELETE FROM for_options") suspend fun clearForOptions()
    @Query("DELETE FROM categories") suspend fun clearCategories()
    @Query("DELETE FROM payment_methods") suspend fun clearMethods()
    @Query("DELETE FROM people") suspend fun clearPeople()

    /** Wipes the ledger. With [includeSetup], people, options, categories, methods and vehicles go too. */
    @Transaction
    suspend fun resetAll(includeSetup: Boolean) {
        clearExpenses()
        clearDayStatus()
        clearStatements()
        clearHintDismissals()
        clearDebits()
        if (includeSetup) {
            clearMerchantRules()
            clearSourceMethods()
            clearVehicles()
            clearForOptions()
            clearCategories()
            clearMethods()
            clearPeople()
        }
    }
}
