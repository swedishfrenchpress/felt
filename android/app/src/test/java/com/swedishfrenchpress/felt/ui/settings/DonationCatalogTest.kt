package com.swedishfrenchpress.felt.ui.settings

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.swedishfrenchpress.felt.Views.Components.QrBox
import com.swedishfrenchpress.felt.Views.Components.QrCode
import com.swedishfrenchpress.felt.Views.Components.qrBitMatrix
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DonationCatalogTest {

    @Test
    fun allCoinsAndBitcoinWaysResolveToExpectedAddressesAndPayloads() {
        assertEquals(
            listOf(DonationCoin.Bitcoin, DonationCoin.Monero, DonationCoin.Ethereum, DonationCoin.Solana),
            DonationCoin.entries,
        )
        assertEquals(
            listOf(BitcoinDonationWay.OnChain, BitcoinDonationWay.Lightning, BitcoinDonationWay.SilentPayment),
            BitcoinDonationWay.entries,
        )

        val chain = DonationCatalog.option(DonationCoin.Bitcoin, BitcoinDonationWay.OnChain)
        assertEquals("Bitcoin on chain", chain.name)
        assertEquals("bc1q7zvstewkcwq253kfg2ku90rzzftfzr2pdrscmv", chain.address)
        assertEquals("BITCOIN:BC1Q7ZVSTEWKCWQ253KFG2KU90RZZFTFZR2PDRSCMV", chain.qrPayload)
        assertFalse(chain.isPlainAddress)
        assertEquals("Copy address", chain.copyButtonTitle)

        val ln = DonationCatalog.option(DonationCoin.Bitcoin, BitcoinDonationWay.Lightning)
        assertEquals("Lightning", ln.name)
        assertEquals("erik@primal.net", ln.address)
        assertEquals(
            "LIGHTNING:LNURL1DP68GURN8GHJ7URJD9KKZMPWDEJHGTEWWAJKCMPDDDHX7AMW9AKXUATJD3CZ7ETJD94S7LEKTW",
            ln.qrPayload,
        )
        assertTrue(ln.isPlainAddress)
        assertEquals("Copy Lightning address", ln.copyButtonTitle)

        val sp = DonationCatalog.option(DonationCoin.Bitcoin, BitcoinDonationWay.SilentPayment)
        assertEquals("Silent payment", sp.name)
        assertEquals(
            "sp1qqgede3axzgp2euylwvyv0mg0nwn892lya8g5s5pzhsxpeffez4hqvqugct8504pymcdman5cx3jv8v0lw2y59tqd0mzgf0sqf630plcvrc59ndap",
            sp.address,
        )
        assertEquals(sp.address, sp.qrPayload)
        assertFalse(sp.isPlainAddress)

        val xmr = DonationCatalog.option(DonationCoin.Monero, BitcoinDonationWay.OnChain)
        assertEquals("Monero", xmr.name)
        assertEquals(
            "8BE2NgxmUJBCwJ93tWCuRSRgRvLPLtRPE7GxszdeY8gSMM5c6ydUysE4bTbb5gNYcgAZKgqhdW6qH7XUPqQCZJL95uaMB39",
            xmr.address,
        )
        assertEquals("monero:${xmr.address}", xmr.qrPayload)

        val eth = DonationCatalog.option(DonationCoin.Ethereum, BitcoinDonationWay.OnChain)
        assertEquals("Ethereum", eth.name)
        assertEquals("0xC2351579069dc05891184881293ba2FE004d61EC", eth.address)
        assertEquals("ethereum:${eth.address}", eth.qrPayload)

        val sol = DonationCatalog.option(DonationCoin.Solana, BitcoinDonationWay.OnChain)
        assertEquals("Solana", sol.name)
        assertEquals("GXboDukz2N1asuLP63aYRm2Za3eUgAjV1Ucge7fVVNek", sol.address)
        assertEquals("solana:${sol.address}", sol.qrPayload)
    }

    @Test
    fun copyAndStripeLinkMatchDonatePage() {
        assertEquals("Keep felt free.", DonationCatalog.Headline)
        assertEquals(
            "felt is open source, with no sponsors and no ads. If it’s been useful to you, a donation helps keep it that way.",
            DonationCatalog.Lede,
        )
        assertEquals("https://buy.stripe.com/aFa9AU4MK767aTm3Ey0Jq00", DonationCatalog.FiatUrl)
        assertEquals(DonationCatalog.SilentPayment.address, DonationCatalog.longestAddress)

        listOf(
            DonationCatalog.Headline,
            DonationCatalog.Lede,
            DonationCatalog.FiatLinkTitle,
            DonationCatalog.Thanks,
        ).forEach { text ->
            assertFalse(text.contains('·'))
            assertFalse(text.contains('•'))
        }
    }

    @Test
    fun everyDonationQrCodeScansCleanly() {
        for (option in DonationCatalog.allOptions) {
            val code = QrCode(qrBitMatrix(option.qrPayload))
            assertEquals(
                "Decoded QR mismatch for ${option.name}",
                option.qrPayload,
                decode(render(code, 600)),
            )
        }
    }

    private class Raster(val side: Int, val pixels: BooleanArray)

    private fun render(code: QrCode, px: Int): Raster {
        val pad = 40
        val side = px + 2 * pad
        val dark = BooleanArray(side * side)
        val pitch = px.toDouble() / code.count
        fun inside(box: QrBox, x: Double, y: Double): Boolean {
            val l = pad + box.left * pitch
            val t = pad + box.top * pitch
            val r = l + box.width * pitch
            val b = t + box.height * pitch
            if (x < l || x > r || y < t || y > b) return false
            val radius = box.corner * pitch
            val cx = x.coerceIn(l + radius, r - radius)
            val cy = y.coerceIn(t + radius, b - radius)
            return (x - cx) * (x - cx) + (y - cy) * (y - cy) <= radius * radius
        }
        fun paint(box: QrBox, toggle: Boolean) {
            val x0 = (pad + box.left * pitch).toInt().coerceAtLeast(0)
            val y0 = (pad + box.top * pitch).toInt().coerceAtLeast(0)
            val x1 = (pad + (box.left + box.width) * pitch).toInt().coerceAtMost(side - 1)
            val y1 = (pad + (box.top + box.height) * pitch).toInt().coerceAtMost(side - 1)
            for (y in y0..y1) for (x in x0..x1) {
                if (!inside(box, x + 0.5, y + 0.5)) continue
                val i = y * side + x
                dark[i] = if (toggle) !dark[i] else true
            }
        }
        code.cells { 0f }.forEach { paint(it, toggle = false) }
        code.finderRings().forEach { paint(it, toggle = true) }
        code.solids().forEach { paint(it, toggle = false) }
        return Raster(side, dark)
    }

    private fun decode(raster: Raster): String {
        val pixels = IntArray(raster.pixels.size) { if (raster.pixels[it]) 0xff000000.toInt() else 0xffffffff.toInt() }
        val bitmap = BinaryBitmap(HybridBinarizer(RGBLuminanceSource(raster.side, raster.side, pixels)))
        return QRCodeReader().decode(bitmap, mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE))).text
    }
}
