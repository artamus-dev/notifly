# Savings goals track set-asides, not balances

A savings goal's progress is the sum of set-asides and withdrawals the owner records against it, not the balance of a financial account and not transfers into one. Set-asides are a goal ledger of their own: they never create transactions, never move a balance, and never touch the headline. A goal may name the account the money is kept in, but only as a label.

## Considered Options

- **Linked account balance.** Rejected: two goals kept in one savings account would both claim the whole balance, and interest, fees or unrelated spending from that account would move goal progress.
- **Confirmed transfers into a linked account.** Rejected: progress would depend on capture seeing every transfer, one transfer could not be split across goals, and money set aside in cash or an untracked account could never count.

## Consequences

- Goal progress can disagree with any account balance; that is intended. Copy says "set aside", never "saved", so Year in Review keeps its rule against inferring savings.
- Goal reminders record the planned amount only when the owner taps the action, so no financial value is invented.
- Goals and their set-asides are included in local backup but are not synced financial records under ADR 0004 until sync ships.
