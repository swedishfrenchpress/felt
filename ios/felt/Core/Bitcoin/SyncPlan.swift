import Foundation

/// Live status of Private (peer-to-peer) sync, for display on the Wallet tab
/// and Connection settings.
enum SyncStatus: Equatable, Sendable {
    /// Server mode or routine quiet state; nothing shown under the balance.
    case idle
    /// Looking for peers or completing initial handshake.
    case connecting
    /// Scanning compact block filters at integer percentage `0...99` so status
    /// updates only emit when the displayed percent changes.
    case scanning(percent: Int, isInitialRecovery: Bool)
    /// Caught up to the chain tip.
    case upToDate
    /// Could not reach the Bitcoin network (or the user's configured node).
    case unreachable(customNode: Bool)

    /// Coarse category used to drive cross-fade transitions without re-firing
    /// on every percentage tick.
    var transitionKind: Int {
        switch self {
        case .idle, .connecting, .upToDate: 0
        case .scanning(_, let isInitialRecovery): isInitialRecovery ? 1 : 2
        case .unreachable(let customNode): customNode ? 3 : 4
        }
    }

    /// Plain-language status line for the Wallet tab, or `nil` when quiet.
    /// Uses commas (never middle dots) and zero protocol jargon.
    var homeNotice: (text: String, spoken: String)? {
        switch self {
        case .idle, .connecting, .upToDate:
            return nil
        case .scanning(let percent, let isInitialRecovery):
            let clamped = min(max(percent, 0), 99)
            if isInitialRecovery {
                return (
                    "Looking for your bitcoin, \(clamped)%",
                    "Looking for your bitcoin, \(clamped) percent complete."
                )
            } else {
                return (
                    "Catching up, \(clamped)%",
                    "Catching up with the network, \(clamped) percent complete."
                )
            }
        case .unreachable(let customNode):
            if customNode {
                return (
                    "Couldn't reach your node",
                    "Couldn't reach your node. Your balance may be out of date."
                )
            }
            return (
                "Couldn't reach the Bitcoin network",
                "Couldn't reach the Bitcoin network. Your balance may be out of date."
            )
        }
    }

    /// Live status line shown beneath the Private option on the Connection
    /// screen so choosing Private gives immediate feedback.
    var connectionSummary: String? {
        switch self {
        case .idle:
            return nil
        case .connecting:
            return "Connecting…"
        case .scanning(let percent, let isInitialRecovery):
            let clamped = min(max(percent, 0), 99)
            return isInitialRecovery
                ? "Looking for your bitcoin, \(clamped)%"
                : "Catching up, \(clamped)%"
        case .upToDate:
            return "Connected"
        case .unreachable(let customNode):
            return customNode ? "Couldn't reach your node" : "Couldn't reach the Bitcoin network"
        }
    }
}

/// Pure, BDK-free plan for how a Kyoto node should start and when a partial-save
/// scan should hand over to a steady `.sync` session.
enum PeerScanStart: Equatable, Sendable {
    /// Sync from the wallet's persisted checkpoint.
    case sync(emitEvery: UInt32?)
    /// Recover from SegWit activation (Bitcoin mainnet restored seed).
    case recoverySegwit(emitEvery: UInt32)
    /// Recover from genesis (Signet/Regtest restored seed, or Regtest fresh seed).
    case recoveryGenesis(emitEvery: UInt32)
    /// Probe the header chain on a throwaway wallet to compute a birthday anchor
    /// from `bornAt`, then recover from that anchor.
    case probeThenRecovery(bornAt: Date, emitEvery: UInt32)

    var emitsPartialUpdates: Bool {
        switch self {
        case .sync(let every): every != nil
        case .recoverySegwit, .recoveryGenesis, .probeThenRecovery: true
        }
    }
}

