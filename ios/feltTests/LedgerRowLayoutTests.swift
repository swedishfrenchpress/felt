import SwiftUI
import UIKit
import XCTest
@testable import felt

@MainActor
final class LedgerRowLayoutTests: XCTestCase {
    private static let allTheBitcoin: UInt64 = 2_099_999_997_690_000
    private static let standardSizes: [DynamicTypeSize] = [
        .xSmall, .small, .medium, .large, .xLarge, .xxLarge, .xxxLarge,
    ]
    private static let accessibilitySizes: [DynamicTypeSize] = [
        .accessibility1, .accessibility2, .accessibility3, .accessibility4, .accessibility5,
    ]
    private static let rowWidths: [CGFloat] = [288, 343, 361, 408]
    private static let sampleAmounts: [UInt64] = [
        1, 17_878, 1_000_000, 100_000_000, allTheBitcoin,
    ]

    // MARK: - Helpers

    private func makeFixture(
        useBitcoinSymbol: Bool = true,
        showFiatBalance: Bool = false,
        homeBalancePrimary: AmountDisplayPrimary = .sats,
        btcPriceUSD: Double = 0
    ) -> (settings: SettingsManager, priceService: PriceService) {
        let store = SettingsStore(storage: InMemoryStorage())
        store.useBitcoinSymbol = useBitcoinSymbol
        store.showFiatBalance = showFiatBalance
        store.homeBalancePrimary = homeBalancePrimary.rawValue
        store.bitcoinPriceCurrency = "USD"
        store.priceEnabled = showFiatBalance
        store.priceCurrencyCode = "USD"

        let settings = SettingsManager(settingsStore: store)
        let priceService = PriceService(
            settingsStore: store,
            priceFetcher: { _ in btcPriceUSD },
            enableAutoRefresh: false
        )
        priceService.btcPriceUSD = btcPriceUSD
        return (settings, priceService)
    }

    private func makeTransaction(
        amount: UInt64,
        type: WalletTransaction.TransactionType = .incoming,
        status: WalletTransaction.TransactionStatus = .pending,
        isSelfTransfer: Bool = false,
        date: Date = Date(timeIntervalSinceNow: -720)
    ) -> WalletTransaction {
        WalletTransaction(
            id: "tx-\(amount)-\(type)-\(status)-\(isSelfTransfer)",
            amount: amount,
            type: type,
            isSelfTransfer: isSelfTransfer,
            date: date,
            status: status
        )
    }

    private func makeVaultStatus(amount: UInt64) -> VaultStatus {
        VaultStatus(
            stage: .movingOut,
            payment: nil,
            spendID: nil,
            amount: amount,
            fee: 1_000,
            address: "bc1qexampleaddress"
        )
    }

    private func renderRow<V: View>(
        _ view: V,
        width: CGFloat,
        typeSize: DynamicTypeSize
    ) throws -> UIImage {
        let host = view
            .frame(width: width)
            .environment(\.dynamicTypeSize, typeSize)
            .background(Color.black)
            .environment(\.colorScheme, .dark)
        let renderer = ImageRenderer(content: host)
        renderer.scale = 2
        return try XCTUnwrap(renderer.uiImage)
    }

    /// Draws the rendered image into an explicit 8-bit RGBA bitmap inside
    /// `withUnsafeMutableBytes` so the backing buffer stays alive for the
    /// lifetime of the `CGContext`.
    private func rgbaPixels(of image: UIImage) -> (width: Int, height: Int, bytes: [UInt8])? {
        guard let cgImage = image.cgImage else { return nil }
        let width = cgImage.width
        let height = cgImage.height
        let bytesPerRow = width * 4
        var pixels = [UInt8](repeating: 0, count: height * bytesPerRow)
        let drew = pixels.withUnsafeMutableBytes { rawBuffer -> Bool in
            guard let baseAddress = rawBuffer.baseAddress,
                  let context = CGContext(
                      data: baseAddress,
                      width: width,
                      height: height,
                      bitsPerComponent: 8,
                      bytesPerRow: bytesPerRow,
                      space: CGColorSpaceCreateDeviceRGB(),
                      bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue | CGBitmapInfo.byteOrder32Big.rawValue
                  ) else {
                return false
            }
            context.draw(cgImage, in: CGRect(x: 0, y: 0, width: width, height: height))
            return true
        }
        return drew ? (width, height, pixels) : nil
    }

