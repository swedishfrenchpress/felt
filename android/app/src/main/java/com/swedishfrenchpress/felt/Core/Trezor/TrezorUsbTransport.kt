package com.swedishfrenchpress.felt.Core.Trezor

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * USB Vendor/Product IDs for Trezor hardware wallets (`trezorlib/models.py`).
 */
object TrezorUsbIds {
    /** Trezor Core devices: Model T (T2T1), Safe 3 (T2B1/T3B1), Safe 5 (T3T1), Safe 7 (T3W1). */
    const val CORE_VENDOR_ID = 0x1209
    const val CORE_PRODUCT_ID = 0x53C1
    const val CORE_BOOTLOADER_PRODUCT_ID = 0x53C0

    /** Trezor Model One (T1B1). */
    const val LEGACY_VENDOR_ID = 0x534C
    const val LEGACY_PRODUCT_ID = 0x0001

    fun isTrezor(vendorId: Int, productId: Int): Boolean =
        (vendorId == CORE_VENDOR_ID && (productId == CORE_PRODUCT_ID || productId == CORE_BOOTLOADER_PRODUCT_ID)) ||
            (vendorId == LEGACY_VENDOR_ID && productId == LEGACY_PRODUCT_ID)

    fun isBootloader(vendorId: Int, productId: Int): Boolean =
        vendorId == CORE_VENDOR_ID && productId == CORE_BOOTLOADER_PRODUCT_ID
}

/**
 * Android USB Host connector for Trezor Safe 3, Model T, Safe 5, and Model One.
 *
 * Waits reactively when no Trezor is attached yet, requests Android USB
 * permission if needed, claims interface 0 (WebUSB vendor-specific on Trezor
 * Core, HID on Model One), and opens a 64-byte packet channel.
 */
