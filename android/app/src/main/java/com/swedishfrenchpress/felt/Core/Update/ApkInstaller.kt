package com.swedishfrenchpress.felt.Core.Update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import java.io.File
import java.security.MessageDigest

/** Outcome of checking a downloaded APK before handing it to Android's installer. */
sealed interface ApkVerificationResult {
    data object Valid : ApkVerificationResult
    data class Invalid(val message: String) : ApkVerificationResult
}

/** Platform boundary for verifying and launching an APK installation. */
interface ApkInstaller {
    fun canRequestPackageInstalls(): Boolean
    fun openInstallPermissionSettings(): Boolean
    fun verifyApkForUpdate(apkFile: File, expectedVersionCode: Int): ApkVerificationResult
    fun launchInstall(apkFile: File): Boolean
}

/**
 * Android implementation backed by [PackageManager] and [FileProvider].
 *
 * Verifies package ID, version code, and signing certificate match against the
 * currently installed build before opening the system package installer.
 */
class AndroidApkInstaller(
    context: Context,
) : ApkInstaller {
    private val appContext = context.applicationContext

    override fun canRequestPackageInstalls(): Boolean =
        appContext.packageManager.canRequestPackageInstalls()

    override fun openInstallPermissionSettings(): Boolean {
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${appContext.packageName}"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            appContext.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    override fun verifyApkForUpdate(
        apkFile: File,
        expectedVersionCode: Int,
    ): ApkVerificationResult {
        if (!apkFile.isFile) {
            return ApkVerificationResult.Invalid("The downloaded update file could not be read.")
        }
        val pm = appContext.packageManager
        val archiveInfo = readArchivePackageInfo(pm, apkFile.absolutePath)
            ?: return ApkVerificationResult.Invalid("The downloaded file isn't a valid Android package.")
        if (archiveInfo.packageName != appContext.packageName) {
            return ApkVerificationResult.Invalid("This update package doesn't match felt.")
        }
        val installedInfo = readInstalledPackageInfo(pm, appContext.packageName)
            ?: return ApkVerificationResult.Invalid("Couldn't verify the installed app.")
        val archiveVersionCode = PackageInfoCompat.getLongVersionCode(archiveInfo)
        val installedVersionCode = PackageInfoCompat.getLongVersionCode(installedInfo)
        if (archiveVersionCode < expectedVersionCode.toLong() || archiveVersionCode <= installedVersionCode) {
            return ApkVerificationResult.Invalid("The downloaded update isn't newer than this version.")
        }
        val archiveSigners = signingCertificateDigests(archiveInfo)
        val installedSigners = signingCertificateDigests(installedInfo)
        if (archiveSigners.isEmpty() || installedSigners.isEmpty() || archiveSigners != installedSigners) {
            return ApkVerificationResult.Invalid("This update isn't signed by the same key as felt.")
        }
        return ApkVerificationResult.Valid
    }

    override fun launchInstall(apkFile: File): Boolean {
        return runCatching {
            val uri = FileProvider.getUriForFile(
                appContext,
                "${appContext.packageName}.fileprovider",
                apkFile,
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, APK_MIME_TYPE)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            appContext.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    @Suppress("DEPRECATION")
    private fun readArchivePackageInfo(pm: PackageManager, path: String): PackageInfo? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageArchiveInfo(
                path,
                PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()),
            )
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pm.getPackageArchiveInfo(path, PackageManager.GET_SIGNING_CERTIFICATES)
        } else {
            pm.getPackageArchiveInfo(path, PackageManager.GET_SIGNATURES)
        }
    }

    @Suppress("DEPRECATION")
    private fun readInstalledPackageInfo(pm: PackageManager, packageName: String): PackageInfo? {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(
                    packageName,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()),
                )
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            } else {
                pm.getPackageInfo(packageName, PackageManager.GET_SIGNATURES)
            }
        }.getOrNull()
    }

    @Suppress("DEPRECATION")
    private fun signingCertificateDigests(info: PackageInfo): Set<String> {
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = info.signingInfo ?: return emptySet()
            if (signingInfo.hasMultipleSigners()) {
                signingInfo.apkContentsSigners
            } else {
                signingInfo.signingCertificateHistory
            }
        } else {
            info.signatures
        } ?: return emptySet()

        return signatures.mapTo(LinkedHashSet()) { sig ->
            MessageDigest.getInstance("SHA-256").digest(sig.toByteArray()).toHexString()
        }
    }

    private companion object {
        const val APK_MIME_TYPE = "application/vnd.android.package-archive"
    }
}
