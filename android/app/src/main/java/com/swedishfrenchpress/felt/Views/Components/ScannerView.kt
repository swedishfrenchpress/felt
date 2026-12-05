package com.swedishfrenchpress.felt.Views.Components

import com.swedishfrenchpress.felt.ui.components.findActivity
import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.swedishfrenchpress.felt.Core.WalletHaptic
import com.swedishfrenchpress.felt.Core.rememberWalletHaptics
import com.swedishfrenchpress.felt.ui.components.InlineNotice
import com.swedishfrenchpress.felt.ui.components.NoticeSeverity
import com.swedishfrenchpress.felt.ui.components.PrimaryButton
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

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

const val ScannerDefaultPrompt = "Scan a Bitcoin address"

@Composable
fun ScannerView(
    onClose: () -> Unit,
    onScanned: (String) -> Unit,
    /**
     * Why a code it read cannot be used, or null when it can. A refused code
     * is said under the viewfinder and the camera keeps looking.
     */
    rejection: (String) -> String?,
    useDeterministicPermission: Boolean = false,
    promptText: String = ScannerDefaultPrompt,
    // Bumped by the host every time the scanner opens. The exit animation keeps
    // this composable in composition, so a reopen that reverses that exit would
    // otherwise resurrect `completedScan = true` — a live camera that silently
    // drops every scan. Keying the scan state to the opening guarantees a
    // visible scanner is always an armed scanner.
    sessionId: Int = 0,
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val lifecycleOwner = LocalLifecycleOwner.current
    val haptics = rememberWalletHaptics()
    var cameraPermissionState by remember {
        mutableStateOf(
            when {
                useDeterministicPermission -> CameraPermissionState.CanRequest
                context.hasCameraPermission() -> CameraPermissionState.Granted
                else -> CameraPermissionState.Checking
            },
        )
    }
    var cameraError by remember { mutableStateOf<String?>(null) }
    var completedScan by remember(sessionId) { mutableStateOf(false) }
    var rejectionMessage by remember(sessionId) { mutableStateOf<String?>(null) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        cameraPermissionState = cameraPermissionResultState(
            granted = granted,
            canShowRationale = activity?.let {
                ActivityCompat.shouldShowRequestPermissionRationale(it, Manifest.permission.CAMERA)
            } ?: true,
        )
    }

    LaunchedEffect(Unit) {
        if (!useDeterministicPermission &&
            cameraPermissionState != CameraPermissionState.Granted
        ) {
            cameraPermissionState = CameraPermissionState.Requesting
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (!useDeterministicPermission && event == Lifecycle.Event.ON_RESUME) {
                if (context.hasCameraPermission()) {
                    cameraPermissionState = CameraPermissionState.Granted
                } else if (cameraPermissionState == CameraPermissionState.Granted) {
                    cameraPermissionState = CameraPermissionState.CanRequest
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun requestCameraPermission() {
        if (useDeterministicPermission) {
            cameraPermissionState = CameraPermissionState.Granted
        } else {
            cameraPermissionState = CameraPermissionState.Requesting
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    when (cameraPermissionState) {
        CameraPermissionState.Granted -> Unit
        CameraPermissionState.Checking,
        CameraPermissionState.Requesting -> CameraPermissionView(
            title = "Camera Access",
            message = "Waiting for permission to use the camera.",
            showsProgress = true,
            onClose = onClose,
        )
        CameraPermissionState.CanRequest -> CameraPermissionView(
            title = "Camera Access Needed",
            message = "Allow camera access to scan QR codes.",
            actionText = "Allow Camera",
            onAction = { requestCameraPermission() },
            onClose = onClose,
        )
        CameraPermissionState.NeedsSettings -> CameraPermissionView(
            title = "Camera Access Needed",
            message = "Camera access is turned off. Enable it in Settings to scan QR codes.",
            actionText = "Open Settings",
            onAction = {
                context.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                        data = Uri.fromParts("package", context.packageName, null)
                    },
                )
            },
            onClose = onClose,
        )
    }
    if (cameraPermissionState != CameraPermissionState.Granted) return

    cameraError?.let { message ->
        CameraPermissionView(
            title = "Camera Unavailable",
            message = message,
            actionText = "Try Again",
            onAction = { cameraError = null },
            onClose = onClose,
        )
        return
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        if (useDeterministicPermission) {
            // Replace only the hardware preview. Keep the production scanner
            // chrome and key shortcuts available to app UI journeys.
            Text("Camera Ready", color = Color.White, modifier = Modifier.align(Alignment.Center))
        } else CameraPreviewScanner(
            sessionId = sessionId,
            rejection = rejection,
            onCode = { decoded ->
                if (completedScan) return@CameraPreviewScanner
                completedScan = true
                haptics.perform(WalletHaptic.Success)
                onScanned(decoded)
            },
            onRejected = { message ->
                if (rejectionMessage != message) haptics.perform(WalletHaptic.Warning)
                rejectionMessage = message
            },
            onError = { error -> cameraError = error },
        )
        ScannerTopBar(
            onClose = onClose,
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter),
        )
        ScannerStatusOverlay(
            error = rejectionMessage,
            promptText = promptText,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 50.dp, start = 24.dp, end = 24.dp),
        )
    }
}

@Composable
private fun ScannerStatusOverlay(
    error: String?,
    promptText: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.widthIn(max = 360.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = promptText,
            color = Color.White,
            style = MaterialTheme.typography.bodySmall,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .background(
                    color = Color.Black.copy(alpha = 0.6f),
                    shape = RoundedCornerShape(20.dp),
                )
                .padding(16.dp),
        )
        error?.let {
            // The in-context component, positioned — not themed error text
            // floating on an unthemed camera surface, where the tonal container
            // is the only thing giving it a readable background. iOS's scanner
            // overlay makes the matching move to its own shared banner.
            // Caution, not Error: a code that isn't a Bitcoin address didn't
            // break anything. Point the camera somewhere else.
            InlineNotice(
                text = it,
                severity = NoticeSeverity.Caution,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun CameraPermissionView(
    title: String,
    message: String,
    actionText: String? = null,
    onAction: (() -> Unit)? = null,
    showsProgress: Boolean = false,
    onClose: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        ScannerTopBar(
            onClose = onClose,
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter),
        )

        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .widthIn(max = 440.dp)
                .fillMaxWidth()
                .padding(horizontal = 32.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(
                imageVector = Icons.Default.CameraAlt,
                contentDescription = null,
                modifier = Modifier.size(48.dp),
                tint = Color.White,
            )
            Text(
                text = title,
                color = Color.White,
                style = MaterialTheme.typography.headlineSmall,
                textAlign = TextAlign.Center,
            )
            Text(
                text = message,
                color = Color.White.copy(alpha = 0.75f),
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center,
            )
            if (showsProgress) {
                LoadingIndicator(
                    modifier = Modifier.size(28.dp),
                    color = Color.White,
                )
            }
            if (actionText != null && onAction != null) {
                PrimaryButton(
                    text = actionText,
                    onClick = onAction,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.White,
                        contentColor = Color.Black,
                        disabledContainerColor = Color.White.copy(alpha = 0.5f),
                        disabledContentColor = Color.Black.copy(alpha = 0.5f),
                    ),
                )
            }
        }
    }
}

@Composable
private fun ScannerTopBar(
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .statusBarsPadding()
            .heightIn(min = 56.dp)
            .padding(horizontal = 4.dp),
    ) {
        IconButton(
            onClick = onClose,
            modifier = Modifier.align(Alignment.CenterStart),
        ) {
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = "Close",
                tint = Color.White,
            )
        }
        Text(
            text = "Scan QR Code",
            color = Color.White,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.align(Alignment.Center),
        )
    }
}

