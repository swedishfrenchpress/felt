import CryptoKit
import Foundation
import UIKit
import UniformTypeIdentifiers

/// The wallet's seed phrase: 12 BIP39 words, no passphrase.
///
/// Checked here in plain Swift so entering a phrase never has to call into
/// BDK from the main thread.
enum SeedPhrase {
    static let wordCount = 12

    /// Lowercased, single-spaced words.
    static func normalize(_ phrase: String) -> String {
        phrase
            .trimmingCharacters(in: .whitespacesAndNewlines)
            .lowercased()
            .split(whereSeparator: { $0.isWhitespace })
            .joined(separator: " ")
    }

    static func words(_ phrase: String) -> [String] {
        normalize(phrase).split(separator: " ").map(String.init)
    }

    /// Twelve words from the list whose checksum holds. The checksum can say
    /// a phrase is wrong, never which word.
    static func isValid(_ phrase: String) -> Bool {
        let words = words(phrase)
        guard words.count == wordCount else { return false }

        // Each word is 11 bits: 128 bits of entropy, then 4 of checksum.
        var bits: [Bool] = []
        bits.reserveCapacity(wordCount * 11)
        for word in words {
            guard let index = wordIndex[word] else { return false }
            for bit in (0..<11).reversed() {
                bits.append((index >> bit) & 1 == 1)
            }
        }

        var entropy = [UInt8](repeating: 0, count: 16)
        for (offset, bit) in bits.prefix(128).enumerated() where bit {
            entropy[offset / 8] |= 1 << (7 - UInt8(offset % 8))
        }
        guard let firstByte = SHA256.hash(data: Data(entropy)).first(where: { _ in true }) else {
            return false
        }
        let checksum = bits.suffix(4).reduce(UInt8(0)) { ($0 << 1) | ($1 ? 1 : 0) }
        return checksum == firstByte >> 4
    }

    /// The list is alphabetical, so a word's place in it is its BIP39 index.
    private static let wordIndex: [String: Int] = Dictionary(
        uniqueKeysWithValues: bip39SortedWords.enumerated().map { ($1, $0) }
    )
}

extension SeedPhrase {
    /// How long a copied phrase stays on the clipboard: long enough to paste
    /// it into a password manager, not so long that it is still there hours
    /// later for whatever reads the clipboard next.
    static let clipboardLifetime: TimeInterval = 60

    /// Copies the phrase for this device only and for a minute only. A plain
    /// `UIPasteboard.general.string` would keep it indefinitely and hand it to
    /// the user's other devices through Universal Clipboard.
    @MainActor
    static func copyToClipboard(_ phrase: String) {
        UIPasteboard.general.setItems(
            [[UTType.utf8PlainText.identifier: phrase]],
            options: [
                .localOnly: true,
                .expirationDate: Date().addingTimeInterval(clipboardLifetime),
            ]
        )
    }
}
