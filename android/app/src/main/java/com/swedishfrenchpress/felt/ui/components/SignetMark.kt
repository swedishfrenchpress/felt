package com.swedishfrenchpress.felt.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinNetwork
import com.swedishfrenchpress.felt.ui.theme.FeltTheme

/** The network the wallet is on, provided once at the app's root. */
val LocalWalletNetwork = compositionLocalOf { BitcoinNetwork.Bitcoin }

/**
 * Bitcoin Core's colour for Signet: its orange icon turned 35° round the
 * colour wheel, a yellow-green. Orange is Bitcoin's own colour, so a test
 * network must not use it (DESIGN.md, The Signet Colour Exception).
 */
val SignetColor = Color(0xFFDCF729)

/**
 * SHRINCSnet's own colour, a cyan blue, so the two test networks are never
 * mistaken for each other: the yellow-green is Signet's alone (DESIGN.md,
 * The Signet Colour Exception).
 */
val ShrincsnetColor = Color(0xFF21B8F2)

/** The mark's colour on a network. */
fun signetMarkColor(network: BitcoinNetwork): Color =
    if (network == BitcoinNetwork.Shrincsnet) ShrincsnetColor else SignetColor

enum class SignetMarkSize { Title, Subtitle, LargeSubtitle }

/**
 * The mark that says the wallet is on a public signet, whose coins are worth
 * nothing: one rounded cell in the network's colour and its name. SHRINCSnet
 * is a signet too, so it wears the same cell in its own cyan blue, with its
 * own name. It is the home screen's title, and sits under the title of every
 * other screen and sheet. In light mode the word is the label's ink, since
 * the colours are too faint to read on white.
 */
@Composable
fun SignetMark(
    size: SignetMarkSize = SignetMarkSize.Subtitle,
    modifier: Modifier = Modifier,
    network: BitcoinNetwork = LocalWalletNetwork.current.takeIf { it.isSignet } ?: BitcoinNetwork.Signet,
) {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val color = signetMarkColor(network)
    val cell = when (size) {
        SignetMarkSize.Title -> 9.dp
        SignetMarkSize.Subtitle -> 7.dp
        SignetMarkSize.LargeSubtitle -> 8.dp
    }
    val style = when (size) {
        SignetMarkSize.Title -> FeltTheme.type.sheetTitle
        SignetMarkSize.Subtitle -> MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium)
        SignetMarkSize.LargeSubtitle -> MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium)
    }
    Row(
        modifier = modifier.clearAndSetSemantics { contentDescription = "${network.displayName} network, test coins" },
        horizontalArrangement = Arrangement.spacedBy(if (size == SignetMarkSize.Subtitle) 5.dp else 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(cell)
                .background(color, RoundedCornerShape(cell * 0.28f)),
        )
        Text(
            text = network.displayName,
            style = style,
            color = if (dark) color else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
        )
    }
}

/**
 * A screen's centred bar title with the Signet mark under it while the wallet
 * is on a signet (Signet or SHRINCSnet). On Bitcoin it is the title alone.
 */
@Composable
fun TitleWithSignet(title: @Composable () -> Unit) {
    if (LocalWalletNetwork.current.isSignet) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            title()
            SignetMark()
        }
    } else {
        title()
    }
}

/** [TitleWithSignet] for a plain bar title in the sheet-title style. */
@Composable
fun BarTitle(title: String) {
    TitleWithSignet { Text(title, style = FeltTheme.type.sheetTitle) }
}
