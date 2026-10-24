# Ponytail debt ledger

Scanned `master` at `9883866` on 2026-10-24. Regenerate with `/ponytail:ponytail-debt`.

## app/src/main/kotlin/ph/notifly/android/

- `MainActivity.kt:210`: after a process relaunch, the launch splash releases on a fixed 1-second delay. **Ceiling:** if a real system splash outlasts it, the mark starts tracing underneath that splash. **Upgrade:** release on a real splash-exit signal if one becomes available for relaunches.

## shared/src/androidMain/kotlin/ph/notifly/data/share/

- `TextRecognizer.kt:115`: the bundled OCR model is re-copied only when its size differs. **Ceiling:** a model update with the same byte size is not picked up. **Upgrade:** compare hashes if a same-size model update ever ships.

## shared/src/commonMain/kotlin/ph/notifly/data/local/

- `CaptureReceiptEntity.kt:7`: receipt hashes have no retention limit. **Ceiling:** they stay until app data is cleared. **Upgrade:** revisit retention if measured volume requires it.
- `TransactionDao.kt:37`: import dedupe loads the whole ledger into memory. **Ceiling:** cost grows with ledger size. **Upgrade:** store import fingerprints if large ledgers make this costly.

## shared/src/commonMain/kotlin/ph/notifly/ui/

- `InsightsScreen.kt:810`: category colours are assigned greedily per name. **Ceiling:** a window with more categories than the 16 generated hues reuses colours. **Upgrade:** expand the generator palette if that matters.
- `InsightsScreen.kt:819`: Sankey income buckets skip the first and last palette slots. **Ceiling:** small income partitions reuse colours when more than `paletteSize - 2` buckets are visible. **Upgrade:** expand the generator palette if that matters.

## tools/

- `generate_loading_indicator.py:35`: the loading indicator morphs between only two shapes, back and forth. **Ceiling:** AnimatedVectorDrawable rejects path-type keyframes and AnimatorSet can't repeat. **Upgrade:** chain more shapes with exact `androidx.graphics.shapes` cubics if a longer sequence is wanted.

7 markers, 0 with no trigger.
