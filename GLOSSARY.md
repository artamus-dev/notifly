# Notifly

Notifly tracks a person's finances from transactions they confirm.

## Language

**Synced ledger**:
A person's confirmed transactions and the supporting financial records shared across their approved devices.
_Avoid_: Shared household ledger

**Approved device**:
A phone or tablet the ledger owner has authorized to access their synced ledger.
_Avoid_: Trusted user

**Household ledger**:
A shared place where members each contribute confirmed transactions they chose to share. It is separate from every member's own synced ledger and never changes their balances.
_Avoid_: Joint ledger

**Household member**:
A person invited to a household ledger with a role of owner, member or viewer. Their own approved devices act for them.
_Avoid_: User, account holder

**Shared transaction**:
A confirmed transaction a person explicitly chose to contribute to a household ledger. Only its author edits it, and others see only its allowed fields.
_Avoid_: Synced transaction

**Server pairing**:
The connection that lets one Notifly installation sync confirmed transactions with a self-hosted server under its registered device identity.
_Avoid_: Login

**Server owner**:
The person who runs a self-hosted Notifly server. They can read the confirmed transaction fields it stores, and may not be the person whose ledger it holds.
_Avoid_: Admin, host

**Incoming transaction**:
A confirmed transaction from another approved device that waits under Synced changes until the person accepts it on this device. It never moves the headline balance before then.
_Avoid_: Downloaded transaction, remote transaction

**Needs reconciliation**:
The state of a transaction whose version on this device differs from another approved device's. This device's version counts until the person chooses one.
_Avoid_: Sync error, merge conflict

**First-sync preview**:
A summary of what joining the server's ledger would upload and list for review. Nothing uploads until the person approves it.
_Avoid_: Import preview

**Pending upload**:
A transaction change still waiting for acknowledgment from the self-hosted server. This includes changes the server cannot accept until corrected.
_Avoid_: Review queue

**Financial account**:
A bank account, wallet, or other place where the person holds or tracks money.
_Avoid_: Login account

**Pinned account**:
A financial account the person has pinned to the top of account lists and pickers.
_Avoid_: Favorite account

**Account currency**:
The one currency a financial account holds. Every transaction on the account is in that currency. It can change only while no transaction, bill, goal or plan uses the account.
_Avoid_: Default currency

**Native amount**:
A transaction's amount in its own account currency, to that currency's smallest unit. It is never rescaled or converted in place.
_Avoid_: Base amount

**Other-currency balance**:
The balance of an account whose account currency is not Philippine pesos. Shown beside the headline balance, never added to it.
_Avoid_: Foreign balance, converted balance

**Conversion rate**:
A rate the person enters, with its date, to compare amounts in two currencies. Notifly never looks rates up. Without one, amounts in different currencies are never added together.
_Avoid_: Exchange rate feed, market rate

**Locked funds**:
Savings in a financial account the person doesn't plan to touch. Shown on Home, but left out of the headline balance and accounts total.

**Net position**:
What the person's tracked financial accounts and debts add up to on a date: account balances and money owed to them, less card debt and other debts they owe. Locked funds count. A debt billed to a credit card counts once, inside that card. It never claims to be everything the person owns.
_Avoid_: Net worth

**Coverage**:
Which financial accounts and debts a net position on a date can vouch for. An account is covered from its balance checkpoint, or from its first confirmed transaction when it has none; a debt is covered from when it was added. A date with any item not yet covered is partial.

**Archived account**:
A financial account the person has stopped using. Its history and balance stay unchanged, but new transactions and captures no longer go to it. Archiving can be undone.
_Avoid_: Deleted account, closed account

**Ledger conflict**:
An unresolved disagreement between changes to the same financial record made on different devices without either device knowing about the other change.
_Avoid_: Duplicate transaction

**Balance checkpoint**:
A financial account's recorded balance at a specific effective date, from which later confirmed movements contribute to its estimated balance.
_Avoid_: Opening balance, current balance

**Statement match**:
A person's acknowledgment that a confirmed transaction appears on a financial account's external statement. A transfer can be matched separately for each financial account; matching is distinct from confirming the transaction.

**Reconciliation record**:
A saved comparison of a financial account's external end-of-day balance with its ledger balance and statement matches. It is unresolved until the difference is zero and all relevant confirmed transactions are matched; later changes to its financial evidence make it changed.
_Avoid_: Balance checkpoint

**Allowed app**:
An app the person has chosen to let Notifly read notifications from. Notifications from every other app are ignored.

**Unverified messaging source**:
An allowed messaging app that relays text from other people. Its displayed sender label does not prove who sent a message, so transactions from it still wait for review.
_Avoid_: Verified sender

