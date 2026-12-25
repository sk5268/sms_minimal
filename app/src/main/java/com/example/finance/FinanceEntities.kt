package com.example.finance

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Finance v2 schema (see docs/finance-v2-plan.md §4).
 *
 * Every payment is logged by hand. Two independent questions describe it:
 * who bears the cost ([ForOptionEntity] → [PersonEntity]) and what it bought
 * ([CategoryEntity]). Nothing household-specific is hardcoded: people, options,
 * categories, payment methods and vehicles are all user data.
 */

/** Someone who ultimately bears a cost. Exactly one person is `isSelf`. */
@Entity(tableName = "people")
data class PersonEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val isSelf: Boolean = false,
    val sortOrder: Int = 0,
    val archived: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
)

/** Who or what a payment was for ("Me", "Me + sister", "Home"). Maps to the person who bears it. */
@Entity(tableName = "for_options", indices = [Index("personId")])
data class ForOptionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val personId: Long,
    val colorArgb: Int,
    val sortOrder: Int = 0,
    val archived: Boolean = false
)

/** What the money bought. A flat list: no parent/child categories. */
@Entity(tableName = "categories")
data class CategoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val colorArgb: Int,
    val kind: String = CategoryKind.NORMAL,
    val sortOrder: Int = 0,
    val archived: Boolean = false
)

object CategoryKind {
    const val NORMAL = "NORMAL"
    /** Shows the vehicle picker and the trip-km reading. */
    const val FUEL = "FUEL"
    /** Shows the vehicle picker. */
    const val VEHICLE_UPKEEP = "VEHICLE_UPKEEP"
}

@Entity(tableName = "payment_methods")
data class PaymentMethodEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val type: String,
    /** Credit only: day of month the statement is generated (1–31). */
    val statementDay: Int? = null,
    /** The credit method that debit-paid shares of other people are settled against. */
    val isSettlementCard: Boolean = false,
    val sortOrder: Int = 0,
    val archived: Boolean = false
)

object MethodType {
    const val CREDIT = "CREDIT"
    const val DEBIT = "DEBIT"
}

@Entity(tableName = "vehicles", indices = [Index("ownerPersonId")])
data class VehicleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val ownerPersonId: Long,
    val archived: Boolean = false,
    /** Odometer in km, updated by every fuel fill that carries a reading (or typed on the Bike tab). */
    val odometerKm: Double? = null,
    /** `yyyy-MM-dd` of the last engine-oil change. */
    val lastOilDate: String? = null,
    val lastOilKm: Double? = null,
    @ColumnInfo(defaultValue = "5000") val oilIntervalKm: Int = 5000,
    /** Typed override of the next oil change; null means [lastOilKm] + [oilIntervalKm]. */
    val nextOilKm: Double? = null,
    /** `yyyy-MM-dd` the next general service is due. */
    val serviceDueDate: String? = null
)

@Entity(
    tableName = "expenses",
    indices = [Index("spentOn"), Index("methodId"), Index("forId"), Index("categoryId"), Index("hintKey")]
)
data class ExpenseEntity(
    /** UUID, so the cloud copy and the phone agree on identity without a counter. */
    @PrimaryKey val id: String,
    val amountPaise: Long,
    /** The day you say you paid, `yyyy-MM-dd` in local time. Not when the row was created. */
    val spentOn: String,
    val methodId: Long,
    val forId: Long,
    val categoryId: Long,
    val vehicleId: Long? = null,
    /** Fuel only: trip meter reading typed at this refuel (km since the previous one). */
    val tripKm: Double? = null,
    val litres: Double? = null,
    val pricePerLitre: Double? = null,
    /** Fuel only: the odometer reading typed at this refuel. */
    val odometerKm: Double? = null,
    val note: String? = null,
    /** The bank-SMS hint this entry was created from, if any. Only used to hide that hint. */
    val hintKey: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val deletedAt: Long? = null,
    /** Who pays for it in the end, chosen independently of who it was for. */
    val bearerId: Long? = null
)

/** Who bears this payment. Rows without one fall back to the person behind the For option. */
fun ExpenseEntity.bearer(personByFor: Map<Long, Long>): Long? = bearerId ?: personByFor[forId]

/** A day you have explicitly closed ("Nothing today" / "Done for today"). Open days get nudged. */
@Entity(tableName = "day_status")
data class DayStatusEntity(
    @PrimaryKey val date: String,
    val status: String,
    val closedAt: Long = System.currentTimeMillis()
)

object DayState {
    const val CLOSED_NOTHING = "CLOSED_NOTHING"
    const val CLOSED_DONE = "CLOSED_DONE"
}

/** One credit-card billing cycle: the bill you typed and whether it is settled. */
@Entity(tableName = "statements", indices = [Index(value = ["methodId", "cycleStart"], unique = true)])
data class StatementEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val methodId: Long,
    /** Inclusive, `yyyy-MM-dd`. */
    val cycleStart: String,
    /** Inclusive, `yyyy-MM-dd`. */
    val cycleEnd: String,
    val billAmountPaise: Long? = null,
    val settledAt: Long? = null,
    val note: String? = null
)

@Entity(tableName = "hint_dismissals")
data class HintDismissalEntity(
    @PrimaryKey val hintKey: String,
    val dismissedAt: Long = System.currentTimeMillis()
)

/** A debit read from a bank email, waiting to be told who it was for and what it bought. */
@Entity(tableName = "bank_debits", indices = [Index("status"), Index("expenseId")])
data class BankDebitEntity(
    /** Graph's immutable message id, so a re-sync never adds the same email twice. */
    @PrimaryKey val id: String,
    /** Bank and last four digits, e.g. "SBI CC 3083". */
    val source: String,
    val amountPaise: Long,
    val occurredAt: Long,
    val spentOn: String,
    val payee: String?,
    val status: String = DebitStatus.NEW,
    val expenseId: String? = null,
    /** The email has been put in Deleted Items. Never moved twice, so restoring it by hand sticks. */
    @ColumnInfo(defaultValue = "0") val mailTrashed: Boolean = false
)

object DebitStatus {
    const val NEW = "NEW"
    const val SORTED = "SORTED"
    const val NOT_SPEND = "NOT_SPEND"
}

/** What was chosen for a merchant last time. Only ever a suggestion, except [notSpend]. */
@Entity(tableName = "merchant_rules")
data class MerchantRuleEntity(
    @PrimaryKey val merchant: String,
    val forId: Long? = null,
    val categoryId: Long? = null,
    val notSpend: Boolean = false,
    val bearerId: Long? = null
)

/** Which "Paid with" entry a bank card or account is. */
@Entity(tableName = "source_methods")
data class SourceMethodEntity(
    @PrimaryKey val source: String,
    val methodId: Long
)
