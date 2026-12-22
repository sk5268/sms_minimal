# Finance v2: manual logging, daily nudge, split settlement

Status: **plan, awaiting owner review** (2026-11-22). Nothing here is built yet.

## 1. Why we are rebuilding

Auto-parsing bank SMS made the ledger untrustworthy:

- **Missed payments.** Some payment SMS never arrive.
- **Late SMS, wrong GPS.** A late SMS gets tagged with the phone's location at the time it arrives, not where the payment happened.
- **Double counting.** Duplicate SMS are parsed twice.
- **False payments.** Messages like "OTP to pay ₹12,300" get recorded as payments even if the payment never happened.
- **No recall.** Nothing prompts you to log, so after two weeks you can't remember what a payment was for.

The new model makes **you the source of truth**. The app's job is to make logging fast and to remind you at the right moment. Bank SMS become memory aids and are never recorded automatically.

## 2. Goals and non-goals

**Goals**
1. Log a payment in under 10 seconds: amount, then three taps.
2. A daily nudge at 9 PM (configurable), with catch-up for missed days.
3. Record who bears each cost separately from what it was for, and settle the credit card bill between people automatically.
4. A "Reset finance" button to start over.
5. General purpose: people, splits, cards, vehicles and categories are all set up in the app. Nothing household-specific is hardcoded.

**Non-goals for v2**
- No automatic expense creation from SMS. Ever.
- No GPS or location.
- No parent/child categories.
- No budgets, refunds or EMIs yet (see §11).

## 3. Core concepts