**Capture**:
A notification from an allowed app, or a shared image, that Notifly read on-device, with what it recognized: a transaction draft, a bill, or nothing.

**Notification template**:
A person-authored instruction for reading one kind of notification from an allowed app. It can suggest an income or expense, but it never creates a confirmed transaction.

**App category**:
A spending category the person assigns to an allowed app that has no financial account, such as a shopping or food app. Expense captures from that app take it; Notifly suggests one for apps it knows.

**Unverified amount**:
An amount read from a shared image that no printed total confirms. Before it can be saved, the person must confirm it matches the image or correct it.
_Avoid_: Low-confidence amount, uncertain field

**Contradictory total**:
A printed total that disagrees with the printed amounts it should add up to. Every amount it involves stays blank for the person to enter, because the image cannot show which one was misread.
_Avoid_: Mismatch, conflict (a ledger conflict is different)

**Merchant**:
The business or person a transaction is with, as named in its title.
_Avoid_: Payee, counterparty (a debt's other party)

**Merchant rule**:
A standing instruction that new captures from a merchant get a category, and optionally a financial account. It is either learned from the person's repeated confirmations or set by hand, and the person can change or disable it.
_Avoid_: Correction rule, auto-categorization

**Needs review**:
A transaction waiting for the person to confirm it, such as one drafted from a capture or brought in by import. It never moves the headline balance.

**Review queue**:
The transactions and captured drafts waiting for the person's review, including those that need a financial account or duplicate resolution. Correcting a draft does not confirm it.

**Import batch**:
The transactions added by one CSV or report PDF import. Until the person touches them, the whole batch can be undone; rows already confirmed, linked or edited stay.

**Report PDF import**:
Reading the transaction table of a monthly report PDF saved from Notifly back in as an import. It is the only PDF layout supported; any other PDF is refused rather than guessed. Rows carry no reference, so they match on date, amount, merchant, account and currency, and transfers and their fees are left out.

**Column mapping**:
The person's saved choice of which CSV column holds the date, description, amount and reference, so the same bank export imports the same way next time. It holds column names only, never amounts.

**Matched row**:
An imported row that agrees with an existing transaction on its reference, or on amount, date within a day and merchant, for the same account and currency. Amount alone never matches. By default it only fills blanks on the existing transaction, and the person can skip it.

**Possible duplicate**:
Transactions or captured drafts with the same explicit reference, amount, and currency that may describe the same money movement. The person chooses which transaction to keep before it can count.

**Confirmed transaction**:
A transaction that counts: one the person has confirmed, or a transfer between their own accounts, which is confirmed when recorded. Only confirmed transactions move balances, budgets and insights.

**Manual entry favorite**:
A named, reusable set of editable transaction details that a person explicitly saves for faster manual entry. It does not include a transaction date, capture identity or settlement links.

**Transfer**:
Money moved between two of the person's own financial accounts. Its amount counts as neither spending nor income; only its fee counts as spending.

**Mission** (code name `Todo`):
A daily, weekly, or monthly task completed by hand or through qualifying recorded transactions.

**Mission link**:
An explicit association between a recorded transaction and a mission it helps fulfill. Linking a transfer does not turn it into spending.

**Tag**:
A name the person attaches to any transactions to group them across categories, such as a trip, an event or a project. A transaction can carry several tags. Tagging never changes an amount, a category, a review status or a mission link.
_Avoid_: Label, mission, category

**Review reminder**:
A reminder that transactions are waiting for the person's review, including captures still needing a financial account.

**Capture notification**:
An optional notification for a newly captured transaction draft. It opens Review and can offer confirmation or editing when the draft is unambiguous and amounts are visible.

**Capture alert**:
An alert that Notifly has detected a loss of notification access needed to capture transactions from allowed apps.
_Avoid_: Missed transaction alert

**Budget period**:
The stretch of days every budget measures spending over: a month from a chosen day, a week, two weeks, or a pay period from one payday to the next. One budget period applies to the overall cap, every category budget and every budget group, and each limit is an amount per budget period.
_Avoid_: Budget cycle, cadence

**Rollover policy**:
What a budget does with the gap between its limit and its confirmed spending when a budget period ends: reset (nothing carries), surplus (only unspent money carries), or both directions (overspending also carries, lowering the next period).
_Avoid_: Envelope, sinking fund

**Carry-over**:
The amount a budget's rollover policy brings into the current budget period from earlier ones. It is positive for unspent money and, under both directions, negative for overspending.
_Avoid_: Rollover (for the amount), balance

**Effective limit**:
A budget's limit for the current budget period plus its carry-over. Budget progress and budget alerts measure confirmed spending against it.

**Budget alert**:
An alert that confirmed spending has reached the person's chosen share of a budget's effective limit in the current budget period.

**Weekly summary**:
A digest of a completed Monday-to-Sunday week's confirmed spending compared with the week before: the categories whose spending changed most, transfer fees, the transactions currently waiting for review, and reminders to compare financial accounts with their statements. Its comparisons are always named against the week before and never claim that spending is unusual.

**Backup file**:
A password-encrypted copy of the person's records and settings that they save outside Notifly and can restore on any installation.
_Avoid_: Android backup, sync

**Deleted transaction**:
A transaction the person removed from their ledger. It contributes nothing to balances or progress while deleted.

**Transaction trash**:
Deleted transactions kept temporarily so the person can choose to restore them.
_Avoid_: Backup

**Transaction edit history**:
A local record explaining changes to a transaction's financial details and relationships.
_Avoid_: Notification log

**Verified backup**:
A backup file Notifly read back and authenticated after saving it. Only a verified backup counts as the person's last backup.

**Scheduled backup**:
A verified backup Notifly saves by itself about once a week to a folder the person chose. The app calls it a weekly backup.
_Avoid_: Auto backup, sync

**Backup reminder**:
A reminder that the person has gone 30 days without a verified backup.

**Payday**:
A date the person's pay schedule says they are paid, moved off weekends by their chosen weekend rule or by a payday exception.
_Avoid_: Salary date

**Payday exception**:
One payday the person says arrives on a different date than their pay schedule gives. It takes the place of the weekend rule for that payday and stays between the paydays around it. A public holiday never creates one by itself.
_Avoid_: Payday override, moved payday, holiday shift

**Savings goal**:
A target amount the person is saving toward, with a plan of either a deadline or a set-aside amount per cadence.
_Avoid_: Goal (alone), envelope, sinking fund, pocket

**Set-aside**:
An amount the person confirms they put toward a savings goal. It records intent fulfilled, not a movement between financial accounts.
_Avoid_: Contribution, deposit, transfer

**Goal reminder**:
A payday notification asking the person to make a savings goal's planned set-aside.

**Withdrawal**:
An amount the person takes back out of a savings goal, lowering its progress.

**Planned set-aside**:
The set-aside a savings goal's plan asks for on a date. It is optional: it never counts as owed and is never overdue.
_Avoid_: Goal payment, due set-aside

**Due payment**:
A payment the person expects to make by a date: a bill occurrence, a debt installment, or a credit card's due. A card's due is its card statement's amount still due; a card with no current card statement shows what it owes now, which is never overdue. Each payment is counted once, where the money actually leaves; a bill charged to a credit card, or an installment billed to one, is paid through that card's due. It moves no money; only the transaction that pays it does.
_Avoid_: Bill (for all three), obligation

**Due reminder**:
A notification that a due payment's date is near. It is posted once when the due date enters the person's reminder lead time, and once more on the due date itself when the first one came earlier. Reminders due sooner take precedence.

**Snooze**:
Asking for a due reminder to come back later: in an hour, or at tomorrow's reminder time when the payment is not due today. A snooze never marks a payment paid and lapses when the payment is paid, edited, deleted or overdue.
_Avoid_: Dismiss, postpone (for the payment itself)

**Installment plan**:
A debt with a fixed payment schedule. When it is billed to a credit card, each installment counts on that card's bill by its date, and paying the card pays it.

**Card statement**:
What a credit card's bank asks the person to pay for one billing cycle: its closing date, closing balance, minimum due and due date, entered by the person from the bank's statement or confirmed from a statement draft. Only the latest card statement can still be due, and only until the card's next statement day; an older one's unpaid part is carried into the next.
_Avoid_: Bill (a recurring charge), statement balance (alone)

**Statement draft**:
What a bank's notification said about one credit card's statement, waiting for the person to check it. Figures the notification left out stay missing, and it counts nowhere until the person confirms it as a card statement.
_Avoid_: Detected bill, pending statement

**Bill schedule**:
The rule that gives a bill its due dates: once, weekly, biweekly, monthly on a date, the last given weekday or the last business day of each month, a number of days after the biller's monthly statement day, or yearly. A day that a short month lacks becomes that month's last day. Changing a schedule starts it after the last paid or skipped due date, so recorded history is never shown as due again.
_Avoid_: Recurrence, frequency, fortnightly

**Billing window**:
The days before a bill's due date in which the biller accepts payment. The bill is shown as due across the range and becomes overdue only after the due date.
_Avoid_: Grace period, due range

**Recurring suggestion**:
A repeating charge Notifly notices in confirmed expenses and offers to turn into a recurring bill. It is only a suggestion until the person adds it; dismissing one hides it without touching the ledger. Refunds, own-account transfers and duplicates never form one.
_Avoid_: Detected bill (that comes from a notification, not from ledger history), subscription

**Statement payment**:
A confirmed transfer into a credit card dated after a card statement's closing date and no later than the next closing date. It counts toward that statement only; any excess lowers the card's current debt but never the next statement.
_Avoid_: Allocation, card bill payment

**Amount still due**:
What a card statement still asks for: its closing balance less its statement payments, never below zero. It is separate from the card's current debt, which also holds charges since the closing date and installments not billed yet.
_Avoid_: Owed, outstanding balance

**Paid-off debt**:
A debt with nothing left to pay, either through recorded payments or because the person closed it early.
_Avoid_: Cleared debt, settled debt

**Total cost**:
What a debt costs as the person entered it: the amount borrowed, plus any fee, plus interest. Interest is only what the total to repay holds beyond the amount borrowed and a fee inside it; when the total holds nothing more, interest is "none entered", never an assumed zero rate.
_Avoid_: APR, effective rate

**Fee category**:
An expense category the person marked as holding fees and borrowing costs, such as card interest or an annual fee. Its sub-categories count with it. Notifly never decides from a transaction's title that it is a fee.
_Avoid_: Bank charge category

**Recorded fee**:
A fee that a confirmed transaction holds: a transfer's own fee, or an expense in a fee category. A repayment linked to a debt is never one, because it mixes principal and interest.
_Avoid_: Booked fee, detected fee

**Planned debt cost**:
The fee and interest entered on a debt the person still owes. No transaction recorded it, so it is shown apart from recorded fees and never added to them.
_Avoid_: Accrued interest, loan fee (for the whole cost)

**Payoff scenario**:
A what-if that puts an extra amount each month toward debts the person owes, in a chosen order, and compares when each would be paid off with the current schedule. It is never saved and never changes a debt, a payment or the ledger. Only debts with a full payment schedule take part.
_Avoid_: Payoff plan, debt plan

**Onboarding**:
The first-run flow that gets capture working: notification access, background use, allowed apps and their financial accounts.
_Avoid_: Setup guide, tutorial

**Setup guide**:
The checklist, reachable after onboarding, of setup steps that bring the rest of Notifly into use. The person can skip it whole or step by step.
_Avoid_: Tutorial, tour, onboarding

**Setup step**:
One item in the setup guide. It is done when the app's real state shows it in use, or once read if it only explains; it is skipped when the person marks it not for them.
_Avoid_: Task, tip

**Demo mode**:
A sample ledger shown in place of the person's own, used to look around before setting up. Ledger changes made in it are discarded when it ends.
_Avoid_: Tour, sandbox, test data

**Linked refund**:
Money a merchant returns for an identified purchase. It can cover part or all of the purchase and can arrive in a different account.

**Shared-expense IOU**:
The amount someone owes you for their share of a purchase you paid for. Confirming the IOU identifies their share of the existing payment.

**Net personal spending**:
The portion of a purchase you bear after confirmed refunds and other people's confirmed shares. It belongs to the period of the purchase.

**Split purchase**:
One real payment divided into lines that add up exactly to its amount. Its lines share a date, account and review status, so they confirm, discard and delete together.
_Avoid_: Itemized transaction, sub-transaction

**Allocation line**:
One line of a split purchase, with its own amount, category and note.

**Anchor line**:
The line of a split purchase that keeps the original capture identity; it is the transaction that was split.

**Spendable estimate**:
An estimate of what the person can spend before their next payday: the confirmed balances of their spending accounts, less the due payments before that payday and any goal reserves they chose. A goal reserve is the current pay period's planned set-aside not yet recorded. Pending captures never count. It is an estimate, never a promise, and moves no money.
_Avoid_: Safe to spend, available balance

**Spending account**:
A financial account whose confirmed balance counts toward the spendable estimate. Credit cards and locked funds never are; other accounts are by default and the person can opt each one out.

**Expected income**:
Income the person has said will arrive on a date before their next payday. It is shown beside the spendable estimate and never added to it.
_Avoid_: Planned income (that is the amount a budget period is planned around)

**Log retention**:
How long an entry in the notification log is kept before it is removed with any original text it holds: 7, 14, 30, 60 or 90 days, 30 unless changed. Reviewed transactions, drafts and bills outlive it.
_Avoid_: TTL, log expiry time

**Monthly report**:
A readable PDF the person saves for one calendar month and a chosen set of accounts. It counts confirmed transactions the way Stats does, keeps transfers apart from income and spending, and lists only what the preview showed. It is not encrypted and is not a backup.
_Avoid_: Statement (a statement comes from the bank), export (that is the CSV)
