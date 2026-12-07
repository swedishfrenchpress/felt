package com.swedishfrenchpress.felt.ui.blocks

import android.content.res.Configuration
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.swedishfrenchpress.felt.Core.SampleActivityData
import com.swedishfrenchpress.felt.Models.Chain.BlockConfirmation
import com.swedishfrenchpress.felt.ui.theme.CashuTheme

// felt's blocks and the vault's grids, as the block confirmation card and the
// screens around it draw them (DESIGN.md, Block confirmation card). Fixture
// data on a fixed clock. Distinct viewport sizes keep Layoutlib from reusing
// a cached layer.

internal const val BLOCKS_NOW = 1_765_000_000_000L
internal val sampleBlocks = SampleActivityData.blocks(BLOCKS_NOW)
private const val TIP = SampleActivityData.SAMPLE_TIP
private const val MINUTE = 60_000L

/** A payment on its way: sent and waiting, received and pending, late. */
@PreviewTest
@Preview(name = "card-waiting", widthDp = 390, heightDp = 820, showBackground = true)
@Preview(name = "card-waiting-dark", widthDp = 390, heightDp = 821, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun cardWaitingScreenshot() {
    BlocksFrame {
        Card(BlockConfirmation.Story.Payment(isIncoming = false, sentAtMillis = BLOCKS_NOW - 4 * MINUTE, expectedWaitMillis = 10 * MINUTE))
        Card(BlockConfirmation.Story.Payment(isIncoming = true, sentAtMillis = BLOCKS_NOW - 3 * MINUTE, amount = 250_000))
        Card(BlockConfirmation.Story.Payment(isIncoming = false, sentAtMillis = BLOCKS_NOW - 26 * MINUTE, expectedWaitMillis = 10 * MINUTE))
    }
}

/** A payment in its block, then settled. */
@PreviewTest
@Preview(name = "card-landed", widthDp = 390, heightDp = 600, showBackground = true)
@Preview(name = "card-landed-dark", widthDp = 390, heightDp = 601, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun cardLandedScreenshot() {
    BlocksFrame {
        Card(BlockConfirmation.Story.Payment(isIncoming = true, sentAtMillis = BLOCKS_NOW - 20 * MINUTE, confirmedHeight = TIP - 1, confirmedAtMillis = BLOCKS_NOW - 15 * MINUTE))
        Card(BlockConfirmation.Story.Payment(isIncoming = false, sentAtMillis = BLOCKS_NOW - 90 * MINUTE, confirmedHeight = TIP - 6, confirmedAtMillis = BLOCKS_NOW - 70 * MINUTE))
    }
}

/** The vault's scenes: moving in, protected, guarding, searching, back. */
@PreviewTest
@Preview(name = "card-vault", widthDp = 390, heightDp = 1300, showBackground = true)
@Preview(name = "card-vault-dark", widthDp = 390, heightDp = 1301, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun cardVaultScreenshot() {
    BlocksFrame {
        Card(BlockConfirmation.Story.Vault(BlockConfirmation.VaultStage.MovingIn, sentAtMillis = BLOCKS_NOW - 5 * MINUTE, expectedWaitMillis = 10 * MINUTE, amount = 125_000))
        Card(BlockConfirmation.Story.Vault(BlockConfirmation.VaultStage.Protected, inHeight = TIP - 1))
        Card(BlockConfirmation.Story.Vault(BlockConfirmation.VaultStage.Protected, inHeight = TIP - 5))
        Card(BlockConfirmation.Story.Vault(BlockConfirmation.VaultStage.Searching, inHeight = TIP - 5, tries = 3_200_000, expectedTries = 8_000_000.0))
        Card(BlockConfirmation.Story.Vault(BlockConfirmation.VaultStage.MovedOut, inHeight = TIP - 9, outHeight = TIP - 5))
    }
}

/** The grids and faces on their own. */
@PreviewTest
@Preview(name = "block-faces", widthDp = 390, heightDp = 400, showBackground = true)
@Preview(name = "block-faces-dark", widthDp = 390, heightDp = 401, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun blockFacesScreenshot() {
    BlocksFrame {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            BlockFace(BlockConfirmation.Kind.Waiting(0.4), 64.dp, mark = "250k")
            BlockFace(BlockConfirmation.Kind.Mined, 64.dp)
            BlockFace(BlockConfirmation.Kind.Yours, 64.dp)
            BlockFace(BlockConfirmation.Kind.Vault, 64.dp)
            BlockFace(BlockConfirmation.Kind.Searching, 64.dp)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            PadlockGrid(Modifier.size(108.dp), open = true)
            CheckGrid(level = 0.4, landed = false)
            CheckGrid(level = 1.0, landed = true)
        }
    }
}

@Composable
private fun Card(story: BlockConfirmation.Story) {
    BlockConfirmationCard(story = story, blocks = sampleBlocks, nowMillis = BLOCKS_NOW)
}

@Composable
internal fun BlocksFrame(content: @Composable () -> Unit) {
    CashuTheme(darkTheme = isSystemInDarkTheme()) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(
                modifier = Modifier.fillMaxSize().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(24.dp, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                content()
            }
        }
    }
}
