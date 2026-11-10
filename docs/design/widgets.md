# Home-screen widget audit and polish

Scope: all six Android home-screen widgets. Reviewed with Impeccable and Opus 5.5 at high effort on 2026-11-06. This is refinement of the existing Android Glance 1.2.0 implementation.

## Reviewed direction

The family and size mockups were reviewed from their T3 attachments after the ignored temporary copies disappeared. Opus's verdict was **implement with corrections**. The audit file itself was unavailable to Opus; this document records the source findings and final decisions rather than claiming it reviewed a report it could not read.

| Widget | Retained identity and behavior | Polish |
|---|---|---|
| Today's captures | Neutral inbox, signed amounts, pending ring/check, review routing, five-entry cap | Full-frame section action; larger row targets; stacked amounts at narrow widths/large text |
| Upcoming bills | Neutral inbox, due words, card “owed” semantics, item routes | Single-line 40dp layout; richer 64dp bucket; stacked amounts; “owed” joins the supporting line |
| Remaining budget | Tonal container, exact confirmed remaining balance, separate pending line | Opaque cents/meta; signed 40dp amount; 64dp progress layout; title/details at 170dp+ |
| Savings goal | Tonal container, selected goal, cover, percentage-led expanded layout | Opaque plan text; one-line 40dp layout; 64dp layout; consistent header weight |
| Savings goals | Tonal container, active goals, font-aware row count of 1/3/5 at normal 110/220/330dp | Opaque supporting amounts; 16sp title; preserve density rather than copying the mockup's reduced counts |
| Missions | Tonal container, native checkboxes and spending progress | Opaque metadata; full-frame action; larger targets; explicit “Done”; static picker preview |

## Findings and resolutions

1. **P1: Supporting text contrast and dim cents.** The previous 72% onPrimaryContainer text composites to approximately 3.77:1 Evergreen Light, 3.85:1 Slate Light and 3.80:1 Clay Light. It fails the normal-text 4.5:1 target and dims Budget centavos. Use opaque onPrimaryContainer for metadata and all monetary digits. Unit verification must inspect emitted TextView colors, since testing theme primitives alone would miss caller opacity.
2. **P2: Short-widget content overflow.** Legacy provider minima represent launcher-cell placement, not a guaranteed 64dp viewport. Keep 40dp XML minima; add 64dp responsive buckets and remove second lines/bars below that threshold. Private mode needs the same short-height treatment. A budget overrun retains its negative sign when there is no room for the “over” label.
3. **P2: Tappable headers and crowded rows.** The former 32dp header action is replaced by a section action on the whole frame. Rows retain independent routes and larger targets. Narrow and large-text rows stack money so a trailing amount cannot consume the entire name slot. Wide Captures retain source app and time. Long strings still need native ellipsis and layout checks.
4. **P2: Picker coverage.** Refresh all affected static previews from synthetic native RemoteViews, and register a static Missions preview. Keep generated previews for Android 15+.
5. **P3: Header and spacing drift.** Retain density-appropriate insets instead of imposing one padding value everywhere: 16dp horizontal; compact strips 4–8dp vertical; dense list frames 12dp top/4dp bottom; summary/goal cards 16dp. Standard titles use 16sp Medium.

## Decisions following review

- Keep Captures and Bills neutral. Making every widget primaryContainer adds sameness and would require replacing primary/tertiary text that measures only about 4.43:1 on Ube Light primaryContainer. The color distinction is functional rather than a defect.
- Preserve goal covers and source row counts. A 40dp single-line goal strip uses a 24dp cover to fit its actual height; richer layouts retain 40/56/64dp covers. Never load a cover while private.
- Keep a single percentage headline for expanded Goals. Budget's remaining amount is its headline. Its visible title belongs only at 170dp+; 110dp keeps the period label.
- Keep native Budget/Planner progress. The goal bitmap bar calculates geometry from a Glance size bucket; spreading it to other widgets could stretch caps/stops between bucket widths. No new drawing helper or dependency is needed for this polish.
- Follow the existing DESIGN.md budget attention convention (tertiary plus “over”) instead of the review's suggested error tint. Bills retain the existing overdue error role and explicit due words.
- Preserve serif italic empty states, “set aside,” exact minor-unit calculations, review exclusion, private Home routing, removed-goal and removed-pay-schedule recovery, all-checked state, and “+N more” in compact Bills.

## Verification

The existing goal row-count, cover and privacy tests are retained. Added coverage checks actual RemoteViews text colors across four static palettes in Light/Dark, 40/64/110dp Budget/private layouts at 1.0/1.3 text scale, and setup/removed-schedule recovery. The native preview harness now captures all six widgets at narrow, compact, phone and tablet content bounds, with both themes and font scales, plus 40/64dp strips where supported. These are real RemoteViews inflated on Android, not browser mockups; they do not by themselves prove launcher resize gestures or TalkBack behavior.

Native verification produced 116 synthetic captures on the owned Android 17 emulator: Light/Dark, 1.0/1.3 font scale, narrow/compact/phone/tablet widget bounds, and 40/64dp strips where supported. The first pass caught a squeezed Captures heading and cropped Budget cents; the correction fits exact monetary text (minimum 12sp, then an Open app fallback), simplifies the narrow pending line, and wraps narrow Goal names rather than truncating a plan amount. Wide Captures retain app/time even when money stacks. Compact spending missions keep a 48dp row with their figure and bar.

The native capture harness now applies RemoteViews through AppWidgetHostView, keeps the composition alive, yields while adapters load, and checks adapter data before drawing. Drawing a detached one-shot RemoteViews had silently omitted every list row. Picker art is regenerated from the verified native captures; [widget-previews.json](widget-previews.json) records image hashes, source hashes, API, density, font scale and fixture provenance.

The subsequent full review replaced fixed Captures/Bills row heights and the compact spending mission height with minimums: zero-width spacers preserve the original targets while native text can increase row height. The same pattern lets their headers grow. The compact spending row keeps a 48dp minimum, including its padding and progress. `GoalWidgetPreviewTest.captureDoubleFontRows` covers those three widget families at 200% text scale and checks line/ancestor clipping below the scroll viewport; the viewport may intentionally show a partial item. The recorded picker images retain their original capture provenance. The new 200% device run is pending because both designated agent AVDs were occupied during this follow-up.

Final validation after resource regeneration: 48 app unit tests pass; 717 shared unit tests pass with three existing skipped; both Android lint tasks, debug APK/test APK assembly, the money guard and 125 Python tooling tests pass. Native capture instrumentation passes with all 116 expected images. Launcher resize gestures, older-device rendering and TalkBack have not been exercised; the captures verify native widget content at the specified bounds. KI-021 (system fonts/pre-31 corners) and KI-022 (card current balance as owed) remain accepted. Database, notification capture, sync and financial calculations are unchanged.

## PR follow-up

The final OCR delegate review found a 160dp cover boundary: the narrow-name fallback also ran when a cover was available. The fallback now applies only without a cover. The goal layout regression test includes 160dp with/without a cover and the 64dp strip, asserting actual bitmap-cover visibility. Existing picker captures are unaffected; provenance retains their original source hashes and records this later correction.
