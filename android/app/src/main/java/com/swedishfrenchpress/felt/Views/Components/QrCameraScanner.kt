package com.swedishfrenchpress.felt.Views.Components

import androidx.compose.runtime.getValue
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/*
 * The camera that reads a code. There is one scanner, the Send tab's block
 * (DESIGN.md, The One-Interface Rule), and this is what runs in its face: the
 * live preview, and what each frame it decodes means.
 */

internal enum class CameraPermissionState {
    Checking,
    Requesting,
    Granted,
    CanRequest,
    NeedsSettings,
}

internal fun cameraPermissionResultState(
    granted: Boolean,
    canShowRationale: Boolean,
): CameraPermissionState = when {
    granted -> CameraPermissionState.Granted
    canShowRationale -> CameraPermissionState.CanRequest
    else -> CameraPermissionState.NeedsSettings
}

internal fun Context.hasCameraPermission(): Boolean =
    ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

/** Whether this phone has a camera at all. */
internal fun Context.hasAnyCamera(): Boolean =
    packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)

internal sealed interface ScannerFrameOutcome {
    /** A code the wallet can use: the scan is over. */
    data class Completed(val content: String) : ScannerFrameOutcome

    /** A code it cannot use. The camera keeps looking. */
    data class Rejected(val message: String) : ScannerFrameOutcome
}

/**
 * Decides what one decoded frame means while the camera is looking. The
 * camera delivers the same code many times a second, so a code already
 * refused is reported once and then ignored while it stays in view. Once it
 * has been out of view for [forgetAfterMillis] it is forgotten, so showing it
 * again says why again. After a code is taken nothing more is reported: the
 * scan is over.
 */
internal class ScannerFrameProcessor(
    private val forgetAfterMillis: Long = 1_500,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private var completed = false
    private var lastRejected: String? = null
    private var lastRejectedSeenAt = 0L

    fun process(
        rawCode: String,
        rejection: (String) -> String?,
    ): ScannerFrameOutcome? {
        if (completed) return null
        val trimmed = rawCode.trim()
        val seenAt = now()
        if (lastRejected == trimmed && seenAt - lastRejectedSeenAt < forgetAfterMillis) {
            lastRejectedSeenAt = seenAt
            return null
        }
        val message = rejection(trimmed)
        return if (message == null) {
            completed = true
            ScannerFrameOutcome.Completed(trimmed)
        } else {
            lastRejected = trimmed
            lastRejectedSeenAt = seenAt
            ScannerFrameOutcome.Rejected(message)
        }
    }
}

private class CameraBindingState {
    var boundProvider: ProcessCameraProvider? = null
    var imageAnalysis: ImageAnalysis? = null
    var analyzer: BarcodeAnalyzer? = null
    var isDisposed: Boolean = false
}

/**
 * The live camera, reading QR codes. It looks from the moment it is composed
 * until it reads a code [rejection] has nothing against, which it hands to
 * [onCode] once; a code it cannot use goes to [onRejected] with the reason,
 * and the camera keeps looking. Leaving the composition lets go of the camera.
 */
