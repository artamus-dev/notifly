# Recording money: expenses, transfers, bills and debts

How to record credit cards, card installments, recurring charges and loans so that
balances, Stats and reminders stay correct. Each rule describes what the app
does today; code references are given so the guide can be checked against the code.

## The one question

> **Did money leave (or arrive from) everything you track in Notifly, or did it only
> move between two of your own accounts?**

| What happened | Record as | Why |
|---|---|---|
| Money went to a shop, biller, insurer, lender or person | **Expense** | Your net worth went down. Stats counts it as spending. |
| Money came from an employer or customer | **Income** | Record what you earned. |
| A merchant returned money for a purchase | **Refund** on the original purchase | Record the account that received the money and adjust the purchase’s net cost. |
| Money moved between two accounts you've added to Notifly (bank → wallet, bank → **credit card**, wallet → cash) | **Transfer** | Your net worth didn't change. One account went down and the other went up (or a card's debt went down). Stats ignores the amount and counts only the fee. |

A credit card added as an account is one of **your** accounts. It holds debt instead
of money, but it is still an account. Paying it from your bank is a **transfer**.

When capture pairs the two sides of a transfer, it keeps the sending side's fee
whether that side arrives first or second (`RawCaptureDao.recordDraft`). The fee
is charged once to the sending account, on top of the amount received.

An unrecognized notification from an allowed app can use a local template: one
literal message pattern with one `{amount}` slot and an explicit income or expense
direction. A match is source-scoped, stays on-device, and creates a draft that must
be reviewed. Templates are excluded from portable backups, never infer transfers, and
leave ambiguous matches unrecognized.

## Accounts in other currencies

A bank or wallet account can hold a currency other than pesos, such as a dollar
savings account. Choose the currency when you add the account; it can't change once
the account has transactions or a bill, goal or plan uses it. Cards are always in pesos, and accounts in other
currencies don't link apps, because alerts are read in pesos only.

Every transaction on the account is in its currency, entered at that currency's
smallest unit (no decimals for yen, three for Kuwaiti dinars). Notifly never adds
different currencies together: the Home balance, spendable estimate, budgets, goals,
bills, debts and statement comparison count pesos only. Home lists other-currency
balances beside the headline, and Insights shows one currency at a time.

Moving money between a peso account and a dollar account can't be a transfer yet.
Record it as two entries, money out of one account and money into the other. The
peso entry counts as peso spending or income like any other entry. See [ADR 0016](adr/0016-native-currency-accounts-without-implicit-conversion.md).

## Comparing an account with a statement

Open an account and choose **Compare with statement**, then enter the statement's
end-of-day balance and date. The date retains its local time zone. The ledger
starts from the account's recorded balance and counts confirmed PHP movements
after that balance through the selected day. Transfers affect both accounts;
their fee leaves the sending account only. A card's displayed figure is debt,
so money into it reduces that figure. In-review transactions and duplicates
never move the comparison total.

Match each confirmed transaction against the statement for that account. A
transfer's two accounts have independent statement matches. Matching does not
confirm a transaction. The next comparison matches transactions after the latest
still-valid reconciled comparison; the first starts after the account's starting
balance. Dates before that starting point are unavailable.

Save an **Unresolved** comparison when a difference or unmatched confirmed
transactions remain. **Reconciled** means the difference is zero and every
confirmed transaction in the period is matched. Neither action changes balances,
confirms transactions, or creates a balancing transaction. **Adjust balance**
remains a separate, explicit action.

Saved comparisons retain original totals and financial evidence. Changes to that
evidence mark them **Changed**, even if later edits reverse the change; create a
fresh comparison. View original transactions to inspect the saved amounts, fees,
dates, states and matches, including evidence of deleted transactions. These
records are local, included in encrypted backups, and checked against the restored
ledger before they can define another comparison period. They do not contain raw
notification text or images. See [ADR 0009](adr/0009-local-reconciliation-evidence.md).

## Net position over time

Stats shows a **Net position** card: what every tracked account and debt adds up
to at each of the last 12 month-ends and today. Bank and wallet balances, locked
funds and archived accounts included, count as they are; card debt is subtracted.
For a debt, what is left to pay is subtracted when you owe it and added when it is
owed to you. A paid-off debt counts as nothing from the day it closed. An
installment billed to a card is left out, because the card's debt already holds
the purchase. Only confirmed PHP transactions count, so the today point matches
the Home account list, but it can differ from the Home balance, which leaves out locked
funds and debts.

Each account counts from its recorded balance, or from its first confirmed
transaction when it has none; a debt counts from when it was added. A date with
anything not tracked yet says how many items it covers, and the line is dashed
where fewer were tracked than today. The change figure compares only items
tracked on both dates, so setting a balance on another account never reads as
growth. Nothing is stored: editing an old transaction or adjusting a balance
redraws the past from the ledger. An adjustment shows as a step on its date, and
setting a new balance moves that account's start forward. Open an account to see
its own balance at the same month-ends.

## Closing an account

Archive an account you no longer use. Do not delete it. Archiving keeps every transaction, the
balance and statement comparisons as they are, so past reports stay correct. Archived accounts
are left out of account pickers, capture routing and merchant rules. They still count toward the
headline balance; lock the funds instead to leave them out.

Before an account is archived, Notifly lists what still uses it:

- transactions in review and captured drafts, with links to resolve them;
- a balance or card debt that is not zero;
- installment plans that keep reaching the card's bill by date;
- savings goals that show the account;
- merchant rules that will stop assigning it;
- linked apps whose alerts will stop coming to it.

None of these block archiving. Archived accounts move into a collapsed **Archived** section on
the Accounts screen. Turning **Archived** off restores the account with its links.

## Adding a transaction by hand

Tap the add button, enter the amount and **What for?**, then save. The date and time
start at now; **More details** holds them with debt, mission, favorites and source
details. After saving you return to the screen you started from, and **Undo** in the
top bar deletes the new entry.

For a new expense or income, a description that matches confirmed records of the same
type fills the account and category you used most. Matching ignores case and
surrounding spaces. A tie fills nothing, a merchant rule sets the category first,
archived accounts and categories are never used, and the amount is never filled. A
value you pick yourself is never replaced. If you have only one account, it is
already selected.

Bill, Debt, Savings goal, Mission and Note are under **Add something else** at the top
of a new entry. Add accounts, categories and budgets from Settings.

## Reusing transactions and changing categories

When a captured transaction has the same explicit Reference ID, exact amount and
currency as an existing record, the incoming row is labeled **Duplicate** and
does not count. An already-confirmed record stays confirmed. Open a member of the
group, inspect every candidate, then choose **Keep selected transaction**. After
confirmation, the chosen row counts and the others are deleted with their usual
bill/debt unlinking rules. Bulk confirmation skips unresolved groups. This is
separate from the manual copy action below. See [Duplicate review](DUPLICATE_REVIEW.md)
for normalization, import behavior and the atomic resolution contract.

Open a transaction and choose **Duplicate transaction** to prefill a new manual
entry with its description, exact amount, type, accounts, category and transfer
fee. The date and time start at now and can be changed. Review the fields and save;
opening or cancelling the duplicate records nothing. The original stays unchanged.
Notification source text and identifiers, bill settlements and mission tags are not
copied. A payment toward a debt that is still open keeps that debt selected, so
saving records another payment; choose **None** to save it unlinked. The original's
own payment is untouched. Saving explicitly confirms the new entry. While an
existing transaction has unsaved edits, save or discard them before duplicating.
The duplicate copies the saved row.

On Android, press and hold the Notifly icon and choose **Add transaction** for a new
manual entry or **Review** for transactions waiting for review. With app lock on, unlock
first; the chosen screen opens after that. Opening either one records nothing. If a form
with unsaved changes is already open, Add and Review open on top of it, and Back returns
to it. An unsaved new entry stays as it is. On a wide screen, save a transaction open in the
side pane before choosing Review, which replaces it.

In **Transactions**, long-press a row, select more rows, then choose **Change
category** in the action bar. Choose a category and **Apply category**. A mixed
selection first lets you choose Expense or Income and shows the affected count;
other types, including transfers, stay unchanged. Only active categories of the
chosen type are offered. All matching rows change together, keeping their amounts,
accounts, links and review status; rows already in that category are skipped. If a write fails, none change and selection
remains available for retry.

## Recovering bulk deletion

Deleting selected transactions in Transactions or account review offers **Undo**
in the top bar. Undo restores the deleted transactions together, with
their exact amounts, review statuses, and bill, debt and mission relationships.
Transactions still in review remain outside the headline balance. If a saved
transaction changed after selection, deletion asks you to select it again.

If related records change before Undo, the entire recovery fails and leaves the
ledger as it is; it never overwrites newer data or restores only part of the
selection. After a temporary storage failure, **Undo** stays available to try
again. Undo has no timer. It ends when you leave the screen, lock the app or make
another change that can't be undone, and it does not survive closing the app. Persistent transaction trash and local edit history
remain future work; see [Transaction recovery](RECOVERY.md).

## Categories from non-finance apps

In **Settings → Allowed apps**, enable an app, then choose its **Category**. Food,
shopping, delivery and clothing apps from a built-in list of known PH apps offer a
suggestion; accepting it saves the mapping and reuses the same-name expense category
(or creates it). Delivery and Clothing are default categories. Android exposes no
Play Store category, so other apps get no suggestion but can use any active expense
category. Finance apps never get one. Choose **Remove app category** to remove a mapping.

New expense captures use the mapped category. Captures needing an account receive
it when first opened for review. A category you edit on a transaction or in an
unfinished review takes precedence; changing a mapping never rewrites saved rows.
Income, transfers, finance apps and apps linked to financial accounts keep their
existing behavior. Archived or deleted categories are no longer applied. Captures
still need review and do not affect the headline balance until confirmed.

A notification naming a card network and last four (for example, `Mastercard 1234`)
can select a unique, non-archived card with those details even when it is not linked
to the sending app. Duplicate matches or a conflicting network stay unresolved.
Generic account identifiers still require an app link. Transfers keep linked-account routing.

## Credit cards

### How a card account behaves

A card account (type **Card**) shows **debt owed**, not money held
(`accountBalances` in `shared/.../ui/Accounts.kt`):

| Row on the card | Card's debt | Headline balance | Stats spending |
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

With a due day set and debt owed, the card shows in upcoming dues on the Bills tab,
its calendar, the widget and Home on its due day, and sends a due reminder.
Until you add its statement, it shows the card's current debt labeled "owed", less
any installments [billed to the card](#a-billed-to-card-recommended) that haven't
billed yet. That isn't the statement amount ([KI-022](../KNOWN_ISSUES.md)), so the
reminder names no amount until the card has a current statement.

### Adding the card's statement

When the bank's statement arrives, tap the card on Home → **Statement → Add
statement** and copy four figures from it: **Closing date**, **Closing balance**,
**Minimum due** and **Due date**. The closing and due dates start from the card's
statement and due days. The form shows Notifly's own estimate for the closing date
with **Use estimate**, but the bank's figure is the one to enter: Notifly never sees
interest, fees or charges it missed. The card needs a **Monthly statement day**.

If the bank's app is allowed and its notification says the total or minimum due, Notifly
prepares a **statement draft** instead: Bills → **Detected · Needs review**, or **Review →
Bills** on Home. Tap it, check the figures, fill in any the notification left out, then
**Confirm**. Nothing counts until you do, and Notifly never fills in a missing amount. A
missing closing or due date is suggested from the card's statement and due days.
**Dismiss draft** removes it without saving. Reminders for the same statement don't add
a second draft.

The notification must point to exactly one card: by network and last four digits, or by
being from an app linked to only one card. If the app has several linked cards and the
notification doesn't say which one, it is only recorded in the notification log; add
**Last four digits** to your cards to avoid this. If the app has no linked card, the notice
stays a detected bill.

| What you do | What the statement shows |
|---|---|
| Transfer into the card after the closing date | **Paid since** goes up, **Still due** goes down |
| Pay the full closing balance (one or several transfers) | **Paid**; the card leaves upcoming dues |
| Pay less | **Still due** shows the rest; "Minimum met" once payments reach the minimum due |
| Pay more than the closing balance | **Still due** stops at ₱0; the extra lowers the card's debt, not the next statement |
| Edit or delete a payment | Everything recalculates; nothing is stored per payment |
| Charge the card after the closing date | **Charged since**; it belongs to the next statement |

Only confirmed transfers into the card count as statement payments, by date: after
the closing date and up to the next statement day. Refunds and other income on the
card don't count, since banks show them on the next statement. The card's debt
(the big number) stays separate from what the statement asks for.

In upcoming dues, a card with a current statement shows **Still due** on the
statement's due date, and shows as overdue if the date passes with money left. Once
the card's next statement day passes, the old statement moves under **Earlier
statements** as Paid, Partly paid or Unpaid (its unpaid part is in the next
statement), and the card goes back to showing "owed" until you add the new one.
Statements are kept in backups but don't sync to other devices. The calendar keeps
each statement on its due date: Paid, still due, or "Carried to next statement".

**Pay card** on the card's due row, or in the card's sheet on Home, opens a transfer
into the card with the amount still due (or the owed figure) filled in. Choose the
account it comes from and save.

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
reminder and a row in upcoming dues.

**Exception:** if you don't add the card as an account and never record its
individual purchases, record each card payment as an expense instead. Use one method
or the other for a card, never both.

## Bills, debts and transactions: how they relate

Only **transactions** move money. Bills and debts are plans that point at transactions;
savings goals keep a ledger of their own.

| Record | What it is | Moves balances? | Marked paid by |
|---|---|---|---|
| **Transaction** | Money that actually moved: expense, income or transfer | Yes, once confirmed | (n/a) |
| **Bill** | A reminder that something is due on a date, maybe recurring | Never | Linking an **expense** to the occurrence, or **Skip this one** |
| **Debt** | Loan terms: amount, schedule, total to repay | Never | Linked **expenses** (I owe) or **income** (owed to me), only confirmed ones count; a plan billed to a card moves on by billing date instead |
| **Card account** | Revolving debt, tracked as a balance | Yes, through its transactions | **Transfers** into it |
| **Savings goal** | A target amount and plan, with the set-asides and withdrawals you record | Never | Reached when its set-asides meet the target |

A bill repeats once, weekly, biweekly, monthly on a date, on the last chosen weekday
or last business day of each month, a set number of days after the biller's statement
day, or yearly. A **billing window** shows a bill as due across a range ("Due Mar 1–10");
its due date is the window's last day, which drives overdue, totals and the calendar.
Changing a bill's schedule must start after its last paid or skipped due date, so
recorded payments stay as history and are never projected again.

Rules that follow from the code:

- A debt payment is always an **expense** when you owe and **income** when you're
  owed (`DebtDirection.paymentType` in `Debt.kt`). Transfers can't be linked to a
  debt, so **don't create a debt for a card's revolving balance**. The card account
  already tracks it, and the transfers that pay it can't be linked.
- To change a debt between **I owe** and **Owed to me**, unlink its payments first.
  `DebtDao.save` rejects the direction change while payments remain linked; unlinking
  leaves the transactions in the ledger. Link only transactions matching the new direction.
- A debt's detail shows its **total cost** as entered: amount borrowed, fee and interest,
  where interest is only what the total to repay holds beyond the rest; with nothing
  beyond it, interest reads "None entered". **Payments left** lists the remaining
  installments with the last one absorbing rounding, so they add up exactly to what is
  left (`remainingInstallments` in `DebtPayoff.kt`).
- **Compare payoff** on the Debts tab is a what-if: an extra amount each month, paid
  smallest balance first or highest cost first, against the current schedule. It saves
  nothing and changes no debt. Open balances, card plans and shared purchases are left
  out because they have no schedule to project, and paying early is never assumed to
  lower interest.
- A set-aside is not a transfer. It records that you put money toward a goal, creates
  no transaction and moves no balance; the account a goal names is only a label
  ([ADR 0007](adr/0007-savings-goals-track-set-asides-not-balances.md)). If the money
  also moved between two of your accounts, record that move as its own transfer.
- A bill and a debt are not linked to each other. Don't also make a bill for an
  installment debt: its installments already show on the Bills tab and calendar.
  If you already made one, open the bill → **Replace with debt**. Its recorded
  payments are linked to the debt and the bill is hidden; later due notices for it
  from the same app are ignored.
- Each due payment counts once, where the money leaves
  ([ADR 0010](adr/0010-due-payments-count-where-money-leaves.md)). A bill whose
  **Pay from account** is a card is **charged to card**: it's listed, but left out of
  "Due in the next 30 days", because paying the card pays it.
- Planned set-asides for savings goals show on the Bills tab and calendar as
  optional. They are never totaled or overdue. A goal's detail shows its next
  set-aside: the next payday its plan asks for one, moving on once you record it.
- **Set aside by account** on Goals totals what you set aside across goals by the
  account each names. It reads no balance and moves no money, so it can differ from
  what those accounts hold.
- **Reserve goal set-asides** on the spendable estimate holds back only this pay
  period's planned set-asides you haven't recorded yet, for goals that name no
  account or a spending account you counted. Once you record the set-aside it is no
  longer held back, because a set-aside moves no money; if you also moved the money
  out of a spending account, record that transfer and the balance drops instead.
  Nothing is counted twice and no transfer is created.

### Marking a bill paid

Open the bill's ring, or tap **Pay** on Home's next-bill line, to get the pay sheet (a debt or
card opens its payment form instead), then:

- **A matching payment is listed**: choose **Link** (or **Confirm and link** if it's still
  in review). It was already recorded, so don't record it again. **Find another
  transaction** searches the rest of your unlinked expenses.
- **Nothing to link**: check the account and date, then tap **Record payment**. It saves a
  confirmed expense for the bill's amount and marks that due date paid, with Undo. The
  account starts at the bill's **Pay from account** when that is an active peso account;
  otherwise choose one. A date other than today is saved without a time of day.
- **Change details** opens the full editor to change the amount, category or anything else
  before saving.

**Skip this one** moves a repeating bill on without recording a payment.

### Confirming detected bills

`BillDao.confirm` matches confirmed bills by source app and name, ignoring name case.
It updates a matching recurring bill's amount while preserving its schedule and payment
history. A matching one-time bill is updated only when its due date is the same.
A later one-time notice stays a separate bill even when an earlier one is unpaid or
already settled. Confirmation itself records no payment and moves no money.

## Suggested recurring bills

Bills shows **Suggested recurring** when confirmed expenses from one merchant repeat weekly or
monthly three times, or yearly twice, with the latest charges on schedule and amounts within a
quarter of the highest. Names are matched ignoring case, so use one title per merchant. A merchant
that already has a bill, a charge shared with a debt, a fully refunded charge, a transfer or a row
still needing review never forms a suggestion; a partial refund lowers that charge's amount.
Amounts or dates that move are shown as varying, never averaged. **Add bill** creates a confirmed
bill on the first previewed date; **Dismiss** hides that merchant and schedule. Nothing changes
until you choose. When a bill's latest matching charge differs from its amount, **Charge changed**
offers **Update bill** (amount only; the schedule stays) or **Keep amount**. Fortnightly,
quarterly and semi-monthly charges are not suggested because bills have no such schedule.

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
   Category `Insurance`, **Pay from account** = the card. The bill shows as
   "Charged to card" and isn't added to the 30-day total: the card's due covers it.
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

There are three consistent ways to record this. Choose one for each plan and never mix
them: recording the ₱36,000 purchase **and** a monthly ₱3,000 expense counts the
phone twice.

| | **A. Billed to card** (recommended) | **B. Monthly installment + Debt** | **C. Full purchase only** |
|---|---|---|---|
| Spending in Stats | ₱36,000 in the purchase month | ₱3,000 a month for 12 months | ₱36,000 in the purchase month |
| Card's debt in Notifly | Everything owed, like the bank | Billed installments only | Everything owed, like the bank |
| Credit utilization | Matches what the bank holds | Understated until fully billed | Matches what the bank holds |
| Schedule and progress | Debts tab, moves on by itself each billing date | Debts tab, moves on as you record payments | None |
| Upcoming dues (card's "owed") | Leaves out installments not billed yet | Close to the statement amount | Includes the months not billed yet |
| Monthly work | None | Record the ₱3,000 each statement | None |

### A. Billed to card (recommended)

The purchase is recorded once, in full, on the card. A debt **billed to the card**
then tracks the plan: each installment counts as billed on its date, and paying the
card pays it (`Debt.cardAccountId`, `DebtStatus.billedMinor` in `Debt.kt`).

1. **Confirm the ₱36,000 purchase** as an **expense on the card** (usually captured
   from the notification). The card's debt, utilization and the headline balance now
   include the whole plan.
2. **Debts → Add debt**:
   - **I owe**, Name `Phone 12×`, Lender `BPI`
   - **Installments**, Amount borrowed `36,000.00`, Each payment `3,000.00`,
     Payments `12`, **Monthly**
   - **Billed to card**: the card.
   - Total to repay: leave blank for 0%. Enter the bank's exact total if it adds
     interest or rounds the last payment.
   - Fee: any one-off installment or processing fee.
   - **First billed on**: the first **statement date** the installment appears on.
     A date in the past is fine: installments already billed count straight away.
3. **Pay the card** with one **transfer** each month, as usual. Nothing else to do.

What the app does with a plan billed to a card:

- The debt shows **Left to bill**, how many installments are billed and when the
  next one bills. It moves on each billing date by itself.
- It has no **Record payment** or **Link existing**, and payments can't be linked to
  it: the card payment already pays it.
- Its installments aren't listed as their own dues on the Bills tab, don't badge the
  Debts tab and send no reminders. The card's due date is the reminder.
- The card's "owed" amount in upcoming dues leaves out what the plan hasn't billed
  yet, so it is closer to what the statement asks for.
- The card's account sheet (tap the card on Home) splits its debt into **Billed so
  far** and **Unbilled installments**. Utilization still uses the whole debt. Billed
  so far isn't the statement balance: it also includes charges since the last
  statement. Once you [add the statement](#adding-the-cards-statement), the sheet
  shows **Still due**, **Charged since** and **Installments not billed yet** instead.
- Once every installment is billed, the plan moves to **Paid off** as "Fully billed
  to card". If the bank bills the rest at once (pre-termination), use **Mark paid
  off**.
- **Already paid before tracking** and **Money received** don't apply and are hidden.
- Interest or add-on charges the bank bills monthly are still **expenses on the
  card** when billed. Only the ₱36,000 itself is covered by the purchase.

**Turning an existing debt into a card plan**: it can't have payments linked. Unlink
them first; if they were monthly expenses for this plan (method B), delete them and
confirm the full purchase instead.

### B. Monthly installment + Debt

Use this if you'd rather see the cost spread over the months in Stats.

1. **The purchase notification** (₱36,000) arrives in review. **Delete it.** Don't
   confirm it. It's not spending yet under this method, and confirming it would
   double count.
2. **Debts → Add debt** with the same terms as method A, but leave **Billed to card**
   as None. **First due date** is the first statement date the installment appears
   on. **Money received**: None. No cash came to you; the shop got it.
3. **Each statement**: open the debt (or its installment row on the Bills tab) →
   **Record payment**. It opens an **expense** for ₱3,000 under "Debt payments",
   already linked. Set **Account = the card** and the date to the statement date. You
   can change the category to e.g. "Gadgets"; the debt link stays.
4. **Pay the card** with one **transfer** for the statement total, as usual.

The debt counts down by money paid, and the card's debt matches what the bank billed.

**Plans that started before you used Notifly**: set the card's **Debt owed** to the
billed balance only (leave out the unbilled installments), and enter the installments
already billed as **Already paid before tracking** on the debt.

### C. Full purchase only

Confirm the ₱36,000 purchase as an **expense on the card** and pay the card with
transfers. No debt. Fine for short or small plans where the schedule doesn't matter.

## Revolving balance with installments

*Example statement: previous unpaid balance ₱5,000, new purchases ₱8,000, phone
installment ₱3,000, finance charge ₱150, late fee ₱500. You pay ₱10,000.*

| Line on the statement | Record in Notifly |
|---|---|
| Purchases | Expenses on the card (usually captured as they happen) |
| Installment amortization | Nothing, if the plan is [billed to the card](#a-billed-to-card-recommended): the purchase is already on the card. With [method B](#b-monthly-installment--debt), an expense on the card linked to the debt. |
| Finance charge / interest, late fee, annual fee, installment add-on interest | **Expense on the card**. Create an expense category such as "Card interest and fees" and turn on **Counts as fees and borrowing costs** so it shows in [Fees and borrowing costs](#fees-and-borrowing-costs) (the built-in "Interest" category is for interest **income**). |
| Refund, cashback, fee reversal | Income on the card |
| Your payment (full, minimum or partial) | **One transfer** bank → card for the amount paid |
| Previous unpaid balance | Nothing new. It's still in the card's debt from the earlier rows. |

Interest charged on an unpaid balance is the cost of carrying it, so it's an expense.
The unpaid balance itself was already counted when you made those purchases.

**Don't model the revolving balance as a debt.** The card's debt **is** the
revolving balance; a debt record would need expense payments, which double count
with your transfers.

**Checking the card against the statement.** After each statement, compare the
card's debt in Notifly with the statement. With method B they should match, apart from
anything posted after the statement date. With methods A and C, the card's debt is the
statement balance plus the installments not billed yet; a plan billed to the card shows
that amount as **Left to bill**. If they differ, find the missing or
duplicate row first. Use **Adjust balance** only for a difference you can't trace. It
creates a "Balance adjustment" expense or income for the difference, which shows up
in Stats.

### Fees and borrowing costs

**Stats → More stats → Fees and borrowing costs** adds up the fees you recorded for a
span and opens the transactions behind each figure (`feeGroups` in `FeeInsights.kt`):

- **Transfer fees**: the fee on each confirmed transfer, never the amount moved.
- **Card charges**: confirmed expenses on a credit card in a fee category.
- **Other fees and borrowing costs**: the same for any other account, such as a loan's
  processing fee paid from your bank.

A fee category is an expense category with **Counts as fees and borrowing costs** turned
on (Settings → Categories). Its sub-categories count with it. No category is marked for
you, and Notifly never guesses a fee from a transaction's title. Each transaction counts
once; a [linked refund](#shared-expenses-and-merchant-refunds) lowers the charge it returned.

Repayments linked to a debt are left out even in a fee category: they mix principal and
interest, and nothing you recorded says how much is which.

**Planned debt costs** lists the fee and interest entered on each debt you still owe. They
are plans over the debt's whole term, not transactions, so they ignore the chosen dates
and are never added to the recorded total. If you also record a cost as its own expense,
such as an upfront fee, it shows in both places.

### Other installment products on a card

| Product | Record as |
|---|---|
| **Cash installment / cash loan credited to your bank** (e.g. "Cash2Go"-style) | A **Debt** (I owe, Installments). The cash-in to your bank is an **income** row: pick it as **Money received** so Stats doesn't count it as income. Each monthly amount billed to the card is **Record payment** → expense on the card. Pay the card by transfer. |
| **Balance conversion** (bank turns part of an existing revolving balance into installments) | Those purchases are already expenses on the card, so record nothing new for them. To track the schedule, add a debt **billed to the card** for the converted amount (method A, without step 1). Record any conversion fee or add-on interest as card expenses when billed, and keep paying by transfer. |
| **Bill/insurance premium split into installments** | Same as a purchase installment: method A, B or C. |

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

## Shared expenses and merchant refunds

Open a confirmed expense to record a refund or link an existing confirmed receipt. Choose the receiving account and receipt date when recording a new refund. A refund can arrive in a different account, and several partial refunds can cover one purchase. Linking an existing receipt preserves its account, date and amount. Older income entries keep their original treatment until you link them.

Each purchase supports one shared-expense IOU. Open the expense and enter the person's name and share. A ₱1,000 dinner with a ₱400 IOU leaves the original account debit at ₱1,000. Your spending becomes ₱600 immediately. Link the friend's repayment to the debt when the money arrives. Only the amount credited to the IOU is excluded from earned income.

Assign a merchant refund to your share, the friend's share, or both. Your portion reduces spending. Their portion reduces their IOU. If they already paid, the debt shows what you owe back. Record the money you return as an expense and link it as a return to the friend.

Account histories use the actual amounts and dates of money movements. Budgets, spending statistics and spending missions use your net cost on the purchase date. A ₱300 February refund of your share of a ₱1,000 January purchase leaves January spending at ₱700 and creates a ₱300 February credit in the receiving account.

## Payment missions, spending and card promos

A mission on the daily, weekly or monthly list can track spending instead of being
ticked by hand. **Count transactions** ticks itself after a number of expenses or
explicitly linked transfers, each at least an optional minimum ("5 fuel top-ups of
₱500 or more", or "3 card payments this month"). **Amount total** ticks itself
once those transactions add up to an amount ("₱15,000 on groceries"). Either
can be narrowed to a category (its subcategories included) and to one account,
which is how a card promo is tracked.

- Only **confirmed expenses or explicitly linked transfers** dated inside the current day, week (Monday to
  Sunday) or calendar month count. Transactions still in review show apart ("1 in
  review") and count once confirmed.
- Transfers count only when explicitly linked to the mission. A card bill payment
  can complete a Tick off task, add one to a count, or contribute its transferred
  amount to an amount target; its separate fee is excluded. This does not turn
  the transferred amount into spending or affect budgets. Income contributes zero
  to spending progress. Linked refunds reduce the original purchase's qualifying amount. A purchase that falls below the mission minimum, or reaches zero, drops out.
- An installment purchase recorded in full counts in full on its purchase
  date; a monthly installment expense counts on its own date.
- A mission that does not repeat belongs to the period it was made in and moves
  to **Ended** after it; a repeating one starts fresh every period.
- Ticking a mission never records a transaction. To count an expense or transfer toward a
  specific mission, pick it under **Mission** when adding or editing the transaction.
  A tagged transaction counts whatever its category or account, still only inside
  the mission's period and above its minimum each. A confirmed transaction tagged to
  a mission ticked by hand ticks it for that period ("Pay the internet bill"),
  and its checkbox stays ticked while that qualifying transaction remains linked.
  Expenses and transfers can be tagged, one mission each. Unlinking, deleting, or
  changing the payment date recalculates progress; a separate manual check remains
  effective for its period. Switching between expense and transfer keeps the tag;
  switching to income clears it.
- Removing a tag leaves automatic matching in effect. Exclude an automatic match in mission details to omit that purchase from this mission. Restore it there to evaluate it against the current rules again. Transfers require an explicit link.

## Review queue choices

With Needs review on, changing an account or category from a row's chips, or answering which
account a draft used, saves at once and keeps the transaction in review. Nothing counts until
you confirm it. See [Review queue](REVIEW_QUEUE.md).

## Home review batches

Open **See all** (or the bills line) under Review on Home and long-press a row, or use **Select all**, to work
on the visible queue. Clear selection or cancel a confirmation to leave data
unchanged. Bulk deletion shows the affected count. Transaction and account-review
deletion, discarding drafts and dismissing detected bills offer **Undo** in the
top bar. Deleting a confirmed bill has no Undo.

- **Accounts:** assign an active account and explicitly **Assign and confirm**
  selected income/expense drafts using the Other category. Transfers stay
  unchanged; duplicates need individual review. Draft deletion is
  available for every selected type.
- **Bills:** assign an account while leaving detected bills in review, confirm
  the detected bills, or delete them. Confirmation does not record a payment.
- **Transactions:** the contextual menu offers category and account assignment.
  Account assignment changes only review income/expense rows; their review
  status stays unchanged. Transfers and confirmed rows stay unchanged. A bill
  occurrence can take one compatible review expense;
  **Assign bill and confirm** explicitly confirms that expense and marks the
  occurrence paid. Multiple selected rows cannot share one occurrence.

Writes in a batch commit together. Deleted or changed review rows are rechecked
before applying; a failure keeps the selection and reports an error. Matching
reference/amount/currency groups require individual duplicate resolution before
bulk confirmation, draft assignment or bill assignment. Unique references remain
eligible.

## Split a transaction

Open an ordinary income or expense and choose **Split transaction**. Divide the amount
across 2 to 10 lines, each with its own amount, category and note. **Remaining** shows
the exact amount still to allocate, and **Save split** stays disabled until it is zero.
Cancelling writes nothing; saving is one database transaction. Every line keeps the
original date, account, title and review status, so the combined amount and confirmed
balance stay the same.

The original transaction is the **anchor line**: it keeps its capture and reference
identifiers, so a repeated notification for the full amount is still flagged as a duplicate.
The other lines have no capture identity. Lines confirm, discard and delete together;
changing the amount of one line outside the split editor is refused. Choose **Edit split**
to resize lines, add or remove them, or merge back to one transaction.

A refund or shared-expense IOU attaches to one line and is capped at that line's amount.
Transfers, duplicates and transactions linked to a bill or debt cannot be split. A line
with a refund or IOU link must be unlinked before its amount or category changes.

A split purchase can be tagged to a mission; tagging or untagging any line applies to every
line. A count-based mission counts it once and applies its minimum to the sum of the lines
it matches, and excluding or restoring one line does the same to the whole purchase. A
spending-total mission still adds and excludes each line on its own.

## Mission transaction details

Open a mission from Home or Missions & notes to inspect the exact transactions counted in
its period. Matching transactions in review appear separately and do not count
until confirmed. **Attach existing transaction** lets you tag an eligible expense
or transfer after confirming the attachment; it keeps the transaction's amount and
review status. Transactions already tagged to a mission, or already listed for this
one, are excluded.

Remove a link with **Remove from mission** in mission details, or change it in the
transaction editor. Automatically matched rows can be excluded individually in mission details. In Transactions selection
mode, **Add to mission** adds only the eligible rows and reports the rest as
unchanged, and **Remove from mission** clears the selected links. Both offer Undo.

## Budget periods and carry-over

Every budget (the overall cap, each category budget and each budget group)
measures confirmed spending over one **budget period**: a month from a chosen
day (the 1st by default), a week, two weeks, or a pay period from one payday to
the next. A pay period follows the pay schedule, including its weekend rule and
any payday exceptions (a single payday moved to the day it actually arrives).
Each limit, and planned income, is an amount per budget period.

- Spending counts the same way as Insights: net personal spending from confirmed
  expenses, plus transfer fees, never transfer principal, income or transactions
  still in review. Sub-category spending counts toward its parent's budget, and a group
  counts its categories.
- Changing the budget period shows a preview first. It can convert each limit
  to the new length (the same yearly amount) or keep the numbers, and it
  can start fresh, dropping all carry-over. Nothing changes until you confirm.
- Each budget has a **rollover policy**: **Reset** (the default) starts every
  period at its limit; **Surplus** carries unspent money forward; **Both
  directions** also carries overspending, lowering the next period. Under both
  directions the effective limit can go below zero.
- The **effective limit** is the limit plus carry-over. Budget progress in
  Insights, the widget's overall budget and budget alerts all use it.
- Carry-over is worked out from confirmed spending since the policy was turned
  on; nothing is retroactive. Changing a limit, a policy, a group's categories
  or the budget period keeps the carry-over earned so far and continues from
  there, so editing older transactions no longer changes it (ADR 0012).
- Carry-over belongs to a limit: clearing the limit, archiving the category or
  moving it into a group drops it.
- Editing the pay schedule while budgets follow pay periods keeps limits as set.
  Removing the pay schedule switches budgets to a month from the 1st.
- The allocation check (categories and groups must fit inside the cap) uses
  limits only, never carry-over.

## Transactions from your other devices

With two-way sync on a self-hosted server, transactions confirmed on another
device wait under **Synced changes** and stay out of every total here.

- Adding one assigns it to an account on this device and confirms it. A transfer
  needs both of its accounts, so it is added one at a time.
- Ignoring one affects only this device.
- A change or deletion made elsewhere marks your copy **Needs reconciliation**.
  Your copy keeps counting until you choose a version. Your account and note stay
  as they are on this device.
- "Possible duplicate" is only a hint. Nothing is merged for you.

## Quick reference

| Situation | Type | Account(s) | Link to |
|---|---|---|---|
| Swipe a card at a shop | Expense | Card | (none) |
| Pay the card bill | **Transfer** | Bank → Card | Mission (optional) |
| Card annual fee, interest, late fee | Expense in a fee category | Card | (none) |
| Merchant refund to a card | Income receipt | Card | Original purchase |
| Card cashback | Income | Card | (none) |
| Recurring subscription charged to the card | Expense | Card | Bill (optional) |
| Card installment purchase | Expense, in full | Card | Debt billed to the card |
| Utility bill paid from a bank | Expense | Bank | Bill |
| Loan repayment from a bank or wallet | Expense | Bank or wallet | Debt |
| Loan cash received | Income | Bank or wallet | Debt's **Money received** |
| Bank → e-wallet cash-in | Transfer | Bank → Wallet | (none) |
| ATM withdrawal (cash tracked as an account) | Transfer | Bank → Cash | (none) |
| ATM withdrawal (cash not tracked) | Expense | Bank | (none) |
| Put money toward a savings goal | **Set aside** on the goal, no transaction | (none) | Goal |
| Track a card promo ("5× fuel, ₱500 each") | Expenses as usual | Card | Spending mission on that card |