enum SyncPlan {
    /// Persist progress every 500 blocks during long scans so backgrounding
    /// iOS never throws away minutes of filter work.
    static let partialSaveInterval: UInt32 = 500
    /// Show "Catching up, N%" only when starting more than ~1 day behind.
    static let visibleCatchUpThreshold: UInt32 = 144
    /// Enable partial saves on `.sync` if the last tip was more than 7 days ago.
    static let staleTipThreshold: TimeInterval = 7 * 24 * 60 * 60
    /// Hand over from a partial-save scan to a clean tip-only `.sync` once
    /// within this many blocks of the highest header, or after this idle window.
    static let handOverBlockWindow: UInt32 = 500
    static let handOverIdleSeconds: TimeInterval = 30
    /// Safety margin (in blocks, ~1 day) subtracted when converting a wallet
    /// creation date into a birthday block height.
    static let birthdaySafetyBlocks: UInt32 = 144

    /// Decides how to build the Kyoto node for the current wallet store state.
    ///
    /// Never selects `.newWallet` on the real wallet: `.newWallet` skips blocks
    /// mined between creation and first sync, and writes ~270k checkpoints.
    static func scanStart(
        network: BitcoinNetwork,
        hasChainState: Bool,
        needsFullScan: Bool,
        bornAt: Date?,
        lastTipAt: Date?,
        now: Date = Date()
    ) -> PeerScanStart {
        if hasChainState {
            if needsFullScan {
                return .sync(emitEvery: partialSaveInterval)
            }
            // Unknown `lastTipAt` (e.g. a wallet switching from Server to Private)
            // is treated as stale so partial saves protect any long catch-up.
            let isStale = lastTipAt.map { now.timeIntervalSince($0) > staleTipThreshold } ?? true
            return .sync(emitEvery: isStale ? partialSaveInterval : nil)
        }

        // Store has only the genesis checkpoint (no chain state yet).
        if !needsFullScan, let bornAt {
            switch network {
            case .regtest:
                return .recoveryGenesis(emitEvery: partialSaveInterval)
            case .bitcoin, .signet:
                return .probeThenRecovery(bornAt: bornAt, emitEvery: partialSaveInterval)
            }
        }

        switch network {
        case .bitcoin:
            return .recoverySegwit(emitEvery: partialSaveInterval)
        case .signet, .regtest:
            return .recoveryGenesis(emitEvery: partialSaveInterval)
        }
    }

    /// Converts a wallet creation date into a conservative birthday block height
    /// below `tipHeight`: `tip - (ceil(1.1 * elapsed / 600) + 144)`, clamped to 0.
    static func birthdayAnchorHeight(
        tipHeight: UInt32,
        bornAt: Date,
        now: Date = Date()
    ) -> UInt32 {
        let elapsed = max(0, now.timeIntervalSince(bornAt))
        let estimatedBlocks = UInt64(ceil(1.1 * elapsed / 600.0))
        let rewind = estimatedBlocks + UInt64(birthdaySafetyBlocks)
        if rewind >= UInt64(tipHeight) { return 0 }
        return tipHeight - UInt32(rewind)
    }

    /// True when a partial-save scan has real chain state and is either within
    /// `handOverBlockWindow` of a received header height (after at least one
    /// update or `handOverIdleSeconds` of quiet, so early headers during
    /// initial download never trigger premature hand-over), or (when already at
    /// tip and Kyoto emits no `NewChainHeight`) has applied an update and been
    /// idle for `handOverIdleSeconds`.
    static func shouldHandOverToSteadySync(
        walletTip: UInt32,
        highestHeader: UInt32,
        hasReceivedHeader: Bool,
        hasAppliedUpdate: Bool,
        secondsSinceLastActivity: TimeInterval
    ) -> Bool {
        guard walletTip > 0 else { return false }
        if hasReceivedHeader {
            guard hasAppliedUpdate || secondsSinceLastActivity >= handOverIdleSeconds else {
                return false
            }
            return highestHeader > 0 && highestHeader <= walletTip + handOverBlockWindow
        }
        return hasAppliedUpdate && secondsSinceLastActivity >= handOverIdleSeconds
    }

    /// Floors Esplora's fee estimates against connected peers' minimum relay fee.
    static func applyRelayFloor(
        to rates: FeeRates,
        minRelaySatPerVb: Double?
    ) -> FeeRates {
        guard let floor = minRelaySatPerVb, floor.isFinite, floor > 0 else { return rates }
        let slow = max(rates.slow, floor)
        let normal = max(rates.normal, slow)
        let fast = max(rates.fast, normal)
        return FeeRates(fast: fast, normal: normal, slow: slow)
    }
}
