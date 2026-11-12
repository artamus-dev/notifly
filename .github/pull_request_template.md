<!--
Title: conventional commit with the GitHub issue last, never in the scope, e.g. `feat: … (#123)`, `fix(parser): … (#124)`.
pr-labeler.yml labels from the prefix and adds a `size/*` label from lines changed (XS <10, S <50, M <250, L <1000, else XL); add `!` (e.g. `feat!:`) for breaking changes.
Delete any section or checklist line that does not apply.
-->

## Summary

-

Ticket: <!-- #123 or its GitHub issue URL -->

Closes #

## Testing

<!-- Implementation and verification are separate: list what you ran, and what you did not. -->

- Ran:
- Added/updated tests:
- Not run:

Device (emulator/API, light + dark, demo mode):

<!-- Screenshots or recordings: attach here. No real notification text, amounts, or account data. -->

## Checklist

- [ ] No notification text or OCR'd image text is logged, persisted outside Room, or sent over the network.
- [ ] Parsed transactions still default to `NEEDS_REVIEW`; pending amounts do not move the headline balance.
- [ ] Money stays `Long` minor units; no `Double`/`Float`.
- [ ] No `android.*` types outside `androidMain`.
- [ ] Colours come from `MaterialTheme.colorScheme` / `MaterialTheme.accents`; icons are Material Symbols.
- [ ] Room schema change has a migration and an exported schema.
- [ ] `KNOWN_ISSUES.md` updated (new entry, or moved to **Resolved** with release version).
- [ ] Docs updated (`DESIGN.md`, `docs/`, `CLAUDE.md`) where behaviour or rules changed.

## Risks and follow-ups

<!-- Known limitations, unverified behaviour, rollout notes. -->
