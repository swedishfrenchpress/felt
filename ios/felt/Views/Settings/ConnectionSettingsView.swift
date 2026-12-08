import SwiftUI

/// Settings, Connection: choose between asking a server about the wallet's
/// addresses (Server) or reading blocks directly from Bitcoin nodes (Private).
/// Custom node entry lives on a pushed `NodeSettingsView` so this screen stays
/// a clean two-way choice that fits above the tab bar without scrolling.
struct ConnectionSettingsView: View {
    @EnvironmentObject var walletManager: WalletManager
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    @State private var showSwitchToServerConfirm = false

    private var nodeValueLabel: String {
        if !walletManager.isUsingDefaultPeer { return "Custom" }
        return walletManager.network == .regtest ? "Default" : "Automatic"
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                VStack(spacing: 4) {
                    optionRow(
                        title: "Server",
                        summary: "Fast. felt asks a server about your addresses.",
                        statusLine: nil,
                        reserveStatusSpace: false,
                        selected: !walletManager.isPrivateSync,
                        identifier: "connection-mode-server"
                    ) {
                        selectServer()
                    }

                    optionRow(
                        title: "Private",
                        summary: "Slower. felt reads the blocks itself, so no server learns your addresses. Payments show after their first block.",
                        statusLine: walletManager.isPrivateSync ? walletManager.syncStatus.connectionSummary : nil,
                        reserveStatusSpace: walletManager.isPrivateSync,
                        selected: walletManager.isPrivateSync,
                        identifier: "connection-mode-private"
                    ) {
                        selectPrivate()
                    }
                }
                .padding(.top, 8)

                if walletManager.isPrivateSync {
                    NavigationLink {
                        NodeSettingsView()
                            .environmentObject(walletManager)
                    } label: {
                        HStack(spacing: 14) {
                            Text("Node")
                                .font(.body)
                                .foregroundStyle(.primary)

                            Spacer(minLength: 8)

                            Text(nodeValueLabel)
                                .font(.body)
                                .foregroundStyle(.secondary)

                            Image(systemName: "chevron.right")
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(.tertiary)
                                .accessibilityHidden(true)
                        }
                        .padding(.horizontal, 4)
                        .padding(.vertical, 14)
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .simultaneousGesture(TapGesture().onEnded { HapticFeedback.selection() })
                    .accessibilityIdentifier("connection-node")
                    .padding(.top, 8)
                    .transition(.opacity)
                }

                SettingsSectionFooter {
                    Text("Either way, felt asks a server for network fees and the newest blocks. Nothing in those questions is about your wallet.")
                }
            }
            .padding(.horizontal)
            .padding(.bottom, 32)
            .frame(maxWidth: 720)
            .frame(maxWidth: .infinity)
        }
        .navigationTitle("Connection")
        .navigationBarTitleDisplayMode(.inline)
        .bareBackButton()
        .toolbarBackground(.hidden, for: .navigationBar)
        .accessibilityIdentifier("connection-screen")
        .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.reflow, value: walletManager.isPrivateSync)
        .backdropSheet(isPresented: $showSwitchToServerConfirm) {
            ActionConfirmationSheet(
                title: "Use a server?",
                message: "felt will ask the server about your addresses. The server can keep what it learns.",
                actionLabel: "Use server",
                destructive: false,
                action: confirmSwitchToServer
            )
        }
        .bottomSheetBackdropHost()
    }

    // MARK: - Option Row

    private func optionRow(
        title: String,
        summary: String,
        statusLine: String?,
        reserveStatusSpace: Bool,
        selected: Bool,
        identifier: String,
        action: @escaping () -> Void
    ) -> some View {
        Button(action: action) {
            HStack(alignment: .firstTextBaseline, spacing: 12) {
                VStack(alignment: .leading, spacing: 3) {
                    Text(title)
                        .font(.body.weight(.semibold))
                        .foregroundStyle(.primary)
                    Text(summary)
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                        .fixedSize(horizontal: false, vertical: true)
                    if reserveStatusSpace {
                        ZStack(alignment: .leading) {
                            Text("Connected")
                                .font(.footnote)
                                .hidden()
                                .accessibilityHidden(true)
                            if let statusLine {
                                Text(statusLine)
                                    .font(.footnote)
                                    .monospacedDigit()
                                    .foregroundStyle(.secondary)
                                    .accessibilityIdentifier("connection-private-status")
                            }
                        }
                        .padding(.top, 2)
                    }
                }
                Spacer(minLength: 0)
                Image(systemName: "checkmark")
                    .font(.body.weight(.semibold))
                    .foregroundStyle(Color.accentColor)
                    .opacity(selected ? 1 : 0)
                    .accessibilityHidden(true)
            }
            .padding(.horizontal, 4)
            .padding(.vertical, 12)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(selected ? [.isSelected] : [])
        .accessibilityIdentifier(identifier)
    }

    // MARK: - Actions

    private func selectServer() {
        guard walletManager.isPrivateSync else { return }
        HapticFeedback.selection()
        showSwitchToServerConfirm = true
    }

    private func confirmSwitchToServer() {
        Task { @MainActor in
            await walletManager.setSyncMode(.server)
        }
    }

    private func selectPrivate() {
        guard !walletManager.isPrivateSync else { return }
        HapticFeedback.selection()
        Task { @MainActor in
            await walletManager.setSyncMode(.peers)
        }
    }
}

// MARK: - Node Settings

/// Optional custom Bitcoin node for Private sync, matching `ServerSettingsView`.
struct NodeSettingsView: View {
    static let unreachableNodeMessage = "Couldn't connect to this node"
    static let noCompactFiltersMessage = "This node doesn't share block filters. Turn on peerblockfilters and try again."

