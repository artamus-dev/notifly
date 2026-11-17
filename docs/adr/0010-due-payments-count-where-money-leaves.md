# Due payments count where the money leaves

Bills, debt installments and credit card dues are combined into one set of due
payments for upcoming lists, the calendar, totals and the widget. Each payment
counts once, at the point money leaves the person's accounts. A bill whose
**Pay from account** is a credit card is "charged to card", and installments
billed to a card are already inside that card's due. Both are listed but never
added to cash totals. Planned set-asides for savings goals are shown as optional
and never totaled or overdue. We rejected counting every representation, since
the 30-day total would then count a card charge twice. We also rejected keeping
**Pay from account** as a mere suggestion, because then there would be no rule
for deciding which representation counts.

## Consequences

- A bill made by hand for a loan is replaced by the debt, not linked to it. Its
  paid occurrences become debt payments. The replaced bill stays as a hidden
  record pointing at the debt, and detection drops later due notices with the
  same source app and name, so the loan never comes back as a bill to review.
- A card's due is its current card statement's amount still due, on the
  statement's due date, and it can be overdue
  ([ADR 0009](0009-statement-payments-are-derived-not-stored.md)). A card with no current
  statement shows its owed balance less unbilled installments on its next due
  day (KI-022). That figure is never overdue and has no paid state.
