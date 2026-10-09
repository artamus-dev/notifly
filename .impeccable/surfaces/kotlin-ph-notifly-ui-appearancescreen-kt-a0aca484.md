---
version: 1
slug: "kotlin-ph-notifly-ui-appearancescreen-kt-a0aca484"
primary_target: "shared/src/commonMain/kotlin/ph/notifly/ui/AppearanceScreen.kt"
related_targets: ["shared/src/commonMain/kotlin/ph/notifly/ui/Screens.kt","shared/src/commonMain/kotlin/ph/notifly/ui/NotiflyApp.kt"]
---

# Look & feel

Scope: Settings appearance page. Mode: Operate.
Audience/task: choose a palette and theme mode with immediate visual feedback.
Constraints: existing Ube world, existing persistence, Android12+ Wallpaper fallback;
preview is synthetic and never reads ledger data. System Back returns to Settings.

## Direction contract

THESIS: Make appearance tangible through a live Notifly preview, then direct palette selection.
OWN-WORLD: Material3 surfaces, Geist typography, theme role colours, rounded cards and ring/check semantics.
STORY: Open Look & feel, inspect sample data, choose a palette or mode, see changes immediately, return to Settings.
FIRST VIEWPORT: Top app bar with Back; full-width sample transaction card; horizontal quarter-circle palette swatches with named selectable options and a check; supporting palette hint; System/Light/Dark controls below.
FORM: User-pinned Seal video structure, translated into Notifly; no concept seed for this precisely specified request. Code-led, no generated comp. Selected palette remains visible and labels respect font scale; expanded screens use the existing Settings detail pane.
FINISH: unreviewed and undocumented is unfinished; this build ends with the finish review, the verdict, DESIGN.md, and every shipping raster carrying its provenance

Unresolved: real hardware and older Android verification are unavailable in this session.
