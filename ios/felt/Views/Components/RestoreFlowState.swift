import SwiftUI

/// Shared seed-entry state for the two restore screens. Each host owns its own instance.
struct RestoreFlowState {
    var seedEntry = SeedPhraseEntry()
    var seedNotice: SeedEntryNotice?
    /// Returns whether checksum review took focus away from the field.
    @MainActor
    mutating func reviewChecksum(validate: (String) -> Bool) -> Bool {
        guard seedEntry.isComplete else { return false }
        guard !validate(seedEntry.phrase) else {
            seedNotice = nil
            return false
        }
        seedEntry.markReviewing()
        seedNotice = SeedEntryNotice(message: SeedEntryCopy.checksumBody, title: SeedEntryCopy.checksumTitle, severity: .error)
        HapticFeedback.notification(.error)
        return true
    }

    /// Returns the intended keyboard focus after a paste and checksum review.
    @MainActor
    mutating func pasteSeed(_ content: String, validate: (String) -> Bool) -> Bool {
        switch seedEntry.fill(from: content) {
        case .filled:
            HapticFeedback.notification(.success)
            seedNotice = nil
            return !reviewChecksum(validate: validate)
        case .partial(let count):
            HapticFeedback.selection()
            seedNotice = SeedEntryNotice(message: SeedEntryCopy.pastePartial(count), severity: .caution)
        case .tooManyWords(let count):
            HapticFeedback.notification(.warning)
            seedNotice = SeedEntryNotice(message: SeedEntryCopy.pasteTooManyWords(count), severity: .caution)
        case .invalid(let index):
            HapticFeedback.notification(.warning)
            seedNotice = SeedEntryNotice(message: SeedEntryCopy.pasteInvalid(at: index), severity: .caution)
        case .unusable:
            HapticFeedback.notification(.error)
            seedNotice = SeedEntryNotice(message: SeedEntryCopy.pasteUnusable, severity: .caution)
        }
        return true
    }
}
