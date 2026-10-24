# Bank and card artwork

Checked 2026-10-03 for a commercial personal-finance app that identifies saved
accounts and does not accept or process payments.

No third-party bank logo is bundled: public access to artwork is not a
verified license for this use. Account pickers display the name, card network,
last four digits, and Apache-2.0 Material Symbols for bank/wallet types.
Account tiles and Settings → Accounts rows show the first linked app's launcher
icon, read from the device rather than bundled, and fall back to those symbols
(`AccountIcon`).

## Card network marks (owner decision, 2026-10-07)

The owner chose to show card network marks so a card stands apart from an
account at the same bank, accepting the trademark risk recorded below. No
network has granted permission; revisit before a public Play Store release.

- Marks: Visa, Mastercard, JCB, American Express, Diners Club and Discover, as
  `composeResources/drawable/card_*.xml`. UnionPay is not in Simple Icons and
  falls back to `symbol_credit_card`.
- Source: path data from [Simple Icons](https://simpleicons.org) 16.34.0
  (`npm pack simple-icons@16.34.0`), whose data is CC0 1.0. CC0 covers the path
  data only; the marks remain trademarks of their owners, and Simple Icons'
  `DISCLAIMER.md` says so.
- Rendering: monochrome masks tinted from `MaterialTheme`, matching the
  networks' request for theme-compatible artwork and this project's colour rule.
  No brand colours ship.
- Regenerate with `python tools/generate_card_logos.py <extracted package>`.
- Matching uses only the network the user picks in the account form
  (`CardNetwork` in `ui/CardNetwork.kt`), never the account name.

| Source | Verified terms | Decision |
| --- | --- | --- |
| [Brandfetch terms, §5.1](https://brandfetch.com/terms) | The service/content license explicitly excludes original third-party logos. Offline caching also requires applicable terms and refreshes. | A discovery source; not a commercial logo license. |
| [Logo.dev terms, Third Party IP](https://www.logo.dev/legal/terms) | Access to third-party IP does not grant a license to it. | A discovery source; not a commercial logo license. |
| [Visa media kit](https://corporate.visa.com/en/about-visa/mediakits.html) | Logo and symbol are for media usage only. | Does not establish permission for an account picker. |
| [Visa brand guidelines](https://merchantsignage.visa.com/brandguidelines) / [Mastercard Brand Center](https://www.mastercard.com/brandcenter/us/en/home.html) | Payment/acceptance branding has specific usage rules. | Do not assume a payment tracker is a licensed payment partner. |

## Sourcing route

Obtain permission from each bank/card network's brand or licensing contact for
display alongside user-saved accounts in a commercial Android/iOS app. Request
offline redistribution in the app bundle and theme-compatible monochrome
artwork (the app's colors must come from MaterialTheme). Ask for required
attribution, clear space, minimum size, territory, and expiry/revocation terms.

For each approved asset, commit the original source URL, grant or applicable
public terms, permitted use, required attribution, and approval/expiry dates
alongside the asset. Then replace the matching fallback in `AccountSymbol.kt`
with that bundled Compose drawable. Match a verified institution identifier or
card network; do not infer a bank from arbitrary account-name substrings.
Keep the fallback for brands without permission. Fetch artwork at development
time only; notification text and account identifiers must never be sent to a
logo service.

There is no logo subscription, API key, or runtime logo request in this change.
