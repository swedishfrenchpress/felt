import Foundation

/// What is happening to the vault right now and what to expect next, in plain
/// words, for each stage. The facts are Espresso's design (PQSB) as felt uses
/// it: 79 secrets behind the vault's address, nine shown to spend it, a search
/// for the one transaction they fit.
enum VaultExplainer {
    /// Espresso's own explorer: every vault spend it finds on Bitcoin, each
    /// one checked again by them. A source that is not this app. It lists
    /// Bitcoin's main network only.
    static let publicListURL = URL(string: "https://quantum.espressosys.com")

    /// Their page for one vault spend: the list opens straight on it, with
    /// the checks they ran. Their page takes the transaction ID after a `#`.
    static func publicListURL(forSpend txid: String?) -> URL? {
        guard let txid, !txid.isEmpty else { return publicListURL }
        return URL(string: "https://quantum.espressosys.com/#\(txid)") ?? publicListURL
    }

    /// The line under the amount while the found spend is handed to the network.
    static let sendingLine = "Sending to the network"

    static func publicListLabel(hasSpend: Bool) -> String {
        hasSpend ? "Your spend on Espresso's explorer" : "Espresso's public list of vault spends"
    }

    /// The words under the link to it, for the stage the vault is in.
    static func publicListNote(for stage: VaultStatus.Stage?) -> String {
        switch stage {
        case .movingOut:
            "Espresso Systems, who designed the vault, list every vault spend they find on Bitcoin and check each one again. Yours should appear there once it is in a block."
        case .movedOut:
            "Espresso Systems, who designed the vault, list every vault spend they find on Bitcoin and check each one again. Yours should be among them within a day."
        default:
            "Espresso Systems, who designed the vault, list every vault spend they find on Bitcoin and check each one again. It is a record that does not come from this app."
        }
    }

    static func facts(for status: VaultStatus, useBitcoinSymbol: Bool) -> [VaultFact] {
        let fee = AmountFormatter.sats(status.fee, useBitcoinSymbol: useBitcoinSymbol)
        let back = AmountFormatter.sats(status.received, useBitcoinSymbol: useBitcoinSymbol)
        let tries = triesText(status.expectedTries)

        switch status.stage {
        case .movingIn:
            return [
                VaultFact(
                    mark: .symbol("clock"),
                    title: "Your bitcoin is on its way in",
                    detail: "This is an ordinary payment from your wallet to the vault's address. It is waiting for a miner to put it in a block, which takes about ten minutes when the fee is right."
                ),
                VaultFact(
                    mark: .symbol("lock"),
                    title: "The vault is locked by hashes",
                    detail: "Its address stands for a script that holds the fingerprints of 79 secrets. Only your 12 words can work those secrets out. The lock is mostly hashes: its one ordinary signature stays hidden until you move the bitcoin back, and is not enough on its own to take it."
                ),
                VaultFact(
                    mark: .symbol("checkmark"),
                    title: "What happens next",
                    detail: "Once the payment is in a block, the vault is protected and you can move the bitcoin back whenever you like. You can leave felt in the meantime. Nothing here needs you."
                ),
            ]
        case .protected:
            return [
                VaultFact(
                    mark: .symbol("lock"),
                    title: "Your bitcoin is in the vault",
                    detail: "It can only be moved by showing nine of the vault's 79 secrets, and only your 12 words can work them out."
                ),
                VaultFact(
                    mark: .symbol("eye.slash"),
                    title: "Hidden until you move it back",
                    detail: "The vault's lock is written out on the chain only when it is opened, so until then no one can inspect it, not even Espresso Systems, who designed it. That is part of what keeps it safe. Espresso can check it once you move the bitcoin back."
                ),
                VaultFact(
                    mark: .symbol("magnifyingglass"),
                    title: "Moving back starts with a search",
                    detail: "Which nine secrets are needed depends on the exact transaction, so your iPhone tries transactions until it finds one that nine of them fit: \(tries) tries on average. Then it sends that one."
                ),
                VaultFact(
                    mark: .text("7×"),
                    title: status.fee > 0 ? "It will cost about \(fee)" : "It costs more than a normal payment",
                    detail: "The transaction that opens the vault is about seven times the size of an ordinary one. Its fee is set generously up front, because it cannot be raised later."
                ),
                VaultFact(
                    mark: .text("1×"),
                    title: "Everything moves back at once",
                    detail: "A vault is used a single time. The next time you move bitcoin in, felt makes a new one."
                ),
            ]
        case .opening:
            return [
                VaultFact(
                    mark: .symbol("magnifyingglass"),
                    title: "Your iPhone is searching",
                    detail: "It changes a counter inside the transaction, which changes nothing about where the bitcoin goes, and checks whether nine of the vault's secrets fit. It takes \(tries) tries on average. Some searches take a few times longer; that is luck, not a fault."
                ),
                VaultFact(
                    mark: .symbol("hand.raised"),
                    title: "Nothing has been sent yet",
                    detail: "Pause is safe. Your progress is saved so you can pick up right here later."
                ),
            ]
        case .sending:
            return [
                VaultFact(
                    mark: .symbol("clock"),
                    title: "Sending it to the network",
                    detail: "Your phone found the one transaction that opens the vault and is handing it to the network. Until the network takes it, the bitcoin is still in the vault. If the network cannot be reached, the same transaction is sent the next time."
                ),
            ]
        case .movingOut:
            return [
                VaultFact(
                    mark: .symbol("clock"),
                    title: "The vault's payment is on the network",
                    detail: status.fee > 0
                        ? "It is waiting for a block. \(back) will arrive in your wallet: what the vault held, less the \(fee) fee."
                        : "It is waiting for a block. The bitcoin arrives in your wallet when it gets one."
                ),
                VaultFact(
                    mark: .symbol("lock.open"),
                    title: "Nine secrets are now public",
                    detail: "They were shown to open the vault, and they fit this one transaction. To send the bitcoin anywhere else, someone would need another transaction the same nine fit. The odds of that are about one in \(oddsText(bits: status.forgeryBits)) for each try, and they only have until this payment is in a block."
                ),
                VaultFact(
                    mark: .symbol("checkmark"),
                    title: "What happens next",
                    detail: "When it is in a block, the bitcoin is ordinary bitcoin in your wallet again and this vault is used up. If it takes long, fees have risen since it was sent; it goes through when they come back down."
                ),
            ]
        case .movedOut:
            return [
                VaultFact(
                    mark: .symbol("checkmark"),
                    title: "Back in your wallet",
                    detail: "The bitcoin is ordinary bitcoin again, and this vault is used up. felt makes a new vault the next time you move bitcoin in."
                ),
            ]
        }
    }