    /// Checks for non-black pixels in the image's trailing quarter, so a
    /// missing or stacked-to-leading amount cannot silently pass height checks.
    private func hasTrailingInk(in image: UIImage) -> Bool {
        guard let bitmap = rgbaPixels(of: image) else { return false }
        let bytesPerRow = bitmap.width * 4
        let startX = (bitmap.width * 3) / 4
        for y in 0..<bitmap.height {
            let rowOffset = y * bytesPerRow
            for x in startX..<bitmap.width {
                let offset = rowOffset + x * 4
                if bitmap.bytes[offset] > 16 || bitmap.bytes[offset + 1] > 16 || bitmap.bytes[offset + 2] > 16 {
                    return true
                }
            }
        }
        return false
    }

    /// Returns the bounding box of green pixels (confirmed incoming amount ink)
    /// in pixel coordinates, or nil when none are present.
    private func greenInkBounds(in image: UIImage) -> CGRect? {
        guard let bitmap = rgbaPixels(of: image) else { return nil }
        let bytesPerRow = bitmap.width * 4
        var minX = Int.max
        var minY = Int.max
        var maxX = Int.min
        var maxY = Int.min
        for y in 0..<bitmap.height {
            let rowOffset = y * bytesPerRow
            for x in 0..<bitmap.width {
                let offset = rowOffset + x * 4
                let r = Int(bitmap.bytes[offset])
                let g = Int(bitmap.bytes[offset + 1])
                let b = Int(bitmap.bytes[offset + 2])
                if g > 100 && g > r + 40 && g > b + 40 {
                    minX = min(minX, x)
                    minY = min(minY, y)
                    maxX = max(maxX, x)
                    maxY = max(maxY, y)
                }
            }
        }
        guard minX <= maxX, minY <= maxY else { return nil }
        return CGRect(x: minX, y: minY, width: maxX - minX + 1, height: maxY - minY + 1)
    }

    // MARK: - Layout invariants

    /// Exact screenshot repro: on a 320pt Display Zoom screen (288pt inside
    /// Home's 16pt horizontal padding), "Receiving Bitcoin" + ₿17,878 must stay
    /// on one horizontal line with the same height as a 1-sat row and visible
    /// ink at the trailing edge.
    func testReceiving17878StaysOnOneLineAt320() throws {
        // Negative control for `hasTrailingInk`: pure black has no ink.
        let blank = try renderRow(Color.black.frame(height: 60), width: 288, typeSize: .large)
        XCTAssertFalse(hasTrailingInk(in: blank), "Solid black image must not report trailing ink")

        let env = makeFixture()
        let baseline = try renderRow(
            TransactionRowView(
                transaction: makeTransaction(amount: 1),
                settings: env.settings,
                priceService: env.priceService
            ) {},
            width: 288,
            typeSize: .large
        )
        let target = try renderRow(
            TransactionRowView(
                transaction: makeTransaction(amount: 17_878),
                settings: env.settings,
                priceService: env.priceService
            ) {},
            width: 288,
            typeSize: .large
        )

        let attachment = XCTAttachment(image: target)
        attachment.name = "receiving-17878-320pt"
        attachment.lifetime = .keepAlways
        add(attachment)

        XCTAssertEqual(
            target.size.height, baseline.size.height, accuracy: 0.5,
            "Receiving Bitcoin ₿17,878 stacked onto an extra line at 320pt"
        )
        XCTAssertTrue(
            hasTrailingInk(in: target),
            "Expected trailing amount pixels beside Receiving Bitcoin at 320pt"
        )
    }

