package com.swedishfrenchpress.felt.ui.vault

import android.os.Build
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AltRoute
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.PanTool
import androidx.compose.material.icons.outlined.PriorityHigh
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.swedishfrenchpress.felt.ui.theme.CashuMotion
import com.swedishfrenchpress.felt.ui.theme.CashuTheme
import com.swedishfrenchpress.felt.ui.theme.LeadingLabel
import com.swedishfrenchpress.felt.ui.theme.atSize
import com.swedishfrenchpress.felt.ui.theme.quietSpec
import com.swedishfrenchpress.felt.ui.theme.rememberReducedMotion
import com.swedishfrenchpress.felt.ui.theme.withMonoDigits
import com.swedishfrenchpress.felt.vaultkit.VaultLevel

/** One thing to know about the vault: a small mark, a title and a line. */
data class VaultFact(
    val mark: Mark,
    val title: String,
    val detail: String,
) {
    sealed interface Mark {
        data class Text(val text: String) : Mark
        data object Clock : Mark
        data object Lock : Mark
        data object Hidden : Mark
        data object LockOpen : Mark
        data object Check : Mark
        data object Search : Mark
        data object Hand : Mark
        data object Exclamation : Mark
        /** Two paths from one place: the SHRINCS key's two branches. */
        data object Branch : Mark
        /** Bitcoin and L-BTC swapped through SideSwap, both ways. */
        data object Swap : Mark
        /** This phone: a move followed here alone. */
        data object Phone : Mark
    }
}

// The round mark is a transaction's icon: the same circle, the same glyph size.
private val MarkCircle = 40.dp
private val MarkGlyph = 24.dp
private val MarkTextSize = 14.dp

/** The facts as rows, in the shape of the Wallet tab's activity rows. */
@Composable
fun VaultFactList(
    facts: List<VaultFact>,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(CashuTheme.spacing.section),
    ) {
        facts.forEach { fact ->
            Row(
                // One stop for TalkBack: the title, then the line under it.
                modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.Top,
            ) {
                VaultMark(fact.mark)
                VaultFactCopy(fact, modifier = Modifier.weight(1f))
            }
        }
    }
}

/**
 * Intro facts with zero layout shift when toggling between Level 72 and Level 80:
 * each row that changes holds both variants in a [Box] so it reserves the taller
 * variant's height from the first frame and nothing below moves on toggle.
 */
@Composable
fun VaultIntroFactList(
    selectedLevel: VaultLevel,
    modifier: Modifier = Modifier,
) {
    val reduceMotion = rememberReducedMotion()
    val isLevel80 = selectedLevel == VaultLevel.LEVEL_80
    val level80Progress by animateFloatAsState(
        targetValue = if (isLevel80) 1f else 0f,
        animationSpec = if (reduceMotion) CashuMotion.reducedFade() else quietSpec(),
        label = "vault-intro-facts",
    )
    val density = LocalDensity.current
    val maxBlurPx = if (!reduceMotion && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        with(density) { 2.dp.toPx() }
    } else {
        0f
    }
    val facts72 = VaultExplainer.beforeFirstUse(VaultLevel.LEVEL_72)
    val facts80 = VaultExplainer.beforeFirstUse(VaultLevel.LEVEL_80)

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(CashuTheme.spacing.section),
    ) {
        facts72.zip(facts80).forEach { (f72, f80) ->
            Row(
                modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.Top,
            ) {
                VaultMark(f72.mark)
                if (f72.title == f80.title && f72.detail == f80.detail) {
                    VaultFactCopy(f72, modifier = Modifier.weight(1f))
                } else {
                    Box(
                        modifier = Modifier.weight(1f),
                        contentAlignment = Alignment.TopStart,
                    ) {
                        VaultFactCopy(
                            f72,
                            modifier = Modifier
                                .fillMaxWidth()
                                .graphicsLayer {
                                    alpha = 1f - level80Progress
                                    val blur = maxBlurPx * level80Progress
                                    renderEffect = if (blur > 0.05f) BlurEffect(blur, blur, TileMode.Decal) else null
                                }
                                .then(if (isLevel80) Modifier.clearAndSetSemantics { } else Modifier),
                        )
                        VaultFactCopy(
                            f80,
                            modifier = Modifier
                                .fillMaxWidth()
                                .graphicsLayer {
                                    alpha = level80Progress
                                    val blur = maxBlurPx * (1f - level80Progress)
                                    renderEffect = if (blur > 0.05f) BlurEffect(blur, blur, TileMode.Decal) else null
                                }
                                .then(if (!isLevel80) Modifier.clearAndSetSemantics { } else Modifier),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun VaultFactCopy(fact: VaultFact, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text(
            text = fact.title,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = fact.detail,
            style = CashuTheme.type.metadata,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** The round mark that leads a vault row, sized like a transaction's icon. */
@Composable
fun VaultMark(mark: VaultFact.Mark, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(MarkCircle)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh, CircleShape)
            // Decoration: the title beside it says what the mark shows.
            .clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        when (mark) {
            is VaultFact.Mark.Text -> Text(
                text = mark.text,
                // Drawn as a glyph is: at one size, whatever the text size,
                // so it stays inside its circle beside the other marks.
                style = MaterialTheme.typography.labelLarge
                    .atSize(with(LocalDensity.current) { MarkTextSize.toSp() }, leading = LeadingLabel)
                    .withMonoDigits(),
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
            )
            else -> Icon(
                imageVector = mark.glyph,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(MarkGlyph),
            )
        }
    }
}

private val VaultFact.Mark.glyph: ImageVector
    get() = when (this) {
        VaultFact.Mark.Clock -> Icons.Outlined.Schedule
        VaultFact.Mark.Lock -> Icons.Outlined.Lock
        VaultFact.Mark.Hidden -> Icons.Outlined.VisibilityOff
        VaultFact.Mark.LockOpen -> Icons.Outlined.LockOpen
        VaultFact.Mark.Check -> Icons.Outlined.Check
        VaultFact.Mark.Search -> Icons.Outlined.Search
        VaultFact.Mark.Hand -> Icons.Outlined.PanTool
        VaultFact.Mark.Exclamation -> Icons.Outlined.PriorityHigh
        VaultFact.Mark.Branch -> Icons.Outlined.AltRoute
        VaultFact.Mark.Swap -> Icons.Outlined.SwapHoriz
        VaultFact.Mark.Phone -> Icons.Outlined.Smartphone
        // Drawn as text, never as a glyph.
        is VaultFact.Mark.Text -> Icons.Outlined.Lock
    }