    /// Plain-word context shown underneath the two live search boards while
    /// opening the vault.
    static func searchFacts(expectedTries: Double, coreCount: Int) -> [VaultFact] {
        let tries = triesText(expectedTries)
        let cores = max(1, coreCount)
        let coresTitle = cores == 1 ? "1 core working" : "\(cores) cores working together"
        let coresDetail = cores == 1
            ? "The row in the lower grid is your iPhone's processor core working through batches of tries and feeding completed work into the ledger above."
            : "Each row in the lower grid is one processor core on your iPhone working through its own batch of tries in parallel, feeding completed work into the ledger above."
        return [
            VaultFact(
                mark: .symbol("magnifyingglass"),
                title: "Your iPhone is searching",
                detail: "To unlock the vault, your iPhone needs a transaction that nine of the vault's 79 secrets fit. It changes a counter inside the transaction, which changes nothing about where the bitcoin goes, and tests each try until one matches."
            ),
            VaultFact(
                mark: .symbol("square.grid.3x3"),
                title: "The 256-square ledger",
                detail: "Every try has the same odds, so there is no fixed finish line. The grid tracks how far you are through an average search (\(tries) tries), and starts a brighter pass if it goes past 256. Some searches take a few times longer; that is luck, not a fault."
            ),
            VaultFact(
                mark: .symbol("cpu"),
                title: coresTitle,
                detail: coresDetail
            ),
            VaultFact(
                mark: .symbol("hand.raised"),
                title: "Nothing has been sent yet",
                detail: "Your bitcoin stays locked in the vault until a match is found, then felt sends the transaction back to your wallet. Pause is safe. Your progress is saved so you can pick up right here later."
            ),
        ]
    }

    /// "about 14 million", "about 3.7 billion".
    static func triesText(_ tries: Double) -> String {
        if tries >= 1_000_000_000 {
            return "about \((tries / 1_000_000_000).formatted(.number.precision(.fractionLength(0...1)))) billion"
        }
        if tries >= 1_000_000 {
            return "about \(Int((tries / 1_000_000).rounded(.down))) million"
        }
        return "about \(Int(tries / 1_000).formatted()) thousand"
    }

    /// Two to the power of `bits`, said in words a person can hold.
    static func oddsText(bits: Double) -> String {
        let names = ["", "thousand", "million", "billion", "trillion", "quadrillion", "quintillion",
                     "sextillion", "septillion", "octillion", "nonillion"]
        let digits = bits * log10(2)
        let group = min(Int(digits / 3), names.count - 1)
        let lead = pow(10, digits - Double(group * 3))
        let number = lead >= 10 ? "\(Int(lead.rounded()))" : lead.formatted(.number.precision(.fractionLength(0...1)))
        return group == 0 ? number : "\(number) \(names[group])"
    }
}
