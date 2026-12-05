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
    fun frameProcessorCompletesOncePerSessionAndRearmsOnNewSession() {
        val processor = ScannerFrameProcessor()
        val address = "bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu"

        val first = processor.process(sessionId = 1, rawCode = "  $address  ", rejection = { null })
        assertEquals(ScannerFrameOutcome.Completed(sessionId = 1, content = address), first)

        // Duplicate frames in the same session are dropped off-main.
        assertNull(processor.process(sessionId = 1, rawCode = address, rejection = { error("already done") }))

        // Rapidly reopening bumps sessionId, immediately re-arming processing.
        val reopened = processor.process(sessionId = 2, rawCode = address, rejection = { null })
        assertEquals(ScannerFrameOutcome.Completed(sessionId = 2, content = address), reopened)
    }

    @Test
    fun aRefusedCodeIsSaidOnceAndTheCameraKeepsLooking() {
        val processor = ScannerFrameProcessor()
        val refuse: (String) -> String? = { code -> "Not a Bitcoin address".takeUnless { code.startsWith("bc1") } }

        val refused = processor.process(sessionId = 1, rawCode = "lnbc1invoice", rejection = refuse)
        assertEquals(ScannerFrameOutcome.Rejected(sessionId = 1, message = "Not a Bitcoin address"), refused)

        // The camera delivers the same code many times a second.
        assertNull(processor.process(sessionId = 1, rawCode = "lnbc1invoice", rejection = { error("judged twice") }))

        // Another code is judged afresh, and a good one still ends the scan.
        val other = processor.process(sessionId = 1, rawCode = "https://example.com", rejection = refuse)
        assertEquals(ScannerFrameOutcome.Rejected(sessionId = 1, message = "Not a Bitcoin address"), other)
        val accepted = processor.process(sessionId = 1, rawCode = "bc1qgood", rejection = refuse)
        assertEquals(ScannerFrameOutcome.Completed(sessionId = 1, content = "bc1qgood"), accepted)
    }

    @Test
    fun aCodeRefusedInOneOpeningIsJudgedAgainInTheNext() {
        val processor = ScannerFrameProcessor()
        val refuse: (String) -> String? = { "Not a Bitcoin address" }
        processor.process(sessionId = 1, rawCode = "hello", rejection = refuse)
        assertEquals(
            ScannerFrameOutcome.Rejected(sessionId = 2, message = "Not a Bitcoin address"),
            processor.process(sessionId = 2, rawCode = "hello", rejection = refuse),
        )
    }
}
