import Foundation

/// What Espresso's list says about this wallet's vaults, for the vault screen
/// and for the receipts of the payments into and out of a vault.
///
/// Espresso can only check a vault once its bitcoin moves back out: a vault's
/// lock is written out on the chain only when it is spent, so until then no
/// one can inspect it, Espresso included. So the list is downloaded only
/// while a vault's spend is in a block and not yet found in it, and only
/// while someone is looking at that vault or its receipt. Once found, the
/// result is kept on the phone and never downloaded again.
///
/// Bitcoin's main network only: Espresso lists nothing else.
@MainActor
final class EspressoChecks: ObservableObject {
    static let shared = EspressoChecks()

    /// What a vault's spend or the payment into it shows.
    enum State: Equatable {
        /// The spend is on its way and not in a block yet.
        case waitingForBlock
        /// The spend is in a block and has not been compared with the list yet.
        case looking
        /// The spend is in a block and was not in the list it was compared with.
        /// `lookedAt`: when that copy of the list was read.
        /// `scannedPast`: the list had read past its block.
        /// `unreachable`: the last try to read the list failed.
        case notListed(lookedAt: Date?, scannedPast: Bool, unreachable: Bool)
        case checked(EspressoCheck)
    }

    /// One vault of this wallet, from the payment in to the spend out.
    struct Vault: Codable, Equatable {
        var funding: String
        var spend: String
        var spendConfirmed: Bool
        var spendHeight: UInt32?
        var check: EspressoCheck?
    }

    typealias Loader = @Sendable (URLRequest) async throws -> (Data, URLResponse)

    /// This wallet's vaults with a spend. Empty off the main network.
    @Published private(set) var vaults: [Vault] = []
    @Published private(set) var isLooking = false
    /// When the list was last asked for, whatever came of it.
    @Published private(set) var lookedAt: Date?
    @Published private(set) var unreachable = false
    /// For each spend, when the copy of the list it was last compared with
    /// was read. A spend is never said to be missing from a list nobody
    /// compared it with.
    @Published private(set) var comparedAt: [String: Date] = [:]
    /// Spends the list was read past without holding them.
    @Published private(set) var scannedPast: Set<String> = []

    /// Reads at most this often, unless asked again by hand or a spend has
    /// never been compared with the list.
    static let interval: TimeInterval = 60

    private let recordStore: VaultRecordStore
    private let load: Loader
    private let now: () -> Date
    private var owner: String?
    /// Changes with each wallet, so a read started for one wallet never
    /// touches another's.
    private var generation = 0
    /// The list's version tag and its contents from the last read: an
    /// unchanged list is not downloaded again, and is still compared with a
    /// spend that came into a block since.
    private var etag: String?
    private var lastIndex: EspressoIndex?

    init(
        recordStore: VaultRecordStore = VaultRecordStore(),
        now: @escaping () -> Date = Date.init,
        load: @escaping Loader = EspressoChecks.download
    ) {
        self.recordStore = recordStore
        self.now = now
        self.load = load
    }

    private nonisolated static let session: URLSession = {
        let config = URLSessionConfiguration.ephemeral
        config.urlCache = nil
        config.httpCookieStorage = nil
        config.httpShouldSetCookies = false
        return URLSession(configuration: config)
    }()

