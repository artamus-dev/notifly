# Recording money: expenses, transfers, bills and debts

How to record credit cards, card installments, recurring charges and loans so that
balances, Insights and reminders stay correct. Each rule describes what the app
does today; code references are given so the guide can be checked against the code.

## The one question

> **Did money leave (or arrive from) everything you track in Notifly, or did it only
> move between two of your own accounts?**

| What happened | Record as | Why |
|---|---|---|
| Money went to a shop, biller, insurer, lender or person | **Expense** | Your net worth went down. Insights counts it as spending. |
| Money came from an employer, customer, refund or person | **Income** | Your net worth went up. |
| Money moved between two accounts you've added to Notifly (bank → wallet, bank → **credit card**, wallet → cash) | **Transfer** | Your net worth didn't change. One account went down and the other went up (or a card's debt went down). Insights ignores the amount and counts only the fee. |

A credit card added as an account is one of **your** accounts. It holds debt instead
of money, but it is still an account. Paying it from your bank is a **transfer**.

## Credit cards

### How a card account behaves

A card account (type **Card**) shows **debt owed**, not money held
(`accountBalances` in `shared/.../ui/Accounts.kt`):

| Row on the card | Card's debt | Headline balance | Insights spending |
|---|---|---|---|
| Expense (a purchase, fee, interest) | goes **up** | goes down | counted |
| Income (refund, cashback, reversal) | goes **down** | goes up | not spending |
| Transfer **into** the card (a payment from your bank) | goes **down** | unchanged (bank −, debt −) | not counted; only a transfer fee is |

The headline balance subtracts card debt, so a purchase lowers the headline when you
swipe, not when you pay. Paying the card later is neutral, because the money was
already counted as spent.

### Setting up a card

1. **Accounts → Add account → Card.**
2. Fill in **Name**, card network, **Last four digits** (so notifications naming
   `ending 1234` land on this card), **Credit limit**, **Monthly statement day** and
   **Monthly due day**.
3. **Debt owed (PHP)**: what you owe right now, as of today. A negative number means
   the card has a credit. Read [Installments](#installments-on-a-card) before
   entering this if the card carries installment plans.
4. Link the bank app whose notifications report this card's charges.

With a due day set and debt owed, the card shows in upcoming dues on its due day.
It shows the card's **whole current debt** labelled "owed", not the statement
amount ([KI-022](../KNOWN_ISSUES.md)).

### Paying the card: transfer, never expense

Record the payment as a **Transfer**, **from** your bank or wallet **to** the card.

- ✅ Transfer ₱12,000 BPI Savings → BPI Card: bank −12,000, card debt −12,000, spending +0.
- ❌ Expense ₱12,000 from BPI Savings: the ₱12,000 counts as spending **a second
  time** (the purchases already counted), and the card's debt never goes down.

Paying the full balance, the minimum or any other amount is still one transfer for
the amount paid. Transfers you record yourself are saved `CONFIRMED`.

**Don't create a Bill for the card payment.** A bill can only be marked paid with an
**expense** (`paymentCandidates` in `shared/.../domain/model/Bill.kt`), which would
make the card payment count as spending. The card's due day already gives you the
reminder.

**Exception:** if you don't add the card as an account and never record its
individual purchases, record each card payment as an expense instead. Use one method
or the other for a card, never both.

## Bills, debts and transactions: how they relate

Only **transactions** move money. Bills and debts are plans that point at transactions.

| Record | What it is | Moves balances? | Marked paid by |
|---|---|---|---|
| **Transaction** | Money that actually moved: expense, income or transfer | Yes, once confirmed | (n/a) |
| **Bill** | A reminder that something is due on a date, maybe recurring | Never | Linking an **expense** to the occurrence, or **Skip this one** |
| **Debt** | Loan terms: amount, schedule, total to repay | Never | Linked **expenses** (I owe) or **income** (owed to me); only confirmed ones count |
| **Card account** | Revolving debt, tracked as a balance | Yes, through its transactions | **Transfers** into it |

Rules that follow from the code:

- A debt payment is always an **expense** when you owe and **income** when you're
  owed (`DebtDirection.paymentType` in `Debt.kt`). Transfers can't be linked to a
  debt, so **don't create a debt for a card's revolving balance**. The card account
  already tracks it, and the transfers that pay it can't be linked.
- A bill and a debt are not linked to each other. Don't also make a bill for an
  installment debt. The debt's next payment already shows on the Bills tab under
  "Debt payments" ([KI-010](../KNOWN_ISSUES.md), [KI-015](../KNOWN_ISSUES.md)).
- A bill's **Pay from account** is a suggestion for the payment it records. It
  doesn't tie the bill to a card's balance.

## Recurring charge on a card whose date moves

*Example: insurance of ₱1,700 is charged to the card each month, on a date that
follows the statement cycle, so it falls anywhere from the 1st to the 5th.*

**The charge** is an **expense on the card** (category e.g. "Insurance"). It is
captured from the card notification or entered by hand. The money went to the
insurer, so it's spending. The card's debt goes up by ₱1,700.

**Paying it** happens through your normal card payment (a transfer). Don't record a
separate ₱1,700 expense from your bank: that would count it twice.

**The reminder (optional)**: add a **Bill** if you want to see it coming or check
it was charged:

1. **Bills → Add bill**: Name `Insurance`, Amount `1,700.00`, Repeats `Monthly`,
   Category `Insurance`, **Pay from account** = the card.
2. **Due date**: pick the **latest** day it usually posts (e.g. the 5th). Bills
   repeat on a fixed day of the month. There's no "relative to statement" schedule.
3. When it posts, open the bill → **Mark Insurance paid**. The sheet suggests card
   expenses dated **10 days before to 3 days after** the bill date that have the same
   amount or a title containing "Insurance". Choose **Link** (or
   **Confirm and link** if the charge is still in review).

Anchoring on the latest usual day keeps early postings inside the 10-day window. If
a month's charge still falls outside it, don't use **Record payment** (that would
create a second ₱1,700 expense). Use **Skip this one**: the captured expense stays
in your ledger, and the bill moves on to next month. If the posting day has shifted
for good, edit the bill's due date.

If the insurer's annual premium is split into 12 card installments, it's a debt.
See below.

## Installments on a card

*Example: a ₱36,000 phone on the card at 0% for 12 months. The bank bills ₱3,000 on
each statement and holds ₱36,000 of your credit limit until it's paid off.*

There are two consistent ways to record this. Choose one for each plan and never mix
them: recording the ₱36,000 purchase **and** the monthly ₱3,000 counts the phone twice.

| | **A. Monthly installment + Debt** (recommended) | **B. Full purchase up front** |
|---|---|---|
| Spending in Insights | ₱3,000 a month for 12 months | ₱36,000 in the purchase month |
| Card's debt in Notifly | Matches the statement: billed installments only | Everything owed, including unbilled installments |
| Credit utilization | Understated until fully billed | Matches what the bank holds |
| Schedule, reminders, progress | Debts tab, plus "Debt payments" on the Bills tab | None, unless you add a [schedule-only debt](#b--schedule-only-debt-accurate-utilization-and-installment-tracking) |
| Upcoming dues (card's "owed") | Close to the statement amount | Includes the months not billed yet |

### A. Monthly installment + Debt (recommended)

1. **The purchase notification** (₱36,000) arrives in review. **Delete it.** Don't
   confirm it. It's not spending yet under this method, and confirming it would
   double count.
2. **Debts → Add debt**:
   - **I owe**, Name `Phone 12× (BPI card)`, Lender `BPI`
   - **Installments**, Amount borrowed `36,000.00`, Each payment `3,000.00`,
     Payments `12`, **Monthly**
   - Total to repay: leave blank for 0%. Enter the bank's exact total if it adds
     interest or rounds the last payment.
   - Fee: any one-off installment or processing fee. Turn on **Fee paid upfront** if
     it was billed separately at the start.
   - **First due date**: the first **statement date** the installment appears on
     (when it's billed to the card, not when you pay the card).
   - **Money received**: None. No cash came to you; the shop got it.
3. **Each statement**: open the debt (or its row under Bills → Debt payments) →
   **Record payment**. It opens an **expense** for ₱3,000 under "Debt payments",
   already linked. Set **Account = the card** and the date to the statement date. You
   can change the category to e.g. "Gadgets"; the debt link stays.
4. **Pay the card** with one **transfer** for the statement total, as usual.

The debt counts down by money paid, and the card's debt matches what the bank billed.

**Plans that started before you used Notifly**: set the card's **Debt owed** to the
billed balance only (leave out the unbilled installments), and enter the installments
already billed as **Already paid before tracking** on the debt.

### B. Full purchase up front

Confirm the ₱36,000 purchase as an **expense on the card**. Pay the card with
transfers as usual. Don't create a debt: you'd have no expenses to link, because the
monthly ₱3,000 isn't recorded separately. Use this for short or small plans, or when
seeing your real credit utilization matters more than spreading the cost. To track
the schedule too, add a schedule-only debt (below).

### B + schedule-only debt: accurate utilization and installment tracking

No method gives both automatically: a debt's progress comes only from linked
expenses (`DebtStatus` in `Debt.kt`), and a card's utilization comes only from its
transactions (`creditUtilizationPercent` in `ui/Accounts.kt`). To get both, record
the purchase with method B and add a debt that **never has transactions linked**.
Move its progress forward by hand with **Already paid before tracking**, a field that
"counts toward what's paid without adding old transactions".

1. Confirm the ₱36,000 purchase as an **expense on the card** (method B). Utilization
   and the headline balance now include the whole plan.
2. **Debts → Add debt** with the same terms as method A, step 2. Leave **Money
   received** as None and **Already paid before tracking** at the installments
   already billed (0 for a new plan).
3. **Each statement**: edit the debt and raise **Already paid before tracking** by
   ₱3,000. The debt then shows what's left to bill and the next billing date.
4. **Pay the card** with one **transfer**, as usual.

Rules for this debt, or the plan is counted twice:

- **Never** tap **Record payment** or **Link existing** on it, including from its row
  under Bills → Debt payments. Either one adds a second ₱3,000 expense, or counts an
  existing expense toward the plan a second time.
- Its row on the Bills tab and the Debts tab badge show the installment as due until
  you raise Already paid. That is the reminder to update it, not a payment to make.
- The card's "owed" in upcoming dues still includes the months not billed yet
  ([KI-022](../KNOWN_ISSUES.md)). For the statement amount, subtract what the debt
  shows as left.

## Revolving balance with installments

*Example statement: previous unpaid balance ₱5,000, new purchases ₱8,000, phone
installment ₱3,000, finance charge ₱150, late fee ₱500. You pay ₱10,000.*

| Line on the statement | Record in Notifly |
|---|---|
| Purchases | Expenses on the card (usually captured as they happen) |
| Installment amortization | Expense on the card, linked to the installment debt ([method A](#a-monthly-installment--debt-recommended)) |
| Finance charge / interest, late fee, annual fee, installment add-on interest | **Expense on the card**. Create an expense category such as "Card interest and fees" so borrowing costs show up in Insights (the built-in "Interest" category is for interest **income**). |
| Refund, cashback, fee reversal | Income on the card |
| Your payment (full, minimum or partial) | **One transfer** bank → card for the amount paid |
| Previous unpaid balance | Nothing new. It's still in the card's debt from the earlier rows. |

Interest charged on an unpaid balance is the cost of carrying it, so it's an expense.
The unpaid balance itself was already counted when you made those purchases.

**Don't model the revolving balance as a debt.** The card's debt **is** the
revolving balance; a debt record would need expense payments, which double count
with your transfers.

**Checking the card against the statement.** After each statement, compare the
card's debt in Notifly with the statement (method A: they should match, apart from
anything posted after the statement date). If they differ, find the missing or
duplicate row first. Use **Adjust balance** only for a difference you can't trace. It
creates a "Balance adjustment" expense or income for the difference, which shows up
in Insights.

### Other installment products on a card

| Product | Record as |
|---|---|
| **Cash installment / cash loan credited to your bank** (e.g. "Cash2Go"-style) | A **Debt** (I owe, Installments). The cash-in to your bank is an **income** row: pick it as **Money received** so Insights doesn't count it as income. Each monthly amount billed to the card is **Record payment** → expense on the card. Pay the card by transfer. |
| **Balance conversion** (bank turns part of an existing revolving balance into installments) | No new debt. Those purchases were already confirmed as expenses, and the card's debt already includes them. Record any conversion fee or add-on interest as card expenses when billed, and keep paying by transfer. |
| **Bill/insurance premium split into installments** | Same as a purchase installment: method A or B. |

## Loans paid from a bank or wallet

A loan from a lender that's **not** an account in Notifly (SLoan, GLoan, salary loan,
a relative):

- **Money received** → an **income** row into your bank or wallet, picked as the
  debt's **Money received**.
- **Each repayment** → an **expense** from your bank or wallet, linked to the debt
  (**Record payment** or **Link existing**). It's an expense because the money leaves
  everything you track.
- See [`LOAN_IMAGE_IMPORT.md`](LOAN_IMAGE_IMPORT.md) to set up a loan from a
  shared statement image.

Money **owed to you** works the same way in reverse. The money you lent is an
expense (picked as **Money sent**), and each repayment you receive is income linked
to the debt.

## Quick reference

| Situation | Type | Account(s) | Link to |
|---|---|---|---|
| Swipe a card at a shop | Expense | Card | (none) |
| Pay the card bill | **Transfer** | Bank → Card | (none) |
| Card annual fee, interest, late fee | Expense | Card | (none) |
| Card refund or cashback | Income | Card | (none) |
| Recurring subscription charged to the card | Expense | Card | Bill (optional) |
| Card installment billed this statement | Expense | Card | Installment debt |
| Utility bill paid from a bank | Expense | Bank | Bill |
| Loan repayment from a bank or wallet | Expense | Bank or wallet | Debt |
| Loan cash received | Income | Bank or wallet | Debt's **Money received** |
| Bank → e-wallet cash-in | Transfer | Bank → Wallet | (none) |
| ATM withdrawal (cash tracked as an account) | Transfer | Bank → Cash | (none) |
| ATM withdrawal (cash not tracked) | Expense | Bank | (none) |
