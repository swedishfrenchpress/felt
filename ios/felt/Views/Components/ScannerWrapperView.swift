import SwiftUI
import AVFoundation
import os

@MainActor
final class ScannerViewModel: ObservableObject {
    struct CompletedScan: Equatable, Sendable {
        let id = UUID()
        let content: String
    }

    @Published var isScanning = true
    @Published var errorMessage: String?
    /// Severity of `errorMessage`. Caution, not error: a QR that isn't what
    /// we wanted didn't break anything.
    @Published var noticeSeverity: ErrorSeverity = .caution
    @Published private(set) var completedScan: CompletedScan?

    /// Dedicated serial background queue for `AVCaptureMetadataOutput`
    /// callbacks, so they never run on Main.
    nonisolated let metadataQueue = DispatchQueue(
        label: "com.swedishfrenchpress.felt.qr-scanner-metadata",
        qos: .userInitiated
    )

    private var scanGeneration: UInt64 = 0
    private var scheduledTask: Task<Void, Never>?

    func reset() {
        scheduledTask?.cancel()
        scheduledTask = nil
        scanGeneration &+= 1
        isScanning = true
        errorMessage = nil
        noticeSeverity = .caution
        completedScan = nil
    }

    func disarm() {
        scheduledTask?.cancel()
        scheduledTask = nil
        scanGeneration &+= 1
        isScanning = false
    }

    func scheduleReset(after duration: Duration) {
        scheduledTask?.cancel()
        scheduledTask = Task { [weak self] in
            try? await Task.sleep(for: duration)
            guard !Task.isCancelled else { return }
            self?.reset()
        }
    }

    func cancelScheduledTasks() {
        scheduledTask?.cancel()
        scheduledTask = nil
    }

    /// Invoked on `metadataQueue` by `AVCaptureMetadataOutput`; hands the
    /// payload to Main, where a read that arrives after the scanner was
    /// disarmed or re-armed is dropped.
    nonisolated func handleMetadataCode(_ code: String) {
        let content = code.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !content.isEmpty else { return }
        DispatchQueue.main.async { [weak self] in
            MainActor.assumeIsolated {
                guard let self, self.isScanning, self.completedScan == nil else { return }
                self.completedScan = CompletedScan(content: content)
            }
        }
    }
}

enum CameraAuthorizationState: Equatable, Sendable {
    case checking
    case requesting
    case authorized
    case denied
    case restricted

    static func from(
        authorizationStatus: AVAuthorizationStatus,
        usesTestCamera: Bool = false
    ) -> CameraAuthorizationState {
        if usesTestCamera {
            return .authorized
        }
        switch authorizationStatus {
        case .authorized:
            return .authorized
        case .notDetermined:
            return .checking
        case .denied:
            return .denied
        case .restricted:
            return .restricted
        @unknown default:
            return .restricted
        }
    }
}

struct LegacyQRScannerView: UIViewControllerRepresentable {
    var metadataQueue: DispatchQueue
    var onResult: @Sendable (String) -> Void
    var onFailure: @MainActor (String) -> Void
    /// Fires every time the camera surface (re)appears — including the cases
    /// SwiftUI can't see: cancelled interactive dismissals and stacked covers
    /// closing. Callers use it to re-arm scan intake.
    var onAppear: @MainActor () -> Void

    func makeUIViewController(context: Context) -> QRScannerViewController {
        let controller = QRScannerViewController(metadataQueue: metadataQueue)
        controller.delegate = context.coordinator
        return controller
    }

    func updateUIViewController(_ uiViewController: QRScannerViewController, context: Context) {
        context.coordinator.update(
            onResult: onResult,
            onFailure: onFailure,
            onAppear: onAppear
        )
    }

    func makeCoordinator() -> Coordinator {
        Coordinator(onResult: onResult, onFailure: onFailure, onAppear: onAppear)
    }

    private struct MetadataHandlerBox: Sendable {
        var handler: @Sendable (String) -> Void
    }

    final class Coordinator: NSObject, QRScannerViewControllerDelegate, @unchecked Sendable {
        private let onResultLock: OSAllocatedUnfairLock<MetadataHandlerBox>
        @MainActor private var onFailure: (String) -> Void
        @MainActor private var onAppear: () -> Void

        @MainActor
        init(
            onResult: @escaping @Sendable (String) -> Void,
            onFailure: @escaping @MainActor (String) -> Void,
            onAppear: @escaping @MainActor () -> Void
        ) {
            self.onResultLock = OSAllocatedUnfairLock(initialState: MetadataHandlerBox(handler: onResult))
            self.onFailure = onFailure
            self.onAppear = onAppear
        }

        @MainActor
        func update(
            onResult: @escaping @Sendable (String) -> Void,
            onFailure: @escaping @MainActor (String) -> Void,
            onAppear: @escaping @MainActor () -> Void
        ) {
            onResultLock.withLock { $0.handler = onResult }
            self.onFailure = onFailure
            self.onAppear = onAppear
        }