internal sealed interface ScannerFrameOutcome {
    /** A code the wallet can use: the scan is over. */
    data class Completed(
        val sessionId: Int,
        val content: String,
    ) : ScannerFrameOutcome

    /** A code it cannot use. The camera keeps looking. */
    data class Rejected(
        val sessionId: Int,
        val message: String,
    ) : ScannerFrameOutcome
}

/**
 * Decides what one decoded frame means for an opening of the scanner. The
 * camera delivers the same code many times a second, so a code already
 * refused is reported once and then ignored until another one shows.
 */
internal class ScannerFrameProcessor {
    private var completedSessionId: Int? = null
    private var lastRejected: Pair<Int, String>? = null

    fun process(
        sessionId: Int,
        rawCode: String,
        rejection: (String) -> String?,
    ): ScannerFrameOutcome? {
        if (completedSessionId == sessionId) return null
        val trimmed = rawCode.trim()
        if (lastRejected == sessionId to trimmed) return null
        val message = rejection(trimmed)
        return if (message == null) {
            completedSessionId = sessionId
            ScannerFrameOutcome.Completed(sessionId = sessionId, content = trimmed)
        } else {
            lastRejected = sessionId to trimmed
            ScannerFrameOutcome.Rejected(sessionId = sessionId, message = message)
        }
    }
}

private class CameraBindingState {
    var boundProvider: ProcessCameraProvider? = null
    var imageAnalysis: ImageAnalysis? = null
    var analyzer: BarcodeAnalyzer? = null
    var isDisposed: Boolean = false
}

@Composable
private fun CameraPreviewScanner(
    sessionId: Int,
    rejection: (String) -> String?,
    onCode: (String) -> Unit,
    onRejected: (String) -> Unit,
    onError: (String) -> Unit,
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

    // Keep callbacks current across rapid close→reopen cycles during the
    // overlay's exit animation, when AndroidView(factory = ...) does not rerun.
    val currentOnCode by rememberUpdatedState(onCode)
    val currentOnRejected by rememberUpdatedState(onRejected)
    val currentOnError by rememberUpdatedState(onError)
    val currentRejection by rememberUpdatedState(rejection)

    val activeSessionRef = remember { AtomicInteger(sessionId) }
    SideEffect { activeSessionRef.set(sessionId) }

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
        modifier = Modifier.fillMaxSize(),
        factory = { viewContext ->
            val previewView = PreviewView(viewContext).apply {
                scaleType = PreviewView.ScaleType.FILL_CENTER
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
                                        sessionId = activeSessionRef.get(),
                                        rawCode = rawCode,
                                        rejection = currentRejection,
                                    )
                                ) {
                                    is ScannerFrameOutcome.Rejected -> {
                                        mainExecutor.execute {
                                            if (!bindingState.isDisposed &&
                                                activeSessionRef.get() == outcome.sessionId
                                            ) {
                                                currentOnRejected(outcome.message)
                                            }
                                        }
                                    }
                                    is ScannerFrameOutcome.Completed -> {
                                        mainExecutor.execute {
                                            if (!bindingState.isDisposed &&
                                                activeSessionRef.get() == outcome.sessionId
                                            ) {
                                                currentOnCode(outcome.content)
                                            }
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

private fun Context.hasCameraPermission(): Boolean =
    ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
