package com.swedishfrenchpress.felt.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.swedishfrenchpress.felt.R
import com.swedishfrenchpress.felt.ui.components.BarBackButton
import com.swedishfrenchpress.felt.ui.components.BarTitle
import com.swedishfrenchpress.felt.ui.components.NavRow
import com.swedishfrenchpress.felt.ui.components.SectionHeader
import com.swedishfrenchpress.felt.ui.components.TabTopBarHeight
import com.swedishfrenchpress.felt.ui.theme.FeltTheme

private data class LicenseEntry(
    val id: String,
    val title: String,
    val subtitle: String,
    val text: String,
)

/**
 * Settings, Licenses: felt's own code license, its brand and trademark notice,
 * and the open-source attributions required by its dependencies and bundled
 * fonts.
 *
 * The SIL Open Font License requires the copyright notice and licence text to
 * travel with the font, so bundling Geist obliges the app to surface this. The
 * full texts are read from `res/raw` rather than `assets` so they are
 * R-referenced and cannot be dropped by resource shrinking without the build
 * failing first.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LicensesScreen(
    onClose: () -> Unit,
    contentPadding: PaddingValues = PaddingValues(),
) {
    val context = LocalContext.current
    val apache2 = remember {
        context.resources.openRawResource(R.raw.apache_2)
            .bufferedReader()
            .use { it.readText() }
    }
    val oflGeist = remember {
        context.resources.openRawResource(R.raw.ofl_geist)
            .bufferedReader()
            .use { it.readText() }
    }
    val feltEntries = remember(apache2) {
        listOf(
            LicenseEntry(
                id = "apache-2",
                title = "Apache License 2.0",
                subtitle = "Source code license",
                text = apache2,
            ),
            LicenseEntry(
                id = "trademarks",
                title = "Trademarks & Brand",
                subtitle = "All rights reserved",
                text = TrademarksNoticeText,
            ),
        )
    }
    val thirdPartyEntries = remember(oflGeist) {
        listOf(
            LicenseEntry(
                id = "bdk",
                title = "Bitcoin Dev Kit",
                subtitle = "MIT or Apache License 2.0",
                text = "Bitcoin Dev Kit (bdk-android)\n" +
                    "https://github.com/bitcoindevkit/bdk-ffi\n\n" +
                    "Dual-licensed under the MIT License and the Apache License, Version 2.0.",
            ),
            LicenseEntry(
                id = "shrincsnet-bdk",
                title = "SHRINCSnet's Bitcoin Dev Kit",
                subtitle = "MIT or Apache License 2.0",
                text = "SHRINCSnet's fork of Bitcoin Dev Kit's wallet (bdk_wallet, with bdk_shrincs and bdk_p521), " +
                    "which keeps count of and makes the wallet's SHRINCS signatures on SHRINCSnet.\n" +
                    "https://github.com/shrincsnet/bdk-dev\n\n" +
                    "Dual-licensed under the MIT License and the Apache License, Version 2.0.\n\n" +
                    "It is built with SHRINCSnet's fork of rust-miniscript " +
                    "(https://github.com/shrincsnet/rust-miniscript-dev), which is dedicated to the public " +
                    "domain under CC0 1.0.\n\n" +
                    "On Android it is reached through the jni crate (https://github.com/jni-rs/jni-rs), " +
                    "dual-licensed under the MIT License and the Apache License, Version 2.0.\n\n" +
                    "felt is independent of SHRINCSnet and of the SHRINCS proposal's authors, and is not " +
                    "endorsed, reviewed or approved by them.",
            ),
            LicenseEntry(
                id = "cashu-me",
                title = "Cashu Me",
                subtitle = "MIT License",
                text = "Portions of the user interface are derived from Cashu Me " +
                    "(https://github.com/cashubtc/wallet).\n\n" +
                    "MIT License\n\n" +
                    "Copyright (c) 2026 cashubtc\n\n" +
                    MitLicenseBody,
            ),
            LicenseEntry(
                id = "secp256k1-kmp",
                title = "ACINQ secp256k1-kmp",
                subtitle = "Apache License 2.0",
                text = "ACINQ secp256k1-kmp\n" +
                    "https://github.com/ACINQ/secp256k1-kmp\n\n" +
                    "Licensed under the Apache License, Version 2.0. " +
                    "Wraps bitcoin-core/secp256k1 (Copyright (c) 2013 Pieter Wuille, MIT License).",
            ),
            LicenseEntry(
                id = "ittybitty-wrap",
                title = "ittybitty/wrap",
                subtitle = "MIT License",
                text = "Onboarding ribbon shader adapted from ittybitty/wrap by Blake " +
                    "(https://ittybitty.dev/shaders/wrap).\n\n" +
                    "MIT License\n\n" +
                    "Copyright (c) 2026 Blake\n\n" +
                    MitLicenseBody,
            ),
            LicenseEntry(
                id = "geist",
                title = "Geist",
                subtitle = "SIL Open Font License 1.1",
                text = "Geist and Geist Mono set every surface of this wallet. " +
                    "Copyright © 2023 Vercel, Inc.\n\n" +
                    oflGeist,
            ),
        )
    }

    var selected by remember { mutableStateOf<LicenseEntry?>(null) }

    BackHandler(enabled = selected != null) {
        selected = null
    }

    val active = selected
    Scaffold(
        modifier = Modifier
            .padding(contentPadding)
            .consumeWindowInsets(contentPadding),
        topBar = {
            CenterAlignedTopAppBar(
                expandedHeight = TabTopBarHeight,
                title = { BarTitle(active?.title ?: "Licenses") },
                navigationIcon = {
                    BarBackButton(
                        onClick = {
                            if (active != null) {
                                selected = null
                            } else {
                                onClose()
                            }
                        },
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
    ) { innerPadding ->
        if (active != null) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = FeltTheme.spacing.comfortable),
            ) {
                SelectionContainer {
                    Text(
                        text = active.text,
                        // The licence is a legal text, not prose the reader is being
                        // invited into: set it small, quiet, and monospaced so it is
                        // legible and unmistakably not app copy.
                        style = FeltTheme.type.monoCaption,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = FeltTheme.spacing.comfortable),
                    )
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .verticalScroll(rememberScrollState()),
            ) {
                SectionHeader(
                    text = "felt",
                    contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 9.dp),
                )
                Column(
                    modifier = Modifier.padding(
                        start = 20.dp,
                        end = 20.dp,
                        bottom = FeltTheme.spacing.default,
                    ),
                ) {
                    Text(
                        text = "Copyright 2026 swedishfrenchpress. felt's source code is licensed under the Apache License, Version 2.0.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(Modifier.height(FeltTheme.spacing.snug))
                    Text(
                        text = "The felt and felt wallet names, logos, app icons, and related brand assets are trademarks and copyrighted works with all rights reserved, and are not covered by the Apache License 2.0. Forks and redistributions must use a distinct name and icon.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                feltEntries.forEach { entry ->
                    NavRow(
                        title = entry.title,
                        subtitle = entry.subtitle,
                        onClick = { selected = entry },
                    )
                }

                SectionHeader(
                    text = "Open Source",
                    contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 9.dp),
                )
                thirdPartyEntries.forEach { entry ->
                    NavRow(
                        title = entry.title,
                        subtitle = entry.subtitle,
                        onClick = { selected = entry },
                    )
                }
                Spacer(Modifier.height(FeltTheme.spacing.section))
            }
        }
    }
}

private const val TrademarksNoticeText =
    "Copyright 2026 swedishfrenchpress. All rights reserved.\n\n" +
        "felt's source code is licensed under the Apache License, Version 2.0. felt's brand is not.\n\n" +
        "Section 6 of the Apache License 2.0 explicitly excludes any grant of trademark, trade name, or product name rights. In addition, the felt and felt wallet names, the Squared f app icon, all alternate app icons, logos, wordmarks, website brand assets, the feltwallet.com domain, and the com.swedishfrenchpress.felt application identifier are excluded from the Apache License 2.0 and remain all rights reserved.\n\n" +
        "Forks and redistributions\n\n" +
        "You are free to fork, modify, and redistribute felt's source code under the Apache License 2.0, provided that you use your own brand. You must choose a distinct name (not felt, felt wallet, or anything confusingly similar), replace all felt app icons and logos with your own artwork, change the application identifier and domain references, and retain the LICENSE and NOTICE files.\n\n" +
        "Nominative use\n\n" +
        "You may truthfully refer to felt in plain text to describe the origin of your code or discuss the project, such as \"based on the open-source code of felt\", as long as you do not imply affiliation, sponsorship, or endorsement."

private const val MitLicenseBody =
    "Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated documentation files (the \"Software\"), to deal in the Software without restriction, including without limitation the rights to use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the Software, and to permit persons to whom the Software is furnished to do so, subject to the following conditions:\n\n" +
        "The above copyright notice and this permission notice shall be included in all copies or substantial portions of the Software.\n\n" +
        "THE SOFTWARE IS PROVIDED \"AS IS\", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE."
