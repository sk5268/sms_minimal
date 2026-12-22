# Finance: sorting bank debits

## Goal
Bank email supplies amount, time, merchant and source. The owner only answers **For** and **What**.
Target: 1 tap for a known merchant, 2 taps for a new one.

## Experience

### Finance tab
- A **To sort** card at the top: count, total, and the newest three. Tap to open the sorter.
- Month totals include sorted payments only, with "₹X not sorted yet" beneath so they are not mistaken for complete.
- The **+** button stays, for cash and anything without an email.

### Sorter
- One debit at a time: amount, merchant, source, time. Nothing here to type.
- Known merchant: a suggestion button ("Me · Groceries"). One tap saves and moves on.
- New merchant: tap For, tap What. The second tap saves. No Save button.
- **Not a spend** (card bill, own-account transfer), with "always for this merchant".
- **Later** leaves it in the queue. Every action has Undo.
- "Apply to the other N from this merchant" after sorting one.
- Fuel and vehicle upkeep show vehicle and trip km first, then a Save button.
- Optional note, and "+ New" for For and What, as in the current sheet.

### Sources
- Each card or account (bank + last 4 digits) is linked to a "Paid with" entry once, the first time it appears.

### Notifications
- A background sync that finds new debits posts one "3 payments to sort" notification.
- The daily reminder fires only when something is waiting. Delay is up to the 6-hour sync gap.

## Rules
- The queue starts from rollout. Older emails are not queued.
- Deleting a sorted payment returns its debit to the queue.
- A debit matching a hand-logged payment (same amount and day) is linked to it, not queued.
- Credits and refunds are out of scope.

## Build
1. **Data**: Room v1 → v2 migration (no data loss) adding `bank_debits` (Graph id, source, amount, time,
   payee, status NEW / SORTED / NOT_SPEND, expense id), `merchant_rules` (payee, For, What, not-spend)
   and `source_methods`. Parser also returns the last 4 digits. Replaces the SharedPreferences cache.
2. **Sorter and To sort card**.
3. **Merchant memory**, apply-to-all, not-a-spend rules (the CRED Club filter becomes one).
4. **Notification and reminder changes**; remove `BankHints` and the sheet's "Bank alerts" section.

Each step ships with unit tests and a working build. Step 1 includes a migration test.

## Not changing
Settlement stays one card. The "Done for today" day strip stays; revisit after a few weeks of use.

## Decided
A known merchant is never filed automatically: it shows the suggestion and waits for one tap.
