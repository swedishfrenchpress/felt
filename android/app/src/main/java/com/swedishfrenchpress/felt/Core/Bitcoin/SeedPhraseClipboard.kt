package com.swedishfrenchpress.felt.Core.Bitcoin

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner

/**
 * Copies a recovery phrase for a minute only, the twin of iOS
 * `SeedPhrase.copyToClipboard`. The clip is marked sensitive, so the system's
 * clipboard preview hides the words and keyboards do not offer them as a
 * suggestion, and it is cleared after [LIFETIME_MS] if it is still the phrase.
 * A plain copy would keep it there for whatever reads the clipboard next.
 */
object SeedPhraseClipboard {
    /**
     * How long a copied phrase stays on the clipboard: long enough to paste it
     * into a password manager, not so long that it is still there hours later.
     */
    const val LIFETIME_MS = 60_000L

    /** `ClipDescription.EXTRA_IS_SENSITIVE`, which older versions read by name too. */
    private const val EXTRA_IS_SENSITIVE = "android.content.extra.IS_SENSITIVE"

    private const val LABEL = "Recovery phrase"

    private val main = Handler(Looper.getMainLooper())
    private var pendingClear: Runnable? = null

    fun copy(context: Context, phrase: String) {
        val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
        val clip = ClipData.newPlainText(LABEL, phrase).apply {
            description.extras = PersistableBundle().apply {
                putBoolean(
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        ClipDescription.EXTRA_IS_SENSITIVE
                    } else {
                        EXTRA_IS_SENSITIVE
                    },
                    true,
                )
            }
        }
        clipboard.setPrimaryClip(clip)
        // Known again later by its description alone: reading the clip's
        // text would show Android's "felt pasted from your clipboard" notice.
        val copiedAt = clipboard.primaryClipDescription?.timestamp
        pendingClear?.let(main::removeCallbacks)
        val clear = Runnable { clearWhenReadable(clipboard, copiedAt) }
        pendingClear = clear
        main.postDelayed(clear, LIFETIME_MS)
    }

    /**
     * Android lets an app read the clipboard only while it is in front. If the
     * minute ends while felt is in the background, the check waits for felt
     * to come back, so it never clears something copied since in another app.
     */
    private fun clearWhenReadable(clipboard: ClipboardManager, copiedAt: Long?) {
        val lifecycle = ProcessLifecycleOwner.get().lifecycle
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            clearIfStill(clipboard, copiedAt)
            return
        }
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                lifecycle.removeObserver(this)
                clearIfStill(clipboard, copiedAt)
            }
        })
    }

    /**
     * Clears the clipboard if it still holds the phrase felt put there: the
     * same label and the same moment of copying. Only the description is read,
     * never the text, so Android shows no paste notice for it.
     */
    private fun clearIfStill(clipboard: ClipboardManager, copiedAt: Long?) {
        val description = clipboard.primaryClipDescription ?: return
        if (description.label != LABEL || copiedAt == null || description.timestamp != copiedAt) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            clipboard.clearPrimaryClip()
        } else {
            clipboard.setPrimaryClip(ClipData.newPlainText("", ""))
        }
    }
}
