import SwiftUI
import UIKit

#if DEBUG
/// Which made-up data the catalogue's pages (and the app under
/// `UITEST_SAMPLE_ACTIVITY`) show: the kind data the screens were built
/// against, or data chosen to break them.
///
///     CATALOG_DATA=demo|worst|empty|one|many
///
/// `worst` is the largest and most awkward values a real wallet can hold;
/// `empty` drops every optional value (no address, no fee, no blocks, no
/// rows); `one` is a single satoshi, a single block, a single row; `many` is
/// fifteen hundred rows, a payment buried under a million blocks, one stuck
/// for days. A page with nothing to drop or nothing to grow shows Demo.
///
/// The picker pinned at the bottom of the screen flips it while looking; the
/// choice is kept for the next launch unless the launch names one. Debug
/// builds only.
enum CatalogData: String, CaseIterable, Identifiable {
    case demo, worst, empty, one, many

    var id: Self { self }

    var label: String {
        switch self {
        case .demo: "Demo"
        case .worst: "Worst case"
        case .empty: "Empty"
        case .one: "One"
        case .many: "Many"
        }
    }

    /// The same data as a whole wallet's balance and history.
    var sample: IntegrationTestConfig.SampleActivity {
        switch self {
        case .demo: .demo
        case .worst: .worst
        case .empty: .empty
        case .one: .one
        case .many: .huge
        }
    }

    init?(launchValue: String) {
        switch launchValue.lowercased() {
        case "1", "demo": self = .demo
        case "huge", "many": self = .many
        default:
            guard let data = CatalogData(rawValue: launchValue.lowercased()) else { return nil }
            self = data
        }
    }
}

@MainActor
final class CatalogDataStore: ObservableObject {
    static let shared = CatalogDataStore()
    private static let defaultsKey = "catalogData"

    @Published var data: CatalogData {
        didSet { UserDefaults.standard.set(data.rawValue, forKey: Self.defaultsKey) }
    }

    private init() {
        let environment = ProcessInfo.processInfo.environment
        let launched = (environment["CATALOG_DATA"] ?? environment["UITEST_SAMPLE_ACTIVITY"])
            .flatMap(CatalogData.init(launchValue:))
        data = launched
            ?? UserDefaults.standard.string(forKey: Self.defaultsKey).flatMap(CatalogData.init(rawValue:))
            ?? .demo
    }
}

/// The picker: plain system chrome, in the home indicator's strip at the
/// bottom centre, above every sheet. Not part of any design under test.
struct CatalogDataPicker: View {
    static let height: CGFloat = 36

    @ObservedObject private var store = CatalogDataStore.shared

    var body: some View {
        Picker("Data", selection: $store.data) {
            ForEach(CatalogData.allCases) { data in
                Text(data.label).tag(data)
            }
        }
        .pickerStyle(.segmented)
        .controlSize(.small)
        // Never larger text: it must stay small and out of the way.
        .dynamicTypeSize(.medium)
        .frame(maxWidth: .infinity)
        .frame(height: Self.height)
        .accessibilityIdentifier("catalog-data-picker")
    }
}

/// Puts the picker in a window of its own, just its size, at the bottom of
/// the scene, so it stays on top of sheets and leaves the rest of the screen
/// to the page.
struct CatalogDataPickerBridge: UIViewRepresentable {
    func makeCoordinator() -> Coordinator { Coordinator() }

    func makeUIView(context: Context) -> CatalogSceneProbe {
        let view = CatalogSceneProbe()
        view.onWindow = { [weak coordinator = context.coordinator] in coordinator?.attach(to: $0) }
        return view
    }

    func updateUIView(_ uiView: CatalogSceneProbe, context: Context) {}

    @MainActor
    final class Coordinator {
        private var window: UIWindow?

        func attach(to source: UIWindow) {
            guard window == nil, let scene = source.windowScene else { return }
            let window = UIWindow(windowScene: scene)
            window.windowLevel = .alert
            let host = UIHostingController(rootView: CatalogDataPicker())
            host.view.backgroundColor = .clear
            host.safeAreaRegions = []
            window.rootViewController = host
            let bounds = scene.screen.bounds
            // As wide as the screen allows, so "Worst case" is never cut.
            let width = min(bounds.width - 8, 400)
            window.frame = CGRect(
                x: (bounds.width - width) / 2, y: bounds.height - CatalogDataPicker.height,
                width: width, height: CatalogDataPicker.height
            )
            window.isHidden = false
            self.window = window
        }
    }
}

/// The picker over the whole app while it shows made-up activity
/// (`UITEST_SAMPLE_ACTIVITY`): flipping it swaps the wallet's balance and
/// history in place.
struct SampleActivityPicker: ViewModifier {
    let walletManager: WalletManager
    @ObservedObject private var store = CatalogDataStore.shared

    func body(content: Content) -> some View {
        content
            .background(CatalogDataPickerBridge())
            .onChange(of: store.data) { _, data in
                walletManager.showActivityForPreview(CatalogSamples.snapshot(for: data.sample))
            }
    }
}

final class CatalogSceneProbe: UIView {
    var onWindow: ((UIWindow) -> Void)?

    override func didMoveToWindow() {
        super.didMoveToWindow()
        if let window { onWindow?(window) }
    }
}

#endif
