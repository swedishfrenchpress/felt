import SwiftUI

extension EnvironmentValues {
    /// The theme the app's pictures are drawn in (Settings, Theme). Set once at
    /// the root from `SettingsManager`; a preview of another theme sets its own.
    @Entry var feltTheme: AppTheme = .blocks
}
