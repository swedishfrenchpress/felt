import UIKit

/// The home screen icons offered in Settings, App Icon. The icon is its own
/// choice, apart from the theme. Each one with a dark version follows the
/// iPhone's light or dark home screen, as iOS does for every icon; Paper and
/// Goth hold one look (Paper is warm graphite on cotton stock, Goth is dark
/// gray on black).
enum AppIconChoice: String, CaseIterable, Identifiable {
    case standard
    case paper
    case goth
    case tulip
    case halftone

    var id: String { rawValue }

    var title: String {
        switch self {
        case .standard: "System"
        case .paper: "Paper"
        case .goth: "Goth"
        case .tulip: "Tulip"
        case .halftone: "Halftone"
        }
    }

    /// The alternate icon's asset name, or nil for the main one. Every name
    /// here is listed in `ASSETCATALOG_COMPILER_ALTERNATE_APPICON_NAMES`.
    var iconName: String? {
        switch self {
        case .standard: nil
        case .paper: "AppIcon-Paper"
        case .goth: "AppIcon-Goth"
        case .tulip: "AppIcon-Tulip"
        case .halftone: "AppIcon-Halftone"
        }
    }

    /// The icon on the home screen now. iOS keeps it, so felt stores nothing.
    @MainActor
    static var current: AppIconChoice {
        let name = UIApplication.shared.alternateIconName
        return allCases.first { $0.iconName == name } ?? .standard
    }
}

/// Sets the home screen icon. iOS confirms the change with an alert of its
/// own, which no app can hide, so it is only asked for when the icon is
/// actually different, and never under UI tests, where the alert would cover
/// the screen.
@MainActor
enum AppIconSwitcher {
    static func apply(_ choice: AppIconChoice, completion: @escaping @MainActor () -> Void = {}) {
        let app = UIApplication.shared
        guard !IntegrationTestConfig.isEnabled, app.supportsAlternateIcons,
              app.alternateIconName != choice.iconName else {
            completion()
            return
        }
        app.setAlternateIconName(choice.iconName) { error in
            if let error {
                AppLogger.ui.error("Could not change the app icon: \(error.localizedDescription, privacy: .public)")
            }
            Task { @MainActor in completion() }
        }
    }
}
