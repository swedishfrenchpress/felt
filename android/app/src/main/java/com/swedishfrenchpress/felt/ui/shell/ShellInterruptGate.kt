package com.swedishfrenchpress.felt.ui.shell

/**
 * An unprompted surface, such as a `bitcoin:` link opened from another app or
 * the offer of an update, waits until the shell is idle. It must never stack
 * on, or replace, a story the user is in the middle of; nothing is dropped,
 * it acts when the shell goes idle. What counts as a story in progress
 * ([flowActive]) is the caller's to say.
 */
internal fun shellIsIdleForInterrupt(
    isRuntimeReady: Boolean,
    flowActive: Boolean,
    locked: Boolean,
): Boolean =
    isRuntimeReady &&
        !flowActive &&
        !locked
