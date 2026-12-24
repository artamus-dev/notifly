# Localization

Notifly ships English (default) and Filipino (`fil`). The app follows the
system language; on Android 13+ people can also pick a language for Notifly
alone in system Settings (`app/src/main/res/xml/locales_config.xml`). Any key
without a Filipino value falls back to English.

## What is localized

Translated today: first-run onboarding steps 1–3, the setup guide, the review queues (drafts, detected bills,
duplicates, review queue choices and batch confirm), the bill pay sheet, purchase
refund and IOU actions, and bug reporting. In the Android app module:
notifications and their channels, home-screen widgets, the widget picker and
shortcut labels, the fingerprint prompt, and shared-image import messages.
The pay sheet reuses the shared account and date controls, so their labels and
the message for a payment that couldn't be saved are still English.
Every other screen still shows English under Filipino; see `KNOWN_ISSUES.md`
(KI-045).

Some text in widgets and notifications still comes from shared English helpers:
routine notices (weekly summary, budget, review), budget period labels, bill
billing-window dates, goal plan lines, mission period headings and detail lines,
the widget setup screens, and the reason shown when a shared
image is rejected. Widget picker previews use English sample names.

## Rules

- **UI chrome only.** Stored data is never translated: category, account,
  merchant and bill names, seeded defaults such as the `Other` category, debt
  notes, routes, saved-state keys and enum names. Translating stored values
  would change what is backed up, synced and matched.
- **Parsers stay English-keyed.** Notification and OCR parsers read what banks
  send; UI language must never change what gets recorded.
- **Money is locale-independent.** `money()` keeps `₱1,234.56` with exact
  `Long` minor units in every language.
- **Sample bank text stays English.** The onboarding example alert mirrors
  what banks send, so it is not translated.
- **Quote labels as the person sees them.** Copy that names a label on a screen
  that is still English keeps the English label (for example "Your data",
  "Back up all data", "Needs review"). Copy that names a translated label uses
  the translated text.
- **Plurals print their count.** Filipino's `one` category also covers 2, 3, 5
  and more, so every quantity form must contain `%1$d` and Filipino forms must
  read correctly for any number.
- **Month names** in localized screens come from the `month_short` string array
  through `rememberLocalShortDate()`; `shortDate()` stays English for screens
  not yet localized.

## Filipino register and terms

Everyday Filipino that keeps the English financial words people see in PH bank
and wallet apps. Bank, wallet and product names (GCash, Maya, BPI) are never
translated. Use one word per concept:

| English | Filipino |
|---|---|
| confirm | i-confirm |
| review / Needs review | i-review / Needs review |
| draft | draft |
| transaction | transaction |
| account | account |
| category | category |
| income, expense, transfer | income, expense, transfer |
| balance | balance |
| bill | bill |
| due | due |
| payment (money paid) | bayad |
| paid | bayad na |
| debt | utang |
| refund | refund |
| share (of a split cost) | share |
| amount | halaga |
| cancel | kanselahin |
| delete | burahin |
| discard | itapon |
| save | i-save |
| skip | laktawan |
| done | tapos na |

Financial type words (income, expense, transfer) stay English so translated
copy cannot blur how a transaction is recorded. The Filipino copy needs review
by a native speaker before release; record corrections here first, then in the
strings.

## Adding or changing strings

1. Add the key to `shared/src/commonMain/composeResources/values/strings.xml`
   and the same key to `values-fil/strings.xml`.
2. Use `stringResource` / `pluralStringResource` in composables and the suspend
   `getString` in models. Resolve strings before `semantics {}` and click
   lambdas.
3. Run `LocalizationTest`: it fails when keys, plural quantities, array lengths
   or placeholders differ between the two locales.

Text owned by the `app/` module (notifications, widgets, activities) uses
Android resources instead: add the key to
`app/src/main/res/values/strings.xml` and `values-fil/strings.xml`, and resolve
it from a `Context` when it is shown. Apostrophes are written `\'`, and Android
trims edge spaces, so keep separators in Kotlin. `app/`'s own
`LocalizationTest` checks parity; `translatable="false"` keys are skipped.
