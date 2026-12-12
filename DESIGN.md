---
name: Notifly
description: A quiet violet ledger where every captured ping waits as an open ring until you check it.
colors:
  ube: "#7443E6"
  lilac: "#CBB6FF"
  halaya: "#3A1F66"
  halaya-deep: "#26134A"
  mist: "#E8DEFF"
  gata: "#F4F0F8"
  night: "#110D17"
  canvas: "#0A0810"
  plum: "#1A1422"
  plum-raised: "#221A2D"
  plum-high: "#2D2439"
  mute: "#A39AB6"
  dim: "#6F6683"
  line: "#3A2F4C"
  stone-violet: "#5F5675"
  error: "#BA1A1A"
  error-dark: "#FFB4AB"
typography:
  display:
    fontFamily: "Fraunces, Georgia, serif"
    letterSpacing: "-0.025em"
  headline:
    fontFamily: "Geist, system-ui, sans-serif"
    fontWeight: 600
    letterSpacing: "-0.035em"
    fontFeature: "tnum"
  title:
    fontFamily: "Geist, system-ui, sans-serif"
    fontWeight: 500
    letterSpacing: "-0.015em"
  body:
    fontFamily: "Geist, system-ui, sans-serif"
    fontWeight: 400
  label:
    fontFamily: "Geist, system-ui, sans-serif"
    fontWeight: 500
  stamp:
    fontFamily: "Geist Mono, ui-monospace, monospace"
    fontWeight: 500
    letterSpacing: "0.12em"
rounded:
  chip: "10dp"
  fab: "20dp"
  tray: "18dp"
  card: "24dp"
  hero: "28dp"
  full: "999dp"
spacing:
  xs: "4dp"
  sm: "8dp"
  md: "12dp"
  lg: "16dp"
  xl: "20dp"
  xxl: "24dp"
components:
  balance-hero:
    backgroundColor: "{colors.halaya}"
    textColor: "{colors.gata}"
    rounded: "{rounded.hero}"
    padding: "12dp 12dp 20dp 20dp"
  review-action:
    backgroundColor: "{colors.halaya}"
    textColor: "{colors.gata}"
    rounded: "{rounded.tray}"
    padding: "12dp 8dp"
  button-primary:
    backgroundColor: "{colors.lilac}"
    textColor: "{colors.halaya-deep}"
    rounded: "{rounded.full}"
    padding: "0 16dp"
  chip-selected:
    backgroundColor: "{colors.halaya}"
    textColor: "{colors.lilac}"
    rounded: "{rounded.chip}"
  transaction-row:
    backgroundColor: "{colors.night}"
    textColor: "{colors.gata}"
    typography: "{typography.title}"
  fab:
    backgroundColor: "{colors.lilac}"
    textColor: "{colors.halaya-deep}"
    rounded: "{rounded.fab}"
---

# Design System: Notifly

<!-- impeccable:design-map -->
Name: Notifly
Colors: primary: ube #7443E6; neutral: night #110D17; error: error #BA1A1A; primary: lilac #CBB6FF; primary: halaya #3A1F66; primary: halaya-deep #26134A; primary: mist #E8DEFF (+10 more in the sidecar)
Fonts: Fraunces (display); Geist (headline, title, body, label); Geist Mono (stamp)
Spacing: xs 4dp, sm 8dp, md 12dp, lg 16dp, xl 20dp, xxl 24dp
Radius: chip 10dp, fab 20dp, tray 18dp, card 24dp, hero 28dp, full 999dp
North Star: "The Checked Receipt"
Rules:
- The Ring-and-Tick Rule. Pending is always an outlined ring in the tertiary role; confirmed is always a filled circle in `accents.confirmed` with a check.
- The One Light Rule. In Ube dark theme, Lilac is the only bright interface accent outside category charts.
- The No-Red-Ink Rule. Income is Lilac (dark) / Ube (light); expense is Gata (dark) / Night (light); both signed with + and −.
- The Roles-Only Rule. All color comes from `MaterialTheme.colorScheme` or `MaterialTheme.accents`.
- The Sixteen Slots Rule. Every palette, Wallpaper included, has 16 category colors per mode in two lightness bands.
- The Tabular Money Rule. Every peso amount uses `tabular()` (`tnum`) so columns line up.
- The Voice-Not-Data Rule. Fraunces never sets numbers, labels, controls, or screen headings.
- The Largest-Region Rule. One task lives in one hinge-free region: the largest one, ties decided top first, then leading.
- (+6 more)
Don't:
- Don't color expenses red or income green; use `accents.income` / `accents.expense`, signed with + and −.
- Don't use hex outside `shared/src/commonMain/kotlin/ph/notifly/ui/theme/Color.kt`, and don't use `Color.Gray` or `Color.White`.
- Don't let a pending item move the headline balance or share its line.
- Don't introduce a second accent hue in Ube; the system has one light.
- Don't use Fraunces for numbers, labels, or buttons.
- Don't wrap an iOS-style control or custom switch/dialog in Material clothing.
Components (31): Buttons, Chips, Bug report, Validation Rule, Read errors, Navigation, Stats, Transactions, Transaction Row (signature), Status Mark (signature), Debts, Card statements, Setup guide, Savings goals, Home-screen widgets, Capture health, Missions and notes, Backup and restore, Year in review, Motion, Copy, Primary Button, Text Button (+8 more in DESIGN.md)
Map: shared/src/commonMain/kotlin/ph/notifly/ui/theme/Color.kt
Map: shared/src/commonMain/kotlin/ph/notifly/ui/theme/CategoryPalette.kt
Map: tools/generate_colors.py
Map: docs/MD3_LIST.md
Map: docs/DUPLICATE_REVIEW.md
Full: .impeccable/design-full.md (read a section when you need its detail)
