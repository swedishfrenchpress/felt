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
import androidx.compose.ui.unit.sp
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinNetwork
import com.swedishfrenchpress.felt.ui.theme.CashuTheme

/** The network the wallet is on, provided once at the app's root. */
val LocalWalletNetwork = compositionLocalOf { BitcoinNetwork.Bitcoin }

/**
 * Bitcoin Core's colour for Signet: its orange icon turned 35° round the
 * colour wheel, a yellow-green. Orange is Bitcoin's own colour, so a test
 * network must not use it (DESIGN.md, The Signet Colour Exception).
 */
val SignetColor = Color(0xFFDCF729)

enum class SignetMarkSize { Title, Subtitle, LargeSubtitle }

/**
 * The mark that says the wallet is on Signet, whose coins are worth nothing:
 * one rounded cell in Signet's colour and the word. It is the home screen's
 * title, and sits under the title of every other screen and sheet. In light
 * mode the word is the label's ink, since the yellow-green is too faint to
 * read on white.
 */
@Composable
fun SignetMark(size: SignetMarkSize = SignetMarkSize.Subtitle, modifier: Modifier = Modifier) {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val cell = when (size) {
        SignetMarkSize.Title -> 9.dp
        SignetMarkSize.Subtitle -> 7.dp
        SignetMarkSize.LargeSubtitle -> 8.dp
    }
    val style = when (size) {
        SignetMarkSize.Title -> CashuTheme.type.sheetTitle
        SignetMarkSize.Subtitle -> MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium)
        SignetMarkSize.LargeSubtitle -> MaterialTheme.typography.labelLarge.copy(fontSize = 15.sp, fontWeight = FontWeight.Medium)
    }
    Row(
        modifier = modifier.clearAndSetSemantics { contentDescription = "Signet network, test coins" },
        horizontalArrangement = Arrangement.spacedBy(if (size == SignetMarkSize.Subtitle) 5.dp else 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(cell)
                .background(SignetColor, RoundedCornerShape(cell * 0.28f)),
        )
        Text(
            text = "Signet",
            style = style,
            color = if (dark) SignetColor else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
        )
    }
}

/**
 * A screen's centred bar title with the Signet mark under it while the wallet
 * is on Signet. On Bitcoin it is the title alone.
 */
@Composable
fun TitleWithSignet(title: @Composable () -> Unit) {
    if (LocalWalletNetwork.current == BitcoinNetwork.Signet) {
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
    TitleWithSignet { Text(title, style = CashuTheme.type.sheetTitle) }
}