    /// Across every iPhone width, every non-accessibility Dynamic Type size,
    /// all four transaction titles, and amounts up to all 21M BTC, row height
    /// must never depend on the amount.
    func testRowHeightNeverDependsOnTheAmount() throws {
        let env = makeFixture()
        let cases: [(WalletTransaction.TransactionType, WalletTransaction.TransactionStatus, Bool)] = [
            (.incoming, .pending, false),    // "Receiving Bitcoin"
            (.incoming, .completed, false),  // "Bitcoin received"
            (.outgoing, .completed, false),  // "Bitcoin sent"
            (.outgoing, .completed, true),   // "Sent to yourself"
        ]

        for width in Self.rowWidths {
            for typeSize in Self.standardSizes {
                for (type, status, isSelf) in cases {
                    let baseline = try renderRow(
                        TransactionRowView(
                            transaction: makeTransaction(
                                amount: 1, type: type, status: status, isSelfTransfer: isSelf
                            ),
                            settings: env.settings,
                            priceService: env.priceService
                        ) {},
                        width: width,
                        typeSize: typeSize
                    )
                    for amount in Self.sampleAmounts.dropFirst() {
                        let rendered = try renderRow(
                            TransactionRowView(
                                transaction: makeTransaction(
                                    amount: amount, type: type, status: status, isSelfTransfer: isSelf
                                ),
                                settings: env.settings,
                                priceService: env.priceService
                            ) {},
                            width: width,
                            typeSize: typeSize
                        )
                        XCTAssertEqual(
                            rendered.size.height, baseline.size.height, accuracy: 0.5,
                            "Row height changed at width=\(width) size=\(typeSize) amount=\(amount)"
                        )
                    }
                }
            }
        }
    }

    /// VaultRow shares the same invariant: height never depends on amount at
    /// standard Dynamic Type sizes.
    func testVaultRowHeightNeverDependsOnTheAmount() throws {
        let env = makeFixture()
        for width in Self.rowWidths {
            for typeSize in Self.standardSizes {
                let baseline = try renderRow(
                    VaultRow(status: makeVaultStatus(amount: 1), settings: env.settings) {},
                    width: width,
                    typeSize: typeSize
                )
                for amount in Self.sampleAmounts.dropFirst() {
                    let rendered = try renderRow(
                        VaultRow(status: makeVaultStatus(amount: amount), settings: env.settings) {},
                        width: width,
                        typeSize: typeSize
                    )
                    XCTAssertEqual(
                        rendered.size.height, baseline.size.height, accuracy: 0.5,
                        "VaultRow height changed at width=\(width) size=\(typeSize) amount=\(amount)"
                    )
                }
            }
        }
    }

    /// With fiat enabled (in both sats-primary and fiat-primary order) and long
    /// dates (yesterday and prior-year), row height stays invariant from 1 sat
    /// up to all 21M BTC at 320pt across all seven standard Dynamic Type sizes.
    func testRowWithFiatAndLongDatesStaysOnOneLine() throws {
        let calendar = Calendar.current
        let yesterday = calendar.date(byAdding: .day, value: -1, to: Date())!
        let priorYear = calendar.date(from: DateComponents(year: 2025, month: 9, day: 30, hour: 12))!

        for primary in [AmountDisplayPrimary.sats, .fiat] {
            let env = makeFixture(
                useBitcoinSymbol: true,
                showFiatBalance: true,
                homeBalancePrimary: primary,
                btcPriceUSD: 100_000
            )
            for date in [yesterday, priorYear] {
                for typeSize in Self.standardSizes {
                    let baseline = try renderRow(
                        TransactionRowView(
                            transaction: makeTransaction(
                                amount: 1, type: .incoming, status: .completed, date: date
                            ),
                            settings: env.settings,
                            priceService: env.priceService
                        ) {},
                        width: 288,
                        typeSize: typeSize
                    )
                    let largest = try renderRow(
                        TransactionRowView(
                            transaction: makeTransaction(
                                amount: Self.allTheBitcoin, type: .incoming, status: .completed, date: date
                            ),
                            settings: env.settings,
                            priceService: env.priceService
                        ) {},
                        width: 288,
                        typeSize: typeSize
                    )
                    XCTAssertEqual(
                        largest.size.height, baseline.size.height, accuracy: 0.5,
                        "Fiat row height diverged for primary=\(primary) size=\(typeSize)"
                    )
                    XCTAssertTrue(
                        hasTrailingInk(in: largest),
                        "Expected trailing amount ink for primary=\(primary) size=\(typeSize)"
                    )
                }
            }
        }
    }

