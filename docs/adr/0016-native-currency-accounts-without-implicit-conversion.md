# Native-currency accounts without implicit conversion

Every financial account has one account currency, and each transaction is stored as a native amount in that currency's smallest unit: 0 decimals for JPY and KRW, 2 for PHP and USD, 3 for KWD. Notifly never adds amounts in different currencies together. Headline balance, spendable estimate, budgets, goals, bills, debts, planner, widgets, summaries, reconciliation and recurring detection count Philippine pesos only and leave other currencies out explicitly. Home lists other-currency balances beside the headline. Insights reports one currency at a time.

We considered fetching exchange rates and converting everything to pesos. We rejected it for three reasons: it needs a network call about the person's money, an offline phone would show different totals than an online one, and a converted total would hide which rate and date produced it. Conversion is deferred. When it comes, it uses only conversion rates the person enters, and each one keeps its date and the fact that the person entered it. A missing rate leaves an amount out of any converted total; Notifly never guesses a rate.

## Scope of this decision

- Accounts choose a currency from a curated ISO 4217 list. A currency can change only while no transaction, bill, goal, plan, merchant rule or captured draft uses the account, so no stored amount is ever read at a different scale.
- Only bank and wallet accounts can hold a currency other than pesos. Cards stay in pesos because card statements, dues and credit limits assume pesos.
- An account in another currency cannot link apps. Notification, receipt, template and transfer capture stay peso-only, so a captured peso row can never land on a non-peso account.
- A transaction's currency always equals its account's currency. Transfers between accounts in different currencies are refused until conversion exists.
- Shared expenses and refunds stay peso-only, because they feed debts and net personal spending.
- Manual entry and transaction CSV import accept other currencies. The local encrypted backup carries every currency.

## Sync contract before expansion

Self-hosted sync still uploads only peso transactions (KI-041). Before that gate lifts, the server protocol in the server repository must:

1. Carry the ISO 4217 code with every amount and reject unknown codes rather than assuming pesos.
2. Treat `amountMinor` as the native amount at that code's minor-unit scale, and never rescale it.
3. Version the change so an older server or client refuses rows it cannot represent rather than storing them as pesos.
4. Under the two-way contract of [ADR 0017](0017-bidirectional-self-hosted-sync-contract.md), an incoming row carries no account, so the person can assign it only to an account in the row's currency; a row with an unsupported code is quarantined.
5. Queue the backfill: the first sync after upgrade uploads the existing non-peso confirmed rows once, the same way first pairing queues peso rows today.

## Consequences

- People with peso and non-peso accounts see their peso headline unchanged. Other-currency money appears only in its own line, account and Insights view.
- Budgets, goals and bills ignore non-peso spending until per-currency planning is designed.
- A transfer from a dollar account to a peso account must be entered as two separate transactions for now.
