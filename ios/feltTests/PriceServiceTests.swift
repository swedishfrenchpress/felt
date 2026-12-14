import XCTest
@testable import felt

@MainActor
final class PriceServiceTests: XCTestCase {
    func testStaleUSDResponseCannotOverwriteNewerEURPrice() async throws {
        let settings = makeSettings(currency: "USD")
        let fetcher = ControlledPriceFetcher()
        let updatedAt = Date(timeIntervalSince1970: 1_234)
        let service = PriceService(
            settingsStore: settings,
            priceFetcher: fetcher.fetch,
            now: { updatedAt },
            enableAutoRefresh: false
        )

        let usdRequest = Task { await service.fetchPrice() }
        let firstCurrency = await fetcher.nextStarted()
        XCTAssertEqual(firstCurrency, "USD")

        service.currencyCode = "EUR"
        let eurRequest = Task { await service.fetchPrice() }
        let secondCurrency = await fetcher.nextStarted()
        XCTAssertEqual(secondCurrency, "EUR")

        fetcher.complete(currency: "EUR", price: 90_000)
        await eurRequest.value
        fetcher.complete(currency: "USD", price: 100_000)
        await usdRequest.value

        XCTAssertEqual(service.currencyCode, "EUR")
        XCTAssertEqual(service.btcPriceUSD, 90_000, accuracy: 0)
        XCTAssertEqual(service.lastUpdated, updatedAt)
        XCTAssertEqual(
            try XCTUnwrap(settings.cachedPrice(currency: "EUR")),
            90_000,
            accuracy: 0
        )
        XCTAssertNil(settings.cachedPrice(currency: "USD"))
        XCTAssertFalse(service.isFetching)
    }

    func testResponseIsIgnoredAfterPricesAreDisabled() async {
        let settings = makeSettings(currency: "USD")
        let fetcher = ControlledPriceFetcher()
        let service = PriceService(
            settingsStore: settings,
            priceFetcher: fetcher.fetch,
            enableAutoRefresh: false
        )

        let request = Task { await service.fetchPrice() }
        let startedCurrency = await fetcher.nextStarted()
        XCTAssertEqual(startedCurrency, "USD")

        service.isEnabled = false
        fetcher.complete(currency: "USD", price: 100_000)
        await request.value

        XCTAssertFalse(service.isEnabled)
        XCTAssertFalse(service.isFetching)
        XCTAssertEqual(service.btcPriceUSD, 0, accuracy: 0)
        XCTAssertNil(settings.cachedPrice(currency: "USD"))
    }

    func testCancellingRefreshClearsFetchingWithoutPublishingAnError() async {
        let settings = makeSettings(currency: "USD")
        let fetcher = ControlledPriceFetcher()
        let service = PriceService(
            settingsStore: settings,
            priceFetcher: fetcher.fetch,
            enableAutoRefresh: false
        )

        let request = Task { await service.fetchPrice() }
        let startedCurrency = await fetcher.nextStarted()
        XCTAssertEqual(startedCurrency, "USD")

        request.cancel()
        await request.value

        XCTAssertTrue(request.isCancelled)
        XCTAssertFalse(service.isFetching)
        XCTAssertNil(service.errorMessage)
    }

    func testCachedPriceIsKeptPerCurrency() throws {
        let storage = InMemoryStorage()
        let cachedAt = Date(timeIntervalSince1970: 1_234)
        let settings = SettingsStore(storage: storage)
        settings.setCachedPrice(100_000, currency: "USD")
        settings.setCachedPriceDate(cachedAt, currency: "USD")

        XCTAssertEqual(
            try XCTUnwrap(settings.cachedPrice(currency: "USD")),
            100_000,
            accuracy: 0
        )
        XCTAssertEqual(settings.cachedPriceDate(currency: "USD"), cachedAt)
        XCTAssertNil(settings.cachedPrice(currency: "EUR"))
        XCTAssertNil(settings.cachedPriceDate(currency: "EUR"))

        settings.setCachedPrice(90_000, currency: "EUR")
        settings.setCachedPriceDate(cachedAt.addingTimeInterval(60), currency: "EUR")

        XCTAssertNil(settings.cachedPrice(currency: "GBP"))
        XCTAssertNil(settings.cachedPriceDate(currency: "GBP"))
    }

