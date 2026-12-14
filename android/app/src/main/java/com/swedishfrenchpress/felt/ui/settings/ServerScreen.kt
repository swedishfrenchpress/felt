package com.swedishfrenchpress.felt.ui.settings

import com.swedishfrenchpress.felt.ui.components.BarTitle
import com.swedishfrenchpress.felt.ui.components.BarBackButton
import com.swedishfrenchpress.felt.ui.components.TabTopBarHeight
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.UnfoldMore
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import kotlinx.coroutines.launch
import com.swedishfrenchpress.felt.Core.Bitcoin.ServerUrlPolicy
import com.swedishfrenchpress.felt.Core.SettingsManager
import com.swedishfrenchpress.felt.Core.WalletHaptic
import com.swedishfrenchpress.felt.Core.WalletManager
import com.swedishfrenchpress.felt.Core.rememberWalletHaptics
import com.swedishfrenchpress.felt.ui.components.FeltTextField
import com.swedishfrenchpress.felt.ui.components.GhostButton
import com.swedishfrenchpress.felt.ui.components.InlineNoticeHost
import com.swedishfrenchpress.felt.ui.components.NoticeSeverity
import com.swedishfrenchpress.felt.ui.components.PrimaryButton
import com.swedishfrenchpress.felt.ui.components.SettingsFooterText
import com.swedishfrenchpress.felt.ui.components.TextButtonContext
import com.swedishfrenchpress.felt.ui.components.ToolbarIcon
import com.swedishfrenchpress.felt.ui.testing.UiTestTags
import com.swedishfrenchpress.felt.ui.theme.FeltTheme
import com.swedishfrenchpress.felt.ui.theme.quietSpec

internal object ServerCopy {
    const val Explanation = "felt asks this server about your addresses. Use your own server for more privacy."
    const val Unreachable = "Couldn't connect to this server"
    const val HttpsRequired = "Public servers must use https://. Plain http:// is only allowed on your local network."
    const val LocalHttpNotice = "Using plain HTTP on your local network."
    const val Saved = "Saved"
}

