package com.swedishfrenchpress.felt.ui.components

import android.os.Build
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.swedishfrenchpress.felt.ui.theme.FeltTheme
import com.swedishfrenchpress.felt.ui.theme.labelIn
import com.swedishfrenchpress.felt.ui.theme.labelOut
import com.swedishfrenchpress.felt.ui.theme.quietSpec
import com.swedishfrenchpress.felt.ui.theme.rememberReducedMotion

/**
 * The Receive tab's Copy, in [PrimaryButton]'s neutral fill. Once the address
 * is copied the word gives way to "Copied", with no check: the copy reading
 * above is the confirmation (DESIGN.md §6, "Copy reading"). Both words keep
 * their place, so the button never changes width; the old word blurs out on
 * [labelOut] and the new one comes into focus on [labelIn]. Under reduced
 * motion the words only fade.
 */
@Composable
fun CopyButton(
    copied: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    label: String = "Copy",
    confirmedLabel: String = "Copied",
    clickLabel: String = "Copies the Bitcoin address",
    contentPadding: PaddingValues = PaddingValues(horizontal = FeltTheme.spacing.section, vertical = 18.dp),
) {
    val interactionSource = remember { MutableInteractionSource() }
    val scaleState = rememberPressScale(interactionSource)
    val colors = neutralActionButtonColors()
    val word = if (copied) confirmedLabel else label
    Button(
        onClick = onClick,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = ButtonMinHeight)
            .graphicsLayer {
                val scale = scaleState.value
                scaleX = scale
                scaleY = scale
            }
            // One element whose name is the word it shows; a polite live
            // region says "Copied" when it changes.
            .clearAndSetSemantics {
                contentDescription = word
                role = Role.Button
                liveRegion = LiveRegionMode.Polite
                onClick(label = clickLabel) { onClick(); true }
            },
        enabled = enabled,
        interactionSource = interactionSource,
        colors = ButtonColors(
            colors.containerColor,
            colors.contentColor,
            colors.disabledContainerColor,
            colors.disabledContentColor,
        ),
        contentPadding = contentPadding,
    ) {
        Box(contentAlignment = Alignment.Center) {
            SwappingWord(label, shown = !copied)
            SwappingWord(confirmedLabel, shown = copied)
        }
    }
}

@Composable
private fun SwappingWord(text: String, shown: Boolean) {
    val reduceMotion = rememberReducedMotion()
    val progress by animateFloatAsState(
        targetValue = if (shown) 1f else 0f,
        animationSpec = when {
            reduceMotion -> quietSpec()
            shown -> labelIn()
            else -> labelOut()
        },
        label = "copy-word-$text",
    )
    val blurPx = with(LocalDensity.current) { WordBlur.toPx() }
    val blurs = !reduceMotion && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    Text(
        text = text,
        style = FeltTheme.type.buttonLabel,
        modifier = Modifier.graphicsLayer {
            alpha = progress
            val radius = if (blurs) blurPx * (1f - progress) else 0f
            renderEffect = if (radius > 0.05f) BlurEffect(radius, radius, TileMode.Decal) else null
        },
    )
}

/** How soft a word is as it leaves or before it arrives, iOS's 2 pt. */
private val WordBlur = 2.dp
