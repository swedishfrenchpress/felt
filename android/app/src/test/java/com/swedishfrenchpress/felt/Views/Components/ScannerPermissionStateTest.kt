package com.swedishfrenchpress.felt.Views.Components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScannerPermissionStateTest {
    @Test
    fun grantedResultStartsScanner() {
        assertEquals(
            CameraPermissionState.Granted,
            cameraPermissionResultState(granted = true, canShowRationale = false),
        )
    }

    @Test
    fun deniedResultThatCanBeRequestedAgainShowsAllowAction() {
        assertEquals(
            CameraPermissionState.CanRequest,
            cameraPermissionResultState(granted = false, canShowRationale = true),
        )
    }

    @Test
    fun permanentlyDeniedResultShowsSettingsAction() {
        assertEquals(
            CameraPermissionState.NeedsSettings,
            cameraPermissionResultState(granted = false, canShowRationale = false),
        )
    }

    @Test
    fun aGoodCodeEndsTheScanOnce() {
        val processor = ScannerFrameProcessor()
        val address = "bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu"

        val first = processor.process(rawCode = "  $address  ", rejection = { null })
        assertEquals(ScannerFrameOutcome.Completed(address), first)

        // The camera delivers the same code many times a second: once taken, nothing more is said.
        assertNull(processor.process(rawCode = address, rejection = { error("already done") }))
        assertNull(processor.process(rawCode = "hello", rejection = { error("already done") }))
    }

    @Test
    fun aRefusedCodeIsSaidOnceWhileItStaysInView() {
        var now = 0L
        val processor = ScannerFrameProcessor(forgetAfterMillis = 1_500, now = { now })
        val refuse: (String) -> String? = { code -> "Not a Bitcoin address".takeUnless { code.startsWith("bc1") } }

        val refused = processor.process(rawCode = "hello", rejection = refuse)
        assertEquals(ScannerFrameOutcome.Rejected("Not a Bitcoin address"), refused)

        // Held in front of the camera, frame after frame, it is not said again.
        repeat(10) {
            now += 100
            assertNull(processor.process(rawCode = "hello", rejection = { error("judged twice") }))
        }

        // Another code is judged afresh, and a good one still ends the scan.
        now += 100
        val other = processor.process(rawCode = "https://example.com", rejection = refuse)
        assertEquals(ScannerFrameOutcome.Rejected("Not a Bitcoin address"), other)
        val accepted = processor.process(rawCode = "bc1qgood", rejection = refuse)
        assertEquals(ScannerFrameOutcome.Completed("bc1qgood"), accepted)
    }

    @Test
    fun aRefusedCodeShownAgainLaterIsSaidAgain() {
        var now = 0L
        val processor = ScannerFrameProcessor(forgetAfterMillis = 1_500, now = { now })
        val refuse: (String) -> String? = { "Not a Bitcoin address" }
        processor.process(rawCode = "hello", rejection = refuse)
        // Out of view long enough for the refusal under the block to have gone.
        now += 2_000
        assertEquals(
            ScannerFrameOutcome.Rejected("Not a Bitcoin address"),
            processor.process(rawCode = "hello", rejection = refuse),
        )
    }
}
