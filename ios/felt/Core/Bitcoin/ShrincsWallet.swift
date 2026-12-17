import CryptoKit
import Foundation
import ShrincsKit

/// The keys of the wallet on SHRINCSnet, where its coins are locked by
/// SHRINCS: one Pay-to-Merkle-Root address with a SHRINCS leaf and a P-521
/// leaf. The keys come from the wallet's words, so the words bring it back.
/// The SHRINCS counter does not: it lives on this phone only, and only for
/// words this app made. Words restored here sign the long stateless way,
/// which is always safe.
enum ShrincsKeys {
    /// The keys, from the wallet's words. Version 1; never change it, or the
    /// words stop bringing the coins back.
    static func account(mnemonic: String) -> ShrincsAccount {
        func derive(_ info: String, count: Int) -> Data {
            HKDF<SHA256>.deriveKey(
                inputKeyMaterial: SymmetricKey(data: Data(mnemonic.utf8)),
                salt: Data("felt shrincsnet account v1".utf8),
                info: Data(info.utf8),
                outputByteCount: count
            ).withUnsafeBytes { Data($0) }
        }
        return ShrincsAccount(
            shrincsSeed: derive("shrincs", count: 48),
            p521Seed: derive("p521", count: 32),
            stateDirectory: stateDirectory
        )
    }

    /// Where the SHRINCS counters live: Application Support, kept out of
    /// iCloud and computer backups, and so out of a new phone set up from
    /// one. A copied counter could sign twice with the same one-time key.
    static var stateDirectory: URL {
        let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        var directory = stateDirectoryForTests ?? base.appendingPathComponent("shrincs-state", isDirectory: true)
        try? FileManager.default.createDirectory(
            at: directory,
            withIntermediateDirectories: true,
            attributes: [.protectionKey: FileProtectionType.completeUntilFirstUserAuthentication]
        )
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        try? directory.setResourceValues(values)
        return directory
    }

    /// A test's own directory, so it leaves nothing among the app's counters.
    nonisolated(unsafe) static var stateDirectoryForTests: URL?

    /// New words were just made in this app: their SHRINCS key has never
    /// signed anywhere, so it may start counting. Called once, at creation,
    /// on every network: the key is the same whichever network the wallet is
    /// on when it first spends on SHRINCSnet. Only in a build that offers
    /// SHRINCSnet: in any other, the words are never handed to the SHRINCS
    /// core at all.
    static func registerFreshWords(_ mnemonic: String) async {
        guard BitcoinNetwork.offersSHRINCSnet else { return }
        do {
            try await account(mnemonic: mnemonic).register()
        } catch {
            AppLogger.wallet.error("[shrincs] could not start the SHRINCS counter: \(error.localizedDescription)")
        }
    }

    /// The wallet is being deleted or replaced: its counters go with it, so
    /// nothing named after its key stays on the phone. Safe, because only new
    /// words ever start a counter: the same words can only come back by being
    /// restored, and restored words sign the stateless way. A counter left
    /// behind would instead let restored words go on signing compactly.
    static func forgetCounters() {
        try? FileManager.default.removeItem(at: stateDirectory)
    }
}

/// What SHRINCS put into one transaction, for its receipt's details.
struct ShrincsTransactionDetails: Codable, Equatable, Sendable {
    /// The transaction's size.
    var vsize: UInt64
    /// How many outputs it has, to size an ordinary payment like it.
    var outputs: Int
    /// One per input that spent the wallet's coins, read from the chain.
    var spends: [ShrincsSpend]
    /// The compact signatures' counters, known for payments this phone signed.
    var counters: [UInt64]
    /// It pays the wallet's SHRINCS address.
    var paysShrincsAddress: Bool
}

/// The SHRINCS side of the wallet on SHRINCSnet, beside its snapshot.
struct ShrincsWalletDetails: Equatable, Sendable {
    let address: String
    let signing: ShrincsSigning
    let transactions: [String: ShrincsTransactionDetails]
}

/// The wallet on SHRINCSnet, in BDK's place: the SHRINCS core reads the chain,
/// plans and signs; this keeps its last answer, and a little of what only this
/// phone knows (payments just sent, and which counters signed them), in a file
/// next to where BDK's store would be. Owned by `WalletEngine`, used on its
/// actor only.
final class ShrincsBackend {
    let account: ShrincsAccount
    private(set) var address: String
    private(set) var signing: ShrincsSigning?
    private let cacheURL: URL?
    private var cache: Cache
    /// Payments built for a review, by its id: the unsigned transaction and
    /// how many outputs it has.
    var prepared: [UUID: (psbt: String, send: PreparedSend, outputs: Int?)] = [:]
    /// A cache from an earlier look was found on disk.
    let hasCache: Bool

