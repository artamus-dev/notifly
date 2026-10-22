# Ponytail debt ledger

Scanned `master` at `f2d5de9` on 2026-10-18. Regenerate with `/ponytail:ponytail-debt`.

## app/src/main/kotlin/ph/notifly/android/

- `MainActivity.kt:72`: only the framework BiometricPrompt is used. **Ceiling:** biometric unlock needs API 30 for `BIOMETRIC_STRONG`, so devices on API 26–29 get PIN only. **Upgrade:** switch to `androidx.biometric` if older devices matter.
- `NotiflyApplication.kt:54`: the daily job uses JobScheduler. **Ceiling:** it can't run at a fixed hour. **Upgrade:** switch to an inexact AlarmManager alarm at 9am if users want a fixed time.

## shared/src/commonMain/kotlin/ph/notifly/data/local/

- `CaptureReceiptEntity.kt:7`: receipt hashes have no retention limit. **Ceiling:** they stay until app data is cleared. **Upgrade:** revisit retention if measured volume requires it.
- `TransactionDao.kt:37`: import dedupe loads the whole ledger into memory. **Ceiling:** cost grows with ledger size. **Upgrade:** store import fingerprints if large ledgers make this costly.

## shared/src/commonMain/kotlin/ph/notifly/ui/

- `InsightsScreen.kt:605`: category colours are assigned greedily per name. **Ceiling:** a window with more categories than colours reuses colours. **Upgrade:** expand the generator palette if that matters.

## tools/

- `generate_loading_indicator.py:35`: the loading indicator morphs between only two shapes, back and forth. **Ceiling:** AnimatedVectorDrawable rejects path-type keyframes and AnimatorSet can't repeat. **Upgrade:** chain more shapes with exact `androidx.graphics.shapes` cubics if a longer sequence is wanted.

6 markers, 0 with no trigger.
