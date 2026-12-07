import UIKit

/// Sets the home screen icon to the theme's: the Squared f for Blocks, its
/// tulip version for Tulip (`AppIcon-Tulip`). iOS confirms the change with an
/// alert of its own, which no app can hide, so it is only asked for when the
/// icon is actually different, and never under UI tests, where the alert
/// would cover the screen.
@MainActor
enum AppIconSwitcher {
    static func apply(_ theme: AppTheme) {
        guard !IntegrationTestConfig.isEnabled else { return }
        let app = UIApplication.shared
        guard app.supportsAlternateIcons, app.alternateIconName != theme.iconName else { return }
        app.setAlternateIconName(theme.iconName) { error in
            if let error {
                AppLogger.ui.error("Could not change the app icon: \(error.localizedDescription, privacy: .public)")
            }
        }
    }
}
