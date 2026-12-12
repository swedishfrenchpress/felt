package com.swedishfrenchpress.felt.Core

import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView
import com.swedishfrenchpress.felt.ui.theme.CashuMotion.CopyReading

enum class WalletHaptic {
    Selection,
    LightImpact,
    MediumImpact,
    Success,
    Warning,
    Error,
}

class WalletHapticPerformer internal constructor(
    private val view: View,
) {
    fun perform(type: WalletHaptic) {
        view.performHapticFeedback(type.androidFeedbackConstant())
    }

    /**
     * A single crisp transient tick whose intensity scales with hold progress
     * (used by the vault disclaimer's Spark Field hold button). Falls back to
     * [WalletHaptic.Selection] when composed ticks are unavailable.
     */
    fun sparkTick(intensity: Float) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            perform(WalletHaptic.Selection)
            return
        }
        val vibrator = vibrator()
        val tick = VibrationEffect.Composition.PRIMITIVE_TICK
        if (vibrator == null || !vibrator.areAllPrimitivesSupported(tick)) {
            perform(WalletHaptic.Selection)
            return
        }
        val clamped = intensity.coerceIn(0.25f, 1.0f)
        val effect = VibrationEffect.startComposition()
            .addPrimitive(tick, clamped, 0)
            .compose()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            vibrator.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH))
        } else {
            vibrator.vibrate(effect)
        }
    }

    /**
     * The copy reading's ratchet (`CashuMotion.CopyReading`, iOS
     * `HapticFeedback.copyReading`): a light tick for each group of the
     * address as it lights, 30 ms apart, the last one a little firmer. Where
     * the vibrator cannot compose ticks it falls back to one light tap.
     */
    fun copyReading(groups: Int) {
        val times = CopyReading.tickTimes(groups)
        if (times.isEmpty()) return
        val effect = copyReadingEffect(times.size)
        val vibrator = vibrator()
        if (effect == null || vibrator == null) {
            perform(WalletHaptic.LightImpact)
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // Touch feedback, so the system's touch-vibration setting governs it
            // as it does every other tap's.
            vibrator.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH))
        } else {
            vibrator.vibrate(effect)
        }
    }

    private fun vibrator(): Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        view.context.getSystemService(VibratorManager::class.java)?.defaultVibrator
    } else {
        null
    }

    private fun copyReadingEffect(ticks: Int): VibrationEffect? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        val vibrator = vibrator() ?: return null
        // The plain tick, not the low tick: the low tick is too soft to feel
        // and outlasts the 30 ms stride, so its ticks run together as a hum.
        val tick = VibrationEffect.Composition.PRIMITIVE_TICK
        if (!vibrator.areAllPrimitivesSupported(tick)) return null
        // A primitive's delay counts from the end of the one before it, so the
        // tick's own length comes off the stride to keep them 30 ms apart.
        val strideMs = (CopyReading.STRIDE * 1000).toInt()
        val gap = (strideMs - vibrator.getPrimitiveDurations(tick).first()).coerceAtLeast(0)
        val composition = VibrationEffect.startComposition()
        repeat(ticks) { index ->
            val last = index == ticks - 1
            composition.addPrimitive(
                tick,
                if (last) CopyReading.LAST_TICK_INTENSITY else CopyReading.TICK_INTENSITY,
                if (index == 0) 0 else gap,
            )
        }
        return composition.compose()
    }
}

@Composable
fun rememberWalletHaptics(): WalletHapticPerformer {
    val view = LocalView.current
    return remember(view) { WalletHapticPerformer(view) }
}

internal fun WalletHaptic.androidFeedbackConstant(): Int = when (this) {
    WalletHaptic.Selection -> HapticFeedbackConstants.CLOCK_TICK
    WalletHaptic.LightImpact -> HapticFeedbackConstants.KEYBOARD_TAP
    WalletHaptic.MediumImpact -> HapticFeedbackConstants.CONTEXT_CLICK
    WalletHaptic.Success -> HapticFeedbackConstants.CONTEXT_CLICK
    WalletHaptic.Warning -> HapticFeedbackConstants.LONG_PRESS
    WalletHaptic.Error -> HapticFeedbackConstants.LONG_PRESS
}