    /// How long a payment just sent counts as the wallet's own record when a
    /// sync does not list it yet. As BDK's wallet: two minutes.
    static let sentGrace: TimeInterval = 120

    private struct Cache: Codable {
        /// The address it was read for. A file for another is not used.
        var address: String?
        var balance: UInt64 = 0
        var transactions: [WalletTransaction.Stored] = []
        var details: [String: ShrincsTransactionDetails] = [:]
        /// Payments sent from this phone, with when.
        var sent: [String: Date] = [:]
        /// The coins ("txid:vout") spent by payments sent from this phone
        /// that the server has not listed yet.
        var sentInputs: [String: [String]]?
        /// What was asked to be sent in payments to the wallet's own address.
        /// The wallet has one address, so on the chain such a payment and
        /// its change look the same; only the phone that sent it knows.
        var paidToSelf: [String: UInt64]?
    }

    init(account: ShrincsAccount, address: String, signing: ShrincsSigning, cacheURL: URL?) {
        self.account = account
        self.address = address
        self.signing = signing
        self.cacheURL = cacheURL
        if let cacheURL, let data = try? Data(contentsOf: cacheURL),
           let cache = try? JSONDecoder().decode(Cache.self, from: data),
           cache.address == nil || cache.address == address {
            self.cache = cache
            hasCache = true
        } else {
            cache = Cache()
            hasCache = false
        }
        cache.address = address
    }

    static func cacheURL(for storeURL: URL) -> URL {
        storeURL.deletingPathExtension().appendingPathExtension("shrincs.json")
    }

    func snapshot() -> WalletSnapshot {
        WalletSnapshot(
            balance: cache.balance,
            transactions: cache.transactions.map(\.transaction)
                .sorted(by: WalletTransaction.isNewer),
            shrincs: ShrincsWalletDetails(
                address: address,
                signing: signing ?? ShrincsSigning.stateless,
                transactions: cache.details
            )
        )
    }

    /// Takes the server's answer in. A payment this phone sent in the last
    /// two minutes that the answer does not list yet is kept as it was.
    func apply(_ sync: ShrincsSync, now: Date = Date()) {
        address = sync.address
        cache.address = sync.address
        signing = sync.signing
        let listed = Set(sync.transactions.map(\.txid))
        let keep = cache.transactions.filter { stored in
            guard !listed.contains(stored.id), let sentAt = cache.sent[stored.id] else { return false }
            return now.timeIntervalSince(sentAt) < Self.sentGrace
        }
        // The core starts from nothing at every look, so it dates a payment
        // not yet in a block by the look itself. The date the wallet first
        // gave it is kept, or a waiting payment would seem to have just
        // arrived each time.
        let waitingSince = Dictionary(
            cache.transactions.filter { !$0.confirmed }.map { ($0.id, $0.date) },
            uniquingKeysWith: { first, _ in first }
        )
        var transactions = sync.transactions.map { facts in
            let firstSeen = facts.confirmedAt == nil
                ? waitingSince[facts.txid] ?? facts.firstSeen.map { Date(timeIntervalSince1970: TimeInterval($0)) }
                : nil
            let read = WalletTransaction(facts: Self.transactionFacts(facts), firstSeen: firstSeen)
            // A payment to the wallet's own address, sent from this phone:
            // what was asked for, not that and its change together.
            guard read.isSelfTransfer, let asked = cache.paidToSelf?[facts.txid] else { return read }
            return WalletTransaction(
                id: read.id, amount: asked, type: read.type, isSelfTransfer: true, date: read.date,
                status: read.status, fee: read.fee, address: read.address,
                confirmedHeight: read.confirmedHeight, confirmedAt: read.confirmedAt
            )
        }
        transactions += keep.map(\.transaction)
        cache.transactions = transactions.map(WalletTransaction.Stored.init)
        // Unconfirmed spends of ours still kept back are not in the balance
        // yet. A payment to the wallet's own address only costs its fee.
        let keptOut = keep.reduce(UInt64(0)) {
            $0 + ($1.isSelfTransfer ? 0 : $1.transaction.amount) + $1.transaction.fee
        }
        cache.balance = sync.balance > keptOut ? sync.balance - keptOut : 0
        // Once the server lists a payment, it knows which coins it spent.
        cache.sentInputs = cache.sentInputs?.filter { !listed.contains($0.key) }
        for facts in sync.transactions {
            var details = cache.details[facts.txid] ?? ShrincsTransactionDetails(
                vsize: facts.vsize, outputs: facts.outputs.count, spends: [], counters: [], paysShrincsAddress: false
            )
            details.vsize = facts.vsize
            details.outputs = facts.outputs.count
            details.spends = facts.spends
            details.paysShrincsAddress = facts.outputs.contains { $0.ours }
            cache.details[facts.txid] = details
        }
        cache.sent = cache.sent.filter { now.timeIntervalSince($0.value) < 24 * 60 * 60 }
        cache.sentInputs = cache.sentInputs?.filter { cache.sent[$0.key] != nil }
        save()
    }

