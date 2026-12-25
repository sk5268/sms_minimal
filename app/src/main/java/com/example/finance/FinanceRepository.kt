package com.example.finance

import android.content.Context
import com.example.FinancePrefs
import com.example.bike.BikeWidgets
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
    /** Fuel only: the odometer reading at this refuel. Trip km is worked out from it when left blank. */
    val odometerText: String = "",
    val note: String = "",
    /** Null means yourself. */
    val bearerId: Long? = null
) {
    /** Returns an error message for the first problem, or null when the draft can be saved. */
    fun validate(): String? = when {
        parsePaise(amountText).let { it == null || it <= 0 } -> "Enter an amount"
        methodId == null -> "Pick how you paid"
        forId == null -> "Pick who it was for"
        categoryId == null -> "Pick what it was"
        tripKmText.isNotBlank() && parseNumber(tripKmText) == null -> "Trip km is not a number"
        odometerText.isNotBlank() && parseNumber(odometerText) == null -> "Odometer is not a number"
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
    private val sortLock = Mutex()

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

    /**
     * Saves a new or edited expense and mirrors it to the cloud. Call [ExpenseDraft.validate] first.
     * A new hand-logged payment claims a waiting bank debit of the same amount and day.
     */
    suspend fun saveExpense(draft: ExpenseDraft): String = withContext(Dispatchers.IO) {
        val id = write(draft)
        if (draft.id == null) {
            val amount = ExpenseDraft.parsePaise(draft.amountText)
            dao.pendingDebits().lastOrNull { it.amountPaise == amount && it.spentOn == draft.spentOn }
                ?.let {
                    dao.updateDebit(it.copy(status = DebitStatus.SORTED, expenseId = id))
                    OutlookSync.syncSoon(context)
                }
        }
        id
    }

    private suspend fun write(draft: ExpenseDraft): String {
        require(draft.validate() == null) { draft.validate()!! }
        val amount = ExpenseDraft.parsePaise(draft.amountText)!!
        val category = dao.getCategories().firstOrNull { it.id == draft.categoryId }
        val usesVehicle = category?.kind == CategoryKind.FUEL || category?.kind == CategoryKind.VEHICLE_UPKEEP
        val isFuel = category?.kind == CategoryKind.FUEL
        val price = if (isFuel) Fuel.pricePerLitre(context) else null
        val existing = draft.id?.let { dao.getExpense(it) }
        val vehicle = if (usesVehicle) draft.vehicleId?.let { dao.getVehicle(it) } else null
        val odometer = if (isFuel) ExpenseDraft.parseNumber(draft.odometerText) else null
        // A typed trip wins; otherwise the trip is how far the odometer moved since the vehicle's last reading.
        val trip = if (isFuel) {
            ExpenseDraft.parseNumber(draft.tripKmText) ?: Bike.tripKm(odometer, vehicle?.odometerKm)
        } else null
        val now = System.currentTimeMillis()
        val self = dao.getPeople().firstOrNull { it.isSelf }?.id
        val expense = ExpenseEntity(
            id = existing?.id ?: UUID.randomUUID().toString(),
            amountPaise = amount,
            spentOn = draft.spentOn,
            methodId = draft.methodId!!,
            forId = draft.forId!!,
            categoryId = draft.categoryId!!,
            vehicleId = if (usesVehicle) draft.vehicleId else null,
            tripKm = trip,
            litres = price?.let { Fuel.litres(amount, it) },
            pricePerLitre = price,
            odometerKm = odometer,
            note = draft.note.trim().ifBlank { null },
            hintKey = existing?.hintKey,
            createdAt = existing?.createdAt ?: now,
            updatedAt = now,
            bearerId = draft.bearerId ?: self
        )
        dao.upsertExpense(expense)
        lastMethodId = expense.methodId
        if (vehicle != null && odometer != null && odometer > (vehicle.odometerKm ?: 0.0)) {
            dao.updateVehicle(vehicle.copy(odometerKm = odometer))   // never lowered by editing an old fill
        }
        if (isFuel) {
            expense.vehicleId?.let { lastFuelVehicleId = it }
            BikeWidgets.refresh(context)
        }
        FinanceCloudSync.push(context, expense.id)
        return expense.id
    }

    // --- Bank debits (docs/finance-sorting-plan.md) --------------------------------------------

    fun observePendingDebits(): Flow<List<BankDebitEntity>> = dao.observePendingDebits()
    fun observeMerchantRules(): Flow<List<MerchantRuleEntity>> = dao.observeMerchantRules()
    fun observeSourceMethods(): Flow<List<SourceMethodEntity>> = dao.observeSourceMethods()

    suspend fun pendingCount(): Int = io { dao.pendingDebits().size }
    suspend fun knownDebitIds(): Set<String> = io { dao.debitIds().toSet() }

    suspend fun sortedMailIds(): List<String> = io { dao.sortedMailIds() }
    suspend fun markMailTrashed(id: String) = io { dao.markMailTrashed(id) }

    suspend fun addDebits(incoming: List<BankDebitEntity>) = io {
        if (incoming.isEmpty()) return@io
        val known = dao.debitIds().toSet()
        val fresh = incoming.filter { it.id !in known }
        dao.insertDebits(
            DebitQueue.classify(
                fresh, dao.getMerchantRules(),
                dao.allExpensesIncludingDeleted(), dao.linkedExpenseIds().toSet()
            )
        )
    }

    /**
     * Turns a waiting debit into a payment. Amount and day come from the bank; [draft] supplies the
     * rest. Remembers the choice for the merchant and the card. Returns the expense id, or null if
     * the debit was no longer waiting (a double tap).
     */
    suspend fun sortDebit(debitId: String, draft: ExpenseDraft): String? = sortLock.withLock {
        io {
            val debit = dao.getDebit(debitId)?.takeIf { it.status == DebitStatus.NEW } ?: return@io null
            val id = write(draft.copy(id = null, amountText = paiseToInput(debit.amountPaise), spentOn = debit.spentOn))
            dao.updateDebit(debit.copy(status = DebitStatus.SORTED, expenseId = id))
            dao.upsertSourceMethod(SourceMethodEntity(debit.source, draft.methodId!!))
            DebitQueue.merchantKey(debit.payee)?.let {
                dao.upsertMerchantRule(MerchantRuleEntity(it, draft.forId, draft.categoryId, bearerId = draft.bearerId))
            }
            OutlookSync.syncSoon(context)
            id
        }
    }

    /** With [always], this merchant's debits skip the queue from now on, including ones waiting. */
    suspend fun markNotSpend(debitId: String, always: Boolean): List<String> = io {
        val debit = dao.getDebit(debitId) ?: return@io emptyList()
        val merchant = DebitQueue.merchantKey(debit.payee)
        val hit = if (always && merchant != null) {
            dao.upsertMerchantRule(MerchantRuleEntity(merchant, notSpend = true))
            dao.pendingDebits().filter { DebitQueue.merchantKey(it.payee) == merchant }
        } else listOf(debit)
        hit.forEach { dao.updateDebit(it.copy(status = DebitStatus.NOT_SPEND)) }
        hit.map { it.id }
    }

    suspend fun undoNotSpend(debitIds: List<String>) = io {
        debitIds.mapNotNull { dao.getDebit(it) }.forEach { debit ->
            dao.updateDebit(debit.copy(status = DebitStatus.NEW))
            DebitQueue.merchantKey(debit.payee)?.let { merchant ->
                if (dao.getMerchantRules().any { it.merchant == merchant && it.notSpend }) dao.deleteMerchantRule(merchant)
            }
        }
    }

    // --- Days (plan §6) -------------------------------------------------------------------------

    fun observeDayStatus(): Flow<List<DayStatusEntity>> = dao.observeDayStatus()

    suspend fun closeDay(day: String, state: String = DayState.CLOSED_DONE) = io { dao.setDayStatus(DayStatusEntity(day, state)) }
    suspend fun reopenDay(day: String) = io { dao.reopenDay(day) }

    suspend fun openDays(today: String, firstDay: String): List<String> = io {
        val from = FinanceDates.shift(today, -(DayPlanner.CATCH_UP_DAYS - 1).toLong())
        DayPlanner.openDays(
            today,
            closed = dao.getDayStatus().map { it.date }.toSet(),
            daysWithEntries = dao.expensesSince(from).map { it.spentOn }.toSet(),
            firstDay = firstDay
        )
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
        dao.requeueDebit(id)
        FinanceCloudSync.push(context, id)
    }

    suspend fun restoreExpense(id: String) = withContext(Dispatchers.IO) {
        dao.restoreExpense(id, System.currentTimeMillis())
        dao.relinkDebit(id)
        FinanceCloudSync.push(context, id)
    }

    suspend fun fuelStats(vehicleId: Long, monthStart: Long, monthEnd: Long): Fuel.Stats = withContext(Dispatchers.IO) {
        val fills = dao.fuelFills(vehicleId).map {
            Fuel.Fill(FinanceDates.startOfDay(it.spentOn), it.amountPaise, it.litres, it.tripKm)
        }
        Fuel.stats(fills, monthStart, monthEnd)
    }

    // --- Bike tab & the Add Fuel widget ----------------------------------------------------------

    /** What a one-field fuel entry fills in for you, so the widget needs only amount and odometer. */
    data class QuickFuelDefaults(
        val vehicle: VehicleEntity,
        val methodId: Long,
        val forId: Long,
        val categoryId: Long,
        /** Litres of the fill before this one: the fuel the next trip reading was burned on. */
        val previousLitres: Double?,
        val pricePerLitre: Double
    )

    sealed interface QuickFuelResult {
        data class Saved(val vehicleName: String, val litres: Double, val tripKm: Double?, val kmPerLitre: Double?) : QuickFuelResult
        data class Failed(val message: String) : QuickFuelResult
    }

    private var lastFuelVehicleId: Long?
        get() = prefs.getLong("last_fuel_vehicle_id", -1L).takeIf { it > 0 }
        set(value) { prefs.edit().putLong("last_fuel_vehicle_id", value ?: -1L).apply() }

    /**
     * The vehicle you last filled (else the first one), the Fuel category, the method you used last, and the
     * For option of the vehicle's owner. Null while setup lacks any of them.
     */
    suspend fun quickFuelDefaults(): QuickFuelDefaults? = io {
        ensureSeeded()
        val vehicles = dao.getVehicles().filterNot { it.archived }
        val vehicle = vehicles.firstOrNull { it.id == lastFuelVehicleId } ?: vehicles.firstOrNull() ?: return@io null
        val category = dao.getCategories().firstOrNull { it.kind == CategoryKind.FUEL && !it.archived } ?: return@io null
        val methods = dao.getMethods().filterNot { it.archived }
        val method = methods.firstOrNull { it.id == lastMethodId } ?: methods.firstOrNull() ?: return@io null
        val options = dao.getForOptions().filterNot { it.archived }
        val forOption = options.firstOrNull { it.personId == vehicle.ownerPersonId } ?: options.firstOrNull() ?: return@io null
        QuickFuelDefaults(
            vehicle, method.id, forOption.id, category.id,
            previousLitres = dao.fuelFills(vehicle.id).lastOrNull()?.litres,
            pricePerLitre = Fuel.pricePerLitre(context)
        )
    }

    /** Logs a fuel payment for today with [quickFuelDefaults]. The odometer is optional. */
    suspend fun saveQuickFuel(amountText: String, odometerText: String): QuickFuelResult = io {
        val d = quickFuelDefaults()
            ?: return@io QuickFuelResult.Failed("Add a vehicle and a Fuel category in Finance setup first")
        val odometer = ExpenseDraft.parseNumber(odometerText)
        Bike.odometerError(odometer, d.vehicle.odometerKm)?.let { return@io QuickFuelResult.Failed(it) }
        val draft = ExpenseDraft(
            amountText = amountText, spentOn = FinanceDates.today(), methodId = d.methodId, forId = d.forId,
            categoryId = d.categoryId, vehicleId = d.vehicle.id, odometerText = odometerText
        )
        draft.validate()?.let { return@io QuickFuelResult.Failed(it) }
        saveExpense(draft)
        val litres = Fuel.litres(ExpenseDraft.parsePaise(amountText)!!, d.pricePerLitre)
        val trip = Bike.tripKm(odometer, d.vehicle.odometerKm)
        QuickFuelResult.Saved(d.vehicle.name, litres, trip, Bike.kmPerLitre(trip, d.previousLitres))
    }

    suspend fun getVehicles(): List<VehicleEntity> = io { dao.getVehicles() }

    /** Saves service fields edited on the Bike tab and refreshes the home-screen widgets. */
    suspend fun saveVehicleService(v: VehicleEntity) = io {
        dao.updateVehicle(v)
        BikeWidgets.refresh(context)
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
        OutlookSync.restartQueue(context)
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
