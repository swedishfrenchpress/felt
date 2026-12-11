package com.swedishfrenchpress.felt.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.swedishfrenchpress.felt.Core.WalletStartupFailure
import com.swedishfrenchpress.felt.ui.theme.CashuTheme

/**
 * A saved wallet that could not be opened, said where the person is, with
 * the way to try again: on Welcome while onboarding is not passed, on Home
 * once it is (iOS `wallet-error-notice`). Try Again opens the wallet again.
 */
@Composable
internal fun WalletStartupFailureNotice(
    failure: WalletStartupFailure,
    retrying: Boolean,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    retryTestTag: String? = null,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(CashuTheme.spacing.snug),
    ) {
        InlineNotice(text = failure.message, severity = NoticeSeverity.Error)
        PrimaryButton(
            text = failure.recoveryActionLabel,
            onClick = onRetry,
            loading = retrying,
            modifier = if (retryTestTag != null) Modifier.testTag(retryTestTag) else Modifier,
        )
    }
}
