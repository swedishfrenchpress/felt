package com.swedishfrenchpress.felt.App

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import com.swedishfrenchpress.felt.Core.Bitcoin.BdkWalletEngine
import org.junit.Assert.assertEquals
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
    fun theAppAsksOnlyForTheNetworkTheCameraAndHaptics() {
        val manifest = xmlFile("src/main/AndroidManifest.xml", "app/src/main/AndroidManifest.xml")
        val permissions = manifest.documentElement.getElementsByTagName("uses-permission")
            .let { nodes -> (0 until nodes.length).map { nodes.item(it) as Element } }
            .map { it.getAttributeNS(androidNamespace, "name") }
        assertEquals(
            setOf(
                "android.permission.INTERNET",
                "android.permission.CAMERA",
                "android.permission.VIBRATE",
            ),
            permissions.toSet(),
        )
        // No background service of any kind: the card emulation one is gone.
        assertEquals(0, manifest.documentElement.getElementsByTagName("service").length)
    }

    @Test
    fun backupRulesExcludeSecureStoreAndWalletDatabase() {
        val backupRules = xmlFile("src/main/res/xml/backup_rules.xml", "app/src/main/res/xml/backup_rules.xml")
        val dataExtractionRules = xmlFile(
            "src/main/res/xml/data_extraction_rules.xml",
            "app/src/main/res/xml/data_extraction_rules.xml",
        )

        assertContainsExclusion(backupRules.documentElement, domain = "sharedpref", path = "secure_store.xml")
        assertContainsExclusion(backupRules.documentElement, domain = "file", path = "felt-wallet/")
        assertContainsExclusion(dataExtractionRules.documentElement, domain = "sharedpref", path = "secure_store.xml")
        assertContainsExclusion(dataExtractionRules.documentElement, domain = "file", path = "felt-wallet/")
        // The rules name the folder the wallet engine really writes to.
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
