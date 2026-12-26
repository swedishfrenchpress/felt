import LocalAuthentication
import SwiftUI
import UserNotifications

// The bottom sheets Settings opens from a row marked with three dots. Each
// is built like felt's other content-fit sheets (the delete confirmation,
// the vault shortfall): a centred title, the drag indicator, a swipe down
// to close, and no close or Done button. A switch saves when it is flipped,
// and a choice applies when it is tapped, with the sheet left open so the
// change can be seen. Network is the exception: the choice is the whole of
// that setting, so the sheet closes on it.

// MARK: - Chrome

/// A centred title over the content, sized to the content.
///
/// `step` names what the content currently shows. When it changes (a row
/// appears under a switch, a note after a system prompt), the sheet grows or
/// shrinks over `FeltMotion.reflow` while the new rows fade in, as the backup
/// sheet does when the words show. Reduce Motion snaps the height and keeps
/// the fade.
struct SettingsSheet<Content: View>: View {
    let title: String
    let identifier: String
    var step: AnyHashable? = nil
    @ViewBuilder let content: () -> Content

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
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
        .contentFitDetent(
            contentHeight,
            estimate: 320,
            navigationBar: false,
            step: step,
            stepResize: step == nil ? nil : .milliseconds(300)
        )
        .presentationDragIndicator(.visible)
        .flatBottomSheetSurface()
        .accessibilityIdentifier(identifier)
        // The rows and the sheet's own resize (`stepResize`) run on `reflow`
        // and move as one. Under Reduce Motion nothing moves: the sheet
        // snaps and the rows bring their own fade.
        .animation(reduceMotion ? nil : FeltMotion.reflow, value: step)
    }
}

private extension View {
    /// A row that comes and goes with a switch: it settles in 8pt from where
    /// it stays, as the sheet grows to hold it, and fades out quickly, before
    /// the rows below slide up through it. Reduce Motion fades a row in and
    /// takes it away at once.
    func sheetRowTransition() -> some View {
        modifier(SheetRowTransition())
    }
}

private struct SheetRowTransition: ViewModifier {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    func body(content: Content) -> some View {
        content.transition(.asymmetric(
            insertion: reduceMotion
                ? .opacity.animation(FeltMotion.reducedFade)
                : .opacity.combined(with: .offset(y: 8)),
            removal: reduceMotion
                // Nothing slides under Reduce Motion, so a fade would sit on
                // the line that has already taken the row's place.
                ? .identity
                : .opacity.animation(FeltMotion.rowOut)
        ))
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
    /// Told what iOS set, so the Settings row reads right while the sheet
    /// is still closing.
    var onChange: (AppIconChoice) -> Void = { _ in }
    @State private var selected = AppIconChoice.current
    @State private var showSuggestIconSheet = false

    private let columns = Array(repeating: GridItem(.flexible(), spacing: 16, alignment: .top), count: 3)