    /// Downloads the list in network chunks, stopping immediately on non-200
    /// statuses or as soon as the response exceeds `EspressoIndex.maximumBytes`.
    nonisolated static func download(_ request: URLRequest) async throws -> (Data, URLResponse) {
        let limit = EspressoIndex.maximumBytes
        let task = session.dataTask(with: request)
        return try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { continuation in
                let delegate = BoundedDownloadDelegate(limit: limit, continuation: continuation)
                task.delegate = delegate
                task.resume()
            }
        } onCancel: {
            task.cancel()
        }
    }

    // MARK: - Whose vaults

    /// Follows one wallet on one network: `owner` tells one wallet's records
    /// from another's. Anything but Bitcoin's main network has nothing here.
    func use(owner: String?, network: BitcoinNetwork) {
        let next = network == .bitcoin ? owner : nil
        guard next != self.owner else { return }
        self.owner = next
        generation += 1
        vaults = next.map(read) ?? []
        isLooking = false
        lookedAt = nil
        unreachable = false
        comparedAt = [:]
        scannedPast = []
        etag = nil
        lastIndex = nil
    }

    /// True while a wallet on Bitcoin's main network is followed.
    var isFollowing: Bool { owner != nil }

    /// A vault whose bitcoin has moved, or is moving, back out.
    func watch(funding: String, spend: String, spendConfirmed: Bool, spendHeight: UInt32?) {
        guard owner != nil else { return }
        if let index = vaults.firstIndex(where: { $0.spend == spend }) {
            var vault = vaults[index]
            vault.funding = funding
            vault.spendConfirmed = spendConfirmed
            vault.spendHeight = spendHeight ?? vault.spendHeight
            guard vault != vaults[index] else { return }
            vaults[index] = vault
        } else {
            vaults.append(Vault(funding: funding, spend: spend, spendConfirmed: spendConfirmed, spendHeight: spendHeight))
        }
        save()
    }

    // MARK: - What to show

    /// What a transaction of this wallet shows, or `nil` for one that is not
    /// a vault's, and for the payment into a vault Espresso cannot see yet.
    func state(forTransaction txid: String) -> State? {
        if let vault = vaults.first(where: { $0.spend == txid }) {
            if let check = vault.check { return .checked(check) }
            guard vault.spendConfirmed else { return .waitingForBlock }
            guard let compared = comparedAt[txid] else {
                // Never compared: still looking, unless the list could not be had.
                return unreachable && !isLooking
                    ? .notListed(lookedAt: lookedAt, scannedPast: false, unreachable: true) : .looking
            }
            return .notListed(lookedAt: compared, scannedPast: scannedPast.contains(txid), unreachable: unreachable)
        }
        // The payment in shows the check only once Espresso has it: before
        // the spend, there is nothing of the vault for anyone to check.
        if let check = vaults.first(where: { $0.funding == txid })?.check { return .checked(check) }
        return nil
    }

    /// True while some vault's spend is in a block and not yet found.
    var hasSomethingToLookUp: Bool {
        vaults.contains { $0.check == nil && $0.spendConfirmed }
    }

    /// True while a spend in a block has never been compared with the list.
    private var hasUncomparedSpend: Bool {
        vaults.contains { $0.check == nil && $0.spendConfirmed && comparedAt[$0.spend] == nil }
    }

    // MARK: - Reading the list

    /// Reads Espresso's list for any vault spend not found in it yet. At most
    /// once a minute, unless `force` (Look again) or a spend has never been
    /// compared with it. An unchanged list is not downloaded again.
    func lookUp(force: Bool = false) async {
        guard owner != nil, hasSomethingToLookUp, !isLooking else { return }
        if !force, !hasUncomparedSpend, let lookedAt, now().timeIntervalSince(lookedAt) < Self.interval { return }
        let turn = generation
        isLooking = true
        defer { if generation == turn { isLooking = false } }

        var request = URLRequest(url: EspressoIndex.url, timeoutInterval: 30)
        request.cachePolicy = .reloadIgnoringLocalCacheData
        if let etag, lastIndex != nil { request.setValue(etag, forHTTPHeaderField: "If-None-Match") }

        do {
            let (data, response) = try await load(request)
            // The wallet may have changed while the list was downloading.
            guard generation == turn else { return }
            let http = response as? HTTPURLResponse
            if http?.statusCode == 304, let lastIndex {
                lookedAt = now()
                unreachable = false
                apply(lastIndex, readAt: now())
                return
            }
            guard http?.statusCode == 200, data.count <= EspressoIndex.maximumBytes else {
                lookedAt = now()
                unreachable = true
                return
            }
            // About a megabyte of JSON: read off the main thread.
            let index = try await Task.detached(priority: .utility) { try EspressoIndex.decode(data) }.value
            guard generation == turn else { return }
            etag = http?.value(forHTTPHeaderField: "ETag")
            lastIndex = index
            lookedAt = now()
            unreachable = false
            apply(index, readAt: now())
        } catch {
            guard generation == turn else { return }
            lookedAt = now()
            unreachable = true
        }
    }

    /// Takes what the list says about each vault spend in a block not yet
    /// found in it.
    func apply(_ index: EspressoIndex, readAt: Date) {
        var changed = false
        for position in vaults.indices where vaults[position].check == nil && vaults[position].spendConfirmed {
            let vault = vaults[position]
            comparedAt[vault.spend] = readAt
            switch index.outcome(spend: vault.spend, funding: vault.funding, spendHeight: vault.spendHeight) {
            case .listed(let check):
                vaults[position].check = check
                scannedPast.remove(vault.spend)
                changed = true
            case .notListed(let past):
                if past { scannedPast.insert(vault.spend) } else { scannedPast.remove(vault.spend) }
            }
        }
        if changed { save() }
    }

    // MARK: - Kept on the phone

    /// Stored in `VaultRecordStore` (backup-excluded Application Support) under
    /// the wallet's prefix, migrating any legacy `UserDefaults` entry on read.
    private func key(_ owner: String) -> String {
        StorageKeys.walletDataPrefix + "espresso.v1." + owner
    }

    private func read(_ owner: String) -> [Vault] {
        guard let data = recordStore.read(key: key(owner)),
              let vaults = try? JSONDecoder().decode([Vault].self, from: data) else { return [] }
        return vaults
    }

    private func save() {
        guard let owner, let data = try? JSONEncoder().encode(vaults) else { return }
        try? recordStore.write(data, key: key(owner))
    }
}

