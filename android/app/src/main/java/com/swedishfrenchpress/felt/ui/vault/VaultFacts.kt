package com.swedishfrenchpress.felt.ui.vault

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.PanTool
import androidx.compose.material.icons.outlined.PriorityHigh
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import com.swedishfrenchpress.felt.ui.theme.quietFade
import com.swedishfrenchpress.felt.ui.theme.rememberReducedMotion
import com.swedishfrenchpress.felt.ui.theme.withMonoDigits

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
    animateCopyChanges: Boolean = false,
) {
    val reduceMotion = rememberReducedMotion()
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
                if (animateCopyChanges) {
                    AnimatedContent(
                        targetState = fact.title to fact.detail,
                        transitionSpec = {
                            val transform = if (reduceMotion) {
                                val spec = CashuMotion.reducedFade<Float>()
                                fadeIn(spec) togetherWith fadeOut(spec)
                            } else {
                                quietFade()
                            }
                            transform using SizeTransform(clip = false) { _, _ -> snap() }
                        },
                        modifier = Modifier.weight(1f),
                        label = "vault-fact-copy",
                    ) { (title, detail) ->
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = detail,
                                style = CashuTheme.type.metadata,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier.weight(1f),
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
            }
        }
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
        // Drawn as text, never as a glyph.
        is VaultFact.Mark.Text -> Icons.Outlined.Lock
    }
