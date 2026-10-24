# Tech stack

- Kotlin Multiplatform, Compose Multiplatform. Targets: `androidTarget`,
  `iosArm64`, `iosSimulatorArm64` (`iosX64()` is commented out in
  `shared/build.gradle.kts`, together with its `kspIosX64` Room entry — keep
  those two in sync if re-enabling).
- Committed Gradle wrapper, Kotlin DSL, version catalog `gradle/libs.versions.toml`.
- JVM target 17 for both modules (`jvmToolchain(17)` in `app`).
  SDK levels come from `gradle/libs.versions.toml`; use the configured SDK.
- DI: Koin (`koin-core`, `koin-compose-viewmodel`, `koin-android`).
- Persistence: Room KMP + `androidx.sqlite:sqlite-bundled`,
  KSP per-target, schemas exported to `shared/schemas/`. DataStore Preferences
  for settings (theme palette, retention switch). Android encrypts both:
  SQLCipher (`net.zetetic:sqlcipher-android`) for the database, Keystore-wrapped
  keys for preferences (`androidMain` `data/local/StorageEncryption.kt`).
- Android-only: Tesseract4Android (on-device OCR for shared images), Sentry
  (opt-in crash reporting and usage statistics).
- Async/time: kotlinx-coroutines, kotlinx-datetime (`Instant`, `Clock.System`).
- Tests: `kotlin("test")` + `kotlinx-coroutines-test` in `commonTest`.
- Namespaces: app `ph.notifly.android`, shared `ph.notifly.shared`;
  package root `ph.notifly`.

## Dependency configuration

The catalog and wrapper are established build inputs. Diagnose actual
resolution failures before changing working versions. Do not regenerate the
wrapper or downgrade dependencies as a first-run setup step.

`gradle.properties` turns on configuration cache, parallel, and build cache, and
sets `android.builtInKotlin=false` / `android.newDsl=false`; a version bump of
AGP/Kotlin can break those flags.
