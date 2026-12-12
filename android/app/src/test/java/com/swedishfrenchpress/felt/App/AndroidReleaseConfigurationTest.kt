package com.swedishfrenchpress.felt.App

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import com.swedishfrenchpress.felt.Core.Bitcoin.BdkWalletEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

class AndroidReleaseConfigurationTest {
    private val androidNamespace = "http://schemas.android.com/apk/res/android"

    @Test
    fun manifestDisablesBackup() {
        val manifest = xmlFile("src/main/AndroidManifest.xml", "app/src/main/AndroidManifest.xml")
        val application = manifest.documentElement
            .getElementsByTagName("application")
            .item(0) as Element

        assertEquals("false", application.getAttributeNS(androidNamespace, "allowBackup"))
        assertEquals("@xml/data_extraction_rules", application.getAttributeNS(androidNamespace, "dataExtractionRules"))
        assertEquals("@xml/backup_rules", application.getAttributeNS(androidNamespace, "fullBackupContent"))
        val cleartextTraffic = application.getAttributeNS(androidNamespace, "usesCleartextTraffic")
        assertTrue(cleartextTraffic.isBlank() || cleartextTraffic == "false")

        val mainActivity = mainActivity(application)
        val backInvokedAtApp = application.getAttributeNS(androidNamespace, "enableOnBackInvokedCallback")
        val backInvokedAtActivity = mainActivity.getAttributeNS(androidNamespace, "enableOnBackInvokedCallback")
        assertTrue(backInvokedAtApp == "true" || backInvokedAtActivity == "true")
    }

    /**
     * Regtest's default server is plain http on the computer the emulator
     * runs on, and every build can choose Regtest. Nothing is opened for it:
     * the wallet engine's Esplora client is native code, which Android's
     * cleartext policy does not govern, so a release build reaches that
     * server with the policy still closed to every host.
     */
    @Test
    fun aReleaseBuildOpensCleartextToNoHost() {
        val manifest = xmlFile("src/main/AndroidManifest.xml", "app/src/main/AndroidManifest.xml")
        val application = manifest.documentElement.getElementsByTagName("application").item(0) as Element
        val cleartextTraffic = application.getAttributeNS(androidNamespace, "usesCleartextTraffic")
        assertTrue(cleartextTraffic.isBlank() || cleartextTraffic == "false")
        assertEquals("", application.getAttributeNS(androidNamespace, "networkSecurityConfig"))

        // The only exceptions are the debug build's, and only for this machine.
        val main = sourceFile("src/main/AndroidManifest.xml", "app/src/main/AndroidManifest.xml").parentFile!!
        assertFalse(File(main.parentFile, "release/AndroidManifest.xml").exists())
        val debugHosts = xmlFile(
            "src/debug/res/xml/debug_network_security_config.xml",
            "app/src/debug/res/xml/debug_network_security_config.xml",
        ).documentElement.getElementsByTagName("domain")
            .let { nodes -> (0 until nodes.length).map { nodes.item(it).textContent.trim() } }
        assertEquals(setOf("10.0.2.2", "127.0.0.1", "localhost"), debugHosts.toSet())
    }

    /** The network choice is in every build; launching into a known state is not. */
    @Test
    fun launchingIntoAKnownStateIsWiredToDebugBuildsOnly() {
        val activity = sourceFile(
            "src/main/java/com/swedishfrenchpress/felt/App/MainActivity.kt",
            "app/src/main/java/com/swedishfrenchpress/felt/App/MainActivity.kt",
        ).readText()
        assertTrue(activity.contains("if (BuildConfig.DEBUG) application.handleDebugLaunch("))

        val container = sourceFile(
            "src/main/java/com/swedishfrenchpress/felt/App/AppContainer.kt",
            "app/src/main/java/com/swedishfrenchpress/felt/App/AppContainer.kt",
        ).readText()
        assertTrue(container.contains("allowsDebugLaunch = BuildConfig.DEBUG"))
        assertFalse(container.contains("allowsNetworkChoice"))
    }

    @Test
    fun theAppAnswersBitcoinLinksAndNothingElse() {
        val manifest = xmlFile("src/main/AndroidManifest.xml", "app/src/main/AndroidManifest.xml")
        val application = manifest.documentElement.getElementsByTagName("application").item(0) as Element
        val schemes = mainActivity(application).getElementsByTagName("data")
            .let { nodes -> (0 until nodes.length).map { nodes.item(it) as Element } }
            .map { it.getAttributeNS(androidNamespace, "scheme") }
        assertEquals(listOf("bitcoin"), schemes)
    }