/// Chunked `URLSessionDataDelegate` that enforces `limit` without byte-by-byte
/// async overhead and short-circuits non-200 responses (such as 304) without
/// buffering their bodies.
private final class BoundedDownloadDelegate: NSObject, URLSessionDataDelegate, @unchecked Sendable {
    private let limit: Int
    private let lock = NSLock()
    private var continuation: CheckedContinuation<(Data, URLResponse), Error>?
    private var response: URLResponse?
    private var data = Data()

    init(limit: Int, continuation: CheckedContinuation<(Data, URLResponse), Error>) {
        self.limit = limit
        self.continuation = continuation
    }

    private func finish(_ result: Result<(Data, URLResponse), Error>) {
        let cont: CheckedContinuation<(Data, URLResponse), Error>?
        lock.lock()
        cont = continuation
        continuation = nil
        lock.unlock()
        cont?.resume(with: result)
    }

    func urlSession(
        _ session: URLSession,
        dataTask: URLSessionDataTask,
        didReceive response: URLResponse,
        completionHandler: @escaping (URLSession.ResponseDisposition) -> Void
    ) {
        lock.lock()
        self.response = response
        lock.unlock()

        if let http = response as? HTTPURLResponse, http.statusCode != 200 {
            finish(.success((Data(), response)))
            completionHandler(.cancel)
            return
        }
        if response.expectedContentLength > Int64(limit) {
            finish(.failure(URLError(.dataLengthExceedsMaximum)))
            completionHandler(.cancel)
            return
        }
        if response.expectedContentLength > 0 {
            lock.lock()
            data.reserveCapacity(Int(response.expectedContentLength))
            lock.unlock()
        }
        completionHandler(.allow)
    }

    func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive chunk: Data) {
        lock.lock()
        let exceeds = data.count + chunk.count > limit
        if !exceeds {
            data.append(chunk)
        }
        lock.unlock()
        if exceeds {
            finish(.failure(URLError(.dataLengthExceedsMaximum)))
            dataTask.cancel()
        }
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        if let error {
            finish(.failure(error))
            return
        }
        lock.lock()
        let capturedResponse = response ?? task.response
        let capturedData = data
        lock.unlock()
        if let capturedResponse {
            finish(.success((capturedData, capturedResponse)))
        } else {
            finish(.failure(URLError(.badServerResponse)))
        }
    }
}