class AndroidTrezorUsbConnector(
    context: Context,
) : TrezorUsbConnector {
    private val appContext = context.applicationContext
    private val permissionAction = "${appContext.packageName}.TREZOR_USB_PERMISSION"

    override suspend fun connect(onStep: (TrezorPromptStep) -> Unit): TrezorPacketChannel {
        val usbManager = appContext.getSystemService(Context.USB_SERVICE) as? UsbManager
            ?: throw TrezorError.Transport("This phone does not support USB accessories.")

        val device = findAttachedTrezor(usbManager) ?: run {
            onStep(TrezorPromptStep.WaitingForDevice)
            waitForAttach(usbManager)
        }

        if (TrezorUsbIds.isBootloader(device.vendorId, device.productId)) {
            throw TrezorError.BootloaderMode
        }

        if (!usbManager.hasPermission(device)) {
            onStep(TrezorPromptStep.WaitingForPermission)
            requestPermission(usbManager, device)
        }

        onStep(TrezorPromptStep.Connecting)
        return openChannel(usbManager, device)
    }

    private fun findAttachedTrezor(usbManager: UsbManager): UsbDevice? =
        usbManager.deviceList.values.firstOrNull { TrezorUsbIds.isTrezor(it.vendorId, it.productId) }

    private suspend fun waitForAttach(usbManager: UsbManager): UsbDevice =
        suspendCancellableCoroutine { continuation ->
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    if (intent.action != UsbManager.ACTION_USB_DEVICE_ATTACHED) return
                    val attached = IntentCompat.getParcelableExtra(
                        intent,
                        UsbManager.EXTRA_DEVICE,
                        UsbDevice::class.java,
                    ) ?: findAttachedTrezor(usbManager)
                    if (attached != null && TrezorUsbIds.isTrezor(attached.vendorId, attached.productId)) {
                        runCatching { appContext.unregisterReceiver(this) }
                        if (continuation.isActive) continuation.resume(attached)
                    }
                }
            }
            ContextCompat.registerReceiver(
                appContext,
                receiver,
                IntentFilter(UsbManager.ACTION_USB_DEVICE_ATTACHED),
                ContextCompat.RECEIVER_EXPORTED,
            )
            // Re-check immediately in case the cable landed while registering.
            val alreadyHere = findAttachedTrezor(usbManager)
            if (alreadyHere != null) {
                runCatching { appContext.unregisterReceiver(receiver) }
                if (continuation.isActive) continuation.resume(alreadyHere)
                return@suspendCancellableCoroutine
            }
            continuation.invokeOnCancellation {
                runCatching { appContext.unregisterReceiver(receiver) }
            }
        }

    private suspend fun requestPermission(usbManager: UsbManager, device: UsbDevice) {
        suspendCancellableCoroutine { continuation ->
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    if (intent.action != permissionAction) return
                    val target = IntentCompat.getParcelableExtra(
                        intent,
                        UsbManager.EXTRA_DEVICE,
                        UsbDevice::class.java,
                    )
                    if (target != null && target.deviceId != device.deviceId) return
                    runCatching { appContext.unregisterReceiver(this) }
                    val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    if (!continuation.isActive) return
                    if (granted) {
                        continuation.resume(Unit)
                    } else {
                        continuation.resumeWithException(TrezorError.PermissionDenied)
                    }
                }
            }
            ContextCompat.registerReceiver(
                appContext,
                receiver,
                IntentFilter(permissionAction),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            }
            // Explicit package required on Android 14+ for mutable PendingIntents.
            val intent = Intent(permissionAction).setPackage(appContext.packageName)
            val pendingIntent = PendingIntent.getBroadcast(appContext, device.deviceId, intent, flags)
            usbManager.requestPermission(device, pendingIntent)
            continuation.invokeOnCancellation {
                runCatching { appContext.unregisterReceiver(receiver) }
            }
        }
    }

    private fun openChannel(usbManager: UsbManager, device: UsbDevice): TrezorPacketChannel {
        val usbInterface = findWireInterface(device)
            ?: throw TrezorError.Transport("Could not find the Trezor USB interface.")
        var endpointIn: UsbEndpoint? = null
        var endpointOut: UsbEndpoint? = null
        for (i in 0 until usbInterface.endpointCount) {
            val ep = usbInterface.getEndpoint(i)
            when (ep.direction) {
                UsbConstants.USB_DIR_IN -> if (endpointIn == null) endpointIn = ep
                UsbConstants.USB_DIR_OUT -> if (endpointOut == null) endpointOut = ep
            }
        }
        if (endpointIn == null || endpointOut == null) {
            throw TrezorError.Transport("Could not find the Trezor USB endpoints.")
        }
        val connection = usbManager.openDevice(device)
            ?: throw TrezorError.Transport("Could not open a USB connection to your Trezor.")
        if (!connection.claimInterface(usbInterface, true)) {
            connection.close()
            throw TrezorError.Transport("Your Trezor is busy in another app. Close it and try again.")
        }
        val channel = AndroidUsbPacketChannel(
            appContext = appContext,
            deviceId = device.deviceId,
            connection = connection,
            usbInterface = usbInterface,
            endpointIn = endpointIn,
            endpointOut = endpointOut,
        )
        return channel
    }

    /**
     * Trezor Core (Safe 3, Model T, Safe 5) exposes its wire protocol on
     * interface 0 with class `USB_CLASS_VENDOR_SPEC` (WebUSB). Model One uses
     * HID on interface 0.
     */
    private fun findWireInterface(device: UsbDevice): UsbInterface? {
        for (i in 0 until device.interfaceCount) {
            val candidate = device.getInterface(i)
            if (candidate.interfaceClass == UsbConstants.USB_CLASS_VENDOR_SPEC && candidate.endpointCount >= 2) {
                return candidate
            }
        }
        return if (device.interfaceCount > 0) device.getInterface(0) else null
    }

    private class AndroidUsbPacketChannel(
        private val appContext: Context,
        private val deviceId: Int,
        private val connection: UsbDeviceConnection,
        private val usbInterface: UsbInterface,
        private val endpointIn: UsbEndpoint,
        private val endpointOut: UsbEndpoint,
    ) : TrezorPacketChannel {
        @Volatile
        private var closed = false

        @Volatile
        private var detached = false

        private val detachReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action != UsbManager.ACTION_USB_DEVICE_DETACHED) return
                val removed = IntentCompat.getParcelableExtra(
                    intent,
                    UsbManager.EXTRA_DEVICE,
                    UsbDevice::class.java,
                )
                if (removed == null || removed.deviceId == deviceId) {
                    detached = true
                }
            }
        }

        init {
            ContextCompat.registerReceiver(
                appContext,
                detachReceiver,
                IntentFilter(UsbManager.ACTION_USB_DEVICE_DETACHED),
                ContextCompat.RECEIVER_EXPORTED,
            )
        }

        override fun writePacket(packet: ByteArray) {
            require(packet.size == TrezorCodecV1.PACKET_SIZE)
            while (true) {
                if (Thread.currentThread().isInterrupted) throw InterruptedException()
                if (detached || closed) throw TrezorError.Transport("Your Trezor was disconnected.")
                val transferred = connection.bulkTransfer(endpointOut, packet, packet.size, CHUNK_TIMEOUT_MS)
                when {
                    transferred == packet.size -> return
                    transferred == 0 -> continue
                    transferred < 0 -> {
                        if (detached || closed) throw TrezorError.Transport("Your Trezor was disconnected.")
                        // Android returns -1 on timeout as well as disconnect; retry while attached.
                        continue
                    }
                    else -> throw TrezorError.Transport(
                        "USB write failed ($transferred of ${packet.size} bytes).",
                    )
                }
            }
        }

        override fun readPacket(): ByteArray = read(deadlineNanos = null)!!

        override fun readPacketOrNull(timeoutMillis: Int): ByteArray? =
            read(deadlineNanos = System.nanoTime() + timeoutMillis * 1_000_000L)

        /** Reads one packet; with a deadline, gives up at it and returns null. */
        private fun read(deadlineNanos: Long?): ByteArray? {
            val buffer = ByteArray(TrezorCodecV1.PACKET_SIZE)
            while (true) {
                if (Thread.currentThread().isInterrupted) throw InterruptedException()
                if (detached || closed) throw TrezorError.Transport("Your Trezor was disconnected.")
                var wait = CHUNK_TIMEOUT_MS
                if (deadlineNanos != null) {
                    val left = (deadlineNanos - System.nanoTime()) / 1_000_000L
                    if (left <= 0) return null
                    // Never 0: Android reads that as no timeout at all.
                    wait = left.coerceIn(1L, CHUNK_TIMEOUT_MS.toLong()).toInt()
                }
                val transferred = connection.bulkTransfer(endpointIn, buffer, buffer.size, wait)
                when {
                    transferred == buffer.size -> return buffer
                    transferred <= 0 -> {
                        if (detached || closed) throw TrezorError.Transport("Your Trezor was disconnected.")
                        // Waiting for user PIN / button confirmation on Trezor times out each 300 ms chunk.
                        continue
                    }
                    else -> throw TrezorError.Transport(
                        "Unexpected USB packet size ($transferred bytes).",
                    )
                }
            }
        }

        override fun close() {
            closed = true
            runCatching { appContext.unregisterReceiver(detachReceiver) }
            runCatching { connection.releaseInterface(usbInterface) }
            runCatching { connection.close() }
        }

        companion object {
            private const val CHUNK_TIMEOUT_MS = 300
        }
    }
}
