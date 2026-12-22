package xyz.frentzel.caret.feature.settings

import xyz.frentzel.caret.BuildConfig
import xyz.frentzel.caret.ui.design.GroupedSection
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import xyz.frentzel.caret.R
import xyz.frentzel.caret.ui.design.ScreenScaffold
import xyz.frentzel.caret.ui.design.LocalReadableInset
import androidx.compose.ui.platform.LocalResources

/**
 * GPLv3 §6's "written offer of source" for this exact build: the URL a user reads this screen to
 * find out where the corresponding source for the binary they're running is published. Showing this
 * URL in the UI is a promise this project has to keep - the repository at this address must
 * actually be public and must actually carry the source corresponding to whatever binary is
 * distributed, before that binary reaches anyone outside this project. Don't ship a build that
 * points here if that isn't true yet.
 */
internal const val SOURCE_REPOSITORY_URL = "https://github.com/zcecc22/caret"


/**
 * The GPLv3 compliance screen: what makes the LICENSE and NOTICE files reachable from inside the
 * running app, not only from a source checkout.
 *
 * A single static, scrolling screen with no state beyond which raw-text block is expanded - nothing
 * here is editable, so it needs none of the DAO load pattern the rest of `feature/settings` uses.
 *
 * The third-party dependency list is not re-typed here as a second Kotlin list: it is loaded
 * verbatim from `res/raw/notice.txt`, which the `:app:copyNoticeToRes` Gradle task generates from
 * the repository's own top-level `NOTICE`. NOTICE gains an entry every time a dependency is added,
 * and a hand-maintained duplicate would drift from it with no build failure to catch it. The full
 * GPLv3 text is loaded from `res/raw/license_gplv3.txt`, a hand-copy of `LICENSE`, which is fine
 * because GPLv3's text never changes, so the licence is readable with the device fully offline
 * instead of depending on a network fetch.
 */
@Composable
fun LicenseScreen(onBack: () -> Unit, modifier: Modifier = Modifier) {
    val resources = LocalResources.current

    // Read once per composition: fixed text blobs, and nothing worth re-reading off disk each time
    // an `expanded` toggle recomposes this.
    val noticeText = remember(resources) {
        resources.openRawResource(R.raw.notice).bufferedReader().use { it.readText() }
    }
    val licenseText = remember(resources) {
        resources.openRawResource(R.raw.license_gplv3).bufferedReader()
            .use { it.readText() }
    }

    var licenseExpanded by rememberSaveable { mutableStateOf(false) }
    var noticeExpanded by rememberSaveable { mutableStateOf(false) }

    ScreenScaffold(title = "Licences", onBack = onBack, modifier = modifier) { innerPadding ->
        Column(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = LocalReadableInset.current)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                GroupedSection {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("Caret", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Caret is a fork of Shellwave (github.com/LordOfPolls/Shellwave), copyright the " +
                                    "Shellwave contributors, whose work it builds on. It is not affiliated with or " +
                                    "endorsed by Shellwave. " +
                                    "It is free software: you can redistribute it and/or modify it under the " +
                                    "terms of the GNU General Public License version 3 (GPLv3) as published by the " +
                                    "Free Software Foundation. It is distributed WITHOUT ANY WARRANTY, without even " +
                                    "the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. " +
                                    "The full licence text is reproduced below.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }

                // The app's strongest compliance obligation, so it gets its own card ahead of the general
                // third-party list instead of being one more entry inside the reproduced NOTICE text.
                GroupedSection {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("Terminal engine", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "The terminal-emulation engine is the Termux project's terminal-emulator " +
                                "module (termux/termux-app), unmodified, copyright the Termux project and its " +
                                "contributors, licensed under the GNU General Public License v3.0 only - the " +
                                "same licence as Caret itself. It is built from upstream commit " +
                                "${BuildConfig.TERMUX_COMMIT}; see NOTICE below. Its local-shell library is " +
                                "left out: Caret connects over SSH instead.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }

                GroupedSection {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("Source code", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "GPLv3 requires that anyone who receives this app also be told how to get the " +
                                    "corresponding source code for the exact version they're running:",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            buildAnnotatedString {
                                withLink(
                                    LinkAnnotation.Url(
                                        SOURCE_REPOSITORY_URL,
                                        TextLinkStyles(
                                            SpanStyle(
                                                color = MaterialTheme.colorScheme.primary,
                                                textDecoration = TextDecoration.Underline,
                                            ),
                                        ),
                                    ),
                                ) { append(SOURCE_REPOSITORY_URL) }
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }

                GroupedSection {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                "Third-party notices",
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = {
                                noticeExpanded = !noticeExpanded
                            }) { Text(if (noticeExpanded) "Hide" else "Show") }
                        }
                        Text(
                            "Attribution for the terminal engine, plus every bundled font and " +
                                    "third-party library and its licence - reproduced verbatim from this " +
                                    "repository's own NOTICE file, not retyped, so this screen can never say " +
                                    "something different from it.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (noticeExpanded) {
                            Text(
                                noticeText,
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                }

                GroupedSection {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                "Full licence text (GPLv3)",
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = {
                                licenseExpanded = !licenseExpanded
                            }) { Text(if (licenseExpanded) "Hide" else "Show") }
                        }
                        if (licenseExpanded) {
                            Text(
                                licenseText,
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                }
            }
        }
    }
}
