package com.swedishfrenchpress.felt.ui.screenshots

import androidx.compose.ui.Alignment
import com.swedishfrenchpress.felt.ui.restore.RestoreScanSpinnerSize
import com.swedishfrenchpress.felt.ui.restore.RestoreScanFound
import com.swedishfrenchpress.felt.ui.restore.RestoreScanCopy
import com.swedishfrenchpress.felt.ui.components.SpinnerRing
import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.swedishfrenchpress.felt.Core.SeedPhraseEntry
import com.swedishfrenchpress.felt.Core.Wallet.WalletErrorMessages
import com.swedishfrenchpress.felt.ui.components.InlineNotice
import com.swedishfrenchpress.felt.ui.components.NoticeSeverity
import com.swedishfrenchpress.felt.ui.onboarding.ChassisAction
import com.swedishfrenchpress.felt.ui.onboarding.ChassisButtonStyle
import com.swedishfrenchpress.felt.ui.onboarding.OnboardingAsciiBackdrop
import com.swedishfrenchpress.felt.ui.onboarding.OnboardingBackButton
import com.swedishfrenchpress.felt.ui.onboarding.OnboardingChassisModel
import com.swedishfrenchpress.felt.ui.onboarding.OnboardingMetrics
import com.swedishfrenchpress.felt.ui.onboarding.OnboardingScaffold
import com.swedishfrenchpress.felt.ui.onboarding.OnboardingStepHeader
import com.swedishfrenchpress.felt.ui.onboarding.SeedAcknowledgeRow
import com.swedishfrenchpress.felt.ui.onboarding.SeedPhraseReveal
import com.swedishfrenchpress.felt.ui.onboarding.SeedWarningNotice
import com.swedishfrenchpress.felt.ui.onboarding.ShowMnemonicStageContent
import com.swedishfrenchpress.felt.ui.onboarding.WelcomeStageContent
import com.swedishfrenchpress.felt.ui.onboarding.welcomeChassis
import com.swedishfrenchpress.felt.ui.restore.RestoreSeedStageContent
import com.swedishfrenchpress.felt.ui.restore.SeedEntryCopy
import com.swedishfrenchpress.felt.ui.restore.rememberSeedPhraseEntryState
import com.swedishfrenchpress.felt.ui.theme.CashuTheme

// ---------------------------------------------------------------------------
// Pixel-regression baselines for the onboarding chassis + stages (restyle
// brief §8.3 — these steps previously had zero screenshot coverage). Every
// composition goes through the production OnboardingScaffold with synthetic
// fixture data only: the BIP-39 test vector words and
// round numbers. Never a real seed, key or balance.
// ---------------------------------------------------------------------------

// The abandon-…-about BIP-39 test vector — the canonical synthetic phrase.

private val FixtureWords = listOf(
    "abandon", "abandon", "abandon", "abandon", "abandon", "abandon",
    "abandon", "abandon", "abandon", "abandon", "abandon", "about",
)

