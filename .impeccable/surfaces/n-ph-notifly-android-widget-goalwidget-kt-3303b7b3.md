---
version: 1
slug: "n-ph-notifly-android-widget-goalwidget-kt-3303b7b3"
primary_target: "app/src/main/kotlin/ph/notifly/android/widget/GoalWidget.kt"
related_targets: ["shared/src/commonMain/kotlin/ph/notifly/ui/AppBackup.kt", "shared/src/commonMain/kotlin/ph/notifly/ui/GoalsScreen.kt"]
---

# Goal widgets and backup progress
Mode: Operate. Extend the incumbent Android MD3 surfaces; no new visual world.

## Direction contract
THESIS: Glance at one selected savings goal or a compact list of active goals, then tap to open Goals.
OWN-WORLD: Existing Glance primaryContainer/onPrimaryContainer, system widget type, rounded Frame, exact money formatting, and Material progress indicators.
STORY: Pick Savings goal and select a goal, or place Savings goals for the active list. Private mode and App Lock show only the generic Notifly presentation. Backup and restore show the Material 3 Expressive morphing LoadingIndicator while actions are blocked. App and widget goal progress use primary with a contrasting tonal track, rounded ends, 4dp gap and stop marker. Widget tracks match the app's primaryContainer goal hero.
FIRST VIEWPORT: Single goal keeps its name, plan and progress. Multiple goals have a Savings goals heading, then name, percentage, saved/target amount and linear progress per row; widget height controls visible rows. Empty list invites opening Notifly. Both picker previews use synthetic goals.
FORM: Precisely specified local extension, code-led from existing GoalCard and backup controls. No concept seed or replacement identity.
FINISH: unreviewed and undocumented is unfinished; this build ends with the finish review, the verdict, DESIGN.md, and every shipping raster carrying its provenance