        nonisolated func didFound(code: String) {
            let handler = onResultLock.withLock { $0.handler }
            handler(code)
        }

        @MainActor func didFail(error: String) {
            onFailure(error)
        }

        @MainActor func scannerDidAppear() {
            onAppear()
        }
    }
}

protocol QRScannerViewControllerDelegate: AnyObject, Sendable {
    nonisolated func didFound(code: String)
    @MainActor func didFail(error: String)
    @MainActor func scannerDidAppear()
}

private struct WeakScannerDelegateBox: @unchecked Sendable {
    weak var value: (any QRScannerViewControllerDelegate)?
}

private struct FrameBoundsHandlerBox: Sendable {
    var handler: (@MainActor @Sendable (CGRect?) -> Void)?
}

/// Owns `AVCaptureSession` configuration and start/stop lifecycle off the main
/// thread. All capture-session mutations execute serially on `sessionQueue`,
/// while `AVCaptureMetadataOutput` delivers callbacks on `metadataQueue`.
private final class CaptureSessionController: NSObject, AVCaptureMetadataOutputObjectsDelegate, @unchecked Sendable {
    let captureSession = AVCaptureSession()
    private let sessionQueue = DispatchQueue(label: "com.swedishfrenchpress.felt.qr-scanner-session", qos: .userInitiated)
    private let metadataQueue: DispatchQueue
    private let desiredRunning = OSAllocatedUnfairLock(initialState: false)
    private let onFrameBoundsLock = OSAllocatedUnfairLock(initialState: FrameBoundsHandlerBox(handler: nil))
    private let onMetadata: @Sendable (String) -> Void

    // Accessed exclusively on `sessionQueue`.
    private var isConfigured = false

    // Accessed exclusively on `metadataQueue`.
    private var hasVisibleFrame = false

    init(
        metadataQueue: DispatchQueue,
        onMetadata: @escaping @Sendable (String) -> Void
    ) {
        self.metadataQueue = metadataQueue
        self.onMetadata = onMetadata
        super.init()
    }

    func configure(
        onConfigured: @escaping @MainActor @Sendable () -> Void,
        onFrameBounds: @escaping @MainActor @Sendable (CGRect?) -> Void,
        onFailure: @escaping @MainActor @Sendable (String) -> Void
    ) {
        onFrameBoundsLock.withLock { $0.handler = onFrameBounds }

        sessionQueue.async { [weak self] in
            guard let self, !isConfigured else { return }

            captureSession.beginConfiguration()
            let failureMessage = configureInputsAndOutputs()
            captureSession.commitConfiguration()

            if let failureMessage {
                DispatchQueue.main.async {
                    MainActor.assumeIsolated {
                        onFailure(failureMessage)
                    }
                }
                return
            }

            isConfigured = true
            DispatchQueue.main.async {
                MainActor.assumeIsolated {
                    onConfigured()
                }
            }
        }
    }

    func setRunning(_ shouldRun: Bool) {
        desiredRunning.withLock { $0 = shouldRun }
        if shouldRun {
            sessionQueue.async { [weak self] in
                guard let self,
                      isConfigured,
                      desiredRunning.withLock({ $0 }),
                      !captureSession.isRunning else { return }
                captureSession.startRunning()
            }
        } else {
            sessionQueue.async { [self] in
                guard isConfigured,
                      !desiredRunning.withLock({ $0 }),
                      captureSession.isRunning else { return }
                captureSession.stopRunning()
            }
        }
    }

    /// Runs exclusively on `sessionQueue` inside `beginConfiguration()` / `commitConfiguration()`.
    private func configureInputsAndOutputs() -> String? {
        guard let videoCaptureDevice = AVCaptureDevice.default(for: .video) else {
            return "Your device doesn't support video capture."
        }

        let videoInput: AVCaptureDeviceInput
        do {
            videoInput = try AVCaptureDeviceInput(device: videoCaptureDevice)
        } catch {
            return error.localizedDescription
        }

        guard captureSession.canAddInput(videoInput) else {
            return "Could not add video input."
        }
        captureSession.addInput(videoInput)

        let metadataOutput = AVCaptureMetadataOutput()
        guard captureSession.canAddOutput(metadataOutput) else {
            return "Could not add metadata output."
        }
        captureSession.addOutput(metadataOutput)
        metadataOutput.setMetadataObjectsDelegate(self, queue: metadataQueue)

        guard metadataOutput.availableMetadataObjectTypes.contains(.qr) else {
            return "Your device doesn't support QR code scanning."
        }
        metadataOutput.metadataObjectTypes = [.qr]
        return nil
    }

