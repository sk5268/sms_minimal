package com.example.cards

import com.example.R
import com.example.finance.ExpenseEntity
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.util.UUID

/** Banks with a bundled logo. [name] is what gets stored, so don't rename entries. */
enum class Bank(val label: String, val logo: Int) {
    SBI("SBI", R.drawable.bank_sbi),
    HDFC("HDFC", R.drawable.bank_hdfc),
    ICICI("ICICI", R.drawable.bank_icici),
    AXIS("Axis", R.drawable.bank_axis),
    IDFC("IDFC FIRST", R.drawable.bank_idfc),
    INDUSIND("IndusInd", R.drawable.bank_indusind),
    RBL("RBL", R.drawable.bank_rbl),
    KOTAK("Kotak", R.drawable.bank_kotak)
}

val CARD_NETWORKS = listOf("Visa", "Mastercard", "RuPay", "Amex")

data class CreditCard(
    val id: String = UUID.randomUUID().toString(),
    val bank: Bank = Bank.HDFC,
    val name: String = "",
    /** Digits only. Empty until typed in. */
    val number: String = "",
    /** `MM/YY`, or empty. */
    val expiry: String = "",
    val cvv: String = "",
    val network: String = "",
    val theme: Int = 6,
    /** Yearly fee in rupees before GST; 0 means lifetime free. */
    val feeRupees: Long = 0,
    /** Spend in a card year that waives the fee; 0 means no waiver. */
    val waiverRupees: Long = 0,
    /** 1–12, the month the card year starts. Null counts the last 12 months. */
    val yearStartMonth: Int? = null,
    /** The Finance payment method whose spends count towards the waiver. */
    val methodId: Long? = null,
    val secured: Boolean = false,
    val limit: String = "",
    val statementDay: Int? = null,
    val notes: String = ""
) {
    /** Blank fields are fine; filled ones must be well formed. */
    fun validate(): String? = when {
        name.isBlank() -> "Enter a card name"
        number.isNotEmpty() && number.length !in 14..19 -> "Card number looks too short"
        expiry.isNotEmpty() && !Regex("(0[1-9]|1[0-2])/\\d\\d").matches(expiry) -> "Expiry should be MM/YY"
        cvv.isNotEmpty() && cvv.length !in 3..4 -> "CVV is 3 or 4 digits"
        statementDay != null && statementDay !in 1..31 -> "Statement day is 1 to 31"
        else -> null
    }

    val groupedNumber: String
        get() = if (number.isEmpty()) "•••• •••• •••• ••••" else groupDigits(number)

    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("bank", bank.name).put("name", name).put("number", number)
        .put("expiry", expiry).put("cvv", cvv).put("network", network).put("theme", theme)
        .put("fee", feeRupees).put("waiver", waiverRupees).putOpt("yearStart", yearStartMonth)
        .putOpt("method", methodId).put("secured", secured).put("limit", limit)
        .putOpt("stmt", statementDay).put("notes", notes)

    companion object {
        fun fromJson(o: JSONObject) = CreditCard(
            id = o.getString("id"),
            bank = Bank.entries.firstOrNull { it.name == o.optString("bank") } ?: Bank.HDFC,
            name = o.optString("name"),
            number = o.optString("number"),
            expiry = o.optString("expiry"),
            cvv = o.optString("cvv"),
            network = o.optString("network"),
            theme = o.optInt("theme", 6),
            feeRupees = o.optLong("fee"),
            waiverRupees = o.optLong("waiver"),
            yearStartMonth = if (o.has("yearStart")) o.getInt("yearStart") else null,
            methodId = if (o.has("method")) o.getLong("method") else null,
            secured = o.optBoolean("secured"),
            limit = o.optString("limit"),
            statementDay = if (o.has("stmt")) o.getInt("stmt") else null,
            notes = o.optString("notes")
        )

        fun encode(cards: List<CreditCard>): String = JSONArray().apply { cards.forEach { put(it.toJson()) } }.toString()

        fun decode(json: String): List<CreditCard> =
            JSONArray(json).let { a -> List(a.length()) { fromJson(a.getJSONObject(it)) } }
    }
}

fun groupDigits(digits: String): String = digits.chunked(4).joinToString(" ")

/** The first day of the card year [today] falls in. */
fun cardYearStart(startMonth: Int?, today: LocalDate): LocalDate {
    if (startMonth == null) return today.minusYears(1).plusDays(1)
    val thisYear = LocalDate.of(today.year, startMonth, 1)
    return if (thisYear.isAfter(today)) thisYear.minusYears(1) else thisYear
}

/** Paise logged on the card's payment method in the current card year. */
fun waiverSpendPaise(card: CreditCard, expenses: List<ExpenseEntity>, today: LocalDate = LocalDate.now()): Long {
    val from = cardYearStart(card.yearStartMonth, today).toString()
    val to = today.toString()
    return expenses
        .filter { it.deletedAt == null && it.methodId == card.methodId && it.spentOn >= from && it.spentOn <= to }
        .sumOf { it.amountPaise }
}

/** The cards this app starts with: names and fee terms only, numbers are typed on the phone. */
fun seedCards(): List<CreditCard> = listOf(
    CreditCard(bank = Bank.SBI, name = "PhonePe SBI Select Black", theme = 0, feeRupees = 1500, waiverRupees = 300_000),
    CreditCard(bank = Bank.INDUSIND, name = "IndusInd Legend", theme = 1),
    CreditCard(bank = Bank.IDFC, name = "FIRST WOW!", theme = 2, secured = true),
    CreditCard(bank = Bank.AXIS, name = "Axis Neo", theme = 3),
    CreditCard(bank = Bank.AXIS, name = "Axis MY ZONE", theme = 4),
    CreditCard(bank = Bank.RBL, name = "Paisabazaar Duet", theme = 5)
)