| Concept | Meaning | Example (owner's setup) |
|---|---|---|
| **Person** | Someone who ultimately bears a cost. Exactly one is *self*. | Me (self), Dad |
| **For** | Who or what a payment was for. Independent of who pays: each payment has its own **Borne by** person (default self). | Me → Me · Me+Sister → Me · Home/Family → Dad · Dad's scooter → Dad |
| **Category** | What the money bought. A flat list. | Food out, Groceries, Fuel, Shopping, Health, Bills, Insurance, Vehicle upkeep, Personal care, Other |
| **Payment method** | How it was paid: type `CREDIT` or `DEBIT`. A credit method has a statement day. | Credit card (statement day 18), Debit card |
| **Vehicle** | Optional. Has an owner Person, and powers fuel stats. | Xtreme (Me), Yamaha (Dad) |

Splitting **For** from **Category** replaces the old parent/base category setup. "Sibling Stuff", "Amma" and "Raja Bills" become *For* values, while "Pani Puri", "Groceries" and "Fuel" stay *Category* values. Charts can then answer both questions, "where does my money go?" and "how much is Dad's?", without nesting categories.

## 4. Data model (Room, `finance_v2.db`)

*As built in M1:* instead of migrating v5 to v6, v2 uses a new database file, `finance_v2.db`, at version 1. The old `finance.db` is deleted the first time v2 opens, because the owner wants a fresh start. The bundled `assets/finance.db` seed (which held old ledger data) was removed from the APK and moved to `backup_data/old-finance-asset/`, which is gitignored. The old v1 migrations and `FinanceMigrationTest` are gone.

```
people(id, name, isSelf, sortOrder, createdAt)
for_options(id, name, personId → people, colorArgb, sortOrder, archived)
categories(id, name, colorArgb, sortOrder, kind: NORMAL|FUEL|VEHICLE_UPKEEP, archived)
payment_methods(id, name, type: CREDIT|DEBIT, statementDay: Int?, isSettlementCard, sortOrder, archived)
vehicles(id, name, ownerPersonId → people, archived)

expenses(
  id TEXT (uuid), amountPaise, spentOn (local date, yyyy-MM-dd), methodId, forId, categoryId,
  vehicleId?, tripKm?, litres?, pricePerLitre?, note?,
  hintKey?            -- the SMS hint it was created from, if any (dedupe only)
  createdAt, updatedAt, deletedAt?
)
day_status(date PK, status: CLOSED_NOTHING|CLOSED_DONE, closedAt)
statements(id, methodId, cycleStart, cycleEnd, billAmountPaise?, settledAt?, note?)
hint_dismissals(hintKey PK, dismissedAt)
```

Rules:
- `spentOn` is the **day you say you paid**, not when the record was created. Catch-up entries keep their real day.
- Archived options stay on old expenses but are hidden from pickers. Nothing that is already referenced is ever hard-deleted.
- First run seeds generic defaults: People = Me (self); For = Me; Categories = the list in §3; Methods = Credit card, Debit card. You then add Dad, Me+Sister and so on in setup.

## 5. Logging UX

### Quick-add sheet
1. **Amount** keypad, focused on open.
2. **Paid with**: chips for the methods. Defaults to the last one used.
3. **For**: chips.
4. **What**: category chips.
5. If the category is Fuel or Vehicle upkeep, a **Vehicle** chip row appears, preselected when the chosen *For* person owns exactly one vehicle. Fuel also asks for an optional trip-km reading, as today.
6. **Note** (optional, one line).
7. **Day**: defaults to the day being logged, and can be changed.
8. Buttons: **Save & add another** (keeps the sheet open, clears the amount and note, keeps the method and day) and **Save**.

### Entry points
- The 9 PM notification (§6).
- The FAB on the Finance screen.
- A launcher shortcut, "Log payment".
- An editable list: tap a row to edit it, swipe to delete (soft delete with an undo snackbar).

## 6. 9 PM nudge

- **Scheduling:** `AlarmManager.setWindow` at the configured time (default 21:00) with a 10-minute window. This needs no exact-alarm permission. It reschedules after each fire, after `BOOT_COMPLETED`, and after `TIME_SET` and `TIMEZONE_CHANGED`. Settings has a toggle and a time picker.
- **Notification:** "Log today's payments". The subtitle adds context when there is any, for example "3 bank messages today" or "2 days pending".
  - Action **Log**: opens the quick-add sheet for the oldest open day, with that day's SMS hints listed above the keypad.
  - Action **Nothing today**: closes today as `CLOSED_NOTHING` and dismisses.
- **Closing a day:** a day closes when you tap **Done for today** in the sheet, or **Nothing today**. Logging an entry does *not* close the day, so a second coffee can still be added.
- **Catch-up:** open days from the last 7 days are listed oldest first in the sheet ("Yesterday · 2 hints"). Days older than 7 are never nagged about, but you can still log them from the Finance screen.
- **Never a burden:** one notification per day, never repeated. If today is already closed when the alarm fires, nothing is shown.

## 7. SMS hints (read-only memory aids)

Hints are **computed when you look at them**, from the SMS store. They are never stored and never become expenses on their own.

1. Candidate SMS are the ones received on the given local day where the existing `DebitParser` finds a debit.
2. **Exclusions:**
   - anything `OtpClassifier` flags;
   - wording that means intent rather than completion: "OTP", "to pay", "will be debited", "request", "mandate", "autopay set up", "collect request";
   - credits and refunds.
3. **Dedupe:** the same amount from the same sender within 10 minutes is treated as one hint.
4. **Hint key:** `sha256(sender|amountPaise|minute bucket)`. A hint is hidden if it has been dismissed, or if an expense on that day already carries its `hintKey` or has the same amount.
5. **UI:** a hint row shows "₹450 · HDFC CC · 1:12 PM · <payee if parsed>". Tapping it prefills the sheet (amount, plus method if the sender matches a method's remembered bank sender), and you still pick *For* and *What*. A ✕ dismisses it.

## 8. Settlement (credit card cycle)

For a credit method M with statement day D, the cycle runs from D of the previous month up to D of this month, and `spentOn` decides which cycle an entry falls in.

For each Person P other than self, over the cycle:

```
cardShare(P)    = Σ expenses on M where bearer = P
frontedDebit(P) = Σ expenses on any DEBIT method where bearer = P
P pays toward the bill = cardShare(P) + frontedDebit(P)
self pays             = bill − Σ (P pays)
```

The owner's example, checked:
- Bill is ₹15,000, of which ₹5,000 is yours and ₹10,000 is Dad's.
- Dad's debit-card spends are ₹2,000.
- Dad pays 10,000 + 2,000 = **₹12,000**, and you pay 15,000 − 12,000 = **₹3,000**. ✓

Debit fronting counts against the method marked `isSettlementCard`, so it is counted once even if you have more than one credit card.

**Bill amount and gap.** You type the actual statement amount on the settlement card. The SMS hints can offer it, but only as a hint.
- `gap = bill − Σ expenses on M in cycle`.
- If the gap is not zero, the card shows **"₹800 unaccounted"** with two actions: open the cycle's entries, or **Log the difference** (opens the sheet prefilled with the gap amount, method M, and the cycle's last day). A negative gap ("logged ₹300 more than the bill") is flagged the same way.
- **Mark settled** is enabled only when the gap is 0. It stamps `settledAt`. A settled cycle can be reopened.

**Edge case:** if P's total is more than the bill, the card says "Dad pays the full bill ₹X and owes you ₹Y".

## 9. Finance screen

From top to bottom:
1. **Month header** with the month switcher.
2. **Totals by person**, for example "Me ₹8,240 · Dad ₹11,900". Each total is split into credit and debit, and tapping one filters the list.
3. **Settlement card** for the current cycle, with a link to past cycles.
4. **Day log strip:** a dot per day showing logged, nothing, or open.
5. **Where it went:** horizontal bars by category for one person (person toggle, defaulting to self).
6. **Trend:** a 6-month stacked bar chart split by person.
7. **Fuel:** one card per vehicle (fills, average km/L, average days between fills, month spend).
8. **Entries:** grouped by day, with filter chips for person, method and category.

**Removed:** the donut chart, the multi-line category chart, the month-over-month-by-parent view, and the parent/sub-category mode toggle. `FinanceCharts.kt` keeps the bar and sparkline primitives where they can be reused.

## 10. Removed and reset

### Deleted code
- **Debit ingest** in `SmsReceiver` (the `DebitParser` → `ingestDebit` path and the location capture). The SMS notification no longer gets debit actions.
- `AutoCategorizer`, `KeywordRuleEntity`, `TagMemory`, `IgnoredSmsEntity`, `LocationCapture`, `CategorizeOverlayActivity`, `DebitNotifier`, `scanInbox`, and the parent-category code.
- The location permissions in the manifest (`ACCESS_*_LOCATION`, including background).
- **Kept:** `DebitParser` and `OtpClassifier`, now used only for hints. `PayeeParser` stays for hint labels. `CycleDateDialog` and `FinancePrefs.cycle_date` move to the per-method statement day (migrated once into the seeded credit method).

### Reset finance
- **Where:** Settings → Finance → **Reset all finance data**.
- **Confirmation:** a dialog lists what will go and requires typing `RESET`.
- **Checkbox:** "Also reset setup (people, For options, categories, methods, vehicles)". Off by default.
- **What it wipes:** all expenses, statements, day status and hint dismissals; setup too if the box is ticked. In the cloud, it hard-deletes this account's docs in `expenses` and writes `finance_meta/state.resetAt`, so any other reader of the cloud copy knows that everything before that moment is gone.
- **Old cloud data:** the v6 migration also deletes the old `debits` collection.

## 11. Cloud sync

The phone stays the source of truth.
- Collection `expenses/{uuid}` (schema 2) holds amount, spentOn, method (name and type), For, the bearer person's name, category, vehicle, note, updatedAt and deletedAt. Names are denormalised so the web viewer needs no joins.
- `finance_meta/state` holds `resetAt`, the people and options lists, and per-cycle settlement summaries (bill, each person's share, gap, settledAt).
- Firestore rules: add `expenses` and `finance_meta` (owner only, like `sms`), and remove `debits` after the migration.
- Pushes happen on every write, with retry on reconnect. Soft deletes set `deletedAt` and bump `updatedAt`.

## 12. Milestones

| # | Milestone | Done when |
|---|---|---|
| M1 | **Strip auto-parsing.** Remove ingest, GPS and location permissions; finance DB v6 with the new schema; seeds; Reset button | No SMS ever creates an expense; reset wipes local and cloud data |
| M2 | **Setup and quick-add.** Setup screens (people, For, categories, methods, vehicles); quick-add sheet; entries list with edit and delete | Can log, edit and delete; Save & add another works |
| M3 | **Nudge and hints.** 9 PM alarm, day status, catch-up, SMS hints with exclusions and dedupe | The notification fires, Nothing today closes the day, and OTP or intent SMS never show up as hints |
| M4 | **Settlement.** Cycle maths, bill entry, gap flag, mark settled | The owner's example produces 12,000 / 3,000 in a unit test |
| M5 | **Finance screen.** Redesigned sections (§9) | Old charts are gone; the new ones render with empty and full data |
| M6 | **Cloud v2.** `expenses` and `finance_meta` sync; rules; web viewer reads `expenses` | The web viewer shows the same totals as the phone |

**Unit tests (JVM):**
- Settlement maths: the owner's example, multiple people, the gap cases, and fronting over the bill.
- Cycle bounds across month ends and statement days 29, 30 and 31.
- Hint extraction: OTP and intent wording excluded, duplicates collapsed, hint-to-expense matching.
- Day-status and catch-up logic.
- Fuel stats per vehicle.
- The v5 → v6 migration produces empty, seeded tables.

## 13. Open questions for the owner

1. **Statement day:** confirm it is the value already set in the cycle-date dialog.
2. **Refunds and cashback:** ignore them in v2, or allow a negative amount?
3. **Insurance and other yearly payments:** log the full amount in the month it is paid (simplest), or spread it over the year in charts?
4. **Cycle boundary:** a card spend made on statement day sometimes posts in the next cycle. The gap check catches it. Is a manual "move to next cycle" option needed in v2, or later?
5. **Nudge time:** 9 PM by default. Should weekends use a different time?
