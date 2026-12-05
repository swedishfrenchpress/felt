import BitcoinDevKit
import Foundation

/// The balance and history the wallet shows.
struct WalletSnapshot: Equatable, Sendable {
    /// What can be spent: confirmed coins plus our own unconfirmed change.
    /// An incoming payment is not counted until its first confirmation.
    var balance: UInt64 = 0
    /// Newest first.
    var transactions: [WalletTransaction] = []
}

/// The address the Receive tab shows.
struct ReceiveAddress: Equatable, Sendable {
    let address: String
    let index: UInt32
    /// False while 20 or more revealed addresses are unused, so the wallet
    /// never runs past the gap a restore scans.
    let canUseNewAddress: Bool
}

enum SendAmount: Equatable, Sendable {
    case exact(UInt64)
    /// Everything spendable; the fee comes out of it.
    case max
}

/// A transaction built and signed for one fee speed, ready to send. The fee
/// shown for a speed is this transaction's fee, never an estimate.
struct PreparedSend: Equatable, Identifiable, Sendable {
    let id: UUID
    let address: String
    /// What the recipient gets.
    let amount: UInt64
    let fee: UInt64
    let txid: String

    var total: UInt64 { amount + fee }
}

enum BroadcastOutcome: Equatable, Sendable {
    /// The server has the transaction.
    case sent(txid: String)
    /// The request may or may not have arrived, and the server did not show
    /// the transaction when asked. It is kept in the wallet as pending so its
    /// coins are not spent a second time; a sync after the first two minutes
    /// confirms or drops it.
    case unconfirmed(txid: String)
}