    var body: some View {
        SettingsSheet(title: "App Icon", identifier: "app-icon-sheet") {
            LazyVGrid(columns: columns, spacing: 20) {
                ForEach(AppIconChoice.allCases) { choice in
                    tile(choice)
                }
                teaserTile
            }
            .padding(.top, 4)

            Text("System, Tulip and Halftone follow your iPhone’s light or dark home screen. iOS shows its own note when the icon changes.")
                .font(.footnote)
                .foregroundStyle(.secondary)
                .fixedSize(horizontal: false, vertical: true)
        }
        .sheet(isPresented: $showSuggestIconSheet) {
            SuggestIconSheet()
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
                onChange(selected)
            }
        } label: {
            VStack(spacing: 8) {
                AppIconMark(choice: choice)
                    .aspectRatio(1, contentMode: .fit)
                    .frame(maxWidth: 76)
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

    private var teaserTile: some View {
        Button {
            HapticFeedback.selection()
            showSuggestIconSheet = true
        } label: {
            VStack(spacing: 8) {
                AppIconTeaserMark()
                    .aspectRatio(1, contentMode: .fit)
                    .frame(maxWidth: 76)
                    .padding(5)
                Text("Yours?")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel("Yours?")
        .accessibilityHint("Suggest an app icon on GitHub")
        .accessibilityIdentifier("app-icon-suggest")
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
        case .standard:
            ZStack {
                ThemeIconMark(theme: .blocks)
                    .environment(\.colorScheme, .light)
                ThemeIconMark(theme: .blocks)
                    .environment(\.colorScheme, .dark)
                    .clipShape(DiagonalHalf())
            }
        case .paper:
            ThemeIconMark(
                theme: .blocks,
                surface: Color(red: 0xEF / 255.0, green: 0xE9 / 255.0, blue: 0xDC / 255.0),
                ink: Color(red: 0x23 / 255.0, green: 0x1F / 255.0, blue: 0x1A / 255.0),
                gridInk: Color(red: 0x2E / 255.0, green: 0x28 / 255.0, blue: 0x20 / 255.0),
                gridOpacity: 0.11
            )
            .environment(\.colorScheme, .light)
        case .goth:
            ThemeIconMark(theme: .blocks, ink: Color(white: 0x52 / 255.0), gridOpacity: 0.08)
                .environment(\.colorScheme, .dark)
        case .tulip: ThemeIconMark(theme: .tulip)
        case .halftone: HalftoneIconMark()
        }
    }
}

/// The empty coming-soon slot from the website: 32 evenly spaced round dots
/// tracing the home screen's rounded square.
struct AppIconTeaserMark: View {
    var dotDiameter: CGFloat = 2
    @Environment(\.colorScheme) private var colorScheme

    private static let dotCount = 32

    var body: some View {
        let opacity = colorScheme == .dark ? 0.38 : 0.34
        Canvas { canvas, size in
            let inset = dotDiameter / 2 + 0.5
            let rect = CGRect(origin: .zero, size: size).insetBy(dx: inset, dy: inset)
            guard rect.width > 0, rect.height > 0 else { return }
            let outline = AppIconShape().path(in: rect)
            let radius = dotDiameter / 2
            var dots = Path()
            for index in 0..<Self.dotCount {
                let fraction = (CGFloat(index) + 0.5) / CGFloat(Self.dotCount)
                if let point = outline.trimmedPath(from: 0, to: fraction).currentPoint {
                    dots.addEllipse(in: CGRect(
                        x: point.x - radius,
                        y: point.y - radius,
                        width: dotDiameter,
                        height: dotDiameter
                    ))
                }
            }
            canvas.fill(dots, with: .color(Color.primary.opacity(opacity)))
        }
        .accessibilityHidden(true)
    }
}

/// Opened by the empty sixth slot in App Icon: invites people to propose a
/// new icon on GitHub.
private struct SuggestIconSheet: View {
    @Environment(\.openURL) private var openURL
    @State private var contentHeight: CGFloat = 0

    private static let repoURL = URL(string: "https://github.com/swedishfrenchpress/felt")!

    var body: some View {
        ScrollView {
            VStack(spacing: 24) {
                VStack(spacing: 16) {
                    AppIconTeaserMark(dotDiameter: 2.2)
                        .frame(width: 72, height: 72)
                        .padding(.top, 4)

                    VStack(spacing: 8) {
                        Text("Make the next icon")
                            .font(.title2.weight(.semibold))
                            .multilineTextAlignment(.center)
                            .accessibilityAddTraits(.isHeader)

                        Text("Have an idea for a felt icon? Open a pull request on GitHub with your design and it could live right here.")
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                            .multilineTextAlignment(.center)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                }

                Button("Open on GitHub") {
                    HapticFeedback.selection()
                    openURL(Self.repoURL)
                }
                .capsuleButton(prominent: true)
                .accessibilityIdentifier("suggest-icon-github")
            }
            .padding(.horizontal, 24)
            .padding(.vertical, 20)
            .contentFitMeasured { contentHeight = $0 }
        }
        .scrollBounceBehavior(.basedOnSize)
        .contentFitDetent(contentHeight, estimate: 300, navigationBar: false)
        .presentationDragIndicator(.visible)
        .flatBottomSheetSurface()
        .accessibilityIdentifier("suggest-icon-sheet")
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
    /// Counts changes to `denied` after the first reading, which comes in
    /// while the sheet opens and has to snap. Later ones (after the
    /// permission prompt, or back from iOS Settings) resize the sheet.
    @State private var revision = 0
    @State private var hasRead = false

    var body: some View {
        SettingsSheet(title: "Notifications", identifier: "notifications-sheet", step: revision) {
            SheetToggleRow(
                title: "Allow notifications",
                detail: nil,
                identifier: "notifications-toggle",
                isOn: Binding(
                    get: { settings.notificationsEnabled && !denied },
                    set: { turnOn in
                        settings.notificationsEnabled = turnOn
                        if turnOn { Task { await ask() } }
                    }
                )
            )
            // With iOS holding notifications off, the switch can't take the
            // change; the note under it says where to make it.
            .disabled(denied)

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
                .sheetRowTransition()
            }
        }
        .task { await refresh() }
        .onChange(of: scenePhase) { _, phase in
            if phase == .active { Task { await refresh() } }
        }
    }

    private func refresh() async {
        let status = await UNUserNotificationCenter.current().notificationSettings().authorizationStatus
        let nowDenied = status == .denied
        defer { hasRead = true }
        guard nowDenied != denied else { return }
        guard hasRead else {
            // The first reading lands with the sheet still opening: no
            // animation, so the sheet opens at its real height.
            var instant = Transaction()
            instant.disablesAnimations = true
            withTransaction(instant) { denied = nowDenied }
            return
        }
        denied = nowDenied
        revision += 1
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
    /// Built once per sheet (a `StateObject` runs its initializer only once),
    /// so the line under the switch is right from the first frame without
    /// asking iOS again on every redraw of Settings behind the sheet.
    @StateObject private var methods = AppLockMethods()
    @State private var authError: String?
    /// The switch was flipped and authentication is in flight: hold its target
    /// visual state until the check resolves.
    @State private var pendingAppLock: Bool?
    @State private var pendingBeforeSending: Bool?

    private var isChecking: Bool {
        pendingAppLock != nil || pendingBeforeSending != nil
    }

    /// What the sheet shows; a change resizes it on `reflow`.
    private var step: [Bool] {
        [settings.appLockEnabled, settings.lockBeforeSending, authError != nil]
    }

    var body: some View {
        SettingsSheet(title: "App Lock", identifier: "app-lock-sheet", step: step) {
            SheetToggleRow(
                title: "Lock felt",
                detail: methodLine,
                identifier: "app-lock-toggle",
                isOn: appLockBinding
            )
            .disabled(isChecking || (!methods.available && !settings.appLockEnabled))

            if settings.appLockEnabled {
                SheetToggleRow(
                    title: "Before sending",
                    detail: "Ask again before a payment goes out.",
                    identifier: "app-lock-before-sending",
                    isOn: beforeSendingBinding
                )
                .disabled(isChecking)
                .sheetRowTransition()
            }

            if let authError {
                InlineNotice(message: authError, severity: .error)
                    .sheetRowTransition()
            }

            VStack(alignment: .leading, spacing: 6) {
                Text("felt asks when")
                    .font(.subheadline.weight(.semibold))
                Text("You open felt.")
                Text("You come back after five minutes away.")
                if settings.appLockEnabled && settings.lockBeforeSending {
                    Text("You send a payment.")
                        .sheetRowTransition()
                }
                Text("You show your seed phrase.")
            }
            .font(.subheadline)
            .foregroundStyle(.secondary)
            .fixedSize(horizontal: false, vertical: true)
        }
        .task { methods.refresh() }
    }

    private var methodLine: String {
        guard methods.available else { return "Set a passcode in iOS Settings to use App Lock." }
        switch methods.biometry {
        case .faceID: return "Uses Face ID, or your iPhone passcode."
        case .touchID: return "Uses Touch ID, or your iPhone passcode."
        case .opticID: return "Uses Optic ID, or your iPhone passcode."
        default: return "Uses your iPhone passcode."
        }
    }

    /// Turning App Lock on or off passes a live check first. While the check is
    /// up the switch stays where it was put, and reverts with a notice on failure.
    private var appLockBinding: Binding<Bool> {
        Binding(
            get: { pendingAppLock ?? settings.appLockEnabled },
            set: { newValue in
                guard !isChecking else { return }
                authError = nil
                pendingAppLock = newValue
                Task {
                    let ok: Bool
                    if newValue {
                        ok = await AppLockManager.shared.authenticateForAppLockEnablement()
                    } else {
                        ok = await AppLockManager.shared.authenticate(reason: "Confirm to turn off App Lock")
                    }
                    if ok {
                        settings.appLockEnabled = newValue
                    } else {
                        authError = newValue
                            ? "App Lock is still off. Try turning it on again."
                            : "App Lock is still on. Authenticate to turn it off."
                    }
                    pendingAppLock = nil
                }
            }
        )
    }

    /// Enabling send-time authentication takes effect immediately while App Lock
    /// is on; turning it off requires a fresh check so an unlocked session
    /// cannot silently weaken send protection.
    private var beforeSendingBinding: Binding<Bool> {
        Binding(
            get: { pendingBeforeSending ?? settings.lockBeforeSending },
            set: { newValue in
                guard !isChecking else { return }
                authError = nil
                if newValue {
                    settings.lockBeforeSending = true
                    return
                }
                pendingBeforeSending = false
                Task {
                    let ok = await AppLockManager.shared.authenticate(
                        reason: "Confirm to turn off send authentication"
                    )
                    if ok {
                        settings.lockBeforeSending = false
                    } else {
                        authError = "Send authentication is still on. Authenticate to turn it off."
                    }
                    pendingBeforeSending = nil
                }
            }
        )
    }
}

/// What App Lock can use on this iPhone, read when the sheet is built.
@MainActor
private final class AppLockMethods: ObservableObject {
    @Published private(set) var biometry: LABiometryType
    @Published private(set) var available: Bool

    init() {
        biometry = Self.biometryType()
        available = AppLockManager.canEvaluate()
    }

    /// Reads again once the sheet is up; publishes only what changed.
    func refresh() {
        let nowBiometry = Self.biometryType()
        let nowAvailable = AppLockManager.canEvaluate()
        if nowBiometry != biometry { biometry = nowBiometry }
        if nowAvailable != available { available = nowAvailable }
    }

    private static func biometryType() -> LABiometryType {
        let context = LAContext()
        return context.canEvaluatePolicy(.deviceOwnerAuthenticationWithBiometrics, error: nil)
            ? context.biometryType : .none
    }
}

// MARK: - Network

struct NetworkSheet: View {
    @EnvironmentObject private var walletManager: WalletManager
    @Environment(\.dismiss) private var dismiss
    /// The network just tapped. The check moves to it on the tap, with the
    /// haptic, instead of after the wallet has closed and reopened.
    @State private var pending: BitcoinNetwork?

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
        let isSelected = (pending ?? walletManager.network) == network
        return Button {
            // The choice settles the setting, so the sheet closes on it, on
            // the network already in use as well. The wallet reopens behind it.
            defer { dismiss() }
            guard !isSelected else { return }
            HapticFeedback.selection()
            pending = network
            Task {
                await walletManager.setNetwork(network)
                // A later tap owns the check; only the last one clears it.
                if pending == network { pending = nil }
            }
        } label: {
            HStack(spacing: 12) {
                // The words take all the width the check leaves them. With a
                // Spacer beside them instead, the row split its spare width
                // between the two, and a summary broke its line early.
                VStack(alignment: .leading, spacing: 2) {
                    Text(network.displayName)
                        .font(.body.weight(.semibold))
                    Text(Self.summary(network))
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                        .fixedSize(horizontal: false, vertical: true)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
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
        case .shrincsnet: "A test network for post-quantum locks. Its coins are worth nothing, and it may be reset."
        }
    }
}

// MARK: - Custom Server Info

struct ServerInfoSheet: View {
    var body: some View {
        SettingsSheet(title: "Custom server", identifier: "server-info-sheet") {
            Text("felt connects to an Esplora server to check your balances, load fees, and send transactions. Your seed phrase and private keys never leave this device.")
                .font(.subheadline)
                .foregroundStyle(.secondary)
                .fixedSize(horizontal: false, vertical: true)

            VStack(alignment: .leading, spacing: 4) {
                Text("Public servers")
                    .font(.subheadline.weight(.semibold))
                Text("Public servers must use https:// so traffic stays encrypted between your device and the server.")
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                    .fixedSize(horizontal: false, vertical: true)
            }

            VStack(alignment: .leading, spacing: 4) {
                Text("Local network")
                    .font(.subheadline.weight(.semibold))
                Text("Plain http:// is only allowed for servers on your local network or private VPN, such as localhost, .local, 192.168.x.x, 10.x.x.x, or Tailscale (100.64.x.x).")
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
    }
}
