# Card installment plans count by billing date, not payments

An installment purchase on a credit card is one expense on the card for the full amount, so the card's debt, credit utilization and the headline balance match what the bank holds from day one. A debt can name that card (`cardAccountId`); its progress is then the installments whose dates have arrived (`Debt.billedBy`), not linked payments. The card payment is a transfer, and transfers can't be linked to debts, so payment links would either never happen or count the purchase a second time. Linking to a card plan is refused, and a debt with linked payments can't become one.

We rejected adding the plan's unbilled remainder to the card's utilization while recording only monthly installment expenses: that would put money into the utilization figure that the card's own transactions don't contain, and the headline balance would still understate what is owed. We also rejected having the app generate a monthly expense per installment, because that invents transactions the bank never notified.

## Consequences

- Insights counts the full purchase in its month. Users who prefer the cost spread over months keep the existing method (monthly expenses linked to an unbilled debt); `docs/RECORDING_GUIDE.md` compares the two.
- Card plans need no action, so they are left out of Bills → Debt payments, the Debts badge and due reminders. The card's own due date is the reminder.
- A card's "owed" figure in upcoming dues subtracts what its plans haven't billed yet (`unbilledByCard`), narrowing KI-022 for these cards.
- Status depends on the date: `debtStatuses` takes `today`, and callers pass the local date.
- A card with plans can't be deleted or changed to a non-card account; archiving keeps plans billing by date.