/**
 * Settings, Server: the Esplora server the wallet asks about its addresses.
 * A custom URL is checked before it is saved, and "Use default" puts the
 * network's own server back. The network's public servers are offered by
 * name in a menu at the end of the field. The check's answer is said on the
 * line under the field: "Saved" in the quiet ink, with the success buzz, or
 * why it could not be saved, with the error buzz (iOS `ServerSettingsView`).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServerScreen(
    walletManager: WalletManager,
    settingsManager: SettingsManager,
    onClose: () -> Unit,
    contentPadding: PaddingValues = PaddingValues(),
) {
    val settings by settingsManager.state.collectAsState()
    val scope = rememberCoroutineScope()
    val keyboardController = LocalSoftwareKeyboardController.current
    var url by remember(settings.serverUrl) { mutableStateOf(settings.serverUrl) }
    var checking by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var saved by remember { mutableStateOf(false) }
    val haptics = rememberWalletHaptics()

    var publicServersOpen by remember { mutableStateOf(false) }
    var serverInfoOpen by remember { mutableStateOf(false) }
    val isUsingLocalHttp = ServerUrlPolicy.isLocalHttp(settings.serverUrl, settings.network)

    val trimmed = url.trim().trimEnd('/')
    val changed = trimmed.isNotEmpty() && trimmed != settings.serverUrl
    // Checks an address and saves it when a server answers there.
    val saveAddress: (String) -> Unit = saveAddress@{ address ->
        val wanted = address.trim().trimEnd('/')
        if (wanted.isEmpty() || wanted == settings.serverUrl || checking) return@saveAddress
        haptics.perform(WalletHaptic.Selection)
        keyboardController?.hide()
        checking = true
        error = null
        saved = false
        scope.launch {
            try {
                // The network's own address is its default, not a custom one.
                val custom = wanted.takeUnless { it == settings.network.defaultServerUrl }
                when (walletManager.updateServer(custom)) {
                    WalletManager.ServerUpdateResult.Saved -> {
                        haptics.perform(WalletHaptic.Success)
                        saved = true
                    }
                    WalletManager.ServerUpdateResult.RequiresHttps -> {
                        haptics.perform(WalletHaptic.Error)
                        error = ServerCopy.HttpsRequired
                    }
                    WalletManager.ServerUpdateResult.Unreachable -> {
                        haptics.perform(WalletHaptic.Error)
                        error = ServerCopy.Unreachable
                    }
                }
            } finally {
                checking = false
            }
        }
    }
    val save: () -> Unit = { saveAddress(url) }
    val publicServers = settings.network.publicServers

    Scaffold(
        modifier = Modifier
            .testTag(UiTestTags.ServerScreen)
            .padding(contentPadding)
            .consumeWindowInsets(contentPadding),
        topBar = {
            CenterAlignedTopAppBar(
                expandedHeight = TabTopBarHeight,
                title = { BarTitle("Server") },
                navigationIcon = {
                    BarBackButton(onClick = onClose)
                },
                actions = {
                    IconButton(
                        onClick = {
                            haptics.perform(WalletHaptic.Selection)
                            keyboardController?.hide()
                            serverInfoOpen = true
                        },
                        modifier = Modifier.testTag(UiTestTags.ServerInfoButton),
                    ) {
                        ToolbarIcon(
                            imageVector = Icons.AutoMirrored.Outlined.HelpOutline,
                            contentDescription = "About custom servers",
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState()),
        ) {
            FeltTextField(
                value = url,
                onValueChange = {
                    url = it
                    error = null
                    saved = false
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = FeltTheme.spacing.comfortable)
                    .padding(top = FeltTheme.spacing.snug)
                    .testTag(UiTestTags.ServerUrl),
                label = "Server address",
                placeholder = settings.network.defaultServerUrl,
                singleLine = true,
                enabled = !checking,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(onDone = { save() }),
                // The public servers, by name: choosing one fills the field
                // and saves it through the same check as typing it.
                trailingIcon = if (publicServers.isEmpty()) {
                    null
                } else {
                    {
                        Box {
                            IconButton(
                                onClick = { publicServersOpen = true },
                                enabled = !checking,
                                modifier = Modifier.testTag(UiTestTags.ServerPublicServers),
                            ) {
                                Icon(
                                    Icons.Outlined.UnfoldMore,
                                    contentDescription = "Public servers",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            DropdownMenu(
                                expanded = publicServersOpen,
                                onDismissRequest = { publicServersOpen = false },
                                shape = MaterialTheme.shapes.large,
                            ) {
                                publicServers.forEach { server ->
                                    val inUse = server.url == settings.serverUrl
                                    DropdownMenuItem(
                                        text = { Text(server.name) },
                                        modifier = Modifier.semantics { selected = inUse },
                                        onClick = {
                                            publicServersOpen = false
                                            url = server.url
                                            error = null
                                            saveAddress(server.url)
                                        },
                                        trailingIcon = if (inUse) {
                                            { Icon(Icons.Outlined.Check, contentDescription = null) }
                                        } else {
                                            null
                                        },
                                    )
                                }
                            }
                        }
                    }
                },
            )
            // The line the check's answer is said on is always there, so an
            // answer landing seconds after Save never moves Save.
            Box(modifier = Modifier.padding(horizontal = FeltTheme.spacing.comfortable)) {
                val noticeText = error ?: ServerCopy.LocalHttpNotice.takeIf { isUsingLocalHttp && !saved }
                val noticeSeverity = if (error != null) NoticeSeverity.Error else NoticeSeverity.Info
                InlineNoticeHost(
                    text = noticeText,
                    contentModifier = Modifier.padding(top = FeltTheme.spacing.snug),
                    severity = noticeSeverity,
                    reservesLine = true,
                )
                androidx.compose.animation.AnimatedVisibility(
                    visible = saved && error == null,
                    enter = fadeIn(quietSpec()),
                    exit = fadeOut(quietSpec()),
                ) {
                    ServerSavedLine()
                }
            }
            SettingsFooterText(ServerCopy.Explanation)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = FeltTheme.spacing.comfortable)
                    .padding(top = FeltTheme.spacing.snug),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(FeltTheme.spacing.micro),
            ) {
                PrimaryButton(
                    text = "Save",
                    onClick = save,
                    enabled = changed,
                    loading = checking,
                    modifier = Modifier.testTag(UiTestTags.ServerSave),
                )
                GhostButton(
                    context = TextButtonContext.Screen,
                    text = "Use default",
                    onClick = {
                        if (checking) return@GhostButton
                        haptics.perform(WalletHaptic.Selection)
                        keyboardController?.hide()
                        checking = true
                        error = null
                        saved = false
                        scope.launch {
                            try {
                                if (walletManager.setServer(null)) {
                                    haptics.perform(WalletHaptic.Success)
                                    saved = true
                                }
                            } finally {
                                checking = false
                            }
                        }
                    },
                    enabled = !settings.usesDefaultServer && !checking,
                    modifier = Modifier.testTag(UiTestTags.ServerUseDefault),
                )
            }
        }
    }

    if (serverInfoOpen) {
        ServerInfoSheet(onDismiss = { serverInfoOpen = false })
    }
}

/**
 * "Saved", on the line under the server's field: the quiet ink and no
 * glyph, as the words carry it. Said aloud when it appears.
 */
@Composable
internal fun ServerSavedLine(modifier: Modifier = Modifier) {
    Text(
        text = ServerCopy.Saved,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier
            .padding(top = FeltTheme.spacing.snug)
            .testTag(UiTestTags.ServerSaved)
            .semantics { liveRegion = LiveRegionMode.Polite },
    )
}
