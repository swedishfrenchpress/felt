import SwiftUI

/// An address typed by hand: the one way to give the Send tab an address that
/// is neither scanned nor pasted. A sheet with the field and the keyboard,
/// opened from "Enter address". A finished address closes it; the tab then
/// reads it as it reads a scan.
struct SendToSheet: View {
    /// Whether what the field holds is an address the wallet can pay.
    let check: (String) -> Result<BitcoinRequest, BitcoinRequestError>
    /// A finished address. The sheet closes itself after handing it over.
    let onAccept: (BitcoinRequest) -> Void

    @Environment(\.dismiss) private var dismiss
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    @State private var addressText = ""
    @State private var inputError: String?
    /// The entry the error on screen is about. An edit that leaves the entry
    /// as it was (tidying a pasted line break) must not clear that error.
    @State private var refusedEntry: String?
    @State private var autoAdvanceTask: Task<Void, Never>?
    @FocusState private var addressFocused: Bool

    var body: some View {
        NavigationStack {
            VStack(alignment: .leading, spacing: 0) {
                addressField
                    .padding(.horizontal)
                    .padding(.top, 12)

                // The line a refusal is said on is always there, at the height of
                // one line of it, so saying it never moves the sheet's layout. A
                // refusal that needs two lines grows it.
                ZStack(alignment: .topLeading) {
                    InlineNotice(message: BitcoinRequestError.notBitcoinAddress.message, severity: .caution)
                        .hidden()
                        .accessibilityHidden(true)
                    if let inputError {
                        InlineNotice(message: inputError, severity: .caution)
                            .transition(.opacity)
                            .accessibilityIdentifier("send-to-error")
                    }
                }
                .padding(.horizontal, 20)
                .padding(.top, 10)

                Spacer(minLength: 0)
            }
            .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.flip, value: inputError)
            .onChange(of: addressText) { handleAddressChange() }
            .navigationTitle("Send to")
            .navigationBarTitleDisplayMode(.inline)
            .toolbarBackground(.hidden, for: .navigationBar)
        }
        .presentationDetents([.large])
        .presentationDragIndicator(.visible)
        .walletSheetSurface(fillsScreen: true)
        .accessibilityIdentifier("send-to-sheet")
        .onAppear { addressFocused = true }
        .onDisappear { autoAdvanceTask?.cancel() }
    }

    private var addressField: some View {
        HStack(alignment: .top, spacing: 12) {
            TextField("Bitcoin address", text: $addressText, axis: .vertical)
                .font(.body)
                .lineLimit(1...4)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .keyboardType(.asciiCapable)
                .submitLabel(.continue)
                .focused($addressFocused)
                .onSubmit { submit(addressText, showingErrors: true) }
                .accessibilityIdentifier("send-to-field")

            if addressText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                // The clipboard is only read when asked: a tap here, never on
                // arrival.
                if UIPasteboard.general.hasStrings {
                    Button(action: pasteFromClipboard) {
                        // The padding makes the word a finger-sized target, and
                        // the negative padding keeps the field row its height.
                        Text("Paste")
                            .padding(12)
                            .contentShape(Rectangle())
                            .padding(-12)
                    }
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(.primary)
                    .buttonStyle(.plain)
                    .accessibilityLabel("Paste from clipboard")
                    .accessibilityIdentifier("send-to-paste")
                }
            } else {
                Button {
                    HapticFeedback.selection()
                    addressText = ""
                } label: {
                    Image(systemName: "xmark.circle.fill")
                        .font(.title3)
                        .foregroundStyle(.secondary)
                        .padding(10)
                        .contentShape(Rectangle())
                        .padding(-10)
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Clear")
            }
        }
        .padding()
        .inputSurface(in: RoundedRectangle(cornerRadius: 12))
    }

    /// Typing settles for a moment before it is read. A paused keystroke is
    /// not a submit, so only a finished address moves on (or says it belongs
    /// to another network); a half-typed one stays quiet.
    private func handleAddressChange() {
        let trimmed = addressText.trimmingCharacters(in: .whitespacesAndNewlines)
        // A newline is the keyboard's Continue on a multi-line field.
        let submitted = addressText.contains("\n")
        if !submitted, trimmed == refusedEntry { return }
        autoAdvanceTask?.cancel()
        inputError = nil
        refusedEntry = nil
        guard !trimmed.isEmpty else { return }
        if submitted {
            submit(trimmed, showingErrors: true)
            addressText = trimmed
            return
        }
        autoAdvanceTask = Task { @MainActor in
            try? await Task.sleep(for: .milliseconds(400))
            guard !Task.isCancelled,
                  addressText.trimmingCharacters(in: .whitespacesAndNewlines) == trimmed else { return }
            submit(trimmed, showingErrors: false)
        }
    }

    private func submit(_ text: String, showingErrors: Bool) {
        autoAdvanceTask?.cancel()
        switch check(text) {
        case .success(let request):
            HapticFeedback.selection()
            addressFocused = false
            onAccept(request)
            dismiss()
        case .failure(let error):
            // Another network's address, or a Lightning invoice, is a
            // finished entry and never a typo in progress, so it is always said.
            if showingErrors || error.isFinishedEntry {
                inputError = error.message
                refusedEntry = text.trimmingCharacters(in: .whitespacesAndNewlines)
            }
        }
    }

    private func pasteFromClipboard() {
        HapticFeedback.selection()
        guard let pasted = UIPasteboard.general.string?
            .trimmingCharacters(in: .whitespacesAndNewlines), !pasted.isEmpty else {
            inputError = BitcoinRequestError.notBitcoinAddress.message
            return
        }
        addressText = pasted
        submit(pasted, showingErrors: true)
    }
}