/// Owns the BDK wallet, its SQLite store and the Esplora client.
///
/// Every BDK call in the app goes through here. The actor runs on its own
/// serial queue, so those calls (many of them blocking network requests) never
/// touch the main thread, never tie up Swift's shared thread pool, and never
/// run two at a time.
actor WalletEngine {
    enum Storage: Sendable {
        case sqlite(URL)
        /// Lives only as long as the engine; for tests.
        case inMemory
    }

    struct Opened: Sendable {
        let snapshot: WalletSnapshot
        /// The store was missing or did not match the seed or network, and a
        /// fresh one was made. Unless the seed is brand new, the wallet needs a
        /// full scan to find its coins.
        let createdStore: Bool
    }

    /// Gap limit for a restore's full scan, and for "Use new address".
    static let stopGap = 20
    private static let parallelRequests: UInt64 = 4
    private static let requestTimeoutSeconds: UInt64 = 30
    /// How long a payment this wallet sent is kept whatever a sync says.
    private static let sentGrace: TimeInterval = 120

    private let queue = DispatchSerialQueue(
        label: "com.swedishfrenchpress.felt.wallet-engine",
        qos: .userInitiated
    )

    nonisolated var unownedExecutor: UnownedSerialExecutor {
        queue.asUnownedSerialExecutor()
    }

    private var wallet: Wallet?
    private var persister: Persister?
    private var client: EsploraClient?
    private var network: BitcoinNetwork = .bitcoin
    private var firstSeen = FirstSeenStore(fileURL: nil)
    /// Signed transactions waiting for the user's go-ahead, by fee speed.
    private var prepared: [UUID: (transaction: Transaction, send: PreparedSend)] = [:]
    /// Payments sent in the last two minutes. See `keepRecentlySent`.
    private var recentlySent: [(transaction: Transaction, txid: String, sentAt: Date)] = []

    // MARK: - Seed

    /// A new 12-word BIP39 seed phrase.
    func generateMnemonic() -> String {
        Mnemonic(wordCount: .words12).description
    }

    // MARK: - Opening and closing

    /// Opens the wallet for a seed on a network, creating its store when
    /// there is none. A store that does not match the seed or the network is
    /// deleted and made again.
    func open(
        mnemonic: String,
        network: BitcoinNetwork,
        storage: Storage,
        serverURL: String
    ) throws -> Opened {
        close()

        let parsed: Mnemonic
        do {
            parsed = try Mnemonic.fromString(mnemonic: mnemonic)
        } catch {
            throw WalletError.invalidMnemonic
        }
        // BIP84 (native SegWit): m/84'/coin'/0'/0/* to receive, /1/* for change.
        let secret = DescriptorSecretKey(networkKind: network.networkKind, mnemonic: parsed, password: nil)
        let external = Descriptor.newBip84(
            secretKey: secret, keychainKind: .external, networkKind: network.networkKind
        )
        let change = Descriptor.newBip84(
            secretKey: secret, keychainKind: .internal, networkKind: network.networkKind
        )

        var createdStore = false
        let openedWallet: Wallet
        let openedPersister: Persister

        switch storage {
        case .inMemory:
            do {
                openedPersister = try Persister.newInMemory()
                openedWallet = try Wallet(
                    descriptor: external, changeDescriptor: change,
                    network: network.bdkNetwork, persister: openedPersister
                )
            } catch {
                throw WalletError.storage
            }
            createdStore = true
            firstSeen = FirstSeenStore(fileURL: nil)

        case .sqlite(let url):
            if let loaded = Self.load(url: url, external: external, change: change, network: network) {
                (openedWallet, openedPersister) = loaded
            } else {
                Self.removeStore(at: url)
                do {
                    try Self.prepareDirectory(for: url)
                    openedPersister = try Persister.newSqlite(path: url.path)
                    openedWallet = try Wallet(
                        descriptor: external, changeDescriptor: change,
                        network: network.bdkNetwork, persister: openedPersister
                    )
                    _ = try openedWallet.persist(persister: openedPersister)
                } catch {
                    throw WalletError.storage
                }
                createdStore = true
            }
            firstSeen = FirstSeenStore(fileURL: Self.firstSeenURL(for: url))
            if createdStore { firstSeen.removeAll() }
        }

        wallet = openedWallet
        persister = openedPersister
        self.network = network
        client = Self.makeClient(url: serverURL)
        return Opened(snapshot: makeSnapshot(), createdStore: createdStore)
    }

    /// Releases the wallet and its store.
    func close() {
        prepared.removeAll()
        recentlySent.removeAll()
        wallet = nil
        persister = nil
        client = nil
    }

    /// Deletes a network's store from disk. The wallet must be closed first.
    func deleteStore(at url: URL) {
        Self.removeStore(at: url)
    }

    private static func load(
        url: URL,
        external: Descriptor,
        change: Descriptor,
        network: BitcoinNetwork
    ) -> (Wallet, Persister)? {
        guard FileManager.default.fileExists(atPath: url.path) else { return nil }
        guard let persister = try? Persister.newSqlite(path: url.path),
              let wallet = try? Wallet.load(
                  descriptor: external, changeDescriptor: change, persister: persister
              ),
              wallet.network() == network.bdkNetwork else { return nil }
        return (wallet, persister)
    }

    private static func prepareDirectory(for url: URL) throws {
        var directory = url.deletingLastPathComponent()
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        // Chain data is rebuilt from the seed; it has no place in a backup.
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        try? directory.setResourceValues(values)
    }

    private static func removeStore(at url: URL) {
        for suffix in ["", "-wal", "-shm", "-journal"] {
            try? FileManager.default.removeItem(atPath: url.path + suffix)
        }
        try? FileManager.default.removeItem(at: firstSeenURL(for: url))
    }

    private static func firstSeenURL(for storeURL: URL) -> URL {
        storeURL.deletingPathExtension().appendingPathExtension("first-seen.json")
    }

    // MARK: - Server

    func setServer(url: String) {
        client = Self.makeClient(url: url)
    }

    /// True when `url` answers as an Esplora server for this wallet's chain.
    func canConnect(to url: String) -> Bool {
        let candidate = EsploraClient(url: Self.normalizedServerURL(url), proxy: nil, timeout: 10)
        guard let genesis = try? candidate.getBlockHash(blockHeight: 0),
              (try? candidate.getHeight()) != nil else { return false }
        // A server for another network would feed the wallet a chain it
        // cannot connect to its own.
        guard let ours = wallet?.checkpoints().first(where: { $0.height == 0 }) else { return true }
        return genesis == ours.hash
    }

    static func normalizedServerURL(_ url: String) -> String {
        var trimmed = url.trimmingCharacters(in: .whitespacesAndNewlines)
        while trimmed.hasSuffix("/") { trimmed.removeLast() }
        return trimmed
    }

    private static func makeClient(url: String) -> EsploraClient {
        EsploraClient(url: normalizedServerURL(url), proxy: nil, timeout: requestTimeoutSeconds)
    }

    // MARK: - Reading

    func snapshot() throws -> WalletSnapshot {
        guard wallet != nil else { throw WalletError.notInitialized }
        return makeSnapshot()
    }

    /// The address to show on Receive: `pinnedIndex` while it is still unused
    /// (the user asked for that one), otherwise the next unused address.
    func receiveAddress(pinnedIndex: UInt32? = nil) throws -> ReceiveAddress {
        let wallet = try requireWallet()
        let unused = wallet.listUnusedAddresses(keychain: .external)
        if let pinnedIndex, let pinned = unused.first(where: { $0.index == pinnedIndex }) {
            return makeReceiveAddress(pinned, unusedCount: unused.count)
        }
        let next = wallet.nextUnusedAddress(keychain: .external)
        try persist()
        let count = wallet.listUnusedAddresses(keychain: .external).count
        return makeReceiveAddress(next, unusedCount: count)
    }

    /// Reveals the next address. Refused while 20 or more revealed addresses
    /// are unused; the current address is returned unchanged then.
    func revealNewAddress() throws -> ReceiveAddress {
        let wallet = try requireWallet()
        guard wallet.listUnusedAddresses(keychain: .external).count < Self.stopGap else {
            return try receiveAddress()
        }
        let revealed = wallet.revealNextAddress(keychain: .external)
        try persist()
        let count = wallet.listUnusedAddresses(keychain: .external).count
        return makeReceiveAddress(revealed, unusedCount: count)
    }

    private func makeReceiveAddress(_ info: AddressInfo, unusedCount: Int) -> ReceiveAddress {
        ReceiveAddress(
            address: info.address.description,
            index: info.index,
            canUseNewAddress: unusedCount < Self.stopGap
        )
    }

    // MARK: - Syncing

    /// Looks for the wallet's coins from scratch, stopping after 20 unused
    /// addresses in a row. For a restored seed.
    func fullScan() throws -> WalletSnapshot {
        let wallet = try requireWallet()
        let client = try requireClient()
        do {
            let request = try wallet.startFullScan().build()
            let update = try client.fullScan(
                request: request,
                stopGap: UInt64(Self.stopGap),
                parallelRequests: Self.parallelRequests
            )
            try apply(update)
        } catch {
            throw Self.syncError(error)
        }
        return makeSnapshot()
    }

    /// Asks the server about every address the wallet has handed out.
    func sync() throws -> WalletSnapshot {
        let wallet = try requireWallet()
        let client = try requireClient()
        do {
            let request = try wallet.startSyncWithRevealedSpks().build()
            let update = try client.sync(request: request, parallelRequests: Self.parallelRequests)
            try apply(update)
        } catch {
            throw Self.syncError(error)
        }
        return makeSnapshot()
    }

    /// Asks the server about one receive address only: the Receive tab's
    /// frequent check while its QR is on screen.
    func syncAddress(index: UInt32) throws -> WalletSnapshot {
        let wallet = try requireWallet()
        let client = try requireClient()
        do {
            let request = try wallet
                .startSyncWithSpkIndices(externalIndices: [index], internalIndices: [])
                .build()
            let update = try client.sync(request: request, parallelRequests: 1)
            try apply(update)
        } catch {
            throw Self.syncError(error)
        }
        return makeSnapshot()
    }

    /// Applies an update and writes it to disk before anyone is told of it.
    private func apply(_ update: Update) throws {
        let wallet = try requireWallet()
        try wallet.applyUpdate(update: update)
        keepRecentlySent(in: wallet)
        try persist()
    }

    /// Puts back a payment sent moments ago that a sync has just dropped.
    ///
    /// A server can take a few seconds to list a transaction it has only just
    /// accepted, more so when several machines answer for it. A sync in that
    /// window finds the payment missing and BDK drops it, which would hand
    /// its coins back to the balance and take its row out of History while
    /// the payment is in fact on its way. For two minutes after sending, the
    /// wallet's own record wins; after that the server's word is final.
    private func keepRecentlySent(in wallet: Wallet, now: Date = Date()) {
        recentlySent.removeAll { now.timeIntervalSince($0.sentAt) > Self.sentGrace }
        guard !recentlySent.isEmpty else { return }
        let listed = Set(wallet.transactions().map { $0.transaction.computeTxid().description })
        let dropped = recentlySent.filter { !listed.contains($0.txid) }
        guard !dropped.isEmpty else { return }
        // A sighting only counts when it is later than the drop it answers.
        let seen = UInt64(now.timeIntervalSince1970) + 1
        wallet.applyUnconfirmedTxs(unconfirmedTxs: dropped.map {
            UnconfirmedTx(tx: $0.transaction, lastSeen: seen)
        })
    }

    private func persist() throws {
        guard let wallet, let persister else { return }
        do {
            _ = try wallet.persist(persister: persister)
        } catch {
            throw WalletError.storage
        }
    }

    private static func syncError(_ error: Error) -> WalletError {
        #if DEBUG
        // Debug builds keep the library's own words in the local log file.
        print("[engine] sync failed: \(error)")
        #endif
        return (error as? WalletError) ?? .serverUnreachable
    }

    // MARK: - Fees

    /// The server's estimates: confirmation target in blocks to sat/vB.
    func feeEstimates() throws -> [UInt16: Double] {
        let client = try requireClient()
        do {
            return try client.getFeeEstimates()
        } catch {
            throw WalletError.serverUnreachable
        }
    }

    // MARK: - Sending

    /// Builds and signs one transaction per fee speed, so the review can show
    /// each speed's exact fee. A speed the balance cannot cover carries its
    /// own error. Nothing is sent.
    func prepare(
        address: String,
        amount: SendAmount,
        rates: FeeRates
    ) -> [FeeSpeed: Result<PreparedSend, WalletError>] {
        prepared.removeAll()
        var results: [FeeSpeed: Result<PreparedSend, WalletError>] = [:]
        for speed in FeeSpeed.allCases {
            do {
                let send = try prepareOne(
                    address: address, amount: amount, satPerKwu: rates.satPerKwu(speed)
                )
                results[speed] = .success(send)
            } catch let error as WalletError {
                results[speed] = .failure(error)
            } catch {
                results[speed] = .failure(.signingFailed)
            }
        }
        // Building reveals the change address; keep that across launches.
        try? persist()
        return results
    }

    private func prepareOne(address: String, amount: SendAmount, satPerKwu: UInt64) throws -> PreparedSend {
        let wallet = try requireWallet()
        let destination: Address
        switch BitcoinRequestParser.checkAddress(address, network: network) {
        case .valid(let canonical):
            guard let parsed = try? Address(address: canonical, network: network.bdkNetwork) else {
                throw WalletError.address(.notBitcoinAddress)
            }
            destination = parsed
        case .wrongNetwork:
            throw WalletError.address(.wrongNetwork)
        case .invalid:
            throw WalletError.address(.notBitcoinAddress)
        }
        let script = destination.scriptPubkey()

        var builder = TxBuilder().feeRate(feeRate: FeeRate.fromSatPerKwu(satKwu: satPerKwu))
        // The balance leaves out payments still on their way in, so spending
        // must too: they could yet be replaced or dropped.
        let unconfirmedIncoming = wallet.listUnspent().filter { output in
            guard output.keychain == .external else { return false }
            if case .unconfirmed = output.chainPosition { return true }
            return false
        }
        if !unconfirmedIncoming.isEmpty {
            builder = builder.unspendable(unspendable: unconfirmedIncoming.map(\.outpoint))
        }
        switch amount {
        case .exact(let sats):
            builder = builder.addRecipient(script: script, amount: Amount.fromSat(satoshi: sats))
        case .max:
            builder = builder.drainWallet().drainTo(script: script)
        }

        // BDK takes the next unused change address for every transaction it
        // builds and sets it aside as used. A review builds one transaction
        // per fee speed and sends at most one, so the address is handed back
        // after each build: every candidate shares it, and a review that is
        // closed leaves no unused change address behind. Left alone, a few
        // closed reviews would open a gap that a later restore, which stops
        // after 20 unused addresses in a row, could fail to scan past.
        let changeIndex = wallet.listUnusedAddresses(keychain: .internal).first?.index
            ?? wallet.nextDerivationIndex(keychain: .internal)
        defer { _ = wallet.unmarkUsed(keychain: .internal, index: changeIndex) }

        let psbt: Psbt
        do {
            psbt = try builder.finish(wallet: wallet)
        } catch let error as CreateTxError {
            throw Self.sendError(error)
        }

        do {
            let fee = try psbt.fee()
            guard try wallet.sign(psbt: psbt, signOptions: nil) else {
                throw WalletError.signingFailed
            }
            let transaction = try psbt.extractTx()
            let scriptBytes = script.toBytes()
            let recipientAmount = transaction.output()
                .filter { $0.scriptPubkey.toBytes() == scriptBytes }
                .reduce(UInt64(0)) { $0 + $1.value.toSat() }
            let send = PreparedSend(
                id: UUID(),
                address: destination.description,
                amount: recipientAmount,
                fee: fee,
                txid: transaction.computeTxid().description
            )
            prepared[send.id] = (transaction, send)
            return send
        } catch let error as WalletError {
            throw error
        } catch {
            throw WalletError.signingFailed
        }
    }

    private static func sendError(_ error: CreateTxError) -> WalletError {
        switch error {
        case .InsufficientFunds, .CoinSelection, .NoUtxosSelected:
            .insufficientFunds
        case .OutputBelowDustLimit:
            .amountTooSmall
        default:
            .signingFailed
        }
    }

    /// Drops the transactions built for a review that was closed.
    func discardPrepared() {
        prepared.removeAll()
    }

    /// Sends a prepared transaction, once.
    ///
    /// On success the transaction joins the wallet at once, so the balance and
    /// history are right without waiting for a sync. Only a clear refusal from
    /// the server counts as a failure. If the request fails in a way that
    /// leaves the outcome unknown (a timeout, a dropped connection, a gateway
    /// error), the server is asked whether it has the transaction. If that
    /// cannot be established either way, the payment is kept as pending
    /// rather than called a failure: a signed transaction that may have
    /// arrived must not look unsent, or its coins could be paid out a second
    /// time. The same transaction is never sent a second time, and every
    /// transaction built beside it is dropped.
    func broadcast(id: UUID) throws -> BroadcastOutcome {
        let wallet = try requireWallet()
        let client = try requireClient()
        guard let entry = prepared[id] else { throw WalletError.reviewExpired }
        prepared.removeAll()
        let txid = entry.send.txid

        do {
            try client.broadcast(transaction: entry.transaction)
        } catch {
            switch Self.broadcastFailure(error) {
            case .alreadyKnown:
                break
            case .rejected:
                throw WalletError.broadcastRejected
            case .unknown:
                guard serverHas(entry.transaction, client: client) else {
                    admit(entry.transaction, txid: txid, to: wallet)
                    return .unconfirmed(txid: txid)
                }
            }
        }

        admit(entry.transaction, txid: txid, to: wallet)
        return .sent(txid: txid)
    }

    /// Adds a payment this wallet sent to its own records. The payment is
    /// already out, so a failure to write it to disk must not turn the send
    /// into an error: the next sync finds it again.
    private func admit(_ transaction: Transaction, txid: String, to wallet: Wallet) {
        let now = Date()
        firstSeen.record(txid, at: now)
        recentlySent.append((transaction, txid, now))
        wallet.applyUnconfirmedTxs(unconfirmedTxs: [
            UnconfirmedTx(tx: transaction, lastSeen: UInt64(now.timeIntervalSince1970)),
        ])
        try? persist()
    }

    private enum BroadcastFailure { case alreadyKnown, rejected, unknown }

    /// A 4xx answer is the server refusing the transaction. Anything else
    /// (no answer, a gateway error) says nothing about whether it arrived.
    private static func broadcastFailure(_ error: Error) -> BroadcastFailure {
        guard case EsploraError.HttpResponse(let status, let message) = error else { return .unknown }
        guard (400..<500).contains(status) else { return .unknown }
        let text = message.lowercased()
        if text.contains("already in block chain") || text.contains("already-in-mempool")
            || text.contains("already-known") || text.contains("already known") {
            return .alreadyKnown
        }
        return .rejected
    }

    /// Asks the server for the transaction, a few times a moment apart. True
    /// only when the server shows it. A server that answers "not found" this
    /// soon after a request that may have reached it proves nothing: several
    /// machines can answer for one server, and they do not all learn of a new
    /// transaction at the same moment.
    private func serverHas(_ transaction: Transaction, client: EsploraClient) -> Bool {
        let txid = transaction.computeTxid()
        for attempt in 0..<3 {
            if attempt > 0 { Thread.sleep(forTimeInterval: 1.5) }
            if (try? client.getTx(txid: txid)) != nil { return true }
        }
        return false
    }

    // MARK: - Snapshot

    private func requireWallet() throws -> Wallet {
        guard let wallet else { throw WalletError.notInitialized }
        return wallet
    }

    private func requireClient() throws -> EsploraClient {
        guard let client else { throw WalletError.notInitialized }
        return client
    }

    private func makeSnapshot() -> WalletSnapshot {
        guard let wallet else { return WalletSnapshot() }
        let now = Date()
        var transactions: [WalletTransaction] = []
        var known = Set<String>()

        for canonical in wallet.transactions() {
            let facts = facts(for: canonical, in: wallet)
            known.insert(facts.txid)
            // The first sighting of a pending transaction dates it for good,
            // so it holds its place in the list when it confirms.
            if facts.confirmedAt == nil { firstSeen.recordIfAbsent(facts.txid, at: now) }
            transactions.append(WalletTransaction(facts: facts, firstSeen: firstSeen.date(for: facts.txid)))
        }
        firstSeen.prune(keeping: known)
        firstSeen.saveIfNeeded()

        transactions.sort { $0.date == $1.date ? $0.id < $1.id : $0.date > $1.date }
        return WalletSnapshot(
            balance: wallet.balance().trustedSpendable.toSat(),
            transactions: transactions
        )
    }

    private func facts(for canonical: CanonicalTx, in wallet: Wallet) -> TransactionFacts {
        let transaction = canonical.transaction
        let txid = transaction.computeTxid()
        let details = wallet.txDetails(txid: txid)
        let values = details.map { (sent: $0.sent.toSat(), received: $0.received.toSat()) }
            ?? { let both = wallet.sentAndReceived(tx: transaction); return (both.sent.toSat(), both.received.toSat()) }()

        let confirmedAt: Date?
        switch canonical.chainPosition {
        case .confirmed(let blockTime, _):
            confirmedAt = Date(timeIntervalSince1970: TimeInterval(blockTime.confirmationTime))
        case .unconfirmed:
            confirmedAt = nil
        }

        let outputs = transaction.output().map { output -> TransactionFacts.Output in
            let ownership: TransactionFacts.Ownership
            if let derivation = wallet.derivationOfSpk(spk: output.scriptPubkey) {
                ownership = derivation.keychain == .external ? .external : .change
            } else {
                ownership = .notOurs
            }
            let address = try? Address.fromScript(script: output.scriptPubkey, network: network.bdkNetwork)
            return TransactionFacts.Output(
                value: output.value.toSat(),
                address: address?.description,
                ownership: ownership
            )
        }

        return TransactionFacts(
            txid: txid.description,
            sent: values.sent,
            received: values.received,
            fee: details?.fee?.toSat(),
            confirmedAt: confirmedAt,
            outputs: outputs
        )
    }

    // MARK: - Test support

    #if DEBUG
    /// Puts an unconfirmed transaction into the wallet, as seeing it on the
    /// network would.
    func admitForTesting(transactionBytes: Data) throws {
        let wallet = try requireWallet()
        let transaction = try Transaction(transactionBytes: transactionBytes)
        wallet.applyUnconfirmedTxs(unconfirmedTxs: [
            UnconfirmedTx(tx: transaction, lastSeen: UInt64(Date().timeIntervalSince1970)),
        ])
    }

    /// Puts a prepared payment into the wallet as a successful broadcast
    /// does, without a server.
    func admitPreparedForTesting(id: UUID) throws {
        let wallet = try requireWallet()
        guard let entry = prepared[id] else { throw WalletError.reviewExpired }
        prepared.removeAll()
        admit(entry.transaction, txid: entry.send.txid, to: wallet)
    }

    /// Drops a pending transaction as a sync does when the server does not
    /// list it, then does what follows every sync.
    func evictForTesting(txid: String, now: Date = Date()) throws {
        let wallet = try requireWallet()
        wallet.applyEvictedTxs(evictedTxs: [
            EvictedTx(txid: try Txid.fromString(hex: txid), evictedAt: UInt64(now.timeIntervalSince1970)),
        ])
        keepRecentlySent(in: wallet, now: now)
    }

    /// How many change addresses the wallet has handed out so far.
    func revealedChangeAddressCountForTesting() throws -> UInt32 {
        try requireWallet().nextDerivationIndex(keychain: .internal)
    }

    /// The script that pays the address at `index` on a keychain.
    func scriptForTesting(change: Bool, index: UInt32) throws -> Data {
        let wallet = try requireWallet()
        let keychain: KeychainKind = change ? .internal : .external
        _ = wallet.revealAddressesTo(keychain: keychain, index: index)
        return wallet.peekAddress(keychain: keychain, index: index).address.scriptPubkey().toBytes()
    }
    #endif
}

