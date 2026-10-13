# Notifly for iOS (MVP)

The shared Compose UI, hosted in SwiftUI, plus a Shortcuts action that logs bank
messages and a share extension that reads receipt images. Why it works this way: `docs/adr/0001-ios-capture-via-shortcuts.md`.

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

Under Signing & Capabilities, pick your team for both the **Notifly** and
**NotiflyShare** targets. On the iPhone, turn on Developer Mode
(Settings → Privacy & Security).

Both targets use the App Group `group.ph.notifly`, so the share extension writes
to the same database as the app. If the bundle IDs or the group are taken, change
`PRODUCT_BUNDLE_IDENTIFIER` and the group in `project.yml`, and `APP_GROUP` in
`shared/src/iosMain/kotlin/ph/notifly/data/local/AppStorage.ios.kt`. A free
personal team may not be able to provision App Groups. In that case use the
simulator, or the shortcut below (KI-028).

## Capture a bank SMS

Shortcuts automations need a real device, because the simulator receives no SMS.

1. Shortcuts app → Automation → New → **Message**.
2. Set **Sender** to the bank (or **Message Contains** to a word it always uses). Choose **Run Immediately**.
3. Add the action **Log Transaction from Text** (Notifly). Set **Text** to *Shortcut Input → Content*.

Matched messages appear in Needs review without an account. Pick one there. The
**Email** trigger works the same way with Apple Mail.

To try it in the simulator: open Shortcuts, create a shortcut that runs
**Log Transaction from Text** on a `[TEST]` sample message, and run it.

## Share a receipt image

In Photos (or after taking a screenshot), tap Share → **Notifly**. If it's
missing, look under More. The extension reads the text on the device with
Vision and shows the result: added to Needs review, no transaction found, or
already imported. The image is not saved. If Notifly was already open,
reopen it to see the draft (KI-027).

In the simulator, drag an image into the window to add it to Photos, then share
it from there.

### Without the share extension (stopgap)

This works on any build, including free personal teams, because only the app is used:

1. Shortcuts app → New Shortcut. Name it "Log receipt in Notifly".
2. Open the shortcut's details (ⓘ). Turn on **Show in Share Sheet** and limit
   it to **Images**.
3. Add **Extract Text from Image** with *Shortcut Input*.
4. Add **Log Transaction from Text** (Notifly). Set **Text** to *Text from
   Image*, and **Source** to `Shared image`.

Shared screenshots then show "Log receipt in Notifly" in the share sheet. Live
Text runs on the device. This path uses the notification parser rather than
the receipt row parser, so receipts laid out in columns may be missed.

## Troubleshooting

| Symptom | Fix |
|---|---|
| `No such module 'Shared'` | Build once (the pre-build phase creates the framework), or check that the Gradle step succeeded in the build log. |
| `Unable to locate a Java Runtime` | Install JDK 17 or set `JAVA_HOME`. |
| `SDK location not found` | Set `ANDROID_HOME` or `sdk.dir` (see Requirements). |
| Gradle step fails with sandbox errors | Rerun `xcodegen`; `project.yml` turns off `ENABLE_USER_SCRIPT_SANDBOXING`. |
| Share sheet says sharing isn't set up | The App Group is not provisioned. See Run on a device. |
| Notifly missing from the share sheet | Run the **Notifly** scheme once (it embeds the extension), then check More in the share sheet. |
| Action missing in Shortcuts | Launch the app once after installing so iOS registers its App Shortcuts. |