@Composable
internal fun QrCameraPreview(
    /** Why a code it read cannot be used, or null when it can. Called off the main thread. */
    rejection: (String) -> String?,
    onCode: (String) -> Unit,
    onRejected: (String) -> Unit,
    onError: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val cameraProviderFuture = remember { ProcessCameraProvider.getInstance(context) }
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    val safeAnalysisExecutor = remember(analysisExecutor) {
        Executor { command ->
            if (!analysisExecutor.isShutdown) {
                runCatching { analysisExecutor.execute(command) }
            }
        }
    }
    val bindingState = remember { CameraBindingState() }
    val frameProcessor = remember { ScannerFrameProcessor() }

    // The view's factory runs once; the callbacks it reaches are the latest.
    val currentOnCode by rememberUpdatedState(onCode)
    val currentOnRejected by rememberUpdatedState(onRejected)
    val currentOnError by rememberUpdatedState(onError)
    val currentRejection by rememberUpdatedState(rejection)

    DisposableEffect(Unit) {
        onDispose {
            bindingState.isDisposed = true
            runCatching { bindingState.imageAnalysis?.clearAnalyzer() }
            bindingState.imageAnalysis = null
            runCatching { bindingState.boundProvider?.unbindAll() }
            bindingState.boundProvider = null
            val analyzer = bindingState.analyzer
            bindingState.analyzer = null
            if (analyzer != null) {
                analyzer.markClosed()
                val closedOnExecutor = runCatching {
                    analysisExecutor.execute {
                        runCatching { analyzer.close() }
                    }
                }.isSuccess
                if (!closedOnExecutor) {
                    runCatching { analyzer.close() }
                }
            }
            analysisExecutor.shutdown()
        }
    }

    AndroidView(
        modifier = modifier.fillMaxSize(),
        factory = { viewContext ->
            val previewView = PreviewView(viewContext).apply {
                scaleType = PreviewView.ScaleType.FILL_CENTER
                // A texture, not a surface: the block clips the picture to
                // its face's rounded corners and fades it, which a surface
                // drawn behind the window cannot follow.
                implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            }
            val mainExecutor = ContextCompat.getMainExecutor(viewContext)
            cameraProviderFuture.addListener(
                {
                    if (bindingState.isDisposed) return@addListener
                    runCatching {
                        val cameraProvider = cameraProviderFuture.get()
                        if (bindingState.isDisposed) return@addListener
                        bindingState.boundProvider = cameraProvider
                        val preview = Preview.Builder().build().also {
                            it.setSurfaceProvider(previewView.surfaceProvider)
                        }
                        val barcodeAnalyzer = BarcodeAnalyzer(
                            callbackExecutor = safeAnalysisExecutor,
                            onCode = { rawCode ->
                                when (
                                    val outcome = frameProcessor.process(
                                        rawCode = rawCode,
                                        rejection = currentRejection,
                                    )
                                ) {
                                    is ScannerFrameOutcome.Rejected -> {
                                        mainExecutor.execute {
                                            if (!bindingState.isDisposed) currentOnRejected(outcome.message)
                                        }
                                    }
                                    is ScannerFrameOutcome.Completed -> {
                                        mainExecutor.execute {
                                            if (!bindingState.isDisposed) currentOnCode(outcome.content)
                                        }
                                    }
                                    null -> Unit
                                }
                            },
                        )
                        bindingState.analyzer = barcodeAnalyzer
                        val imageAnalysis = ImageAnalysis.Builder()
                            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                            .build()
                            .also {
                                it.setAnalyzer(analysisExecutor, barcodeAnalyzer)
                            }
                        bindingState.imageAnalysis = imageAnalysis
                        cameraProvider.unbindAll()
                        cameraProvider.bindToLifecycle(
                            lifecycleOwner,
                            CameraSelector.DEFAULT_BACK_CAMERA,
                            preview,
                            imageAnalysis,
                        )
                    }.onFailure { error ->
                        if (!bindingState.isDisposed) {
                            currentOnError(error.message ?: "Unable to start the camera.")
                        }
                    }
                },
                mainExecutor,
            )
            previewView
        },
    )
}

private class BarcodeAnalyzer(
    private val callbackExecutor: Executor,
    private val onCode: (String) -> Unit,
) : ImageAnalysis.Analyzer {
    private val closed = AtomicBoolean(false)
    private val scanner = BarcodeScanning.getClient(
        BarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
            .build(),
    )

    fun markClosed() {
        closed.set(true)
    }

    fun close() {
        closed.set(true)
        scanner.close()
    }

    @ExperimentalGetImage
    override fun analyze(imageProxy: ImageProxy) {
        if (closed.get()) {
            imageProxy.close()
            return
        }
        val mediaImage = imageProxy.image
        if (mediaImage == null) {
            imageProxy.close()
            return
        }
        val image = InputImage.fromMediaImage(mediaImage, imageProxy.imageInfo.rotationDegrees)
        scanner.process(image)
            .addOnSuccessListener(callbackExecutor) { barcodes ->
                if (!closed.get()) {
                    barcodes.firstNotNullOfOrNull { it.rawValue }?.let(onCode)
                }
            }
            .addOnCompleteListener {
                imageProxy.close()
            }
    }
}
