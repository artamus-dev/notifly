# Home-screen widget decisions

Why the six Android widgets look the way they do. The spec itself is in
[DESIGN.md](../../DESIGN.md) under Home-screen widgets; this file keeps the reasons
behind it, from the 2026-11-06 audit of the Glance 1.2.0 implementation.

## Decisions

- **Captures and Bills stay neutral.** Making every widget primaryContainer adds
  sameness and would require replacing primary/tertiary text that measures only about
  4.43:1 on Ube Light primaryContainer. The color distinction is functional.
- **Text on primaryContainer is opaque.** The earlier 72% onPrimaryContainer text
  composites to about 3.77:1 on Evergreen Light, 3.85:1 on Slate Light and 3.80:1 on
  Clay Light, below the 4.5:1 target, and it dimmed Budget centavos. Tests inspect the
  emitted TextView colors, because checking theme primitives alone misses caller opacity.
- **Provider minimums stay at 40dp.** They represent launcher-cell placement, not a
  guaranteed 64dp viewport. Layouts add a 64dp responsive bucket and drop second lines
  and bars below it, in private mode too. A budget overrun keeps its negative sign when
  there is no room for the "over" label.
- **The whole frame opens the section.** It replaces a 32dp header target. Rows keep
  their own routes and larger targets, and stack money at narrow widths or large text
  so a trailing amount cannot take the whole name slot.
- **Goal covers and row counts are preserved.** A 40dp single-line goal strip uses a
  24dp cover to fit its height; richer layouts keep 40/56/64dp covers. Never load a
  cover while private. The narrow-name fallback applies only when there is no cover.
- **One headline per widget.** Expanded Goals leads with its percentage, Budget with
  its remaining amount. Budget's title appears only from 170dp; 110dp keeps the period label.
- **Native progress for Budget and Missions.** The goal bitmap bar calculates geometry
  from a Glance size bucket; spreading it to other widgets could stretch caps and stops
  between bucket widths.
- **Budget overruns use tertiary plus "over"**, following DESIGN.md, not an error tint.
  Bills keep the overdue error role and explicit due words.
- **Insets follow density** instead of one padding value: 16dp horizontal; compact
  strips 4–8dp vertical; dense list frames 12dp top and 4dp bottom; summary and goal
  cards 16dp. Standard titles use 16sp Medium.
- **Rows have minimum heights, not fixed ones.** Zero-width spacers preserve the
  original targets while text can grow the row; the compact spending row keeps a 48dp
  minimum including its padding and progress.

## Previews and tests

Picker art is generated from native RemoteViews captures, not browser mockups.
[widget-previews.json](widget-previews.json) records image hashes, source hashes, API,
density, font scale and fixture provenance. The capture harness applies RemoteViews
through `AppWidgetHostView`, keeps the composition alive and checks adapter data before
drawing: a detached one-shot RemoteViews silently omitted every list row.

`GoalWidgetPreviewTest` captures all six widgets at narrow, compact, phone and tablet
bounds in both themes at 1.0 and 1.3 font scale, plus 40/64dp strips where supported.

## Not verified

- The 200% text-scale run (`GoalWidgetPreviewTest.captureDoubleFontRows`) has not been
  run on a device.
- Launcher resize gestures, older Android versions and TalkBack.
