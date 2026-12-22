package com.example.finance

import android.content.Context
import android.util.Log
import com.example.CloudAuth
import com.google.android.gms.tasks.Tasks
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Mirrors expenses to this app's Firestore so the web viewer (and any other reader of the
 * owner's cloud copy) sees the same ledger. The phone is the source of truth.
 *
 * - `expenses/{uuid}`: one doc per expense; deletions are soft (`deletedAt`, `updatedAt` bumped).
 * - `finance_meta/state`: `resetAt` tells readers that everything before it is gone.
 * - `debits`: the v1 auto-parsed ledger. Purged once, and again on every reset.
 */
object FinanceCloudSync {
    private const val TAG = "FinanceCloudSync"
    const val COLLECTION = "expenses"
    const val LEGACY_COLLECTION = "debits"
    const val META_COLLECTION = "finance_meta"
    const val META_DOC = "state"
    const val SCHEMA_VERSION = 2

    private const val PREFS = "finance_cloud_prefs"
    private const val KEY_LEGACY_PURGED = "legacy_debits_purged"

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    /** Signed in to the cloud? False (not a crash) when Firebase is unavailable, e.g. in tests. */
    private fun signedIn(): Boolean = runCatching { CloudAuth.signedInUser() != null }.getOrDefault(false)

    fun push(context: Context, expenseId: String) {
        if (!signedIn()) return
        val appContext = context.applicationContext
        scope.launch {
            try {
                val dao = FinanceDatabase.getInstance(appContext).financeDao()
                val expense = dao.getExpense(expenseId) ?: return@launch
                Tasks.await(
                    FirebaseFirestore.getInstance().collection(COLLECTION).document(expense.id)
                        .set(toDoc(expense, Lookups.load(dao)), SetOptions.merge())
                )
            } catch (e: Exception) {
                Log.e(TAG, "push failed", e)
            }
        }
    }

    /** Full upload; runs after the SMS bulk sync. Also purges the v1 `debits` collection once. */
    suspend fun syncAll(context: Context): Int {
        if (!signedIn()) return 0
        val appContext = context.applicationContext
        val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val db = FirebaseFirestore.getInstance()
        if (!prefs.getBoolean(KEY_LEGACY_PURGED, false)) {
            try {
                deleteCollection(db, LEGACY_COLLECTION)
                prefs.edit().putBoolean(KEY_LEGACY_PURGED, true).apply()
            } catch (e: Exception) {
                Log.e(TAG, "legacy purge failed", e)
            }
        }
        val dao = FinanceDatabase.getInstance(appContext).financeDao()
        val lookups = Lookups.load(dao)
        var count = 0
        for (chunk in dao.allExpensesIncludingDeleted().chunked(250)) {
            val batch = db.batch()
            chunk.forEach { batch.set(db.collection(COLLECTION).document(it.id), toDoc(it, lookups), SetOptions.merge()) }
            try {
                Tasks.await(batch.commit())
                count += chunk.size
            } catch (e: Exception) {
                Log.e(TAG, "batch failed", e)
            }
        }
        return count
    }

    /** Hard-deletes every expense doc (and any v1 debit doc) and stamps `resetAt`. Blocking. */
    fun wipe(context: Context): Boolean {
        if (!signedIn()) return true
        return try {
            val db = FirebaseFirestore.getInstance()
            deleteCollection(db, COLLECTION)
            deleteCollection(db, LEGACY_COLLECTION)
            Tasks.await(
                db.collection(META_COLLECTION).document(META_DOC)
                    .set(mapOf("resetAt" to System.currentTimeMillis(), "schema" to SCHEMA_VERSION), SetOptions.merge())
            )
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_LEGACY_PURGED, true).apply()
            true
        } catch (e: Exception) {
            Log.e(TAG, "wipe failed", e)
            false
        }
    }

    private fun deleteCollection(db: FirebaseFirestore, name: String) {
        while (true) {
            val docs = Tasks.await(db.collection(name).limit(250).get()).documents
            if (docs.isEmpty()) return
            val batch = db.batch()
            docs.forEach { batch.delete(it.reference) }
            Tasks.await(batch.commit())
        }
    }

    private class Lookups(
        val people: Map<Long, PersonEntity>,
        val forOptions: Map<Long, ForOptionEntity>,
        val categories: Map<Long, CategoryEntity>,
        val methods: Map<Long, PaymentMethodEntity>,
        val vehicles: Map<Long, VehicleEntity>
    ) {
        companion object {
            suspend fun load(dao: FinanceDao) = Lookups(
                dao.getPeople().associateBy { it.id },
                dao.getForOptions().associateBy { it.id },
                dao.getCategories().associateBy { it.id },
                dao.getMethods().associateBy { it.id },
                dao.getVehicles().associateBy { it.id }
            )
        }
    }

    /** Names are denormalised so readers need no joins. */
    private fun toDoc(e: ExpenseEntity, l: Lookups): Map<String, Any?> {
        val forOption = l.forOptions[e.forId]
        val bearer = l.people[e.bearerId ?: forOption?.personId]
        val method = l.methods[e.methodId]
        return mapOf(
            "schema" to SCHEMA_VERSION,
            "amountPaise" to e.amountPaise,
            "spentOn" to e.spentOn,
            "method" to method?.name,
            "methodType" to method?.type,
            "for" to forOption?.name,
            "bearer" to bearer?.name,
            "bearerIsSelf" to bearer?.isSelf,
            "category" to l.categories[e.categoryId]?.name,
            "vehicle" to e.vehicleId?.let { l.vehicles[it]?.name },
            "tripKm" to e.tripKm,
            "litres" to e.litres,
            "pricePerLitre" to e.pricePerLitre,
            "note" to e.note,
            "createdAt" to e.createdAt,
            "updatedAt" to e.updatedAt,
            "deletedAt" to e.deletedAt
        )
    }
}
