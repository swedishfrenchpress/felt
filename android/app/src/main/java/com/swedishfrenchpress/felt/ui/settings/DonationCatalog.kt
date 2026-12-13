package com.swedishfrenchpress.felt.ui.settings

/**
 * The cryptocurrencies offered on the Donate screen, in the same order as
 * `website/donate/index.html` and iOS `DonationCoin`.
 */
enum class DonationCoin(val id: String, val title: String) {
    Bitcoin("btc", "Bitcoin"),
    Monero("xmr", "Monero"),
    Ethereum("eth", "Ethereum"),
    Solana("sol", "Solana"),
}

/**
 * The three ways to donate in bitcoin, in the same order as
 * `website/donate/index.html` and iOS `BitcoinDonationWay`.
 */
enum class BitcoinDonationWay(val id: String, val title: String) {
    OnChain("chain", "On-chain"),
    Lightning("ln", "Lightning"),
    SilentPayment("sp", "Silent payment"),
}

/**
 * One concrete donation rail: its label, displayed/copyable address, and the
 * exact URI payload encoded into its QR code (`dev/donate/make-codes.mjs`).
 */
data class DonationOption(
    val id: String,
    val name: String,
    val address: String,
    val qrPayload: String,
    /** Plain addresses (such as Lightning `user@domain`) are shown intact rather than grouped. */
    val isPlainAddress: Boolean,
    val copyButtonTitle: String,
) {
    val copySubject: String
        get() = if (isPlainAddress) "Lightning address" else "$name address"
}

/**
 * Donation copy, addresses, QR payloads, and Stripe link shared with
 * `website/donate/index.html`, `dev/donate/make-codes.mjs`, and iOS `DonationCatalog`.
 */
object DonationCatalog {
    const val Headline = "Keep felt free."
    const val Lede = "felt is open source, with no sponsors and no ads. If it’s been useful to you, a donation helps keep it that way."
    const val FiatLinkTitle = "Donate in fiat"
    const val FiatUrl = "https://buy.stripe.com/aFa9AU4MK767aTm3Ey0Jq00"
    const val Thanks = "Thank you."

    val BitcoinOnChain = DonationOption(
        id = "chain",
        name = "Bitcoin on-chain",
        address = "bc1q7zvstewkcwq253kfg2ku90rzzftfzr2pdrscmv",
        qrPayload = "BITCOIN:BC1Q7ZVSTEWKCWQ253KFG2KU90RZZFTFZR2PDRSCMV",
        isPlainAddress = false,
        copyButtonTitle = "Copy address",
    )

    val Lightning = DonationOption(
        id = "ln",
        name = "Lightning",
        address = "erik@primal.net",
        // LUD-01 / LUD-16 LNURL-pay for https://primal.net/.well-known/lnurlp/erik,
        // matching `dev/donate/make-codes.mjs`.
        qrPayload = "LIGHTNING:LNURL1DP68GURN8GHJ7URJD9KKZMPWDEJHGTEWWAJKCMPDDDHX7AMW9AKXUATJD3CZ7ETJD94S7LEKTW",
        isPlainAddress = true,
        copyButtonTitle = "Copy Lightning address",
    )

    val SilentPayment = DonationOption(
        id = "sp",
        name = "Silent payment",
        address = "sp1qqgede3axzgp2euylwvyv0mg0nwn892lya8g5s5pzhsxpeffez4hqvqugct8504pymcdman5cx3jv8v0lw2y59tqd0mzgf0sqf630plcvrc59ndap",
        qrPayload = "sp1qqgede3axzgp2euylwvyv0mg0nwn892lya8g5s5pzhsxpeffez4hqvqugct8504pymcdman5cx3jv8v0lw2y59tqd0mzgf0sqf630plcvrc59ndap",
        isPlainAddress = false,
        copyButtonTitle = "Copy address",
    )

    val Monero = DonationOption(
        id = "xmr",
        name = "Monero",
        address = "8BE2NgxmUJBCwJ93tWCuRSRgRvLPLtRPE7GxszdeY8gSMM5c6ydUysE4bTbb5gNYcgAZKgqhdW6qH7XUPqQCZJL95uaMB39",
        qrPayload = "monero:8BE2NgxmUJBCwJ93tWCuRSRgRvLPLtRPE7GxszdeY8gSMM5c6ydUysE4bTbb5gNYcgAZKgqhdW6qH7XUPqQCZJL95uaMB39",
        isPlainAddress = false,
        copyButtonTitle = "Copy address",
    )

    val Ethereum = DonationOption(
        id = "eth",
        name = "Ethereum",
        address = "0xC2351579069dc05891184881293ba2FE004d61EC",
        qrPayload = "ethereum:0xC2351579069dc05891184881293ba2FE004d61EC",
        isPlainAddress = false,
        copyButtonTitle = "Copy address",
    )

    val Solana = DonationOption(
        id = "sol",
        name = "Solana",
        address = "GXboDukz2N1asuLP63aYRm2Za3eUgAjV1Ucge7fVVNek",
        qrPayload = "solana:GXboDukz2N1asuLP63aYRm2Za3eUgAjV1Ucge7fVVNek",
        isPlainAddress = false,
        copyButtonTitle = "Copy address",
    )

    val allOptions: List<DonationOption> = listOf(
        BitcoinOnChain,
        Lightning,
        SilentPayment,
        Monero,
        Ethereum,
        Solana,
    )

    val longestAddress: String = allOptions.maxByOrNull { it.address.length }?.address
        ?: SilentPayment.address

    fun option(coin: DonationCoin, bitcoinWay: BitcoinDonationWay): DonationOption =
        when (coin) {
            DonationCoin.Bitcoin -> when (bitcoinWay) {
                BitcoinDonationWay.OnChain -> BitcoinOnChain
                BitcoinDonationWay.Lightning -> Lightning
                BitcoinDonationWay.SilentPayment -> SilentPayment
            }
            DonationCoin.Monero -> Monero
            DonationCoin.Ethereum -> Ethereum
            DonationCoin.Solana -> Solana
        }
}
