import Foundation

/// Clears what the removed Liquid vault left in the app's settings: its
/// signing counters, swap orders and move timelines, and which vault was on
/// show. None of it is secret, and nothing reads it any more. Safe to run on
/// every launch: once the keys are gone it finds nothing to do.
enum RemovedVaultData {
    static func clear(from defaults: UserDefaults = .standard) {
        for key in defaults.dictionaryRepresentation().keys
        where key.hasPrefix("shrincs.") || key == "vault.selectedRail" {
            defaults.removeObject(forKey: key)
        }
    }
}
