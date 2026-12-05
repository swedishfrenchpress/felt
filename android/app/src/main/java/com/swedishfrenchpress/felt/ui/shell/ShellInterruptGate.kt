package com.swedishfrenchpress.felt.ui.shell

/**
 * An unprompted surface, such as a `bitcoin:` link opened from another app,
 * waits until the shell is idle. It must never stack on, or replace, a story
 * the user is in the middle of; nothing is dropped, the link acts when the
 * shell goes idle.
 */
internal fun shellIsIdleForInterrupt(
    isRuntimeReady: Boolean,
    flowActive: Boolean,
    scannerVisible: Boolean,
    locked: Boolean,
): Boolean =
    isRuntimeReady &&
        !flowActive &&
        !scannerVisible &&
        !locked
