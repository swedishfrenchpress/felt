import XCTest
@testable import felt

private let spendID = "4b1f09c2e7a35d6810f2c4b9a7e06d13c58b2f7a9e41d0c63b85f27e19ad04c7"
private let fundingID = "c81d3a5f02b9e47c6d10a83f5e27b94c1d06f8a2e53b7c90d41e6a28f7b3c05e"

/// A list shaped like Espresso's `index.json`, holding one vault: its payment
/// in and its spend, plus another vault's spend and an entry felt cannot read.
private func indexJSON(spendOK: Bool = true, relay: Bool = true, tip: UInt32 = 979_065, includeOurs: Bool = true,
                       chain: String = "main") -> Data {
    let ours = """
      {"id":"x","txid":"\(fundingID)","kind":"funding","n":0,"height":978925,"fee":312,"value":50000,
       "spent_by":{"txid":"\(spendID)","input":0,"height":978931},"derived":true,"details":{},
       "checks":{"script_hash":true},"ok":true},
      {"id":"y","txid":"\(spendID)","kind":"spend","n":0,"mode":"segwit","layout":"p2wsh-pins","level":80,
       "D":[56,59,59,59,59,59,59,59,59],"forgery_bits":80.09,"height":978931,"miner":{"tag":"/f2pool/m","pool":"F2Pool"},
       "fee":2120,"vsize":1060,"fee_rate":2.0,"value":50000,"out_value":47880,
       "funding":{"txid":"\(fundingID)","vout":0,"height":978925},
       "checks":{"script_hash":true,"relay":\(relay),"model":true,"consensus":true,"rebuilt":true,"arrangements":true,"t_lengths":true},
       "ok":\(spendOK),"details":{"witness_items":51,"witness_bytes":3854,"model":"accepted","arrangements":120,"cutoff":120,
       "forgery_bits_spend":80.09,"t_lengths":[56,59,59,59,59,59,59,59,59],"something_new":[1,2]}},
    """
    let json = """
    {"version":1,"chain":"\(chain)","updated":1796590735,"start_height":978243,
     "tip":{"height":\(tip),"hash":"00"},
     "entries":[
      \(includeOurs ? ours : "")
      {"id":"z","txid":"aaaa","kind":"spend","checks":{"consensus":true},"ok":true},
      {"id":"broken","kind":"spend"}
     ],
     "mempool":[],"layouts":{}}
    """
    return Data(json.utf8)
}

final class EspressoIndexTests: XCTestCase {
    func testReadsTheListAndSkipsAnEntryItCannotRead() throws {
        let index = try EspressoIndex.decode(indexJSON())
        XCTAssertEqual(index.version, 1)
        XCTAssertEqual(index.chain, "main")
        XCTAssertEqual(index.tip?.height, 979_065)
        XCTAssertEqual(index.entries.map(\.txid), [fundingID, spendID, "aaaa"])
    }

    func testFindsTheSpendAndThePaymentIntoTheVault() throws {
        let index = try EspressoIndex.decode(indexJSON())
        guard case .listed(let check) = index.outcome(spend: spendID, funding: fundingID, spendHeight: 978_931) else {
            return XCTFail("expected the spend to be listed")
        }
        XCTAssertTrue(check.passed)
        XCTAssertEqual(check.spend.level, 80)
        XCTAssertEqual(check.spend.lengths, [56, 59, 59, 59, 59, 59, 59, 59, 59])
        XCTAssertEqual(check.spend.miner?.pool, "F2Pool")
        XCTAssertEqual(check.funding?.txid, fundingID)
        XCTAssertEqual(check.funding?.derived, true)
        XCTAssertEqual(check.list.entryCount, 3)
        XCTAssertEqual(check.namedChecks.map(\.id),
                       ["consensus", "relay", "model", "rebuilt", "script_hash", "arrangements", "t_lengths"])
    }

