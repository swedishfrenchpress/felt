import CVaultSolver
import Foundation

extension Vault {
    /// Finds, assembles and checks the vault's spend.
    ///
    /// The search tries transactions that differ only in a nonce (the
    /// locktime, then the input's sequence number) until one is found in
    /// which nine of the vault's secrets fit. It runs on every core, at user
    /// initiated priority, and takes about `level.expectedTries` tries on
    /// average; the number varies a lot from one search to the next.
    ///
    /// The spend is checked against a model of the script before it is
    /// returned. Broadcast it once, and never build another one with a
    /// different destination or fee for the same vault: a second spend shows
    /// nine more openings. Asking again with the same funding, destination
    /// and fee is safe: it gives the same transaction, byte for byte.
    ///
    /// Cancel the surrounding task to stop the search; the call then throws
    /// `CancellationError` once every search thread has ended.
    ///
    /// - Parameters:
    ///   - funding: the coin in the vault.
    ///   - destination: where the whole amount, less the fee, is paid.
    ///   - fee: the fee in satoshis. A spend is about 1,060 virtual bytes.
    ///   - progress: called about ten times a second from a search thread
    ///     while the search runs, and once when it ends with a spend. Keep it short.
    public func spend(funding: VaultFunding, to destination: VaultDestination, fee: UInt64,
                      options: VaultSpendOptions = VaultSpendOptions(),
                      progress: (@Sendable (VaultSearchProgress) -> Void)? = nil) async throws -> VaultSpend {
        let plan = try SpendPlan(vault: self, funding: funding, destination: destination, fee: fee, options: options)
        try Task.checkCancellation()
        return try await Search(plan: plan, threads: options.threads, resumeFrom: options.resumeFrom, progress: progress).run()
    }

    /// How fast this device searches, in tries per second: the real search
    /// runs on every core for about `seconds`, on a throwaway vault, and its
    /// tries are counted. `level.expectedTries` divided by the answer is the
    /// average time a search of that level takes here while the device stays cool.
    public static func measureSearchSpeed(seconds: TimeInterval = 2, threads: Int? = nil) async -> Double {
        guard let vault = try? Vault(entropy: Data(repeating: 0x5a, count: 32), level: .level80, network: .regtest),
              let funding = try? VaultFunding(txid: String(repeating: "5a", count: 32), vout: 0, amount: 100_000),
              let plan = try? SpendPlan(vault: vault, funding: funding, destination: .scriptPubKey(Data([0x00, 0x14] + [UInt8](repeating: 0x5a, count: 20))),
                                        fee: 2_000, options: VaultSpendOptions()) else { return 0 }
        let search = Search(plan: plan, threads: threads, measuring: true, progress: nil)
        let run = Task { _ = try? await search.run() }
        try? await Task.sleep(nanoseconds: UInt64(max(0.1, seconds) * 1_000_000_000))
        search.cancel()
        await run.value
        let elapsed = search.secondsRun
        return elapsed > 0 ? Double(search.triesMade) / elapsed : 0
    }

    /// Checks a raw spend of this vault the way `spend` checks its own result
    /// before returning it: the script is run on the witness with real
    /// signature verification, the relay limits are applied, and the
    /// transaction must spend exactly this coin, pay exactly this destination
    /// the amount less the fee, and leave a forger the fewest arrangements.
    /// Throws `VaultError.checkFailed` with the reason when it does not pass.
    public func check(rawTransaction: Data, funding: VaultFunding, destination: VaultDestination, fee: UInt64,
                      options: VaultSpendOptions = VaultSpendOptions()) throws {
        let plan = try SpendPlan(vault: self, funding: funding, destination: destination, fee: fee, options: options)
        _ = try SpendCheck.check(raw: Array(rawTransaction), plan: plan)
    }

    /// The size of a spend to this destination in virtual bytes, to turn a
    /// fee rate into a fee: about 1,060 for a `bc1q` address. The spend found
    /// is this size or one virtual byte smaller.
    public func spendVirtualSize(to destination: VaultDestination) throws -> Int {
        let script: [UInt8]
        switch destination {
        case .address(let address): script = try Address.scriptPubKey(for: address, network: network)
        case .scriptPubKey(let data): script = Array(data)
        }
        guard OutputKind(scriptPubKey: script) != nil else { throw VaultError.destinationNotStandard }
        let funding = try VaultFunding(txid: String(repeating: "00", count: 32), vout: 0, amount: 21_000_000 * 100_000_000)
        let plan = try SpendPlan(vault: self, funding: funding, destination: .scriptPubKey(Data(script)), fee: 1_000_000,
                                 options: VaultSpendOptions(minimumFeeRate: 0))
        return plan.largestVirtualSize
    }

    /// Checks whether a spend of `funding` to `destination` with `fee` is valid
    /// (enough value above dust, valid destination, meets minimum fee rate)
    /// without starting a search.
    public func requireSpendable(
        funding: VaultFunding,
        to destination: VaultDestination,
        fee: UInt64,
        options: VaultSpendOptions = VaultSpendOptions()
    ) throws {
        _ = try SpendPlan(vault: self, funding: funding, destination: destination, fee: fee, options: options)
    }

    /// True when this build searches with the ARM SHA-256 instructions, as
    /// every iPhone and Apple silicon Mac does. False means portable C, which
    /// is several times slower (an Intel simulator, for example).
    public static var usesHardwareSHA256: Bool {
        vk_sha256_hardware() == 1
    }
}
