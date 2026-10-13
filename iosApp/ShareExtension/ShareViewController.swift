import Shared
import UIKit
import UniformTypeIdentifiers
import Vision

/// Imports one shared image. Text is recognised on the device by Vision; the image stays in
/// memory, and neither it nor its text is written to storage outside the capture log or logged.
final class ShareViewController: UIViewController {
    private var started = false

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        guard !started else { return }
        started = true
        Task { @MainActor in finish(await importImage()) }
    }

    // Kotlin/Native suspend functions must be called from the main thread.
    @MainActor
    private func importImage() async -> String {
        guard IosCapture.shared.sharingAvailable() else {
            return "Sharing isn't set up for this build. Check the App Group in iosApp/README.md."
        }
        let attachments = (extensionContext?.inputItems as? [NSExtensionItem] ?? []).flatMap { $0.attachments ?? [] }
        guard let provider = attachments.first(where: { $0.hasItemConformingToTypeIdentifier(UTType.image.identifier) }) else {
            return "No image to import."
        }
        let found: [RecognizedLine]
        do {
            let data = try await Self.loadImage(provider)
            found = try await Task.detached { try Self.recognize(data) }.value
        } catch {
            return "Couldn't read text from that image."
        }
        do {
            EntryKt.startNotifly()
            // Kotlin objects are not Sendable, so they are built here on the main actor.
            let lines = found.map {
                OcrLine(text: $0.text, left: $0.left, top: $0.top, right: $0.right, bottom: $0.bottom, confidence: $0.confidence)
            }
            return try await IosCapture.shared.captureImage(lines: lines)
        } catch {
            return "Couldn't save that capture. Check device storage."
        }
    }

    private static func loadImage(_ provider: NSItemProvider) async throws -> Data {
        try await withCheckedThrowingContinuation { continuation in
            _ = provider.loadDataRepresentation(forTypeIdentifier: UTType.image.identifier) { data, error in
                if let data { continuation.resume(returning: data) } else {
                    continuation.resume(throwing: error ?? CocoaError(.fileReadUnknown))
                }
            }
        }
    }

    /// Vision boxes are normalised with a bottom-left origin; OcrRows needs top-down integer coordinates.
    private struct RecognizedLine: Sendable {
        let text: String
        let left, top, right, bottom: Int32
        let confidence: Float
    }

    private static func recognize(_ data: Data) throws -> [RecognizedLine] {
        let request = VNRecognizeTextRequest()
        request.recognitionLevel = .accurate
        request.usesLanguageCorrection = false
        try VNImageRequestHandler(data: data).perform([request])
        let scale: CGFloat = 10_000
        return (request.results ?? []).compactMap { observation in
            guard let candidate = observation.topCandidates(1).first else { return nil }
            let box = observation.boundingBox
            return RecognizedLine(
                text: candidate.string,
                left: Int32(box.minX * scale),
                top: Int32((1 - box.maxY) * scale),
                right: Int32(box.maxX * scale),
                bottom: Int32((1 - box.minY) * scale),
                confidence: candidate.confidence
            )
        }
    }

    private func finish(_ message: String) {
        let alert = UIAlertController(title: "Notifly", message: message, preferredStyle: .alert)
        alert.addAction(UIAlertAction(title: "OK", style: .default) { [weak self] _ in
            self?.extensionContext?.completeRequest(returningItems: nil)
        })
        present(alert, animated: true)
    }
}
