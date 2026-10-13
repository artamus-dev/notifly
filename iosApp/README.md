# Notifly for iOS (MVP)

The shared Compose UI, hosted in SwiftUI, plus a Shortcuts action that logs bank
messages. Why it works this way: `docs/adr/0001-ios-capture-via-shortcuts.md`.

## Requirements

- Apple Silicon Mac. The `iosX64` target is off, so Intel simulators are not built.
- Xcode 16+ with an iOS 17+ simulator. Run `xcode-select -p`; it should point
  at Xcode, not the Command Line Tools.
- JDK 17 (`brew install --cask zulu@17`). The build script picks it with
  `/usr/libexec/java_home -v 17` when `JAVA_HOME` is unset.
- Android SDK. Gradle configures the Android target even for iOS builds. Open the
  project once in Android Studio, or set `ANDROID_HOME`, or add
  `sdk.dir=/Users/<you>/Library/Android/sdk` to `local.properties`.
- [XcodeGen](https://github.com/yonaskolb/XcodeGen) (`brew install xcodegen`).

## Run in the simulator

```sh
./gradlew :shared:compileIosMainKotlinMetadata   # optional: catches Kotlin errors fast
cd iosApp
xcodegen                                         # creates Notifly.xcodeproj (gitignored)
open Notifly.xcodeproj
```

In Xcode, choose the **Notifly** scheme and an iPhone simulator, then press Run.
The pre-build phase runs `./gradlew :shared:embedAndSignAppleFrameworkForXcode`,
so the first build takes several minutes.

Rerun `xcodegen` after adding Swift files or editing `project.yml`.

Command-line build, without opening Xcode:

```sh
xcodebuild -project Notifly.xcodeproj -scheme Notifly \
  -destination 'platform=iOS Simulator,name=iPhone 16' build
```

## Run on a device

Under Signing & Capabilities, pick your team. A free Apple ID works for
7-day installs. If `ph.notifly.ios` is taken, change `PRODUCT_BUNDLE_IDENTIFIER`
in `project.yml`. On the iPhone, turn on Developer Mode
(Settings → Privacy & Security).

## Capture a bank SMS

Shortcuts automations need a real device, because the simulator receives no SMS.

1. Shortcuts app → Automation → New → **Message**.
2. Set **Sender** to the bank (or **Message Contains** to a word it always uses). Choose **Run Immediately**.
3. Add the action **Log Transaction from Text** (Notifly). Set **Text** to *Shortcut Input → Content*.

Matched messages appear in Needs review without an account. Pick one there. The
**Email** trigger works the same way with Apple Mail.

To try it in the simulator: open Shortcuts, create a shortcut that runs
**Log Transaction from Text** on a `[TEST]` sample message, and run it.

## Troubleshooting

| Symptom | Fix |
|---|---|
| `No such module 'Shared'` | Build once (the pre-build phase creates the framework), or check that the Gradle step succeeded in the build log. |
| `Unable to locate a Java Runtime` | Install JDK 17 or set `JAVA_HOME`. |
| `SDK location not found` | Set `ANDROID_HOME` or `sdk.dir` (see Requirements). |
| Gradle step fails with sandbox errors | Rerun `xcodegen`; `project.yml` turns off `ENABLE_USER_SCRIPT_SANDBOXING`. |
| Action missing in Shortcuts | Launch the app once after installing so iOS registers its App Shortcuts. |
