package com.example.finance

/** The rules for what lands in "To sort". Pure; unit-tested. */
object DebitQueue {

    /** Paying a card bill is not a new spend: the card's own alerts already listed those purchases. */
    private val billPayees = setOf("cred club")

    fun merchantKey(payee: String?): String? =
        payee?.lowercase()?.replace(Regex("\\s+"), " ")?.trim()?.ifEmpty { null }

    fun entity(messageId: String, debit: EmailDebitParser.Debit) = BankDebitEntity(
        id = messageId,
        source = listOfNotNull(debit.bank, debit.last4).joinToString(" "),
        amountPaise = debit.amountPaise,
        occurredAt = debit.occurredAt,
        spentOn = FinanceDates.dayOf(debit.occurredAt),
        payee = debit.payee
    )

    /**
     * Decides what each newly synced debit is: not a spend (by merchant rule), already logged by
     * hand (same amount and day, not claimed by another debit), or waiting to be sorted.
     */
    fun classify(
        incoming: List<BankDebitEntity>,
        rules: List<MerchantRuleEntity>,
        expenses: List<ExpenseEntity>,
        linkedExpenseIds: Set<String>
    ): List<BankDebitEntity> {
        val ruleFor = rules.associateBy { it.merchant }
        val free = expenses.filter { it.deletedAt == null && it.id !in linkedExpenseIds }.toMutableList()
        return incoming.sortedBy { it.occurredAt }.map { d ->
            val merchant = merchantKey(d.payee)
            val notSpend = ruleFor[merchant]?.notSpend ?: (merchant in billPayees)
            val logged = free.firstOrNull { it.amountPaise == d.amountPaise && it.spentOn == d.spentOn }
            when {
                notSpend -> d.copy(status = DebitStatus.NOT_SPEND)
                logged != null -> {
                    free.remove(logged)
                    d.copy(status = DebitStatus.SORTED, expenseId = logged.id)
                }
                else -> d
            }
        }
    }
}
