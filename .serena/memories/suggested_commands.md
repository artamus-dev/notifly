# Commands

Windows host. Both PowerShell and a Git Bash-style shell are available. Confirm
the current worktree and run commands from its repository root.

## Gradle

The wrapper **is committed** (`gradlew`, `gradlew.bat`,
`gradle/wrapper/gradle-wrapper.jar` are tracked). Use it rather than running
`gradle wrapper`. Check `./gradlew --version` for the current version.

- `./gradlew help` — cheapest check that the version catalog resolves.
- `./gradlew :shared:testDebugUnitTest :app:testDebugUnitTest` — Android unit tests,
  including parser regressions. `allTests` includes iOS and needs macOS.
- `./gradlew :app:assembleDebug` — debug APK.
- `./gradlew :app:lintDebug` — Android lint.
- On Windows CMD/PowerShell use `.\gradlew.bat`; in Git Bash `./gradlew` works.

## JDK

The project uses JDK 17 toolchains. Inspect `JAVA_HOME` and the current shell's
Java availability if the wrapper cannot start; do not rely on a machine-specific
JBR path recorded by a previous session.

## Shell notes

- Repo has LF in the index, CRLF in the working tree; `git diff` prints
  "LF will be replaced by CRLF" warnings. Harmless, not a change to fix.
- `docs/brand/*.html` are opened in a browser, not served.