    /// At the narrowest row content width (280pt = 320pt screen minus 16pt
    /// Home padding and 4pt row padding on each side), `CashuTextRole.amountRow`
    /// must apply `rowScaleFloor` and fit the widest possible confirmed incoming
    /// amount (+2,099,999,997,690,000 sat and fiat) across all standard sizes
    /// (with scaled title floor) and at AX5 stacked.
    func testLargestAmountFitsAtTheScaleFloor() throws {
        XCTAssertEqual(
            CashuTextRole.amountRow.minimumScaleFactor,
            CashuTextRole.rowScaleFloor,
            "amountRow must enforce rowScaleFloor"
        )

        let fiatText = "+" + AmountFormatter.fiat(
            sats: Self.allTheBitcoin, btcPrice: 100_000, currencyCode: "USD"
        )!

        for typeSize in Self.standardSizes {
            let scaledFloor = CashuTypeScale.scaled(
                LedgerRowMetrics.titleFloor,
                relativeTo: .body,
                at: typeSize,
                cap: .greatestFiniteMagnitude
            )
            let available = 280 - LedgerRowMetrics.iconSize - LedgerRowMetrics.gap - scaledFloor - LedgerRowMetrics.gap
            let font = UIFont.monospacedDigitSystemFont(
                ofSize: CashuTextRole.amountRow.pointSize(at: typeSize),
                weight: .medium
            )
            let candidates = [
                "+" + AmountFormatter.sats(Self.allTheBitcoin, useBitcoinSymbol: true),
                "+" + AmountFormatter.sats(Self.allTheBitcoin, useBitcoinSymbol: false),
                fiatText,
            ]
            for text in candidates {
                let idealWidth = (text as NSString).size(withAttributes: [.font: font]).width
                let scaledWidth = idealWidth * CashuTextRole.amountRow.minimumScaleFactor
                XCTAssertLessThanOrEqual(
                    scaledWidth, available,
                    "\(text) at \(typeSize) scales to \(scaledWidth)pt > \(available)pt"
                )
            }
        }

        // Stacked at AX5: full row width minus icon and single gap.
        let stackedAvailable = 280 - LedgerRowMetrics.iconSize - LedgerRowMetrics.gap
        let ax5Font = UIFont.monospacedDigitSystemFont(
            ofSize: CashuTextRole.amountRow.pointSize(at: .accessibility5),
            weight: .medium
        )
        for useSymbol in [true, false] {
            let text = "+" + AmountFormatter.sats(Self.allTheBitcoin, useBitcoinSymbol: useSymbol)
            let idealWidth = (text as NSString).size(withAttributes: [.font: ax5Font]).width
            XCTAssertLessThanOrEqual(
                idealWidth * CashuTextRole.amountRow.minimumScaleFactor,
                stackedAvailable,
                "\(text) at AX5 exceeds stacked width \(stackedAvailable)pt"
            )
        }

        let largeAvailable = 280 - LedgerRowMetrics.iconSize - LedgerRowMetrics.gap - LedgerRowMetrics.titleFloor - LedgerRowMetrics.gap
        for useSymbol in [true, false] {
            let env = makeFixture(useBitcoinSymbol: useSymbol)
            let tx = makeTransaction(amount: Self.allTheBitcoin, type: .incoming, status: .completed)
            let maxRow = try renderRow(
                TransactionRowView(
                    transaction: tx,
                    settings: env.settings,
                    priceService: env.priceService
                ) {},
                width: 288,
                typeSize: .large
            )
            let attachment = XCTAttachment(image: maxRow)
            attachment.name = useSymbol ? "max-amount-symbol-320pt" : "max-amount-sat-320pt"
            attachment.lifetime = .keepAlways
            add(attachment)
            XCTAssertTrue(hasTrailingInk(in: maxRow), "Expected trailing amount ink on max-amount row")

            // Verify the production amount column matches a reference rendering
            // of the complete formatted value at the offered width, and differs
            // from an unscaled `minimumScaleFactor(1)` truncated control.
            let fullText = "+" + AmountFormatter.sats(Self.allTheBitcoin, useBitcoinSymbol: useSymbol)
            let scaledColumn = try renderRow(
                TransactionAmountColumn(
                    transaction: tx,
                    settings: env.settings,
                    priceService: env.priceService
                ),
                width: largeAvailable,
                typeSize: .large
            )
            let completeReference = try renderRow(
                Text(fullText)
                    .cashuText(.amountRow)
                    .frame(height: CashuTextRole.amountRow.lineHeight(at: .large, fonts: .system))
                    .foregroundStyle(.green),
                width: largeAvailable,
                typeSize: .large
            )
            let truncatedControl = try renderRow(
                Text(fullText)
                    .font(.system(.body, weight: .medium).monospacedDigit())
                    .lineLimit(1)
                    .minimumScaleFactor(1)
                    .frame(height: CashuTextRole.amountRow.lineHeight(at: .large, fonts: .system))
                    .foregroundStyle(.green),
                width: largeAvailable,
                typeSize: .large
            )
            let scaledBytes = try XCTUnwrap(rgbaPixels(of: scaledColumn)?.bytes)
            let referenceBytes = try XCTUnwrap(rgbaPixels(of: completeReference)?.bytes)
            let truncatedBytes = try XCTUnwrap(rgbaPixels(of: truncatedControl)?.bytes)
            XCTAssertEqual(
                scaledBytes, referenceBytes,
                "TransactionAmountColumn did not render the complete formatted value \(fullText)"
            )
            XCTAssertNotEqual(
                scaledBytes, truncatedBytes,
                "TransactionAmountColumn rendered identically to an unscaled truncated control for \(fullText)"
            )
        }
    }

