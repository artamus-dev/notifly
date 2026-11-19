# Budget carry-over is derived, and frozen when its inputs change

A budget's carry-over is computed whenever it is shown, by walking completed budget periods from the budget's rollover start and applying its rollover policy to the limit and that period's confirmed spending. Only two values are stored per budget: the rollover start (the first day of a budget period) and the carry-over at that start. Editing, deleting or confirming a transaction after the rollover start therefore updates carry-over without cleanup, exactly like statement payments (ADR 0009).

When the limit, the rollover policy, a budget group's categories or the budget period changes, the carry-over accrued from completed periods is frozen: it becomes the new stored starting carry-over, and the rollover start moves to the current period. Turning a policy on starts it at the current period with zero carry-over; nothing is retroactive. A budget period change can instead start fresh, zeroing every budget's carry-over, when the person chooses so in its preview.

## Considered options

- **A stored running balance closed at each period end** needs a job that runs on time, goes stale whenever an old transaction is edited, and has to be repaired after restore.
- **Recomputing all history with the current limit** rewrites the past: raising a limit would add the difference to every earlier period.
- **Resetting carry-over on any change** punishes adjusting a limit, which people do often.

## Consequences

- Edits to transactions dated before a budget's rollover start no longer change its carry-over.
- At a budget period change only old periods that ended by the new current period's start feed carry-over. Any old period overlapping the new one contributes nothing; its spending counts toward the new current period by date, so nothing counts twice. A budget whose carry-over was frozen after the new period's start (for example, a limit edited mid-month before switching to monthly) restarts from zero, since its frozen amount already holds spending the new period counts.
- Editing or removing the pay schedule while budgets follow pay periods is a budget period change: carry-over freezes and limits stay as set. Removal falls back to a month from the 1st.
- Carry-over belongs to a limit. Clearing the limit, archiving the category or moving it into a budget group drops its carry-over; a new limit starts fresh.
- Deleting a grouped category, or moving it under a parent, removes it from its group without a freeze, so that group's carry-over is recalculated from its remaining categories.
- A pay schedule edit writes budgets before the schedule. If the app stops between the two writes, saving the schedule again leaves budgets already frozen at the new period as they are; retrying after a period boundary can skip one old period.
- Under both directions there is no floor: overspending can make the effective limit negative.
- Carry-over rides with the database in backups and, like the rest of budgets, is not synced.