    func testCoinbasePriceRejectsNonFiniteOrNonPositiveAmounts() throws {
        for bad in ["Infinity", "-Infinity", "NaN", "0", "-100", "abc"] {
            let json = #"{"data":{"base":"BTC","currency":"USD","amount":"\#(bad)"}}"#
            XCTAssertThrowsError(try PriceService.decodeCoinbasePrice(Data(json.utf8)), bad)
        }
        let valid = #"{"data":{"base":"BTC","currency":"USD","amount":"102500.75"}}"#
        XCTAssertEqual(try PriceService.decodeCoinbasePrice(Data(valid.utf8)), 102_500.75, accuracy: 0.001)
    }

    func testFetcherReturningInfinityDoesNotOverwritePrice() async {
        let settings = makeSettings(currency: "USD")
        let service = PriceService(
            settingsStore: settings,
            priceFetcher: { _ in Double.infinity },
            enableAutoRefresh: false
        )

        await service.fetchPrice()

        XCTAssertEqual(service.btcPriceUSD, 0, accuracy: 0)
        XCTAssertNil(settings.cachedPrice(currency: "USD"))
        XCTAssertNotNil(service.errorMessage)
    }

    func testDisablingPricesClearsLiveRateAndStopsConversions() async {
        let settings = makeSettings(currency: "USD")
        settings.setCachedPrice(95_000, currency: "USD")
        settings.setCachedPriceDate(Date(timeIntervalSince1970: 1_234), currency: "USD")
        let service = PriceService(
            settingsStore: settings,
            priceFetcher: { _ in 95_000 },
            enableAutoRefresh: false
        )
        XCTAssertEqual(service.btcPriceUSD, 95_000, accuracy: 0)
        XCTAssertGreaterThan(service.satsToFiat(100_000), 0)

        service.isEnabled = false

        XCTAssertEqual(service.btcPriceUSD, 0, accuracy: 0)
        XCTAssertNil(service.lastUpdated)
        XCTAssertEqual(service.satsToFiat(100_000), 0, accuracy: 0)
        XCTAssertEqual(service.fiatToSats(100), 0)
        XCTAssertNil(service.formatSatsAsFiat(100_000))

        // Cold-starting while disabled must not load the stale cached rate either.
        let cold = PriceService(
            settingsStore: settings,
            priceFetcher: { _ in 95_000 },
            enableAutoRefresh: false
        )
        XCTAssertFalse(cold.isEnabled)
        XCTAssertEqual(cold.btcPriceUSD, 0, accuracy: 0)
        XCTAssertNil(cold.lastUpdated)
        XCTAssertNil(cold.formatSatsAsFiat(100_000))
    }

    private func makeSettings(currency: String) -> SettingsStore {
        let settings = SettingsStore(storage: InMemoryStorage())
        settings.priceEnabled = true
        settings.priceCurrencyCode = currency
        return settings
    }
}

@MainActor
private final class ControlledPriceFetcher {
    private var startedCurrencies: [String] = []
    private var startedWaiters: [CheckedContinuation<String, Never>] = []
    private var responses: [String: CheckedContinuation<Double, Error>] = [:]

    func fetch(currency: String) async throws -> Double {
        announceStarted(currency)
        return try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { continuation in
                responses[currency] = continuation
            }
        } onCancel: {
            Task { @MainActor [weak self] in
                self?.cancel(currency: currency)
            }
        }
    }

    func nextStarted() async -> String {
        if !startedCurrencies.isEmpty {
            return startedCurrencies.removeFirst()
        }
        return await withCheckedContinuation { continuation in
            startedWaiters.append(continuation)
        }
    }

    func complete(currency: String, price: Double) {
        responses.removeValue(forKey: currency)?.resume(returning: price)
    }

    private func announceStarted(_ currency: String) {
        if !startedWaiters.isEmpty {
            startedWaiters.removeFirst().resume(returning: currency)
        } else {
            startedCurrencies.append(currency)
        }
    }

    private func cancel(currency: String) {
        responses.removeValue(forKey: currency)?.resume(throwing: CancellationError())
    }
}
