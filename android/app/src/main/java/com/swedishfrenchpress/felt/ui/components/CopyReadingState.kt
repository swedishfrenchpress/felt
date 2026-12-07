package com.swedishfrenchpress.felt.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import com.swedishfrenchpress.felt.ui.theme.CashuMotion.CopyReading
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * The one clock behind a copy reading (DESIGN.md §6, "Copy reading"): the
 * Receive tab's code and its address both read [elapsed] from here, so the
 * code's rows and the address's groups stay in step with each other and with
 * the ticks, which start with the clock.
 */
@Stable
class CopyReadingState internal constructor(private val scope: CoroutineScope) {
    /** Seconds since the reading started, while it runs; null at rest. */
    var elapsed: Double? by mutableStateOf(null)
        private set

    /** How many groups the address being read has: the code is read over the same span. */
    var groups: Int by mutableStateOf(0)
        private set

    private var job: Job? = null

    val isReading: Boolean get() = job?.isActive == true

    /**
     * Starts one reading of an address of [groups] groups. A reading already
     * running is never restarted, which would snap half-open rows back to
     * squares: then this returns false and changes nothing.
     */
    fun start(groups: Int): Boolean {
        if (isReading) return false
        this.groups = groups
        val duration = CopyReading.duration(groups)
        job = scope.launch {
            try {
                var startNanos = -1L
                while (true) {
                    val now = withFrameNanos { it }
                    if (startNanos < 0) startNanos = now
                    val seconds = (now - startNanos) / 1e9
                    if (seconds >= duration) break
                    elapsed = seconds
                }
            } finally {
                elapsed = null
            }
        }
        return true
    }

    /** Stops a reading at once, for an address that has changed under it. */
    fun stop() {
        job?.cancel()
        job = null
        elapsed = null
    }
}

@Composable
fun rememberCopyReadingState(): CopyReadingState {
    val scope = rememberCoroutineScope()
    return remember(scope) { CopyReadingState(scope) }
}
