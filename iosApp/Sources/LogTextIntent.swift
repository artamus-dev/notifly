import AppIntents
import Shared

/// Called by a Shortcuts automation (Message or Email trigger). Runs without opening the app.
/// The text stays on the device and is never logged.
struct LogTextIntent: AppIntent {
    static let title: LocalizedStringResource = "Log Transaction from Text"
    static let description = IntentDescription("Reads a bank message on this device and adds the transaction to Needs review.")
    static let openAppWhenRun = false

    @Parameter(title: "Text")
    var text: String

    @Parameter(title: "Source", default: "Messages")
    var source: String

    // Kotlin/Native suspend functions must be called from the main thread; Room moves the I/O off it.
    @MainActor
    func perform() async throws -> some IntentResult & ProvidesDialog {
        EntryKt.startNotifly()
        let drafted = try await ShortcutCapture.shared.capture(source: source, text: text)
        return .result(dialog: drafted.boolValue ? "Added to Needs review." : "No transaction found.")
    }
}

struct NotiflyShortcuts: AppShortcutsProvider {
    static var appShortcuts: [AppShortcut] {
        AppShortcut(
            intent: LogTextIntent(),
            phrases: ["Log text in \(.applicationName)"],
            shortTitle: "Log from Text",
            systemImageName: "tray.and.arrow.down"
        )
    }
}