@PreviewTest
@Preview(name = "onboarding-welcome-light", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
fun onboardingWelcomeLightScreenshot() {
    OnboardingFrame {
        OnboardingScaffold(
            chassis = welcomeChassis(
                creating = false,
                retryingStartup = false,
                onCreate = {},
                onRestore = {},
            ),
        ) {
            WelcomeStageContent(
                startupFailure = null,
                retryingStartup = false,
                errorText = null,
                onRetryStartup = {},
            )
        }
    }
}

@PreviewTest
@Preview(
    name = "onboarding-welcome-dark",
    widthDp = 390,
    heightDp = 844,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
fun onboardingWelcomeDarkScreenshot() {
    OnboardingFrame(darkTheme = true) {
        OnboardingScaffold(
            chassis = welcomeChassis(
                creating = false,
                retryingStartup = false,
                onCreate = {},
                onRestore = {},
            ),
        ) {
            WelcomeStageContent(
                startupFailure = null,
                retryingStartup = false,
                errorText = null,
                onRetryStartup = {},
            )
        }
    }
}

@PreviewTest
@Preview(name = "onboarding-welcome-large-font", widthDp = 390, heightDp = 844, fontScale = 2f, showBackground = true)
@Composable
fun onboardingWelcomeLargeFontScreenshot() {
    OnboardingFrame {
        OnboardingScaffold(
            chassis = welcomeChassis(
                creating = false,
                retryingStartup = false,
                onCreate = {},
                onRestore = {},
            ),
        ) {
            WelcomeStageContent(
                startupFailure = null,
                retryingStartup = false,
                errorText = null,
                onRetryStartup = {},
            )
        }
    }
}

@PreviewTest
@Preview(name = "onboarding-seed-hidden", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
fun onboardingSeedHiddenScreenshot() {
    OnboardingFrame {
        OnboardingScaffold(
            chassis = seedChassis(acknowledged = false),
            accessory = { SeedChassisAccessory(acknowledged = false) },
        ) {
            ShowMnemonicStageContent(
                mnemonic = FixtureWords.joinToString(" "),
                onBack = {},
            )
        }
    }
}

@PreviewTest
@Preview(name = "onboarding-seed-revealed", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
fun onboardingSeedRevealedScreenshot() {
    OnboardingFrame {
        OnboardingScaffold(
            chassis = seedChassis(acknowledged = true),
            accessory = { SeedChassisAccessory(acknowledged = true) },
        ) {
            Column(Modifier.fillMaxSize()) {
                OnboardingStepHeader(
                    title = "Your seed phrase.",
                    subhead = "Write these 12 words down in order. This is the only way to recover your wallet.",
                    modifier = Modifier.padding(top = 16.dp),
                )
                // Hand-built because ShowMnemonicStageContent owns `revealed`
                // internally and starts hidden. SeedPhraseReveal draws its own
                // card, so only the surrounding layout can drift here.
                SeedPhraseReveal(
                    words = FixtureWords,
                    revealed = true,
                    onToggle = {},
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 28.dp, vertical = 32.dp),
                )
            }
        }
    }
}

/**
 * Dark-mode coverage for a step that draws the *back* half of the bar band.
 * Both bar-band icons set their content color explicitly, because the
 * onboarding canvas is a `Modifier.background` rather than a `Surface` and so
 * never provides `LocalContentColor` — inheriting it renders black-on-black.
 * This preview is what would catch that regression.
 */
@PreviewTest
@Preview(
    name = "onboarding-seed-hidden-dark",
    widthDp = 390,
    heightDp = 844,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
fun onboardingSeedHiddenDarkScreenshot() {
    OnboardingFrame(darkTheme = true) {
        OnboardingScaffold(
            chassis = seedChassis(acknowledged = false),
            accessory = { SeedChassisAccessory(acknowledged = false) },
        ) {
            ShowMnemonicStageContent(
                mnemonic = FixtureWords.joinToString(" "),
                onBack = {},
            )
        }
    }
}

/** Mirrors the production chassis accessory: warning above the acknowledge row. */
@Composable
private fun SeedChassisAccessory(acknowledged: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SeedWarningNotice()
        SeedAcknowledgeRow(acknowledged = acknowledged, onToggle = {})
    }
}

@PreviewTest
@Preview(name = "onboarding-restore-method", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
fun onboardingRestoreMethodScreenshot() {
    OnboardingFrame {
        OnboardingScaffold(
            chassis = OnboardingChassisModel(
                primary = ChassisAction("Use Seed Phrase", onClick = {}, style = ChassisButtonStyle.Secondary),
            ),
        ) {
            Column(Modifier.fillMaxSize()) {
                OnboardingBackButton(onBack = {}, modifier = Modifier.padding(start = 16.dp, top = 8.dp))
                OnboardingStepHeader(
                    title = "Restore wallet.",
                    subhead = "Choose how to restore your wallet.",
                    modifier = Modifier.padding(top = 12.dp),
                )
                Spacer(Modifier.weight(1f))
            }
        }
    }
}

@PreviewTest
@Preview(name = "onboarding-restore-input", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
fun onboardingRestoreInputScreenshot() {
    OnboardingFrame {
        // Six words settled, entering the seventh with "aba" typed — the state
        // that shows the rail part-filled, both ghosts, and the chip row.
        val midEntry = SeedPhraseEntry(
            words = FixtureWords.take(6) + "aba" + List(5) { "" },
            index = 6,
        )
        OnboardingScaffold(
            chassis = OnboardingChassisModel(
                primary = ChassisAction("Continue", onClick = {}, enabled = false),
            ),
        ) {
            Column(Modifier.fillMaxSize()) {
                OnboardingBackButton(onBack = {}, modifier = Modifier.padding(start = 16.dp, top = 8.dp))
                OnboardingStepHeader(
                    title = "Restore wallet.",
                    subhead = SeedEntryCopy.SUBHEAD,
                    modifier = Modifier.padding(top = 12.dp),
                )
                RestoreSeedStageContent(
                    state = rememberSeedPhraseEntryState(midEntry),
                    onOutcome = {},
                    onPaste = {},
                    errorText = null,
                    // A baseline must not request focus: the preview host has no
                    // window, and a settled frame is the point.
                    autoFocus = false,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                )
            }
        }
    }
}

/** The landing state: nothing entered, so the chip row offers paste. */
@PreviewTest
@Preview(name = "onboarding-restore-input-empty", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
fun onboardingRestoreInputEmptyScreenshot() {
    OnboardingFrame {
        OnboardingScaffold(
            chassis = OnboardingChassisModel(
                primary = ChassisAction("Continue", onClick = {}, enabled = false),
            ),
        ) {
            Column(Modifier.fillMaxSize()) {
                OnboardingBackButton(onBack = {}, modifier = Modifier.padding(start = 16.dp, top = 8.dp))
                OnboardingStepHeader(
                    title = "Restore wallet.",
                    subhead = SeedEntryCopy.SUBHEAD,
                    modifier = Modifier.padding(top = 12.dp),
                )
                RestoreSeedStageContent(
                    state = rememberSeedPhraseEntryState(),
                    onOutcome = {},
                    onPaste = {},
                    errorText = null,
                    // A baseline must not request focus: the preview host has no
                    // window, and a settled frame is the point.
                    autoFocus = false,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                )
            }
        }
    }
}

/** "Looking for your bitcoin": nothing to tap while it looks. */
@PreviewTest
@Preview(name = "onboarding-restore-scan", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
fun onboardingRestoreScanScreenshot() {
    RestoreScanFrame(found = null, failure = null)
}

/** The server could not be reached: the reason sits above the way to look again. */
@PreviewTest
@Preview(name = "onboarding-restore-scan-failed", widthDp = 390, heightDp = 845, showBackground = true)
@Preview(
    name = "onboarding-restore-scan-failed-dark",
    widthDp = 390,
    heightDp = 846,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
fun onboardingRestoreScanFailedScreenshot() {
    RestoreScanFrame(
        found = null,
        failure = WalletErrorMessages.ServerUnreachable,
        darkTheme = isSystemInDarkTheme(),
    )
}

/** What the scan found, held on screen until Open Wallet. */
@PreviewTest
@Preview(name = "onboarding-restore-found", widthDp = 390, heightDp = 847, showBackground = true)
@Preview(
    name = "onboarding-restore-found-dark",
    widthDp = 390,
    heightDp = 848,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
fun onboardingRestoreFoundScreenshot() {
    RestoreScanFrame(found = 21_000, failure = null, darkTheme = isSystemInDarkTheme())
}

/** A seed that was never paid restores to an empty wallet, and says so. */
@PreviewTest
@Preview(name = "onboarding-restore-nothing-found", widthDp = 390, heightDp = 849, showBackground = true)
@Composable
fun onboardingRestoreNothingFoundScreenshot() {
    RestoreScanFrame(found = 0, failure = null)
}

/** The scan step as onboarding lays it out; [found] is the balance once it has looked. */
@Composable
private fun RestoreScanFrame(found: Long?, failure: String?, darkTheme: Boolean = false) {
    OnboardingFrame(darkTheme = darkTheme) {
        OnboardingScaffold(
            chassis = when {
                found != null -> OnboardingChassisModel(primary = ChassisAction("Open Wallet", onClick = {}))
                failure != null -> OnboardingChassisModel(
                    primary = ChassisAction(
                        label = "Try Again",
                        onClick = {},
                        colors = ButtonDefaults.filledTonalButtonColors(),
                    ),
                )
                else -> OnboardingChassisModel()
            },
        ) {
            Column(Modifier.fillMaxSize()) {
                OnboardingStepHeader(
                    title = if (found != null) "Wallet restored." else "Looking for your bitcoin",
                    subhead = when {
                        found != null -> RestoreScanCopy.foundSubhead(found)
                        failure != null -> null
                        else -> "This can take a minute."
                    },
                    modifier = Modifier.padding(top = OnboardingMetrics.TitleTopInset),
                )
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    when {
                        found != null -> RestoreScanFound(
                            balance = found,
                            useBitcoinSymbol = true,
                            modifier = Modifier.padding(horizontal = 24.dp),
                        )
                        failure == null -> SpinnerRing(size = RestoreScanSpinnerSize)
                    }
                }
                failure?.let { message ->
                    InlineNotice(
                        text = message,
                        severity = NoticeSeverity.Error,
                        modifier = Modifier.padding(horizontal = 24.dp),
                    )
                    Spacer(Modifier.height(12.dp))
                }
            }
        }
    }
}

/** ~the two-capsule welcome/restore chassis. */
private val FixtureChassisHeight = 176.dp

@Composable
private fun AsciiFieldFrame(
    darkTheme: Boolean = false,
    staticTime: Float = 2.5f,
    vault: Boolean,
    chassis: OnboardingChassisModel,
    stage: @Composable () -> Unit,
) {
    OnboardingFrame(darkTheme = darkTheme) {
        Box(Modifier.fillMaxSize()) {
            OnboardingAsciiBackdrop(
                visible = true,
                vault = vault,
                chassisHeightPx = with(LocalDensity.current) { FixtureChassisHeight.roundToPx() },
                staticTime = staticTime,
                modifier = Modifier.matchParentSize(),
            )
            OnboardingScaffold(chassis = chassis, modifier = Modifier.fillMaxSize()) {
                stage()
            }
        }
    }
}

@Composable
private fun AsciiWelcomeFrame(darkTheme: Boolean = false, staticTime: Float = 2.5f) {
    AsciiFieldFrame(
        darkTheme = darkTheme,
        staticTime = staticTime,
        // Welcome runs the tall terrain (morph 0).
        vault = false,
        chassis = welcomeChassis(
            creating = false,
            retryingStartup = false,
            onCreate = {},
            onRestore = {},
        ),
    ) {
        WelcomeStageContent(
            startupFailure = null,
            retryingStartup = false,
            errorText = null,
            onRetryStartup = {},
        )
    }
}

@Composable
private fun AsciiRestoreMethodFrame(darkTheme: Boolean = false) {
    AsciiFieldFrame(
        darkTheme = darkTheme,
        // Restore Wallet shows the vault door (morph 1).
        vault = true,
        chassis = OnboardingChassisModel(
            primary = ChassisAction("Use Seed Phrase", onClick = {}, style = ChassisButtonStyle.Secondary),
        ),
    ) {
        Column(Modifier.fillMaxSize()) {
            OnboardingBackButton(onBack = {}, modifier = Modifier.padding(start = 16.dp, top = 8.dp))
            OnboardingStepHeader(
                title = "Restore wallet.",
                subhead = "Choose how to restore your wallet.",
                modifier = Modifier.padding(top = 12.dp),
            )
            Spacer(Modifier.weight(1f))
        }
    }
}

@PreviewTest
@Preview(name = "onboarding-ascii-welcome-light", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
fun onboardingAsciiWelcomeLightScreenshot() {
    AsciiWelcomeFrame()
}

@PreviewTest
@Preview(
    name = "onboarding-ascii-welcome-dark",
    widthDp = 390,
    heightDp = 844,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
fun onboardingAsciiWelcomeDarkScreenshot() {
    AsciiWelcomeFrame(darkTheme = true)
}

@PreviewTest
@Preview(name = "onboarding-ascii-restore-light", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
fun onboardingAsciiRestoreLightScreenshot() {
    AsciiRestoreMethodFrame()
}

@PreviewTest
@Preview(
    name = "onboarding-ascii-restore-dark",
    widthDp = 390,
    heightDp = 844,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
fun onboardingAsciiRestoreDarkScreenshot() {
    AsciiRestoreMethodFrame(darkTheme = true)
}

// The §11 strip frames: the same welcome composition at t = 0 / 2.5 / 5.0s.
// Together they prove the terrain evolves — and, against the iOS strip at the
// same times, that both platforms evolve identically — with no video to
// eyeball.

@PreviewTest
@Preview(name = "onboarding-ascii-strip-t0", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
fun onboardingAsciiStripT0Screenshot() {
    AsciiWelcomeFrame(staticTime = 0f)
}

@PreviewTest
@Preview(name = "onboarding-ascii-strip-t2-5", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
fun onboardingAsciiStripT25Screenshot() {
    AsciiWelcomeFrame(staticTime = 2.5f)
}

@PreviewTest
@Preview(name = "onboarding-ascii-strip-t5", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
fun onboardingAsciiStripT5Screenshot() {
    AsciiWelcomeFrame(staticTime = 5f)
}

private fun seedChassis(acknowledged: Boolean): OnboardingChassisModel = OnboardingChassisModel(
    primary = ChassisAction(
        label = "I've Saved My Seed Phrase",
        onClick = {},
        enabled = acknowledged,
    ),
)

@Composable
private fun OnboardingFrame(
    darkTheme: Boolean = false,
    content: @Composable () -> Unit,
) {
    CashuTheme(darkTheme = darkTheme) {
        // Deliberately `Modifier.background`, NOT `Surface` — production paints
        // the onboarding canvas exactly this way (OnboardingScreen's root
        // modifier). A `Surface` here would provide `LocalContentColor` that
        // production does not, so anything inheriting the ambient content color
        // would render correctly in these previews while being invisible in the
        // real app's dark mode. That drift hid a black-on-black bar-band icon.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
        ) {
            content()
        }
    }
}