    func testAFailedCheckIsNeverShownAsPassed() throws {
        let failedCheck = try EspressoIndex.decode(indexJSON(spendOK: true, relay: false))
        guard case .listed(let one) = failedCheck.outcome(spend: spendID, funding: fundingID, spendHeight: nil) else {
            return XCTFail("expected listed")
        }
        XCTAssertFalse(one.passed)
        XCTAssertEqual(one.namedChecks.first { $0.id == "relay" }?.passed, false)

        let failedVerdict = try EspressoIndex.decode(indexJSON(spendOK: false))
        guard case .listed(let two) = failedVerdict.outcome(spend: spendID, funding: fundingID, spendHeight: nil) else {
            return XCTFail("expected listed")
        }
        XCTAssertFalse(two.passed)
    }

    func testNotListedSaysWhetherTheListHasReadPastTheSpendsBlock() throws {
        let behind = try EspressoIndex.decode(indexJSON(tip: 978_930, includeOurs: false))
        XCTAssertEqual(behind.outcome(spend: spendID, funding: fundingID, spendHeight: 978_931), .notListed(scannedPast: false))

        let past = try EspressoIndex.decode(indexJSON(tip: 978_931, includeOurs: false))
        XCTAssertEqual(past.outcome(spend: spendID, funding: fundingID, spendHeight: 978_931), .notListed(scannedPast: true))
    }

    func testOnlyBitcoinsMainNetworkCounts() throws {
        let other = try EspressoIndex.decode(indexJSON(chain: "regtest"))
        XCTAssertEqual(other.outcome(spend: spendID, funding: fundingID, spendHeight: 978_931), .notListed(scannedPast: false))
    }

    func testASpendOnlyInEspressosUnminedListIsNotTaken() throws {
        let json = """
        {"version":1,"chain":"main","tip":{"height":978931},"entries":[],
         "mempool":[{"txid":"\(spendID)","kind":"spend","checks":{"consensus":true},"ok":true}]}
        """
        let index = try EspressoIndex.decode(Data(json.utf8))
        XCTAssertEqual(index.mempool.count, 1)
        XCTAssertEqual(index.outcome(spend: spendID, funding: fundingID, spendHeight: 978_931), .notListed(scannedPast: true))
    }

    func testChecksFeltCannotReadAreNeverShownAsPassed() throws {
        let json = """
        {"version":1,"chain":"main","entries":[
         {"txid":"\(spendID)","kind":"spend","checks":[{"name":"consensus","ok":true}],"ok":true}]}
        """
        let index = try EspressoIndex.decode(Data(json.utf8))
        guard case .listed(let check) = index.outcome(spend: spendID, funding: fundingID, spendHeight: nil) else {
            return XCTFail("expected listed")
        }
        XCTAssertEqual(check.verdict, .unreadable)
        XCTAssertFalse(check.passed)
    }

    func testRefusesSomethingThatIsNotTheList() {
        XCTAssertThrowsError(try EspressoIndex.decode(Data("<html>".utf8)))
    }

    func testTheExplorerLinkOpensOnTheTransaction() {
        XCTAssertEqual(EspressoIndex.pageURL(txid: spendID)?.absoluteString, "https://quantum.espressosys.com/#\(spendID)")
    }
}

@MainActor
final class EspressoChecksTests: XCTestCase {
    private var directory: URL!
    private var defaults: UserDefaults!
    private var suite = ""

    override func setUp() async throws {
        let id = UUID().uuidString
        directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("felt-espresso-\(id)", isDirectory: true)
        suite = "EspressoChecksTests.\(id)"
        defaults = UserDefaults(suiteName: suite)
    }

    override func tearDown() async throws {
        defaults.removePersistentDomain(forName: suite)
        try? FileManager.default.removeItem(at: directory)
    }

    /// Answers each request with the next of `answers`, and counts them.
    private final class Server: @unchecked Sendable {
        var answers: [(Int, Data, String?)]
        var requests: [URLRequest] = []
        init(_ answers: [(Int, Data, String?)]) { self.answers = answers }

        func load(_ request: URLRequest) throws -> (Data, URLResponse) {
            requests.append(request)
            guard !answers.isEmpty else { throw URLError(.notConnectedToInternet) }
            let (status, data, etag) = answers.removeFirst()
            let headers = etag.map { ["ETag": $0] } ?? [:]
            let response = HTTPURLResponse(url: request.url!, statusCode: status, httpVersion: nil, headerFields: headers)!
            return (data, response)
        }
    }