    /// Accessibility sizes stack every row uniformly regardless of amount:
    /// comparing `VaultRow` with an amount against `VaultRow(status: nil)` at
    /// the SAME Dynamic Type size proves the amount occupies its own stacked
    /// line at AX1–AX5 (whereas at `.large` both have identical height).
    func testAccessibilitySizesStackEveryRow() throws {
        let env = makeFixture()

        let inlineEmptyVault = try renderRow(
            VaultRow(status: nil, settings: env.settings) {},
            width: 288,
            typeSize: .large
        )
        let inlineFundedVault = try renderRow(
            VaultRow(status: makeVaultStatus(amount: 1), settings: env.settings) {},
            width: 288,
            typeSize: .large
        )
        XCTAssertEqual(
            inlineFundedVault.size.height, inlineEmptyVault.size.height, accuracy: 0.5,
            "At standard size .large, VaultRow amount must stay inline beside the title"
        )

        for typeSize in Self.accessibilitySizes {
            let emptyVault = try renderRow(
                VaultRow(status: nil, settings: env.settings) {},
                width: 288,
                typeSize: typeSize
            )
            let fundedVault = try renderRow(
                VaultRow(status: makeVaultStatus(amount: 1), settings: env.settings) {},
                width: 288,
                typeSize: typeSize
            )
            XCTAssertGreaterThan(
                fundedVault.size.height, emptyVault.size.height + 10,
                "Expected VaultRow amount to stack onto its own line at \(typeSize)"
            )

            let small = try renderRow(
                TransactionRowView(
                    transaction: makeTransaction(amount: 1, type: .incoming, status: .completed),
                    settings: env.settings,
                    priceService: env.priceService
                ) {},
                width: 288,
                typeSize: typeSize
            )
            let greenBounds = try XCTUnwrap(
                greenInkBounds(in: small),
                "Expected confirmed incoming green amount pixels at \(typeSize)"
            )
            let pixelWidth = CGFloat(try XCTUnwrap(small.cgImage).width)
            let pixelHeight = CGFloat(try XCTUnwrap(small.cgImage).height)
            XCTAssertLessThan(
                greenBounds.minX, pixelWidth * 0.5,
                "Expected stacked incoming amount at leading edge at \(typeSize)"
            )
            XCTAssertGreaterThan(
                greenBounds.minY, pixelHeight * 0.5,
                "Expected stacked incoming amount below subtitle at \(typeSize)"
            )

            let largest = try renderRow(
                TransactionRowView(
                    transaction: makeTransaction(amount: Self.allTheBitcoin, type: .incoming, status: .completed),
                    settings: env.settings,
                    priceService: env.priceService
                ) {},
                width: 288,
                typeSize: typeSize
            )
            XCTAssertLessThanOrEqual(
                largest.size.height, small.size.height + 0.5,
                "Large amount added an extra line in stacked accessibility row at \(typeSize)"
            )
        }
    }

