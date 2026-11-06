# Transfer-linked to-dos

Status: Implemented; JVM tests, debug build/lint and focused native checks passed on 2026-11-06.

## Job and direction

Let a person track monthly bill-payment tasks when they record the payment as a transfer from a bank account to a card account. This is an Operate flow within Notifly's existing Material 3 design; extend the current editor and attachment list.

## Agreed choices

- Any transfer the person explicitly links is eligible, regardless of account type. Transfers never match to-dos automatically.
- Support all existing kinds: Tick off, count target, and amount target. A linked transfer can complete a task, add one to its count, or contribute its amount.
- Offer both existing entry points: the To-do field when adding/editing a transfer, and Attach existing transaction in to-do details.
- Preserve completion rules: only confirmed transactions count; the transaction date determines its day/week/month; one transaction links to one to-do.
- Recalculate after unlinking, deletion, date changes or other eligibility changes. A separately recorded manual check remains effective for its period.

## Confirmed edge-case rules

- Count one transfer once, using its transferred amount without the separate fee. Income stays ineligible. Duplicate and review states do not advance completion.
- Preserve optional Minimum each for count targets and the existing handling of one-off and repeating periods.
- Preserve automatic expense matching. Explicit links bypass category/account filters as existing expense links do, but still satisfy the period and minimum rules.
- Keep tags when changing between expense and transfer; changing to income clears the tag. Existing tagged transactions are not silently reassigned to another to-do.
- Broaden expense-only guidance and labels to describe transactions and amounts accurately, without adding a new to-do kind. Transfer rows retain their From account → To account context.
- Transfer accounting, spending, budgets, bill/debt links and stored monetary precision retain their current behavior.

## Reuse and implementation boundary

Reuse `todoProgress`, `TodoProgress.canAttach`, `PlannerModel.attach`, the transaction editor's To-do selector and `TransactionRow`. Current gaps are the expense-only progress predicate, expense-only attachment eligibility, and the editor hiding/clearing transfer tags. The existing transaction `todoId` can store the link; no new relationship or migration is proposed.

Current behavior is documented in `docs/RECORDING_GUIDE.md` and `DESIGN.md`; domain terms are recorded in `GLOSSARY.md`. This extension does not require an ADR: it reuses the current relationship and is straightforward to reverse.

## Verification

Regression coverage exercises explicit versus unlinked transfers across all three kinds; principal versus fee; minimum and period boundaries; status changes; unlink/delete/date edits; expense ↔ transfer ↔ income type changes; and both linking entry points. Existing expense progress and accounting tests also pass.

- JVM: 773 reported tests, 3 skipped, no failures. Debug assembly, app/shared lint and the money guard pass. Lint reports 47 warnings and no errors.
- Native: 10 focused tests pass on the session-owned Android 17 emulator, including light/dark themes, large text, narrow/expanded transaction rows and saved transfer/expense/income details. The reviewed missing to-do fact in transfer details is fixed and covered by regression tests. Synthetic picker and details captures provide visual evidence.
- Physical hardware and live TalkBack were not checked.