    @Test
    fun theAppAsksOnlyForTheNetworkCameraHapticsInAppUpdatesAndVaultNotifications() {
        val manifest = xmlFile("src/main/AndroidManifest.xml", "app/src/main/AndroidManifest.xml")
        val permissions = manifest.documentElement.getElementsByTagName("uses-permission")
            .let { nodes -> (0 until nodes.length).map { nodes.item(it) as Element } }
            .map { it.getAttributeNS(androidNamespace, "name") }
        assertEquals(
            setOf(
                "android.permission.INTERNET",
                "android.permission.CAMERA",
                "android.permission.VIBRATE",
                "android.permission.REQUEST_INSTALL_PACKAGES",
                // Says when a vault move left in the background lands.
                "android.permission.POST_NOTIFICATIONS",
            ),
            permissions.toSet(),
        )
        // No background service of any kind: the card emulation one is gone.
        assertEquals(0, manifest.documentElement.getElementsByTagName("service").length)

        // FileProvider for in-app APK installs must stay private and grant URI permissions only.
        val providers = manifest.documentElement.getElementsByTagName("provider")
            .let { nodes -> (0 until nodes.length).map { nodes.item(it) as Element } }
        val fileProvider = providers.single {
            it.getAttributeNS(androidNamespace, "name") == "androidx.core.content.FileProvider"
        }
        assertEquals("false", fileProvider.getAttributeNS(androidNamespace, "exported"))
        assertEquals("true", fileProvider.getAttributeNS(androidNamespace, "grantUriPermissions"))
        assertEquals("\${applicationId}.fileprovider", fileProvider.getAttributeNS(androidNamespace, "authorities"))
    }

    @Test
    fun backupRulesExcludeAllAppDataFromCloudBackupAndDeviceTransfer() {
        val backupRules = xmlFile("src/main/res/xml/backup_rules.xml", "app/src/main/res/xml/backup_rules.xml")
        val dataExtractionRules = xmlFile(
            "src/main/res/xml/data_extraction_rules.xml",
            "app/src/main/res/xml/data_extraction_rules.xml",
        )
        val cloudBackup = dataExtractionRules.documentElement
            .getElementsByTagName("cloud-backup")
            .item(0) as Element
        val deviceTransfer = dataExtractionRules.documentElement
            .getElementsByTagName("device-transfer")
            .item(0) as Element

        val allDomains = listOf("root", "file", "database", "sharedpref", "external")
        for (domain in allDomains) {
            assertContainsExclusion(backupRules.documentElement, domain = domain, path = ".")
            assertContainsExclusion(cloudBackup, domain = domain, path = ".")
            assertContainsExclusion(deviceTransfer, domain = domain, path = ".")
        }
        // The wallet engine still writes inside filesDir, covered by domain="file" path=".".
        assertEquals("felt-wallet", BdkWalletEngine.DIRECTORY_NAME)
    }

    @Test
    fun appLockUsesSecureWindowFlag() {
        val source = sourceFile(
            "src/main/java/com/swedishfrenchpress/felt/ui/security/AppLockGate.kt",
            "app/src/main/java/com/swedishfrenchpress/felt/ui/security/AppLockGate.kt",
        ).readText()

        assertTrue(source.contains("WindowManager.LayoutParams.FLAG_SECURE"))
        assertTrue(source.contains("fun SecureWindowEffect"))
    }

    private fun mainActivity(application: Element): Element =
        application.getElementsByTagName("activity")
            .let { nodes -> (0 until nodes.length).map { nodes.item(it) as Element } }
            .first { it.getAttributeNS(androidNamespace, "name") == ".App.MainActivity" }

    private fun assertContainsExclusion(root: Element, domain: String, path: String) {
        val excludes = root.getElementsByTagName("exclude")
        val found = (0 until excludes.length)
            .map { excludes.item(it) as Element }
            .any { it.getAttribute("domain") == domain && it.getAttribute("path") == path }
        assertTrue("Expected exclusion for $domain:$path", found)
    }

    private fun xmlFile(vararg candidates: String) =
        DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder()
            .parse(sourceFile(*candidates))

    private fun sourceFile(vararg candidates: String): File {
        val roots = generateSequence(File("").absoluteFile) { it.parentFile }
        return roots
            .flatMap { root -> candidates.asSequence().map { File(root, it) } }
            .firstOrNull { it.exists() }
            ?: error("Missing test fixture: ${candidates.joinToString()}")
    }
}