    private func store(_ server: Server, clock: @escaping () -> Date = Date.init) -> EspressoChecks {
        let recordStore = VaultRecordStore(directory: directory, legacyDefaults: defaults)
        return EspressoChecks(recordStore: recordStore, now: clock, load: { try server.load($0) })
    }

    func testNothingOffBitcoinsMainNetwork() async {
        let server = Server([(200, indexJSON(), nil)])
        let checks = store(server)
        checks.use(owner: "w", network: .regtest)
        checks.watch(funding: fundingID, spend: spendID, spendConfirmed: true, spendHeight: 978_931)
        XCTAssertNil(checks.state(forTransaction: spendID))
        await checks.lookUp()
        XCTAssertTrue(server.requests.isEmpty)
    }

    func testNeverDownloadsBeforeTheSpendIsInABlock() async {
        let server = Server([(200, indexJSON(), nil)])
        let checks = store(server)
        checks.use(owner: "w", network: .bitcoin)
        checks.watch(funding: fundingID, spend: spendID, spendConfirmed: false, spendHeight: nil)

        XCTAssertEqual(checks.state(forTransaction: spendID), .waitingForBlock)
        // The payment in shows nothing until Espresso has the vault.
        XCTAssertNil(checks.state(forTransaction: fundingID))
        await checks.lookUp(force: true)
        XCTAssertTrue(server.requests.isEmpty)
    }

    func testFindsTheVaultAndShowsItOnBothReceiptsWithoutDownloadingAgain() async throws {
        let server = Server([(200, indexJSON(), "\"v1\"")])
        let checks = store(server)
        checks.use(owner: "w", network: .bitcoin)
        checks.watch(funding: fundingID, spend: spendID, spendConfirmed: true, spendHeight: 978_931)
        XCTAssertEqual(checks.state(forTransaction: spendID), .looking)

        await checks.lookUp()

        guard case .checked(let check) = checks.state(forTransaction: spendID) else { return XCTFail("expected checked") }
        XCTAssertTrue(check.passed)
        XCTAssertEqual(checks.state(forTransaction: fundingID), .checked(check))
        XCTAssertFalse(checks.hasSomethingToLookUp)
        await checks.lookUp(force: true)
        XCTAssertEqual(server.requests.count, 1)

        // Kept on the phone for this wallet in the backup-excluded vault store,
        // never in UserDefaults (which syncs into device backups).
        let again = store(Server([]))
        again.use(owner: "w", network: .bitcoin)
        XCTAssertEqual(again.state(forTransaction: spendID), .checked(check))
        XCTAssertFalse(defaults.dictionaryRepresentation().keys.contains { $0.hasPrefix(StorageKeys.walletDataPrefix + "espresso.") })
        let dirValues = try directory.resourceValues(forKeys: [.isExcludedFromBackupKey])
        XCTAssertEqual(dirValues.isExcludedFromBackup, true)
        // Another wallet sees none of it.
        again.use(owner: "other", network: .bitcoin)
        XCTAssertNil(again.state(forTransaction: spendID))
    }

    func testNotYetListedThenAskedAgainWithTheListsVersionTag() async {
        var now = Date(timeIntervalSince1970: 1_800_000_000)
        let server = Server([
            (200, indexJSON(tip: 978_930, includeOurs: false), "\"v1\""),
            (304, Data(), nil),
            (200, indexJSON(), "\"v2\""),
        ])
        let checks = store(server, clock: { now })
        checks.use(owner: "w", network: .bitcoin)
        checks.watch(funding: fundingID, spend: spendID, spendConfirmed: true, spendHeight: 978_931)

        await checks.lookUp()
        XCTAssertEqual(checks.state(forTransaction: spendID),
                       .notListed(lookedAt: now, scannedPast: false, unreachable: false))

        // Within a minute, only Look again reads it again.
        now += 30
        await checks.lookUp()
        XCTAssertEqual(server.requests.count, 1)
        await checks.lookUp(force: true)
        XCTAssertEqual(server.requests.count, 2)
        XCTAssertEqual(server.requests[1].value(forHTTPHeaderField: "If-None-Match"), "\"v1\"")

        now += 61
        await checks.lookUp()
        guard case .checked = checks.state(forTransaction: spendID) else { return XCTFail("expected checked") }
    }