    @EnvironmentObject var walletManager: WalletManager
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    @State private var peerInput = ""
    @State private var isChecking = false
    @State private var isResetting = false
    @State private var errorMessage: String?
    @State private var didSave = false
    @State private var actionTask: Task<Void, Never>?
    @FocusState private var fieldFocused: Bool

    private var isBusy: Bool {
        isChecking || isResetting
    }

    private var trimmedInput: String {
        peerInput.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private var parsedInput: PeerAddress? {
        PeerAddress.parse(trimmedInput, defaultPort: walletManager.network.defaultPeerPort)
    }

    private var canSave: Bool {
        guard !isBusy, let parsed = parsedInput else { return false }
        return parsed.description != walletManager.customPeerAddress
    }

    private var nodePlaceholder: String {
        walletManager.network.defaultPeer?.description
            ?? "node.local:\(walletManager.network.defaultPeerPort)"
    }

    var body: some View {
        ScrollView {
            LazyVStack(spacing: 0) {
                SettingsSectionGroup(nil) {
                    HStack(spacing: 10) {
                        TextField(nodePlaceholder, text: $peerInput)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                            .keyboardType(.URL)
                            .submitLabel(.done)
                            .disabled(isBusy)
                            .focused($fieldFocused)
                            .onSubmit(saveNode)
                            .accessibilityLabel("Bitcoin node address")
                            .accessibilityIdentifier("connection-node-field")

                        ZStack {
                            if isChecking {
                                ProgressView()
                                    .controlSize(.small)
                                    .accessibilityLabel("Checking the node")
                            } else if didSave {
                                Image(systemName: "checkmark")
                                    .font(.body.weight(.semibold))
                                    .foregroundStyle(.green)
                                    .transition(.opacity)
                                    .accessibilityLabel("Saved")
                            }
                        }
                        .frame(width: 44, height: 44)
                    }
                    .padding(.leading, 14)
                    .padding(.vertical, 4)
                    .frame(minHeight: 52)
                    .quietSurface(in: RoundedRectangle(cornerRadius: 14))
                }

                // Reserve single-line height matching ServerSettingsView so
                // the field-to-footer spacing stays tight and balanced.
                ZStack(alignment: .topLeading) {
                    InlineNotice(message: Self.unreachableNodeMessage, severity: .error)
                        .hidden()
                        .accessibilityHidden(true)
                    if let errorMessage {
                        InlineNotice(message: errorMessage, severity: .error)
                            .transition(.opacity)
                            .accessibilityIdentifier("connection-node-error")
                    }
                }
                .padding(.horizontal, 6)
                .padding(.top, 8)

                SettingsSectionFooter {
                    Text("Optional. Add your own Bitcoin node and felt connects only to it for blocks and sending.")
                }

                VStack(spacing: 12) {
                    Button(action: saveNode) {
                        LoadingButtonLabel(title: "Save", isLoading: isChecking)
                    }
                    .capsuleButton()
                    .disabled(!canSave)
                    .accessibilityLabel("Save")
                    .accessibilityValue(isChecking ? "In progress" : "")
                    .accessibilityIdentifier("connection-node-save")

                    Button("Use default", action: useDefaultNode)
                        .flatSheetSecondaryButton()
                        .disabled(isBusy || walletManager.isUsingDefaultPeer)
                        .accessibilityIdentifier("connection-node-use-default")
                }
                .padding(.top, 16)
            }
            .padding(.horizontal)
            .padding(.bottom, 32)
            .frame(maxWidth: 720)
            .frame(maxWidth: .infinity)
        }
        .scrollDismissesKeyboard(.interactively)
        .navigationTitle("Node")
        .navigationBarTitleDisplayMode(.inline)
        .bareBackButton()
        .toolbarBackground(.hidden, for: .navigationBar)
        .accessibilityIdentifier("node-screen")
        .animation(reduceMotion ? nil : FeltMotion.flip, value: errorMessage)
        .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.crossFade, value: didSave)
        .onAppear { peerInput = walletManager.customPeerAddress }
        .onDisappear {
            actionTask?.cancel()
            actionTask = nil
            isChecking = false
            isResetting = false
        }
        .onChange(of: walletManager.customPeerAddress) { _, value in peerInput = value }
        .onChange(of: peerInput) { _, newValue in
            errorMessage = nil
            if newValue != walletManager.customPeerAddress {
                didSave = false
            }
        }
    }

    private func saveNode() {
        guard !isBusy else { return }
        if !trimmedInput.isEmpty && parsedInput == nil {
            HapticFeedback.notification(.error)
            errorMessage = "Enter a node address like \(nodePlaceholder)."
            return
        }
        guard canSave else { return }
        HapticFeedback.selection()
        fieldFocused = false
        isChecking = true
        errorMessage = nil
        let candidate = trimmedInput
        actionTask?.cancel()
        actionTask = Task { @MainActor in
            let outcome = await walletManager.setCustomPeer(candidate)
            guard !Task.isCancelled else { return }
            isChecking = false
            actionTask = nil
            switch outcome {
            case .connected:
                HapticFeedback.notification(.success)
                didSave = true
            case .noCompactFilters:
                HapticFeedback.notification(.error)
                errorMessage = Self.noCompactFiltersMessage
            case .unreachable:
                HapticFeedback.notification(.error)
                errorMessage = Self.unreachableNodeMessage
            }
        }
    }

    private func useDefaultNode() {
        guard !isBusy else { return }
        HapticFeedback.selection()
        fieldFocused = false
        isResetting = true
        errorMessage = nil
        actionTask?.cancel()
        actionTask = Task { @MainActor in
            await walletManager.useDefaultPeer()
            guard !Task.isCancelled else { return }
            isResetting = false
            actionTask = nil
            didSave = true
        }
    }
}