/// When the wallet first saw each transaction that was pending at the time.
/// BDK only keeps a "last seen" for those, which moves with every sync.
private struct FirstSeenStore {
    private let fileURL: URL?
    private var dates: [String: TimeInterval]
    private var isDirty = false

    init(fileURL: URL?) {
        self.fileURL = fileURL
        if let fileURL, let data = try? Data(contentsOf: fileURL),
           let decoded = try? JSONDecoder().decode([String: TimeInterval].self, from: data) {
            dates = decoded
        } else {
            dates = [:]
        }
    }

    func date(for txid: String) -> Date? {
        dates[txid].map(Date.init(timeIntervalSince1970:))
    }

    mutating func record(_ txid: String, at date: Date) {
        dates[txid] = date.timeIntervalSince1970
        isDirty = true
    }

    mutating func recordIfAbsent(_ txid: String, at date: Date) {
        guard dates[txid] == nil else { return }
        record(txid, at: date)
    }

    mutating func prune(keeping known: Set<String>) {
        let before = dates.count
        dates = dates.filter { known.contains($0.key) }
        if dates.count != before { isDirty = true }
    }

    mutating func removeAll() {
        guard !dates.isEmpty else { return }
        dates.removeAll()
        isDirty = true
    }

    mutating func saveIfNeeded() {
        guard isDirty else { return }
        isDirty = false
        guard let fileURL, let data = try? JSONEncoder().encode(dates) else { return }
        try? data.write(to: fileURL, options: .atomic)
    }
}
