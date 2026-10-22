# Sync financial records supporting the ledger

Sync confirmed transactions, financial accounts and their balance checkpoints, categories, budgets, transaction notes, bills, debts, and payment history. Bills and debts must be manually entered or explicitly confirmed by the owner before becoming eligible; unreviewed detected records and raw capture provenance remain local. This intentionally expands the existing bills-and-debts local-only policy so a second device can represent the owner's finances consistently.

Account-to-app links and notification permissions remain device-local. Financial text such as notes is financial content and must receive the same end-to-end encryption as transactions. Balance checkpoints retain their amount and effective date together, and transactions retain account/category relationships; syncing isolated transaction amounts is insufficient.

Existing bills/debts model documentation and the transaction-only sync DTO do not yet implement this policy. Record identity, relationship integrity during sync, and the approval mechanism for detected supporting records remain implementation-design work.