    func testASpendMinedSinceTheLastReadIsComparedAtOnceEvenWhenTheListIsUnchanged() async {
        var now = Date(timeIntervalSince1970: 1_800_000_000)
        let server = Server([(200, indexJSON(), "\"v1\""), (304, Data(), nil)])
        let checks = store(server, clock: { now })
        checks.use(owner: "w", network: .bitcoin)
        // Another vault, mined and not on the list; ours still on its way.
        checks.watch(funding: "f0", spend: "bbbb", spendConfirmed: true, spendHeight: 978_900)
        checks.watch(funding: fundingID, spend: spendID, spendConfirmed: false, spendHeight: nil)
        await checks.lookUp()
        XCTAssertEqual(checks.state(forTransaction: spendID), .waitingForBlock)

        // Ours is mined 30 seconds later: never compared, so it is not said to
        // be missing from a list read before it was mined, and it is looked
        // up at once, though a minute has not passed.
        now += 30
        checks.watch(funding: fundingID, spend: spendID, spendConfirmed: true, spendHeight: 978_931)
        XCTAssertEqual(checks.state(forTransaction: spendID), .looking)
        await checks.lookUp()

        XCTAssertEqual(server.requests.count, 2)
        XCTAssertEqual(server.requests[1].value(forHTTPHeaderField: "If-None-Match"), "\"v1\"")
        guard case .checked = checks.state(forTransaction: spendID) else { return XCTFail("expected checked from the kept list") }
    }

    func testSaysWhenTheListCannotBeReached() async {
        let now = Date(timeIntervalSince1970: 1_800_000_000)
        let checks = store(Server([]), clock: { now })
        checks.use(owner: "w", network: .bitcoin)
        checks.watch(funding: fundingID, spend: spendID, spendConfirmed: true, spendHeight: 978_931)
        await checks.lookUp()
        XCTAssertEqual(checks.state(forTransaction: spendID), .notListed(lookedAt: now, scannedPast: false, unreachable: true))
    }

    func testSaysWhenTheListHasReadPastTheSpendWithoutIt() async {
        let server = Server([(200, indexJSON(tip: 979_000, includeOurs: false), nil)])
        let checks = store(server)
        checks.use(owner: "w", network: .bitcoin)
        checks.watch(funding: fundingID, spend: spendID, spendConfirmed: true, spendHeight: 978_931)
        await checks.lookUp()
        guard case .notListed(_, let scannedPast, let unreachable) = checks.state(forTransaction: spendID) else {
            return XCTFail("expected not listed")
        }
        XCTAssertTrue(scannedPast)
        XCTAssertFalse(unreachable)
    }

    func testAnAnswerForAWalletNoLongerShownIsDropped() async {
        let gate = AsyncStream<Void>.makeStream()
        let recordStore = VaultRecordStore(directory: directory, legacyDefaults: defaults)
        let checks = EspressoChecks(recordStore: recordStore, load: { request in
            // Held until the test has changed the wallet.
            for await _ in gate.stream { break }
            let response = HTTPURLResponse(url: request.url!, statusCode: 200, httpVersion: nil, headerFields: nil)!
            return (indexJSON(), response)
        })
        checks.use(owner: "w", network: .bitcoin)
        checks.watch(funding: fundingID, spend: spendID, spendConfirmed: true, spendHeight: 978_931)
        let lookup = Task { await checks.lookUp() }
        while !checks.isLooking { await Task.yield() }

        checks.use(owner: "other", network: .bitcoin)
        // The new wallet is not held up by the old wallet's read.
        XCTAssertFalse(checks.isLooking)
        gate.continuation.yield(())
        await lookup.value

        XCTAssertNil(checks.state(forTransaction: spendID))
        checks.use(owner: "w", network: .bitcoin)
        XCTAssertEqual(checks.state(forTransaction: spendID), .looking)
    }
}
