import Foundation

/// The cryptocurrencies offered on the Donate screen, in the same order as
/// `website/donate/index.html`.
enum DonationCoin: String, CaseIterable, Identifiable, Hashable, Sendable {
    case bitcoin = "btc"
    case monero = "xmr"
    case ethereum = "eth"
    case solana = "sol"

    var id: String { rawValue }

    var title: String {
        switch self {
        case .bitcoin: "Bitcoin"
        case .monero: "Monero"
        case .ethereum: "Ethereum"
        case .solana: "Solana"
        }
    }
}

/// The three ways to donate in bitcoin, in the same order as
/// `website/donate/index.html`.
enum BitcoinDonationWay: String, CaseIterable, Identifiable, Hashable, Sendable {
    case onChain = "chain"
    case lightning = "ln"
    case silentPayment = "sp"

    var id: String { rawValue }

    var title: String {
        switch self {
        case .onChain: "On-chain"
        case .lightning: "Lightning"
        case .silentPayment: "Silent payment"
        }
    }
}

/// One concrete donation rail: its label, displayed/copyable address, and the
/// exact URI payload encoded into its QR code (`dev/donate/make-codes.mjs`).
struct DonationOption: Identifiable, Equatable, Hashable, Sendable {
    let id: String
    let name: String
    let address: String
    let qrPayload: String
    /// Plain addresses (such as Lightning `user@domain`) are shown intact
    /// rather than split into groups of four characters.
    let isPlainAddress: Bool
    let copyButtonTitle: String

    var copySubject: String {
        isPlainAddress ? "Lightning address" : "\(name) address"
    }
}

/// Donation copy, addresses, QR payloads, and Stripe link shared with
/// `website/donate/index.html` and `dev/donate/make-codes.mjs`.
enum DonationCatalog {
    static let headline = "Keep felt free."
    static let lede = "felt is open source, with no sponsors and no ads. If it’s been useful to you, a donation helps keep it that way."
    static let fiatLinkTitle = "Donate in fiat"
    static let fiatURL = URL(string: "https://buy.stripe.com/aFa9AU4MK767aTm3Ey0Jq00")!
    static let thanks = "Thank you."

    static let bitcoinOnChain = DonationOption(
        id: "chain",
        name: "Bitcoin on-chain",
        address: "bc1q7zvstewkcwq253kfg2ku90rzzftfzr2pdrscmv",
        qrPayload: "BITCOIN:BC1Q7ZVSTEWKCWQ253KFG2KU90RZZFTFZR2PDRSCMV",
        isPlainAddress: false,
        copyButtonTitle: "Copy address"
    )

    static let lightning = DonationOption(
        id: "ln",
        name: "Lightning",
        address: "erik@primal.net",
        // LUD-01 / LUD-16 LNURL-pay for https://primal.net/.well-known/lnurlp/erik,
        // matching `dev/donate/make-codes.mjs`.
        qrPayload: "LIGHTNING:LNURL1DP68GURN8GHJ7URJD9KKZMPWDEJHGTEWWAJKCMPDDDHX7AMW9AKXUATJD3CZ7ETJD94S7LEKTW",
        isPlainAddress: true,
        copyButtonTitle: "Copy Lightning address"
    )

    static let silentPayment = DonationOption(
        id: "sp",
        name: "Silent payment",
        address: "sp1qqgede3axzgp2euylwvyv0mg0nwn892lya8g5s5pzhsxpeffez4hqvqugct8504pymcdman5cx3jv8v0lw2y59tqd0mzgf0sqf630plcvrc59ndap",
        qrPayload: "sp1qqgede3axzgp2euylwvyv0mg0nwn892lya8g5s5pzhsxpeffez4hqvqugct8504pymcdman5cx3jv8v0lw2y59tqd0mzgf0sqf630plcvrc59ndap",
        isPlainAddress: false,
        copyButtonTitle: "Copy address"
    )

    static let monero = DonationOption(
        id: "xmr",
        name: "Monero",
        address: "8BE2NgxmUJBCwJ93tWCuRSRgRvLPLtRPE7GxszdeY8gSMM5c6ydUysE4bTbb5gNYcgAZKgqhdW6qH7XUPqQCZJL95uaMB39",
        qrPayload: "monero:8BE2NgxmUJBCwJ93tWCuRSRgRvLPLtRPE7GxszdeY8gSMM5c6ydUysE4bTbb5gNYcgAZKgqhdW6qH7XUPqQCZJL95uaMB39",
        isPlainAddress: false,
        copyButtonTitle: "Copy address"
    )

    static let ethereum = DonationOption(
        id: "eth",
        name: "Ethereum",
        address: "0xC2351579069dc05891184881293ba2FE004d61EC",
        qrPayload: "ethereum:0xC2351579069dc05891184881293ba2FE004d61EC",
        isPlainAddress: false,
        copyButtonTitle: "Copy address"
    )

    static let solana = DonationOption(
        id: "sol",
        name: "Solana",
        address: "GXboDukz2N1asuLP63aYRm2Za3eUgAjV1Ucge7fVVNek",
        qrPayload: "solana:GXboDukz2N1asuLP63aYRm2Za3eUgAjV1Ucge7fVVNek",
        isPlainAddress: false,
        copyButtonTitle: "Copy address"
    )

    static let allOptions: [DonationOption] = [
        bitcoinOnChain,
        lightning,
        silentPayment,
        monero,
        ethereum,
        solana,
    ]

    /// Longest address across every rail, used to reserve stable vertical space
    /// at standard text sizes so switching coins never moves controls below.
    static let longestAddress: String = allOptions
        .max(by: { $0.address.count < $1.address.count })?.address ?? silentPayment.address

    static func option(for coin: DonationCoin, bitcoinWay: BitcoinDonationWay) -> DonationOption {
        switch coin {
        case .bitcoin:
            switch bitcoinWay {
            case .onChain: bitcoinOnChain
            case .lightning: lightning
            case .silentPayment: silentPayment
            }
        case .monero: monero
        case .ethereum: ethereum
        case .solana: solana
        }
    }
}