    /// A payment this phone signed and handed to the network: in the records
    /// at once, with the counters that signed it. `outputs` is how many the
    /// payment has, when its plan said.
    func admit(_ signed: ShrincsSigned, send: PreparedSend, outputs: Int? = nil, now: Date = Date()) {
        signing = signed.signing
        // A payment to the wallet's own address comes straight back: only
        // its fee leaves the balance.
        let toSelf = send.address == address
        let transaction = WalletTransaction(
            id: signed.txid, amount: send.amount, type: .outgoing, isSelfTransfer: toSelf, date: now,
            status: .pending, fee: signed.fee, address: send.address
        )
        cache.transactions.removeAll { $0.id == signed.txid }
        cache.transactions.append(WalletTransaction.Stored(transaction))
        let leaves = toSelf ? signed.fee : send.total
        cache.balance = cache.balance > leaves ? cache.balance - leaves : 0
        if toSelf {
            var paid = cache.paidToSelf ?? [:]
            paid[signed.txid] = send.amount
            cache.paidToSelf = paid
        }
        var spent = cache.sentInputs ?? [:]
        spent[signed.txid] = signed.inputs
        cache.sentInputs = spent
        cache.details[signed.txid] = ShrincsTransactionDetails(
            vsize: signed.vsize,
            // A payment with change, unless its plan said otherwise, until
            // the next look at the chain says.
            outputs: outputs ?? 2,
            spends: zip(signed.signatures, signed.signatureBytes).map {
                ShrincsSpend(leaf: "pqc", signatureBytes: $1, kind: $0)
            },
            counters: signed.counters,
            paysShrincsAddress: send.address == address
        )
        cache.sent[signed.txid] = now
        save()
    }

    /// A signature was made for a payment the network then refused: its
    /// counter is spent all the same.
    func noteSigning(_ signing: ShrincsSigning) {
        self.signing = signing
    }

    /// The coins spent by payments this phone sent in the last two minutes
    /// that the server has not listed yet. A new payment is never built from
    /// them: it would be refused, and its signature's counter wasted.
    func coinsToAvoid(now: Date = Date()) -> [String] {
        (cache.sentInputs ?? [:])
            .filter { txid, _ in cache.sent[txid].map { now.timeIntervalSince($0) < Self.sentGrace } ?? false }
            .flatMap(\.value)
            .sorted()
    }

    func virtualSize(of txid: String) -> UInt64? {
        cache.details[txid]?.vsize
    }

    /// The chain's view of a transaction, as the app maps every wallet's.
    static func transactionFacts(_ facts: ShrincsFacts) -> TransactionFacts {
        TransactionFacts(
            txid: facts.txid,
            sent: facts.sent,
            received: facts.received,
            fee: facts.fee,
            confirmedAt: facts.confirmedAt.map { Date(timeIntervalSince1970: TimeInterval($0)) },
            outputs: facts.outputs.map {
                TransactionFacts.Output(value: $0.value, address: $0.address, ownership: $0.ours ? .external : .notOurs)
            },
            confirmedHeight: facts.height
        )
    }

    private func save() {
        guard let cacheURL, let data = try? JSONEncoder().encode(cache) else { return }
        try? data.write(to: cacheURL, options: .atomic)
    }
}

extension ShrincsSigning {
    /// Before anything is known: the long stateless signature.
    static let stateless = ShrincsSigning(kind: .stateless, used: nil, statefulLeft: 0, nextSignatureBytes: 5_777)
}

extension WalletTransaction {
    /// A transaction as the SHRINCS wallet's file keeps it.
    struct Stored: Codable, Equatable {
        let id: String
        let amount: UInt64
        let outgoing: Bool
        let isSelfTransfer: Bool
        let date: Date
        let confirmed: Bool
        let fee: UInt64
        let address: String?
        let confirmedHeight: UInt32?
        let confirmedAt: Date?

        init(_ transaction: WalletTransaction) {
            id = transaction.id
            amount = transaction.amount
            outgoing = transaction.type == .outgoing
            isSelfTransfer = transaction.isSelfTransfer
            date = transaction.date
            confirmed = transaction.status == .completed
            fee = transaction.fee
            address = transaction.address
            confirmedHeight = transaction.confirmedHeight
            confirmedAt = transaction.confirmedAt
        }

        var transaction: WalletTransaction {
            WalletTransaction(
                id: id, amount: amount, type: outgoing ? .outgoing : .incoming, isSelfTransfer: isSelfTransfer,
                date: date, status: confirmed ? .completed : .pending, fee: fee, address: address,
                confirmedHeight: confirmedHeight, confirmedAt: confirmedAt
            )
        }
    }
}