    func metadataOutput(
        _ output: AVCaptureMetadataOutput,
        didOutput metadataObjects: [AVMetadataObject],
        from connection: AVCaptureConnection
    ) {
        if let readableObject = metadataObjects.first as? AVMetadataMachineReadableCodeObject,
           let stringValue = readableObject.stringValue {
            hasVisibleFrame = true
            let normalizedBounds = readableObject.bounds
            if let onFrameBounds = onFrameBoundsLock.withLock({ $0.handler }) {
                DispatchQueue.main.async {
                    MainActor.assumeIsolated {
                        onFrameBounds(normalizedBounds)
                    }
                }
            }
            onMetadata(stringValue)
        } else if hasVisibleFrame {
            hasVisibleFrame = false
            if let onFrameBounds = onFrameBoundsLock.withLock({ $0.handler }) {
                DispatchQueue.main.async {
                    MainActor.assumeIsolated {
                        onFrameBounds(nil)
                    }
                }
            }
        }
    }
}

class QRScannerViewController: UIViewController {
    weak var delegate: (any QRScannerViewControllerDelegate)? {
        didSet {
            let current = delegate
            metadataDelegate.withLock { $0.value = current }
        }
    }
    var previewLayer: AVCaptureVideoPreviewLayer!
    var qrCodeFrameView: UIView?

    private let metadataDelegate: OSAllocatedUnfairLock<WeakScannerDelegateBox>
    private nonisolated let sessionController: CaptureSessionController

    init(metadataQueue: DispatchQueue) {
        let delegateBox = OSAllocatedUnfairLock(initialState: WeakScannerDelegateBox())
        self.metadataDelegate = delegateBox
        self.sessionController = CaptureSessionController(
            metadataQueue: metadataQueue,
            onMetadata: { code in
                delegateBox.withLock { $0.value }?.didFound(code: code)
            }
        )
        super.init(nibName: nil, bundle: nil)
    }

    @available(*, unavailable)
    required init?(coder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    deinit {
        sessionController.setRunning(false)
    }

    override func viewDidLoad() {
        super.viewDidLoad()

        view.backgroundColor = UIColor.black

        // Attach the preview layer on Main immediately; session input/output
        // configuration runs asynchronously on `sessionQueue`.
        previewLayer = AVCaptureVideoPreviewLayer(session: sessionController.captureSession)
        previewLayer.frame = view.layer.bounds
        previewLayer.videoGravity = .resizeAspectFill
        view.layer.addSublayer(previewLayer)

        // Initialize QR Code Frame View
        let frameView = UIView()
        frameView.layer.borderColor = UIColor.tintColor.cgColor
        frameView.layer.borderWidth = 2
        view.addSubview(frameView)
        view.bringSubviewToFront(frameView)
        qrCodeFrameView = frameView

        sessionController.configure(
            onConfigured: { [weak self] in
                self?.updatePreviewOrientation()
            },
            onFrameBounds: { [weak self] normalizedBounds in
                self?.updateQRCodeFrame(normalizedBounds: normalizedBounds)
            },
            onFailure: { [weak self] error in
                self?.delegate?.didFail(error: error)
            }
        )
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        if let previewLayer = previewLayer {
            previewLayer.frame = view.layer.bounds
        }
        updatePreviewOrientation()
    }

    override func viewWillAppear(_ animated: Bool) {
        super.viewWillAppear(animated)

        // Re-arm intake on every (re)appearance: a consumed scan sets
        // `isScanning = false`, and appearances that don't rebuild the view
        // (cancelled interactive dismissal, a stacked cover closing, a reused
        // sheet) would otherwise leave a live camera that silently drops scans.
        delegate?.scannerDidAppear()

        // A cancelled interactive sheet dismissal fires viewWillDisappear (which
        // stops the session) and then viewWillAppear without reloading the view,
        // so the session must be restarted here or the preview stays frozen.
        sessionController.setRunning(true)
    }

    override func viewWillDisappear(_ animated: Bool) {
        super.viewWillDisappear(animated)

        sessionController.setRunning(false)
    }

    private func updatePreviewOrientation() {
        guard let connection = previewLayer?.connection else { return }
        let angle: CGFloat = switch view.window?.windowScene?.interfaceOrientation {
        case .landscapeLeft: 180
        case .landscapeRight: 0
        case .portraitUpsideDown: 270
        default: 90
        }
        if connection.isVideoRotationAngleSupported(angle) {
            connection.videoRotationAngle = angle
        }
    }

    private func updateQRCodeFrame(normalizedBounds: CGRect?) {
        guard let normalizedBounds else {
            qrCodeFrameView?.frame = .zero
            return
        }
        if let converted = previewLayer?.layerRectConverted(fromMetadataOutputRect: normalizedBounds) {
            qrCodeFrameView?.frame = converted
        }
    }

    override var prefersStatusBarHidden: Bool {
        return true
    }

    override var supportedInterfaceOrientations: UIInterfaceOrientationMask {
        return .portrait
    }
}
