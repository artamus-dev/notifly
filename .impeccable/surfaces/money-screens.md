---
version: 1
slug: "money-screens"
primary_target: "shared/src/commonMain/kotlin/ph/notifly/ui/Screens.kt"
related_targets: ["shared/src/commonMain/kotlin/ph/notifly/ui/GoalsScreen.kt", "shared/src/commonMain/kotlin/ph/notifly/ui/DebtsScreen.kt", "shared/src/commonMain/kotlin/ph/notifly/ui/NotiflyApp.kt"]
---

# Transactions, goals, and debts

Mode: Operate. Scope: ledger/search/selection and goal/debt lists and details.
Preserve the existing Ube Material 3 Expressive world and financial semantics.

## Direction contract

THESIS: Keep exact money and the next action legible while state changes remain easy to follow.
OWN-WORLD: Existing Material roles, Geist tabular money, rounded tonal surfaces, pending ring and confirmed check.
STORY: Review a transaction, inspect recorded goal progress, or link/record a debt payment; pending money stays separate until confirmed.
FIRST VIEWPORT: Search and filters for Transactions; grouped goals with plan and progress; debt totals, direction filters, and next-payment context. Detail keeps the exact amount and its primary action prominent.
FORM: Refine current native Compose screens directly. Reuse TransactionRow's stacked amounts, goal spring/snap progress, AnimatedMoney, and existing width/font-scale adaptations. No replacement visual world or new dependency.
MOTION: Keyed list continuity, goal/debt progress feedback, exact-money settle; honor system duration scale and explicit disabled-animation paths. Existing celebration rules remain unchanged.
FINISH: Source audit and verification limits in docs/MONEY_SCREENS_AUDIT.md; durable screen guidance merged into DESIGN.md and its design sidecar refreshed. Synthetic evidence stays under ignored temp/.

Limits: no physical-device, live TalkBack, older Android, or frame-time verification. The editor/IME and every state combination are outside the captured matrix. Impeccable's build-path preference remains unset; this refinement does not choose a replacement design workflow.
