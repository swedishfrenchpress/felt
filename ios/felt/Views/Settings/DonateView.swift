import SwiftUI

/// Settings, Donate: lets users support felt in bitcoin (on-chain, Lightning,
/// or silent payment), Monero, Ethereum, Solana, or fiat via Stripe. Reuses
/// the copy, addresses, and QR payloads from `website/donate/index.html`.
struct DonateView: View {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.dynamicTypeSize) private var typeSize
    @Namespace private var coinSelectionNamespace

    @State private var selectedCoin: DonationCoin = .bitcoin
    @State private var selectedBitcoinWay: BitcoinDonationWay = .onChain
    @State private var didCopy = false
    @State private var copiedResetTask: Task<Void, Never>?
    @State private var didSaveQR = false
    @State private var savedResetTask: Task<Void, Never>?
    @State private var isSavingQR = false
    @State private var saveError: String?
    @State private var readingStart: Date?
    @State private var readingEndTask: Task<Void, Never>?
    @State private var showsShareSheet = false

    private static let qrSize: CGFloat = 196

    private var option: DonationOption {
        DonationCatalog.option(for: selectedCoin, bitcoinWay: selectedBitcoinWay)
    }

    private var readingGroups: Int {
        option.isPlainAddress ? 0 : GroupedAddressText.groups(of: option.address).count
    }

    var body: some View {
        ScrollView {
            VStack(spacing: 0) {
                header
                    .padding(.top, 4)

                coinSelector
                    .padding(.top, 14)

                qrCard
                    .padding(.top, 12)

                methodSlot
                    .padding(.top, 14)

                actionButtons
                    .padding(.top, 12)

                addressBlock
                    .padding(.top, 12)

                footer
                    .padding(.top, 14)
                    .padding(.bottom, 24)
            }
            .padding(.horizontal, 20)
            .frame(maxWidth: 480)
            .frame(maxWidth: .infinity)
        }
        .scrollBounceBehavior(.basedOnSize)
        .screenTitle("Donate")
        .bareBackButton()
        .navigationBarTitleDisplayMode(.inline)
        .toolbarBackground(.hidden, for: .navigationBar)
        .accessibilityIdentifier("donate-screen")
        .sheet(isPresented: $showsShareSheet) {
            ShareSheet(items: [option.address])
        }
        .errorBanner($saveError)
        .onAppear {
            HapticFeedback.prepareCopyReading()
        }
        .onDisappear {
            copiedResetTask?.cancel()
            savedResetTask?.cancel()
            readingEndTask?.cancel()
        }
        .onChange(of: option) { _, newOption in
            stopReading()
            resetCopyState()
            resetSaveState()
            AccessibilityNotification.Announcement(newOption.name).post()
        }
        .onChange(of: selectedBitcoinWay) { _, _ in
            HapticFeedback.selection()
        }
    }

    // MARK: - Header

    private var header: some View {
        VStack(spacing: 8) {
            Text(DonationCatalog.headline)
                .feltText(.title)
                .multilineTextAlignment(.center)
                .accessibilityAddTraits(.isHeader)

            Text(DonationCatalog.lede)
                .font(.subheadline)
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)
                .fixedSize(horizontal: false, vertical: true)
        }
    }

    // MARK: - Coin Selector

    private var coinSelector: some View {
        ViewThatFits(in: .horizontal) {
            coinRow
            ScrollView(.horizontal, showsIndicators: false) {
                coinRow
            }
        }
    }

    private var coinRow: some View {
        HStack(spacing: 4) {
            ForEach(DonationCoin.allCases) { coin in
                coinButton(coin)
            }
        }
    }

    private func coinButton(_ coin: DonationCoin) -> some View {
        let isSelected = selectedCoin == coin
        return Button {
            selectCoin(coin)
        } label: {
            Text(coin.title)
                .font(.subheadline.weight(isSelected ? .semibold : .medium))
                .foregroundStyle(isSelected ? .primary : .secondary)
                .padding(.horizontal, 12)
                .padding(.vertical, 8)
                .background {
                    if isSelected {
                        if reduceMotion {
                            Capsule()
                                .fill(Color.primary.opacity(0.12))
                        } else {
                            Capsule()
                                .fill(Color.primary.opacity(0.12))
                                .matchedGeometryEffect(id: "donate-coin-pill", in: coinSelectionNamespace)
                        }
                    }
                }
                .frame(minHeight: 44)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(coin.title)
        .accessibilityAddTraits(isSelected ? [.isSelected] : [])
        .accessibilityIdentifier("donate-coin-\(coin.rawValue)")
    }

    // MARK: - QR Card

    private var qrCard: some View {
        Button(action: copyAddress) {
            PaymentCodeCard(
                content: option.qrPayload,
                size: Self.qrSize,
                onCopy: copyAddress,
                onShare: { showsShareSheet = true },
                onDownload: downloadQR,
                readingStart: readingStart,
                readingGroups: readingGroups,
                qrAccessibilityLabel: "QR code for \(option.name)",
                qrAccessibilityHint: "Contains a scannable \(option.copySubject)"
            )
            .id(option.qrPayload)
            .transition(.opacity)
        }
        .buttonStyle(PressableButtonStyle())
        .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.crossFade, value: option.qrPayload)
        .accessibilityIdentifier("donate-qr")
    }

    // MARK: - Bitcoin Way / Coin Name Slot

    /// Holds the bitcoin rail switch for Bitcoin and the coin name for every
    /// other coin in one fixed slot so Copy stays in place across switches.
    @ViewBuilder
    private var methodSlot: some View {
        if typeSize.isAccessibilitySize {
            if selectedCoin == .bitcoin {
                VStack(spacing: 8) {
                    ForEach(BitcoinDonationWay.allCases) { way in
                        let isSelected = selectedBitcoinWay == way
                        Button {
                            selectedBitcoinWay = way
                        } label: {
                            HStack(spacing: 12) {
                                Text(way.title)
                                    .font(.body.weight(isSelected ? .semibold : .regular))
                                    .foregroundStyle(.primary)
                                Spacer(minLength: 8)
                                Image(systemName: "checkmark")
                                    .font(.body.weight(.semibold))
                                    .foregroundStyle(Color.accentColor)
                                    .opacity(isSelected ? 1 : 0)
                            }
                            .padding(.horizontal, 16)
                            .padding(.vertical, 12)
                            .background(
                                Color.primary.opacity(isSelected ? 0.12 : 0.05),
                                in: RoundedRectangle(cornerRadius: 12, style: .continuous)
                            )
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel(way.title)
                        .accessibilityAddTraits(isSelected ? [.isSelected] : [])
                        .accessibilityIdentifier("donate-way-\(way.rawValue)")
                    }
                }
            } else {
                Text(option.name)
                    .font(.headline)
                    .foregroundStyle(.primary)
                    .frame(maxWidth: .infinity)
                    .accessibilityIdentifier("donate-method-name")
            }
        } else {
            ZStack {
                Picker("How to send bitcoin", selection: $selectedBitcoinWay) {
                    ForEach(BitcoinDonationWay.allCases) { way in
                        Text(way.title).tag(way)
                    }
                }
                .pickerStyle(.segmented)
                .labelsHidden()
                .opacity(selectedCoin == .bitcoin ? 1 : 0)
                .allowsHitTesting(selectedCoin == .bitcoin)
                .accessibilityHidden(selectedCoin != .bitcoin)
                .accessibilityIdentifier("donate-btc-way-picker")

                Text(option.name)
                    .font(.headline)
                    .foregroundStyle(.primary)
                    .opacity(selectedCoin == .bitcoin ? 0 : 1)
                    .accessibilityHidden(selectedCoin == .bitcoin)
                    .accessibilityIdentifier("donate-method-name")
            }
            .frame(maxWidth: 360)
            .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.crossFade, value: selectedCoin == .bitcoin)
        }
    }

    // MARK: - Actions

    @ViewBuilder
    private var actionButtons: some View {
        if typeSize.isAccessibilitySize {
            VStack(spacing: 12) {
                copyButton
                downloadButton
            }
            .frame(maxWidth: 360)
        } else {
            HStack(spacing: 12) {
                copyButton
                downloadButton
            }
            .frame(maxWidth: 360)
        }
    }

    private var copyButton: some View {
        Button(action: copyAddress) {
            ZStack {
                Text("Copy")
                    .blur(radius: didCopy && !reduceMotion ? 2 : 0)
                    .opacity(didCopy ? 0 : 1)
                    .animation(labelAnimation(leaving: didCopy), value: didCopy)
                Text("Copied")
                    .blur(radius: !didCopy && !reduceMotion ? 2 : 0)
                    .opacity(didCopy ? 1 : 0)
                    .animation(labelAnimation(leaving: !didCopy), value: didCopy)
            }
        }
        .flatSheetSecondaryButton()
        .accessibilityLabel(didCopy ? "Copied" : option.copyButtonTitle)
        .accessibilityHint("Copies the \(option.copySubject)")
        .accessibilityIdentifier("donate-copy")
    }

    private var downloadButton: some View {
        Button(action: downloadQR) {
            ZStack {
                Text("Download QR")
                    .blur(radius: didSaveQR && !reduceMotion ? 2 : 0)
                    .opacity(didSaveQR ? 0 : 1)
                    .animation(labelAnimation(leaving: didSaveQR), value: didSaveQR)
                Text("Saved")
                    .blur(radius: !didSaveQR && !reduceMotion ? 2 : 0)
                    .opacity(didSaveQR ? 1 : 0)
                    .animation(labelAnimation(leaving: !didSaveQR), value: didSaveQR)
            }
            .lineLimit(1)
            .minimumScaleFactor(0.85)
        }
        .flatSheetSecondaryButton()
        .disabled(isSavingQR)
        .accessibilityLabel(didSaveQR ? "Saved" : "Download QR")
        .accessibilityHint("Saves the \(option.name) QR code to your Photos library")
        .accessibilityIdentifier("donate-download-qr")
    }

    // MARK: - Address Block

    private var addressBlock: some View {
        Button(action: copyAddress) {
            addressContent
                .padding(.vertical, 12)
                .frame(minWidth: 44)
                .contentShape(Rectangle())
                .padding(.vertical, -12)
        }
        .buttonStyle(.plain)
        .frame(maxWidth: 360)
        .accessibilityLabel("\(option.name) address")
        .accessibilityValue(option.address)
        .accessibilityHint("Copies the \(option.copySubject)")
        .accessibilityIdentifier("donate-address")
    }

    @ViewBuilder
    private var addressContent: some View {
        let liveAddress = Group {
            if option.isPlainAddress {
                Text(option.address)
                    .feltText(.monoBody)
                    .foregroundStyle(.primary)
                    .multilineTextAlignment(.center)
                    .fixedSize(horizontal: false, vertical: true)
            } else {
                GroupedAddressText(
                    address: option.address,
                    readingStart: readingStart,
                    role: .monoBody
                )
            }
        }
        .id(option.address)
        .transition(.opacity)
        .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.crossFade, value: option.address)

        if typeSize.isAccessibilitySize {
            liveAddress
        } else {
            // Reserve the longest address's height at standard text sizes so
            // switching coins never shifts the fiat link underneath.
            ZStack(alignment: .top) {
                GroupedAddressText(address: DonationCatalog.longestAddress, role: .monoBody)
                    .hidden()
                    .accessibilityHidden(true)
                liveAddress
            }
        }
    }

    // MARK: - Footer

    private var footer: some View {
        VStack(spacing: 8) {
            Link(destination: DonationCatalog.fiatURL) {
                Text(DonationCatalog.fiatLinkTitle)
                    .feltText(.textLink)
                    .foregroundStyle(.secondary)
                    .padding(.vertical, 12)
                    .contentShape(Rectangle())
                    .padding(.vertical, -12)
            }
            .simultaneousGesture(TapGesture().onEnded { HapticFeedback.selection() })
            .accessibilityHint("Opens the Stripe donation page in your browser")
            .accessibilityIdentifier("donate-fiat")

            Text(DonationCatalog.thanks)
                .font(.footnote)
                .foregroundStyle(.tertiary)
        }
    }

    // MARK: - Actions

    private func selectCoin(_ coin: DonationCoin) {
        guard coin != selectedCoin else { return }
        HapticFeedback.selection()
        withAnimation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.flip) {
            selectedCoin = coin
        }
    }

    private func copyAddress() {
        UIPasteboard.general.string = option.address
        startReading()
        didCopy = true
        copiedResetTask?.cancel()
        copiedResetTask = Task { @MainActor in
            try? await Task.sleep(for: .seconds(1.5))
            guard !Task.isCancelled else { return }
            didCopy = false
        }
    }

    private func startReading() {
        guard readingStart == nil else { return }
        guard !option.isPlainAddress, !reduceMotion, !IntegrationTestConfig.shouldDisableAnimations else {
            HapticFeedback.impact(.light)
            return
        }
        let groups = readingGroups
        HapticFeedback.copyReading(groups: groups)
        readingStart = .now
        readingEndTask?.cancel()
        readingEndTask = Task { @MainActor in
            try? await Task.sleep(for: .seconds(FeltMotion.CopyReading.duration(groups: groups)))
            guard !Task.isCancelled else { return }
            readingStart = nil
        }
    }

    private func stopReading() {
        readingEndTask?.cancel()
        readingStart = nil
    }

    private func resetCopyState() {
        copiedResetTask?.cancel()
        didCopy = false
    }

    private func resetSaveState() {
        savedResetTask?.cancel()
        didSaveQR = false
    }

    private func downloadQR() {
        guard !isSavingQR else { return }
        let targetOption = option
        isSavingQR = true
        saveError = nil
        Task { @MainActor in
            let result = await DonationQRCodeExporter.saveToPhotos(option: targetOption)
            isSavingQR = false
            switch result {
            case .saved:
                HapticFeedback.notification(.success)
                didSaveQR = true
                AccessibilityNotification.Announcement("QR code saved to Photos").post()
                savedResetTask?.cancel()
                savedResetTask = Task { @MainActor in
                    try? await Task.sleep(for: .seconds(1.5))
                    guard !Task.isCancelled else { return }
                    didSaveQR = false
                }
            case .permissionDenied:
                HapticFeedback.notification(.error)
                saveError = "Couldn't save QR code. Allow Photos access in iOS Settings."
            case .failed:
                HapticFeedback.notification(.error)
                saveError = "Couldn't save QR code. Try again."
            }
        }
    }

    private func labelAnimation(leaving: Bool) -> Animation {
        if reduceMotion { return FeltMotion.reducedFade }
        return leaving ? FeltMotion.labelOut : FeltMotion.labelIn
    }
}

#Preview {
    NavigationStack {
        DonateView()
    }
}
