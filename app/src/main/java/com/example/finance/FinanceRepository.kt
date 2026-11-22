package com.example.finance

import android.content.Context
import com.example.FinancePrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Generic first-run setup. Household specifics (other people, vehicles) are added by the user. */
object FinanceSeeds {
    val categories: List<Pair<String, String>> = listOf(
        "Food out" to CategoryKind.NORMAL,
        "Groceries" to CategoryKind.NORMAL,
        "Fuel" to CategoryKind.FUEL,
        "Vehicle upkeep" to CategoryKind.VEHICLE_UPKEEP,
        "Shopping" to CategoryKind.NORMAL,
        "Health" to CategoryKind.NORMAL,
        "Bills" to CategoryKind.NORMAL,
        "Insurance" to CategoryKind.NORMAL,
        "Personal care" to CategoryKind.NORMAL,
        "Other" to CategoryKind.NORMAL
    )

    val palette: List<Int> = listOf(
        0xFFFF9F0A, 0xFF32D74B, 0xFF4086FF, 0xFFFF453A, 0xFFBF5AF2,
        0xFF00C7BE, 0xFFFFD60A, 0xFF5E5CE6, 0xFFFF375F, 0xFF8E8E93
    ).map { it.toInt() }

    suspend fun seedIfEmpty(dao: FinanceDao, statementDay: Int) {
        if (dao.getPeople().isNotEmpty()) return
        val me = dao.insertPerson(PersonEntity(name = "Me", isSelf = true))
        dao.insertForOption(ForOptionEntity(name = "Me", personId = me, colorArgb = palette[2]))
        categories.forEachIndexed { i, (name, kind) ->
            dao.insertCategory(CategoryEntity(name = name, colorArgb = palette[i % palette.size], kind = kind, sortOrder = i))
        }
        dao.insertMethod(
            PaymentMethodEntity(
                name = "Credit card",
                type = MethodType.CREDIT,
                statementDay = statementDay.coerceIn(1, 31),
                isSettlementCard = true,
                sortOrder = 0
            )
        )
        dao.insertMethod(PaymentMethodEntity(name = "Debit card", type = MethodType.DEBIT, sortOrder = 1))
    }
}

class FinanceRepository private constructor(private val context: Context) {
    private val dao = FinanceDatabase.getInstance(context).financeDao()
    private val seedLock = Mutex()

    private suspend fun ensureSeeded() = seedLock.withLock {
        FinanceSeeds.seedIfEmpty(dao, FinancePrefs(context).getCycleDate())
    }

    suspend fun init() = withContext(Dispatchers.IO) { ensureSeeded() }

    fun observeExpenses(): Flow<List<ExpenseEntity>> = dao.observeExpenses()
    fun observePeople(): Flow<List<PersonEntity>> = dao.observePeople()
    fun observeForOptions(): Flow<List<ForOptionEntity>> = dao.observeForOptions()
    fun observeCategories(): Flow<List<CategoryEntity>> = dao.observeCategories()
    fun observeMethods(): Flow<List<PaymentMethodEntity>> = dao.observeMethods()

    /**
     * Wipes all finance data on this phone and in this app's cloud copy.
     * Setup (people, options, categories, methods, vehicles) is kept unless [includeSetup];
     * when it is wiped, the generic defaults are seeded again.
     * Returns false if the cloud wipe failed (the local wipe has still happened).
     */
    suspend fun resetAll(includeSetup: Boolean): Boolean = withContext(Dispatchers.IO) {
        dao.resetAll(includeSetup)
        ensureSeeded()
        FinanceCloudSync.wipe(context)
    }

    companion object {
        @Volatile
        private var instance: FinanceRepository? = null

        fun getInstance(context: Context): FinanceRepository =
            instance ?: synchronized(this) {
                instance ?: FinanceRepository(context.applicationContext).also { instance = it }
            }
    }
}
