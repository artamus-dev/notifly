# Notifications

Android Settings has separate channels for bill and debt reminders, review reminders,
capture alerts, budget alerts, and weekly summaries. The existing bill/debt channel
ID is preserved so Android keeps its saved sound and blocking choices.

Notifly Settings has a Notifications section. New notification types start off;
enabling one requests notification permission if needed. Android's app and channel
settings remain authoritative. Turning a type off removes its posted notifications.

- Review reminders count transactions needing review and captures needing an account.
  Tapping opens the review list, or Assign accounts when unassigned captures exist.
- Capture alerts report verified loss of notification access when at least one allowed
  app is listening. They require completed onboarding and alert once per problem,
  becoming eligible again after access recovers. Listener disconnection alone and a
  quiet transaction history are not evidence of missed transactions. Checks run on
  app resume, daily notification checks, and the existing six-hour maintenance job.
- Budget alerts use confirmed monthly spending, including transfer fees but excluding
  transfer principal and debt disbursements, with the same category rollups as Insights.
  Monthly, category and group limits are eligible. Choose 80%, 90% or 100%; each budget
  alerts once per selected threshold and calendar month. Multiple crossings are batched.
- Weekly summaries describe the previous completed Monday–Sunday week in local time,
  plus current outstanding reviews. Choose a delivery weekday; a missed day can catch
  up later that week. Tapping opens Insights for the summarized dates. Empty ledgers
  with no reviews produce no summary.

Choose a local daily time for reviews, budgets and summaries (default 18:00). They
share a maximum of one notification per local day: weekly summary first, then budget
alerts, then review reminders. An eligible budget alert can follow on a later day.
Existing bill/debt reminders retain their lead-time setting and 09:00 check. Capture
alerts are independent of the daily routine limit. Android alarms are inexact and
may arrive late, especially under battery restrictions. No exact-alarm permission is used.

All notifications have generic public lock-screen text. Weekly amounts are omitted
when amounts are hidden or app lock is configured; enabling either clears posted
notifications. Computation and delivery history stay on-device. Preference backups
include notification choices, but exclude delivery history. Notifications contain
no raw notification bodies, shared images, or claims of delivered cloud sync.