    /// Short relative dates compact recent minutes, drop yesterday's clock
    /// time, and use compact numeric dates for prior years, and every short
    /// subtitle fits inside the scaled title floor across all seven standard
    /// Dynamic Type sizes.
    func testShortDatesFitTitleFloor() {
        let calendar = Calendar.current
        let now = calendar.date(from: DateComponents(year: 2026, month: 12, day: 7, hour: 12, minute: 0))!
        let tenMinAgo = now.addingTimeInterval(-600)
        let fiftyNineMinAgo = now.addingTimeInterval(-59 * 60)
        let yesterday = calendar.date(byAdding: .day, value: -1, to: now)!
        let sameYear = calendar.date(from: DateComponents(year: 2026, month: 9, day: 30, hour: 12, minute: 0))!
        let priorYear = calendar.date(from: DateComponents(year: 2025, month: 9, day: 30, hour: 12, minute: 0))!

        let fullYesterday = TransactionRowView.formatRelativeDate(yesterday, now: now)
        let shortYesterday = TransactionRowView.formatShortRelativeDate(yesterday, now: now)
        let shortMinutes = TransactionRowView.formatShortRelativeDate(fiftyNineMinAgo, now: now)
        let sameYearLabel = TransactionRowView.formatShortRelativeDate(sameYear, now: now)
        let shortPriorYear = TransactionRowView.formatShortRelativeDate(priorYear, now: now)

        XCTAssertEqual(TransactionRowView.formatShortRelativeDate(tenMinAgo, now: now), "10m")
        XCTAssertEqual(shortMinutes, "59m")
        XCTAssertTrue(fullYesterday.hasPrefix("Yesterday "))
        XCTAssertEqual(shortYesterday, "Yesterday")
        XCTAssertFalse(shortPriorYear.isEmpty)

        for typeSize in Self.standardSizes {
            let scaledFloor = CashuTypeScale.scaled(
                LedgerRowMetrics.titleFloor,
                relativeTo: .body,
                at: typeSize,
                cap: .greatestFiniteMagnitude
            )
            let font = UIFont.preferredFont(
                forTextStyle: .footnote,
                compatibleWith: CashuTypeScale.traits(typeSize)
            )
            for label in [shortMinutes, "12:59 PM", sameYearLabel, shortYesterday, shortPriorYear, "Pending"] {
                let width = (label as NSString).size(withAttributes: [.font: font]).width
                XCTAssertLessThanOrEqual(
                    width, scaledFloor,
                    "Short subtitle '\(label)' (\(width)pt) exceeds scaled titleFloor (\(scaledFloor)pt) at \(typeSize)"
                )
            }
        }
    }
}
