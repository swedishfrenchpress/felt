import SwiftUI

/// Horizontal gutter every amount-entry screen lays its number pad on, and the
/// one the balance row above it aligns to. The pad is the widest, heaviest
/// block on these screens, so it — not the narrower bottom CTA — is what the
/// eye reads the row's left and right edges against.
enum NumberPadMetrics {
    static let gutter: CGFloat = 24
}

/// Family-style digit-only number pad.
///
/// Drives the amount string for Send and for a requested amount. Per-keypress
/// selection haptics, long-press on delete clears the whole value.
struct NumberPadAmountInput: View {
    @Binding var amountString: String

    /// What the keys are entering: bitcoin (whole satoshis) or the user's fiat.
    private let unit: AmountDisplayPrimary

    /// Fraction digits this pad can enter. Zero means no decimal key: sats are
    /// indivisible here, so a fraction would only produce a rounding surprise.
    private var decimals: Int {
        AmountFormatter.entryDecimals(for: unit)
    }

    /// Bottom-left key label: the locale's separator, or blank when the active
    /// unit has no fraction. The slot is reserved either way, so the grid never
    /// shifts when the user flips between bitcoin and fiat.
    private var separatorKey: String {
        decimals > 0 ? AmountFormatter.decimalSeparator : ""
    }

    /// Delete pressed with nothing typed. The owner may still have something
    /// to clear that the keys did not enter (Send's Max).
    private let onDeleteWhenEmpty: (() -> Void)?

    init(
        amountString: Binding<String>,
        unit: AmountDisplayPrimary = .sats,
        onDeleteWhenEmpty: (() -> Void)? = nil
    ) {
        self._amountString = amountString
        self.unit = unit
        self.onDeleteWhenEmpty = onDeleteWhenEmpty
    }

    @ScaledMetric(relativeTo: .title) private var keyHeight: CGFloat = 64

    private var rows: [[String]] {
        [
            ["1", "2", "3"],
            ["4", "5", "6"],
            ["7", "8", "9"],
            [separatorKey, "0", "⌫"]
        ]
    }

    var body: some View {
        VStack(spacing: 10) {
            ForEach(rows, id: \.self) { row in
                HStack(spacing: 10) {
                    ForEach(row, id: \.self) { key in
                        keyView(key)
                    }
                }
            }
        }
    }

    @ViewBuilder
    private func keyView(_ key: String) -> some View {
        if key.isEmpty {
            Color.clear.frame(maxWidth: .infinity, maxHeight: .infinity)
                .frame(height: keyHeight)
        } else if key == separatorKey {
            Button(action: appendSeparator) {
                Text(key)
                    .cashuText(.numberPadKey)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .contentShape(Rectangle())
            }
            .buttonStyle(KeypadKeyStyle())
            .frame(height: keyHeight)
            .accessibilityLabel("Decimal point")
        } else if key == "⌫" {
            Button(action: backspace) {
                Image(systemName: "delete.left")
                    .font(.title2)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .contentShape(Rectangle())
            }
            .buttonStyle(KeypadKeyStyle())
            .simultaneousGesture(
                LongPressGesture(minimumDuration: 0.4)
                    .onEnded { _ in clearAll() }
            )
            .frame(height: keyHeight)
            .accessibilityLabel("Delete")
            .accessibilityHint("Long press to clear")
        } else {
            Button(action: { append(key) }) {
                Text(key)
                    // Tabular, so a key's label doesn't shift width between
                    // digits — and the same family as the number it produces.
                    .cashuText(.numberPadKey)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .contentShape(Rectangle())
            }
            .buttonStyle(KeypadKeyStyle())
            .frame(height: keyHeight)
            .accessibilityLabel(key)
        }
    }

    private func append(_ key: String) {
        apply(AmountFormatter.entryAppendUnit(key, to: amountString, decimals: decimals))
    }

    private func appendSeparator() {
        apply(AmountFormatter.entryAppendSeparatorUnit(amountString, decimals: decimals))
    }

    private func backspace() {
        guard !amountString.isEmpty else {
            onDeleteWhenEmpty?()
            return
        }
        apply(AmountFormatter.entryBackspaceUnit(amountString))
    }

    /// A rejected key leaves the string untouched, so it gets no haptic either.
    private func apply(_ updated: String) {
        guard updated != amountString else { return }
        HapticFeedback.selection()
        amountString = updated
    }

    private func clearAll() {
        guard !amountString.isEmpty else { return }
        HapticFeedback.impact(.light)
        amountString = ""
    }
}

/// A keypad key under a finger. A key has no surface of its own, so the glyph
/// answers: it dims and dips the instant it is touched and comes back a little
/// slower. This is the most pressed control in the app, and the system's plain
/// style leaves the press nearly invisible on a bare digit.
struct KeypadKeyStyle: ButtonStyle {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .opacity(configuration.isPressed ? 0.4 : 1)
            .scaleEffect(!reduceMotion && configuration.isPressed ? 0.94 : 1)
            .animation(
                reduceMotion ? nil : FeltMotion.press(isPressed: configuration.isPressed),
                value: configuration.isPressed
            )
    }
}
