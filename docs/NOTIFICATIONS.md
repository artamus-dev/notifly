# Notifications

Android Settings has separate channels for bill, debt and card reminders, review reminders,
goal reminders, capture alerts, budget alerts, and weekly summaries. The existing due reminder channel
ID is preserved so Android keeps its saved sound and blocking choices.

Notifications have their own page, opened from the Notifications row in Notifly Settings. New notification types start off;
enabling one requests notification permission if needed. Android's app and channel
settings remain authoritative. Turning a type off removes its posted notifications.
The page also links to Android's notification settings, offers "Send test reminder" (a sample bill reminder), and shows a "Notifications blocked" row while Android blocks them.

- Due reminders (bills, debt installments, card dues) post once when the due date
  enters the lead time. Bills and debts post once more on the due date if the first
  came earlier; a card is reminded only once per due date.
  A card reminder names the amount still due on its current statement; without a
  current statement it names no amount. A paid statement is not reminded.
  When several are posted they are grouped under a silent "Payments due" summary and
  posted and sort-keyed soonest due first; Android's shade decides the final order. "Snooze 1 hour" and "Remind tomorrow" (the next 09:00 check;
  not offered on the due date) hide the reminder until then. Snoozing never marks
  a payment paid and stays available with app lock, since it writes nothing to the
  ledger. A snooze lapses when the payment is paid, edited to another date, deleted
  or becomes overdue; tapping a stale snooze only clears it, and stale posted due
  reminders are removed at the next check. Snoozes use one inexact alarm, and a snooze
  ending before 09:00 waits for that day's check. On the due date, a one-hour snooze
  that ends after midnight lapses because the payment is overdue by then. Delivery
  history and snoozes stay on-device and out of backups.
- Review reminders count transactions needing review and captures needing an account.
  Tapping opens the review list, or Assign accounts when unassigned captures exist.
- Log expiry reminders warn when five or more items in review (drafts, transactions and
  detected bills together) have kept notification text that is about to be removed with its
  log entry, or is already due for removal. "About to" is the last quarter of the retention
  time chosen on the Notification log screen, for at most seven days. They repeat at most every three days while that holds, use
  the review reminders channel, and open the queue holding most of those items. Clearing
  the log, or not keeping raw text, leaves nothing to warn about. The review screens mark such rows whether or not
  the reminder is on.
- Goal reminders post on each payday from the pay schedule (weekend rule and payday exceptions applied), at
  the 09:00 check, one notification per savings goal, grouped. A goal set to "once a
  month" asks on the month's first payday. The amount is the goal's current ask: by-date
  goals recompute it from what is left and the paydays remaining. Reached, paused and
  overdue goals, and goals without a pay schedule, are not reminded. Saving a goal with
  "Remind me on payday" on enables goal reminders and requests permission if needed.
  "Set aside" records that amount once per goal and payday, then offers Undo for 10 s;
  "Skip" records nothing; tapping opens the goal. With app lock set there is no direct
  action, so recording always passes the lock. A missed day is not back-filled.
- Capture alerts report verified loss of notification access when at least one allowed
  app is listening. They require completed onboarding and alert once per problem,
  becoming eligible again after access recovers. Listener disconnection alone and a
  quiet transaction history are not evidence of missed transactions. Checks run on
  app resume, daily notification checks, and the existing six-hour maintenance job.
- Weekly backup alerts post on the backup reminders channel when a weekly backup failed or
  Android has not run one for ten days, once until one succeeds. They need weekly backups on,
  not backup reminders, and turning weekly backups off removes them.
- Budget alerts use confirmed spending in the current budget period, including transfer
  fees but excluding transfer principal and debt disbursements, with the same category
  rollups as Stats. The overall cap, category and group budgets are eligible, measured
  against each one's effective limit (limit plus carry-over). Choose 80%, 90% or 100%;
  each budget alerts once per selected threshold and budget period. Multiple crossings
  are batched.
- Weekly summaries describe the previous completed Monday–Sunday week in local time,
  plus current outstanding reviews. Choose a delivery weekday; a missed day can catch
  up later that week. Tapping opens the in-app weekly summary for that week; Stats also
  links to it. Empty ledgers with no reviews produce no summary.

The in-app weekly summary uses confirmed transactions counted like Stats. It shows
spending and money in against the week before, up to three categories whose spending
changed most (labelled "more", "less", "new this week" or "none this week" against the
week before; nothing is called unusual), transfer fees for both weeks, the current
review queue, and statement-comparison reminders: accounts whose latest comparison is
unresolved or changed, and accounts used that week that were never compared or last
compared more than 30 days before the week ended. Each row opens Stats, the filtered
ledger, Review or the account's comparison. Amounts follow the hide-amounts setting.

Choose a local daily time for reviews, log expiry, budgets and summaries (default 18:00). They
share a maximum of one notification per local day: weekly summary first, then budget
alerts, log expiry and review reminders. An eligible budget alert can follow on a later day.
Bill, debt and card reminders retain their lead-time setting and 09:00 check. Capture
alerts are independent of the daily routine limit. Android alarms are inexact and
may arrive late, especially under battery restrictions. No exact-alarm permission is used.

All notifications have generic public lock-screen text. Weekly and goal amounts are omitted
when amounts are hidden or app lock is configured; enabling either clears posted
notifications. Computation and delivery history stay on-device. Preference backups
include notification choices, but exclude delivery history. Notifications contain
no raw notification bodies, shared images, or claims of delivered cloud sync.
