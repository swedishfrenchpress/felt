import LocalAuthentication
import SwiftUI
import UserNotifications

// The bottom sheets Settings opens from a row marked with three dots. Each
// is built like felt's other content-fit sheets (the delete confirmation,
// the vault shortfall): a centred title, the drag indicator, a swipe down
// to close, and no close or Done button. A switch saves when it is flipped,
// and a choice applies when it is tapped, with the sheet left open so the
// change can be seen.

// MARK: - Chrome

/// A centred title over the content, sized to the content.
struct SettingsSheet<Content: View>: View {
    let title: String
    let identifier: String
    @ViewBuilder let content: () -> Content

    @State private var contentHeight: CGFloat = 0

    var body: some View {
        ScrollView {
            VStack(spacing: 24) {
                Text(title)
                    .font(.title2.weight(.semibold))
                    .multilineTextAlignment(.center)
                    .accessibilityAddTraits(.isHeader)
                VStack(alignment: .leading, spacing: 16) {
                    content()
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .padding(.horizontal, 24)
            .padding(.vertical, 20)
            .contentFitMeasured { contentHeight = $0 }
        }
        .scrollBounceBehavior(.basedOnSize)
        .contentFitDetent(contentHeight, estimate: 320, navigationBar: false)
        .presentationDragIndicator(.visible)
        .flatBottomSheetSurface()
        .accessibilityIdentifier(identifier)
    }
}

/// A switch with its name and one line under it, at the settings rows' rhythm.
private struct SheetToggleRow: View {
    let title: String
    let detail: String?
    let identifier: String
    @Binding var isOn: Bool

    var body: some View {
        Toggle(isOn: $isOn) {
            VStack(alignment: .leading, spacing: 2) {
                Text(title)
                if let detail {
                    Text(detail)
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }
        }
        .padding(.vertical, 6)
        .accessibilityIdentifier(identifier)
    }
}

// MARK: - App Icon

struct AppIconSheet: View {
    @State private var selected = AppIconChoice.current

    private let columns = Array(repeating: GridItem(.flexible(), spacing: 16, alignment: .top), count: 3)

    var body: some View {
        SettingsSheet(title: "App Icon", identifier: "app-icon-sheet") {
            LazyVGrid(columns: columns, spacing: 20) {
                ForEach(AppIconChoice.allCases) { choice in
                    tile(choice)
                }
            }
            .padding(.top, 4)

            Text("Default, Tulip and Halftone follow your iPhone’s light or dark home screen. iOS shows its own note when the icon changes.")
                .font(.footnote)
                .foregroundStyle(.secondary)
                .fixedSize(horizontal: false, vertical: true)
        }
    }

    private func tile(_ choice: AppIconChoice) -> some View {
        let isSelected = selected == choice
        return Button {
            guard !isSelected else { return }
            HapticFeedback.selection()
            selected = choice
            // iOS has the last word: show what it set. Under UI tests the
            // icon is never changed, so the tap's choice stays shown.
            AppIconSwitcher.apply(choice) {
                if !IntegrationTestConfig.isEnabled { selected = AppIconChoice.current }
            }
        } label: {
            VStack(spacing: 8) {
                AppIconMark(choice: choice)
                    .frame(maxWidth: 76)
                    .aspectRatio(1, contentMode: .fit)
                    .padding(5)
                    .overlay {
                        AppIconShape(scale: 1.2)
                            .stroke(Color.primary, lineWidth: 2.5)
                            .opacity(isSelected ? 1 : 0)
                    }
                Text(choice.title)
                    .font(.footnote.weight(isSelected ? .semibold : .regular))
                    .foregroundStyle(isSelected ? .primary : .secondary)
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(choice.title)
        .accessibilityAddTraits(isSelected ? [.isSelected] : [])
        .accessibilityIdentifier("app-icon-\(choice.rawValue)")
    }
}

/// The home screen's rounded square. `scale` widens the corner for a ring
/// drawn a little outside the icon.
struct AppIconShape: Shape {
    var scale: CGFloat = 1
    func path(in rect: CGRect) -> Path {
        Path(roundedRect: rect, cornerRadius: min(rect.width, rect.height) * 0.2237 * scale, style: .continuous)
    }
}

/// Each icon drawn in code, the way the home screen shows it.
struct AppIconMark: View {
    let choice: AppIconChoice

    var body: some View {
        switch choice {
        case .standard: ThemeIconMark(theme: .blocks)
        case .paper: ThemeIconMark(theme: .blocks).environment(\.colorScheme, .light)
        case .night: ThemeIconMark(theme: .blocks).environment(\.colorScheme, .dark)
        case .tulip: ThemeIconMark(theme: .tulip)
        case .halftone: HalftoneIconMark()
        }
    }
}

/// The Halftone icon: the padlock grid as dots that grow toward the f.
/// Matches `docs/brand/app-icon-halftone*.svg`.
private struct HalftoneIconMark: View {
    @Environment(\.colorScheme) private var colorScheme

    private static let f: [(Int, Int)] = [
        (3, 1), (4, 1), (5, 1), (6, 1), (3, 2), (6, 2), (2, 3), (3, 3), (4, 3),
        (3, 4), (3, 5), (3, 6), (3, 7),
    ]
    private static let diameters: [CGFloat] = [70, 40, 26, 16, 10]

    var body: some View {
        let dark = colorScheme == .dark
        Canvas { canvas, size in
            let scale = min(size.width, size.height) / 1024
            canvas.scaleBy(x: scale, y: scale)
            canvas.fill(Path(CGRect(x: 0, y: 0, width: 1024, height: 1024)), with: .color(dark ? .black : .white))
            var dots = Path()
            for row in 0..<9 {
                for column in 0..<9 {
                    let distance = Self.f.map { max(abs($0.0 - column), abs($0.1 - row)) }.min() ?? 4
                    let d = Self.diameters[min(distance, 4)]
                    let center = CGPoint(x: 167.95 + 86 * CGFloat(column), y: 167.95 + 86 * CGFloat(row))
                    dots.addEllipse(in: CGRect(x: center.x - d / 2, y: center.y - d / 2, width: d, height: d))
                }
            }
            canvas.fill(dots, with: .color(dark ? .white : .black))
        }
        .clipShape(AppIconShape())
        .overlay { AppIconShape().stroke(Color.primary.opacity(0.12), lineWidth: 0.5) }
        .accessibilityHidden(true)
    }
}

// MARK: - Notifications

struct NotificationsSheet: View {
    @ObservedObject private var settings = SettingsManager.shared
    @Environment(\.openURL) private var openURL
    @Environment(\.scenePhase) private var scenePhase
    @State private var denied = false

    var body: some View {
        SettingsSheet(title: "Notifications", identifier: "notifications-sheet") {
            SheetToggleRow(
                title: "Allow notifications",
                detail: "felt tells you when a vault move lands while the app is closed.",
                identifier: "notifications-toggle",
                isOn: Binding(
                    get: { settings.notificationsEnabled && !denied },
                    set: { turnOn in
                        settings.notificationsEnabled = turnOn
                        if turnOn { Task { await ask() } }
                    }
                )
            )

            if denied {
                VStack(alignment: .leading, spacing: 8) {
                    Text("Notifications for felt are off in iOS Settings.")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                    Button("Open iOS Settings") {
                        if let url = URL(string: UIApplication.openNotificationSettingsURLString) { openURL(url) }
                    }
                    .textLinkButton()
                }
            }
        }
        .task { await refresh() }
        .onChange(of: scenePhase) { _, phase in
            if phase == .active { Task { await refresh() } }
        }
    }

    private func refresh() async {
        let status = await UNUserNotificationCenter.current().notificationSettings().authorizationStatus
        denied = status == .denied
    }

    /// iOS asks only the first time; after a no, the switch points to iOS
    /// Settings instead.
    private func ask() async {
        let center = UNUserNotificationCenter.current()
        if await center.notificationSettings().authorizationStatus == .notDetermined {
            _ = try? await center.requestAuthorization(options: [.alert, .sound])
        }
        await refresh()
    }
}

// MARK: - App Lock

/// App Lock uses what iOS offers: Face ID (or Touch ID) when it is set up
/// for felt, and the iPhone passcode when it is not or when it fails. felt
/// keeps no passcode of its own.
struct AppLockSheet: View {
    @ObservedObject private var settings = SettingsManager.shared
    @State private var biometry: LABiometryType = .none
    @State private var available = true
    @State private var authError: String?

    var body: some View {
        SettingsSheet(title: "App Lock", identifier: "app-lock-sheet") {
            SheetToggleRow(
                title: "Lock felt",
                detail: methodLine,
                identifier: "app-lock-toggle",
                isOn: appLockBinding
            )

            if settings.appLockEnabled {
                SheetToggleRow(
                    title: "Before sending",
                    detail: "Ask again before a payment goes out.",
                    identifier: "app-lock-before-sending",
                    isOn: $settings.lockBeforeSending
                )
            }

            if let authError {
                InlineNotice(message: authError, severity: .error)
            }

            VStack(alignment: .leading, spacing: 6) {
                Text("felt asks when")
                    .font(.subheadline.weight(.semibold))
                Text("You open felt.")
                Text("You come back after five minutes away.")
                if settings.appLockEnabled && settings.lockBeforeSending {
                    Text("You send a payment.")
                }
                Text("You show your seed phrase. This one always asks, even with App Lock off.")
            }
            .font(.subheadline)
            .foregroundStyle(.secondary)
            .fixedSize(horizontal: false, vertical: true)
        }
        .task { refresh() }
    }

    private var methodLine: String {
        guard available else { return "Set a passcode in iOS Settings to use App Lock." }
        switch biometry {
        case .faceID: return "Uses Face ID, or your iPhone passcode."
        case .touchID: return "Uses Touch ID, or your iPhone passcode."
        case .opticID: return "Uses Optic ID, or your iPhone passcode."
        default: return "Uses your iPhone passcode."
        }
    }

    /// Turning it on first passes a live check and stays off on failure: no
    /// one can switch on a lock they can't open.
    private var appLockBinding: Binding<Bool> {
        Binding(
            get: { settings.appLockEnabled },
            set: { newValue in
                authError = nil
                guard newValue else {
                    settings.appLockEnabled = false
                    return
                }
                Task {
                    let ok = await AppLockManager.shared.authenticateForAppLockEnablement()
                    settings.appLockEnabled = ok
                    if !ok {
                        authError = "App Lock is still off. Try turning it on again."
                    }
                }
            }
        )
    }

    private func refresh() {
        let context = LAContext()
        available = AppLockManager.canEvaluate()
        biometry = context.canEvaluatePolicy(.deviceOwnerAuthenticationWithBiometrics, error: nil)
            ? context.biometryType : .none
    }
}

// MARK: - Network

struct NetworkSheet: View {
    @EnvironmentObject private var walletManager: WalletManager

    var body: some View {
        SettingsSheet(title: "Network", identifier: "network-sheet") {
            VStack(spacing: 4) {
                ForEach(BitcoinNetwork.available) { network in
                    row(network)
                }
            }
        }
    }

    private func row(_ network: BitcoinNetwork) -> some View {
        let isSelected = walletManager.network == network
        return Button {
            guard !isSelected else { return }
            HapticFeedback.selection()
            Task { await walletManager.setNetwork(network) }
        } label: {
            HStack(spacing: 12) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(network.displayName)
                        .font(.body.weight(.semibold))
                    Text(Self.summary(network))
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                }
                Spacer(minLength: 8)
                Image(systemName: "checkmark")
                    .font(.body.weight(.semibold))
                    .foregroundStyle(Color.accentColor)
                    .opacity(isSelected ? 1 : 0)
            }
            .padding(.vertical, 10)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(network.displayName)
        .accessibilityAddTraits(isSelected ? [.isSelected] : [])
        .accessibilityIdentifier("network-\(network.rawValue)")
    }

    private static func summary(_ network: BitcoinNetwork) -> String {
        switch network {
        case .bitcoin: "Real bitcoin."
        case .signet: "A test network. Its coins are worth nothing."
        case .regtest: "A private test chain on your own computer."
        }
    }
}
