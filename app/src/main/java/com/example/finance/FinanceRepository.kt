package com.example.finance

import android.content.Context
import com.example.FinancePrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID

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

/** What the quick-add sheet hands back. Pure data, validated by [ExpenseDraft.validate]. */
data class ExpenseDraft(
    val id: String? = null,
    val amountText: String,
    val spentOn: String,
    val methodId: Long?,
    val forId: Long?,
    val categoryId: Long?,
    val vehicleId: Long? = null,
    val tripKmText: String = "",
    val note: String = "",
    val hintKey: String? = null,
    /** Sender of the hint this came from; remembered so the next hint from it preselects the method. */
    val hintSender: String? = null
) {
    /** Returns an error message for the first problem, or null when the draft can be saved. */
    fun validate(): String? = when {
        parsePaise(amountText).let { it == null || it <= 0 } -> "Enter an amount"
        methodId == null -> "Pick how you paid"
        forId == null -> "Pick who it was for"
        categoryId == null -> "Pick what it was"
        tripKmText.isNotBlank() && parseNumber(tripKmText) == null -> "Trip km is not a number"
        else -> null
    }

    companion object {
        /** "1,200.50" → 120050. Commas, spaces and a leading ₹ are ignored. */
        fun parsePaise(text: String): Long? {
            val n = parseNumber(text) ?: return null
            if (n.isNaN() || n.isInfinite() || n < 0) return null
            return Math.round(n * 100)
        }

        fun parseNumber(text: String): Double? =
            text.replace("₹", "").replace(",", "").replace(" ", "").trim().toDoubleOrNull()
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
    fun observeVehicles(): Flow<List<VehicleEntity>> = dao.observeVehicles()

    private val prefs get() = context.getSharedPreferences("finance_v2_prefs", Context.MODE_PRIVATE)

    /** The method used last, so the sheet can preselect it. */
    var lastMethodId: Long?
        get() = prefs.getLong("last_method_id", -1L).takeIf { it > 0 }
        private set(value) { prefs.edit().putLong("last_method_id", value ?: -1L).apply() }

    suspend fun getExpense(id: String): ExpenseEntity? = withContext(Dispatchers.IO) { dao.getExpense(id) }

    /** Saves a new or edited expense and mirrors it to the cloud. Call [ExpenseDraft.validate] first. */
    suspend fun saveExpense(draft: ExpenseDraft): String = withContext(Dispatchers.IO) {
        require(draft.validate() == null) { draft.validate()!! }
        val amount = ExpenseDraft.parsePaise(draft.amountText)!!
        val category = dao.getCategories().firstOrNull { it.id == draft.categoryId }
        val usesVehicle = category?.kind == CategoryKind.FUEL || category?.kind == CategoryKind.VEHICLE_UPKEEP
        val isFuel = category?.kind == CategoryKind.FUEL
        val price = if (isFuel) Fuel.pricePerLitre(context) else null
        val existing = draft.id?.let { dao.getExpense(it) }
        val now = System.currentTimeMillis()
        val expense = ExpenseEntity(
            id = existing?.id ?: UUID.randomUUID().toString(),
            amountPaise = amount,
            spentOn = draft.spentOn,
            methodId = draft.methodId!!,
            forId = draft.forId!!,
            categoryId = draft.categoryId!!,
            vehicleId = if (usesVehicle) draft.vehicleId else null,
            tripKm = if (isFuel) ExpenseDraft.parseNumber(draft.tripKmText) else null,
            litres = price?.let { Fuel.litres(amount, it) },
            pricePerLitre = price,
            note = draft.note.trim().ifBlank { null },
            hintKey = existing?.hintKey ?: draft.hintKey,
            createdAt = existing?.createdAt ?: now,
            updatedAt = now
        )
        dao.upsertExpense(expense)
        lastMethodId = expense.methodId
        draft.hintSender?.let { prefs.edit().putLong("hint_method_$it", expense.methodId).apply() }
        FinanceCloudSync.push(context, expense.id)
        expense.id
    }

    /** The method last used for a hint from this sender, if any. */
    fun methodForSender(sender: String): Long? = prefs.getLong("hint_method_$sender", -1L).takeIf { it > 0 }

    // --- Days and hints (plan §6, §7) ---------------------------------------------------------

    fun observeDayStatus(): Flow<List<DayStatusEntity>> = dao.observeDayStatus()
    fun observeDismissedHints(): Flow<List<String>> = dao.observeDismissedHints()

    suspend fun closeDay(day: String, state: String = DayState.CLOSED_DONE) = io { dao.setDayStatus(DayStatusEntity(day, state)) }
    suspend fun reopenDay(day: String) = io { dao.reopenDay(day) }
    suspend fun dismissHint(key: String) = io { dao.dismissHint(HintDismissalEntity(key)) }

    suspend fun openDays(today: String, firstDay: String): List<String> = io {
        val from = FinanceDates.shift(today, -(DayPlanner.CATCH_UP_DAYS - 1).toLong())
        DayPlanner.openDays(
            today,
            closed = dao.getDayStatus().map { it.date }.toSet(),
            daysWithEntries = dao.expensesSince(from).map { it.spentOn }.toSet(),
            firstDay = firstDay
        )
    }

    /** Raw SMS hints per day (not yet filtered against expenses or dismissals). */
    suspend fun rawHints(days: List<String>): Map<String, List<SmsHints.Hint>> = io { SmsHints.forDays(context, days) }

    suspend fun visibleHints(days: List<String>): Map<String, List<SmsHints.Hint>> = io {
        if (days.isEmpty()) return@io emptyMap()
        val raw = SmsHints.forDays(context, days)
        val expenses = dao.expensesSince(days.min()).groupBy { it.spentOn }
        val dismissed = dao.getDismissedHints().toSet()
        raw.mapValues { (day, hints) -> SmsHints.visible(hints, expenses[day].orEmpty(), dismissed) }
    }

    // --- Settlement (plan §8) -----------------------------------------------------------------

    fun observeStatements(): Flow<List<StatementEntity>> = dao.observeStatements()

    private suspend fun statementFor(methodId: Long, cycle: Settlement.Cycle) =
        dao.getStatement(methodId, cycle.start) ?: StatementEntity(methodId = methodId, cycleStart = cycle.start, cycleEnd = cycle.end)

    suspend fun setBill(methodId: Long, cycle: Settlement.Cycle, billPaise: Long?) = io {
        dao.upsertStatement(statementFor(methodId, cycle).copy(billAmountPaise = billPaise, settledAt = null))
    }

    suspend fun setSettled(methodId: Long, cycle: Settlement.Cycle, settled: Boolean) = io {
        dao.upsertStatement(statementFor(methodId, cycle).copy(settledAt = if (settled) System.currentTimeMillis() else null))
    }

    suspend fun deleteExpense(id: String) = withContext(Dispatchers.IO) {
        dao.softDeleteExpense(id, System.currentTimeMillis())
        FinanceCloudSync.push(context, id)
    }

    suspend fun restoreExpense(id: String) = withContext(Dispatchers.IO) {
        dao.restoreExpense(id, System.currentTimeMillis())
        FinanceCloudSync.push(context, id)
    }

    suspend fun fuelStats(vehicleId: Long, monthStart: Long, monthEnd: Long): Fuel.Stats = withContext(Dispatchers.IO) {
        val fills = dao.fuelFills(vehicleId).map {
            Fuel.Fill(FinanceDates.startOfDay(it.spentOn), it.amountPaise, it.litres, it.tripKm)
        }
        Fuel.stats(fills, monthStart, monthEnd)
    }

    // --- Setup editing. Items in use are archived, never deleted, so old entries keep their labels.

    suspend fun addPerson(name: String) = io { dao.insertPerson(PersonEntity(name = name.trim(), sortOrder = dao.getPeople().size)) }
    suspend fun updatePerson(p: PersonEntity) = io { dao.updatePerson(p.copy(name = p.name.trim())) }

    suspend fun addForOption(name: String, personId: Long) = io {
        val n = dao.getForOptions().size
        dao.insertForOption(ForOptionEntity(name = name.trim(), personId = personId, colorArgb = FinanceSeeds.palette[n % FinanceSeeds.palette.size], sortOrder = n))
    }
    suspend fun updateForOption(o: ForOptionEntity) = io { dao.updateForOption(o.copy(name = o.name.trim())) }

    suspend fun addCategory(name: String, kind: String) = io {
        val n = dao.getCategories().size
        dao.insertCategory(CategoryEntity(name = name.trim(), kind = kind, colorArgb = FinanceSeeds.palette[n % FinanceSeeds.palette.size], sortOrder = n))
    }
    suspend fun updateCategory(c: CategoryEntity) = io { dao.updateCategory(c.copy(name = c.name.trim())) }

    suspend fun addMethod(name: String, type: String, statementDay: Int?) = io {
        dao.insertMethod(
            PaymentMethodEntity(
                name = name.trim(), type = type,
                statementDay = if (type == MethodType.CREDIT) (statementDay ?: 1).coerceIn(1, 31) else null,
                sortOrder = dao.getMethods().size
            )
        )
    }
    suspend fun updateMethod(m: PaymentMethodEntity) = io {
        dao.updateMethod(
            m.copy(
                name = m.name.trim(),
                statementDay = if (m.type == MethodType.CREDIT) (m.statementDay ?: 1).coerceIn(1, 31) else null
            )
        )
    }
    suspend fun setSettlementCard(methodId: Long) = io { dao.setSettlementCard(methodId) }

    suspend fun addVehicle(name: String, ownerPersonId: Long) = io { dao.insertVehicle(VehicleEntity(name = name.trim(), ownerPersonId = ownerPersonId)) }
    suspend fun updateVehicle(v: VehicleEntity) = io { dao.updateVehicle(v.copy(name = v.name.trim())) }

    private suspend fun <T> io(block: suspend () -> T): T = withContext(Dispatchers.IO) { block() }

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
