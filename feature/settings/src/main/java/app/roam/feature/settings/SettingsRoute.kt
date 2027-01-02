package app.roam.feature.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.roam.data.catalog.metadata.ConsolidateWorker
import app.roam.core.model.CachePolicy
import app.roam.core.model.DownloadFormat
import app.roam.feature.player.CacheBudgets
import app.roam.feature.player.CacheUsage
import kotlin.math.roundToInt
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsRoute(
    onBack: () -> Unit,
    onOpenRemoved: () -> Unit,
    onOpenFrozen: () -> Unit,
    vm: SettingsViewModel = hiltViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val consent by vm.consent.collectAsStateWithLifecycle()

    val consentLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result -> vm.onConsentResult(result.data) }

    // Google returned a PendingIntent asking the user to approve the Drive
    // scope; hand it to the activity-result launcher.
    LaunchedEffect(consent) {
        consent?.let {
            consentLauncher.launch(IntentSenderRequest.Builder(it.intentSender).build())
            vm.consentHandled()
        }
    }

    if (state.confirmDisconnect) {
        AlertDialog(
            onDismissRequest = { vm.askDisconnect(false) },
            title = { Text("Disconnect Google Drive?") },
            text = {
                Text(
                    "Roam will forget the folder and delete its local catalogue. " +
                        "Nothing on Drive is touched.\n\n" +
                        "To revoke Roam's access to your account entirely, remove it " +
                        "under Google Account \u2192 Data & privacy \u2192 Third-party access."
                )
            },
            confirmButton = { TextButton(onClick = { vm.disconnect() }) { Text("Disconnect") } },
            dismissButton = { TextButton(onClick = { vm.askDisconnect(false) }) { Text("Cancel") } },
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        // AutoMirrored flips for right-to-left locales.
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        }
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
        ) {
            SectionHeader("Sources")

            ListItem(
                headlineContent = { Text("Google Drive") },
                supportingContent = {
                    Text(
                        when {
                            !state.connected -> "Not connected"
                            state.folderName != null -> "/${state.folderName} · connected"
                            else -> "Connected"
                        }
                    )
                },
                trailingContent = {
                    when {
                        state.busy -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        !state.connected -> Button(onClick = { vm.connect() }) { Text("Connect") }
                        else -> TextButton(onClick = { vm.askDisconnect(true) }) { Text("Disconnect") }
                    }
                },
            )

            if (state.connected) {
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Button(
                        onClick = { vm.refreshLibrary() },
                        enabled = !state.syncing && state.folderId != null,
                    ) {
                        Text(if (state.syncing) "Checking…" else "Refresh library")
                    }
                    Spacer(Modifier.width(16.dp))
                    state.tracksFound?.let { n ->
                        Text(
                            if (state.syncing) "$n tracks so far…" else "$n tracks",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                // Only when the two disagree. A library where every row reaches
                // a list has nothing to explain, and a number that is always on
                // screen is a number nobody reads when it finally matters.
                val stored = state.tracksFound
                val visible = state.visibleTracks
                if (stored != null && visible != null && !state.syncing && visible < stored) {
                    Text(
                        buildString {
                            append("$visible of $stored tracks are reaching your library. ")
                            if (state.orphanTracks > 0) {
                                // The one that is a bug rather than a setting.
                                // Every list joins the artist, the album and the
                                // album's own artist, and a track missing any of
                                // the three disappears from all of them while
                                // still sitting in the table.
                                append("${state.orphanTracks} have lost their artist or album " +
                                    "row — that is a fault, not a setting. ")
                            }
                            if (state.missingTracks > 0) {
                                append("${state.missingTracks} were not found on Drive by the " +
                                    "last sync. ")
                            }
                            if (state.hiddenTracks > 0) {
                                append("${state.hiddenTracks} you removed yourself.")
                            }
                        }.trim(),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (state.orphanTracks > 0) MaterialTheme.colorScheme.error
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
                    )
                }

                SwitchRow(
                    title = "Check for new music on launch",
                    subtitle = "Only changed files are re-read, so this is quick",
                    checked = state.syncOnLaunch,
                    onChange = vm::setSyncOnLaunch,
                )

                SwitchRow(
                    title = "Save artwork to Drive",
                    subtitle = "Writes artist.jpg and cover.jpg beside your music so " +
                        "images survive a reinstall. Automatic ones never replace a " +
                        "file you added yourself.",
                    checked = state.saveArtistPhotos,
                    onChange = vm::setSaveArtistPhotos,
                )
            }

            state.message?.let {
                Spacer(Modifier.height(12.dp))
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            }

            Spacer(Modifier.height(24.dp))
            SectionHeader("Cache")
            CacheSection(vm)

            Spacer(Modifier.height(24.dp))
            SectionHeader("Playback")

            val levelVolume by vm.levelVolume.collectAsStateWithLifecycle()
            SwitchRow(
                title = "Even out volume",
                // Straight about the first play: nothing is downloaded to
                // measure a track, so it is measured by being listened to.
                subtitle = "Plays quiet tracks louder and loud ones quieter, so " +
                    "everything sits at one level. A track is measured the first " +
                    "time it plays through, and until then it takes its album's " +
                    "level. Any track can be turned up or down in Edit details, " +
                    "under Advanced options.",
                checked = levelVolume,
                onChange = vm::setLevelVolume,
            )

            Spacer(Modifier.height(24.dp))
            SectionHeader("Now playing")

            val showLyrics by vm.showLyrics.collectAsStateWithLifecycle()
            SwitchRow(
                title = "Show lyrics",
                subtitle = "Looked up once per track from LRCLIB and kept, so a " +
                    "song you have played before needs no connection. A few " +
                    "kilobytes each, and only for what you actually play.",
                checked = showLyrics,
                onChange = vm::setShowLyrics,
            )

            val saveLyrics by vm.saveLyricsToDrive.collectAsStateWithLifecycle()
            SwitchRow(
                title = "Save lyrics beside the music",
                subtitle = "Writes a .lrc or .txt next to each track on Drive, so " +
                    "they survive a reinstall and any other player can read them. " +
                    "Never replaces a file that is already there.",
                checked = saveLyrics,
                onChange = vm::setSaveLyricsToDrive,
            )

            val sweep by vm.lyricsSweep.collectAsStateWithLifecycle()

            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Button(
                    onClick = { vm.syncLyrics(force = false) },
                    enabled = sweep?.running != true,
                ) { Text("Sync lyrics") }

                OutlinedButton(
                    onClick = { vm.syncLyrics(force = true) },
                    enabled = sweep?.running != true,
                ) { Text("Re-check all") }
            }

            Text(
                // Being straight about the limit. Roam has nothing to compare a
                // lyric against, so it cannot find a wrong one -- "Re-check all"
                // is the manual answer to that, not a smarter algorithm.
                "\"Sync lyrics\" fills in tracks with none. \"Re-check all\" asks " +
                    "again about every track, including ones that came back empty " +
                    "or came back wrong.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )

            sweep?.let { progress ->
                if (progress.running && progress.total > 0) {
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(
                        progress = { progress.done.toFloat() / progress.total },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        "${progress.done} of ${progress.total} - ${progress.found} found",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else if (progress.finished && progress.total > 0) {
                    Text(
                        "Found lyrics for ${progress.found} of ${progress.total} tracks",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }

            Spacer(Modifier.height(24.dp))
            SectionHeader("Adding music")
            DownloadFormatSection(vm)

            Spacer(Modifier.height(24.dp))
            SectionHeader("Data usage")

            val wifiOnly by vm.wifiOnlyLargeTransfers.collectAsStateWithLifecycle()
            SwitchRow(
                title = "Use Wi-Fi only for large transfers",
                subtitle = "Adding music, reading tags and covers from your files, and " +
                    "fetching artist images all wait for an unmetered network. " +
                    "Looking for new music is not held back - that is a few " +
                    "folder listings, so your library still updates anywhere.",
                checked = wifiOnly,
                onChange = vm::setWifiOnlyLargeTransfers,
            )

            Spacer(Modifier.height(24.dp))
            SectionHeader("Web interface")

            val webUi by vm.webUi.collectAsStateWithLifecycle()
            SwitchRow(
                title = "Edit from a browser",
                // The notification is said out loud rather than discovered.
                // Android stops a server that has none, so it is the price of
                // the feature working at all, not an implementation detail.
                subtitle = "Serves your library to this Wi-Fi network so you can fix " +
                    "metadata with a real keyboard. Keeps a notification while it runs - " +
                    "Android stops a server that has none. Read only for now.",
                checked = webUi.enabled,
                onChange = vm::setWebServerEnabled,
            )

            webUi.error?.let { reason ->
                Text(
                    "Couldn't start: $reason",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }

            if (webUi.enabled) {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                ) {
                    Column(Modifier.padding(14.dp)) {
                        Text(
                            webUi.url ?: "Not on a network Roam can serve on",
                            style = MaterialTheme.typography.titleMedium,
                            fontFamily = FontFamily.Monospace,
                            color = if (webUi.url != null) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.error,
                        )
                        webUi.pin?.let { pin ->
                            Spacer(Modifier.height(10.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "PIN",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    pin,
                                    style = MaterialTheme.typography.titleLarge,
                                    fontFamily = FontFamily.Monospace,
                                    letterSpacing = 6.sp,
                                )
                                Spacer(Modifier.weight(1f))
                                TextButton(onClick = vm::rotateWebPin) { Text("New PIN") }
                            }
                        }
                        Text(
                            "Asked for once per browser. A new PIN signs every browser out.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
            }

            Spacer(Modifier.height(24.dp))
            SectionHeader("Discogs")

            val discogsToken by vm.discogsToken.collectAsStateWithLifecycle()
            OutlinedTextField(
                value = discogsToken,
                onValueChange = vm::setDiscogsToken,
                label = { Text("Personal access token") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                // Said plainly because there is no way around it: Discogs
                // refuses searches outright without a token, and the album
                // screen simply will not offer it until one is here.
                "Discogs will not answer searches without one. Generate a token at " +
                    "discogs.com/settings/developers and paste it here. Leave blank to use " +
                    "MusicBrainz only.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )

            Spacer(Modifier.height(24.dp))
            SectionHeader("Jamendo")

            val jamendoClientId by vm.jamendoClientId.collectAsStateWithLifecycle()
            OutlinedTextField(
                value = jamendoClientId,
                onValueChange = vm::setJamendoClientId,
                label = { Text("Client ID") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                // The last place an album track is looked for, and the only one
                // that needs a key -- so it says what it is for and that leaving
                // it blank loses very little.
                "The last place Roam looks for an album track nobody else has: free music " +
                    "from independent artists. Get a free client ID at devportal.jamendo.com. " +
                    "Leave blank to skip Jamendo.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )

            Spacer(Modifier.height(24.dp))
            SectionHeader("Library")

            val tagMessage by vm.tagMessage.collectAsStateWithLifecycle()
            Row(
                Modifier.fillMaxWidth().padding(bottom = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(onClick = { vm.readTagsAgain(everything = false) }) { Text("Read tags") }
                OutlinedButton(onClick = { vm.readTagsAgain(everything = true) }) {
                    Text("Re-read all")
                }
                tagMessage?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Text(
                // The same shape as the lyrics pair above it, and for the same
                // reason: one button fills gaps, the other is the way back from
                // an answer Roam has already recorded and would never revisit.
                "\"Read tags\" tries files Roam gave up on. \"Re-read all\" reads " +
                    "every file again, for when a title is wrong rather than missing. " +
                    "Neither replaces anything you typed yourself.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 8.dp),
            )

            Spacer(Modifier.height(16.dp))
            ConsolidateSection(vm)

            val frozenCount by vm.frozenCount.collectAsStateWithLifecycle()
            if (frozenCount > 0) {
                ListItem(
                    modifier = Modifier.clickable(onClick = onOpenFrozen),
                    headlineContent = { Text("Needs a look") },
                    supportingContent = {
                        Text(
                            if (frozenCount == 1) "1 track has no usable tags"
                            else "$frozenCount tracks have no usable tags"
                        )
                    },
                    leadingContent = {
                        Icon(
                            Icons.Filled.Warning,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                        )
                    },
                    trailingContent = {
                        Icon(
                            Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = null,
                        )
                    },
                )
            }

            val hiddenCount by vm.hiddenCount.collectAsStateWithLifecycle()
            ListItem(
                modifier = Modifier.clickable(onClick = onOpenRemoved),
                headlineContent = { Text("Removed from library") },
                supportingContent = {
                    Text(
                        if (hiddenCount == 0) "Nothing removed"
                        else "$hiddenCount hidden, still on Drive"
                    )
                },
                leadingContent = {
                    Icon(Icons.Filled.VisibilityOff, contentDescription = null)
                },
                trailingContent = {
                    Icon(
                        Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = null,
                    )
                },
            )

            Spacer(Modifier.height(24.dp))
            SectionHeader("Updates")

            ListItem(
                headlineContent = { Text("Roam ${state.installedVersion}") },
                supportingContent = {
                    Text(
                        state.update?.let { "Version ${it.versionName} available" }
                            ?: "Installed version"
                    )
                },
                trailingContent = {
                    when {
                        state.checkingUpdate ->
                            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        state.downloadPercent != null ->
                            Text("${state.downloadPercent}%", style = MaterialTheme.typography.labelMedium)
                        // Words, not the button: a second tap here is what used
                        // to start a second install of the same APK.
                        state.installingUpdate ->
                            Text("Installing…", style = MaterialTheme.typography.labelMedium)
                        state.update != null ->
                            Button(onClick = { vm.installUpdate() }) { Text("Update") }
                        else ->
                            OutlinedButton(onClick = { vm.checkForUpdate() }) { Text("Check") }
                    }
                },
            )

            state.downloadPercent?.let { pct ->
                LinearProgressIndicator(
                    progress = { pct / 100f },
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                )
            }

            SwitchRow(
                title = "Check for updates on launch",
                subtitle = null,
                checked = state.autoCheckUpdates,
                onChange = vm::setAutoCheckUpdates,
            )

            state.update?.notes?.takeIf { it.isNotBlank() }?.let { notes ->
                Spacer(Modifier.height(8.dp))
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = MaterialTheme.shapes.medium,
                ) {
                    Text(
                        notes.lineSequence().take(8).joinToString("\n"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }

            (state.installMessage ?: state.updateMessage)?.let {
                Spacer(Modifier.height(8.dp))
                Text(it, style = MaterialTheme.typography.bodyMedium)
            }

            Spacer(Modifier.height(32.dp))
        }
    }
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String?,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = subtitle?.let { { Text(it) } },
        trailingContent = { Switch(checked = checked, onCheckedChange = onChange) },
    )
}

@Composable
private fun SectionHeader(text: String) {
    Spacer(Modifier.height(16.dp))
    Text(
        text.uppercase(),
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary,
    )
    Spacer(Modifier.height(4.dp))
}

/**
 * How much music is kept ready for when the signal goes (docs/CACHE.md).
 *
 * The sliders hold their own value while dragged and save on release. Saving
 * every frame of a drag would restart the prefetcher's pass dozens of times a
 * second.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CacheSection(vm: SettingsViewModel) {
    val cache by vm.cache.collectAsStateWithLifecycle()

    Text(
        "Songs coming up are fetched while there is signal, so a dead spot does " +
            "not stop the music. This is not a download: anything here goes when " +
            "the space is needed.",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    Row(
        Modifier.fillMaxWidth().padding(top = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FilterChip(
            selected = cache.policy is CachePolicy.NextTracks,
            onClick = { vm.setCacheMode(storageSpace = false) },
            label = { Text("Next songs") },
        )
        FilterChip(
            selected = cache.policy is CachePolicy.StorageBudget,
            onClick = { vm.setCacheMode(storageSpace = true) },
            label = { Text("Storage space") },
        )
    }

    when (val policy = cache.policy) {
        is CachePolicy.NextTracks -> TracksAheadSlider(policy.count, vm::setTracksAhead)
        is CachePolicy.StorageBudget -> StorageSlider(policy.bytes, vm::setCacheBytes)
    }

    Row(
        Modifier.fillMaxWidth().padding(top = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            usageLine(cache.usage, CacheBudgets.budgetBytes(cache.policy)),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = vm::clearCache, enabled = cache.usage.bytes > 0) { Text("Clear") }
    }

    SwitchRow(
        title = "Fill it on mobile data too",
        subtitle = "Off, mobile data keeps the song playing and the next two " +
            "ready, which rides out most dead spots. On, it fetches as far ahead " +
            "as on Wi-Fi, which can be a few hundred megabytes.",
        checked = cache.fillOnMobile,
        onChange = vm::setFillOnMobile,
    )
}

@Composable
private fun DownloadFormatSection(vm: SettingsViewModel) {
    val format by vm.downloadFormat.collectAsStateWithLifecycle()

    Text("File format", style = MaterialTheme.typography.bodyLarge)
    Row(
        Modifier.fillMaxWidth().padding(top = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        listOf(
            DownloadFormat.ORIGINAL to "Original",
            DownloadFormat.M4A to "M4A",
            DownloadFormat.MP3 to "MP3",
        ).forEach { (choice, label) ->
            FilterChip(
                selected = format == choice,
                onClick = { vm.setDownloadFormat(choice) },
                label = { Text(label) },
            )
        }
    }
    Text(
        when (format) {
            DownloadFormat.ORIGINAL ->
                "Kept as it arrives, which is M4A from YouTube and MP3 from most other places. Best quality."
            DownloadFormat.M4A ->
                "Anything that is not M4A is converted, which loses a little quality."
            DownloadFormat.MP3 ->
                "Anything that is not MP3 is converted, which loses a little quality. Plays on almost anything."
        },
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 4.dp),
    )
    Text(
        "Music already in your library stays as it is.",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun TracksAheadSlider(count: Int, onChange: (Int) -> Unit) {
    var dragged by remember(count) { mutableFloatStateOf(CacheBudgets.clampTracks(count).toFloat()) }
    val shown = dragged.roundToInt()
    Row(
        Modifier.fillMaxWidth().padding(top = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Songs kept ready", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Text("$shown", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary)
    }
    Slider(
        value = dragged,
        onValueChange = { dragged = it },
        onValueChangeFinished = { onChange(dragged.roundToInt()) },
        valueRange = CacheBudgets.MIN_TRACKS.toFloat()..CacheBudgets.MAX_TRACKS.toFloat(),
        steps = CacheBudgets.MAX_TRACKS - CacheBudgets.MIN_TRACKS - 1,
    )
    Text(
        "After the one playing. Up to " +
            CacheBudgets.format(CacheBudgets.budgetBytes(CachePolicy.NextTracks(shown))) +
            " of storage.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun StorageSlider(bytes: Long, onChange: (Long) -> Unit) {
    var position by remember(bytes) { mutableFloatStateOf(CacheBudgets.positionOf(bytes)) }
    val shown = CacheBudgets.snap(CacheBudgets.bytesAt(position))
    Row(
        Modifier.fillMaxWidth().padding(top = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Space for music", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Text(
            CacheBudgets.format(shown),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.primary,
        )
    }
    Slider(
        value = position,
        // Snapped as it moves, so the thumb catches on 1, 2, 5 and 10 GB.
        onValueChange = { position = CacheBudgets.positionOf(CacheBudgets.snap(CacheBudgets.bytesAt(it))) },
        onValueChangeFinished = { onChange(CacheBudgets.snap(CacheBudgets.bytesAt(position))) },
    )
    Text(
        "Room for about ${CacheBudgets.tracksIn(shown)} songs.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** "312 MB of 1 GB in use · 37 songs ready", or that there is nothing yet. */
private fun usageLine(usage: CacheUsage, budget: Long): String {
    if (usage.bytes == 0L) return "Nothing stored yet"
    val songs = if (usage.tracks == 1) "1 song" else "${usage.tracks} songs"
    return "${CacheBudgets.format(usage.bytes)} of ${CacheBudgets.format(budget)} in use · $songs ready"
}

/**
 * Reading the library's own metadata files, on request and only on request.
 *
 * These documents are hand-authored on a schedule nobody but their author
 * knows, so Roam noticing and acting would be the wrong shape. Somebody presses
 * a button when they have finished editing.
 */
@Composable
private fun ConsolidateSection(vm: SettingsViewModel) {
    val run by vm.consolidate.collectAsStateWithLifecycle()
    var offerToCreate by remember { mutableStateOf(false) }

    // Offered exactly once per finished run that found nothing. A library with
    // no documents is the normal state before anybody has written any, so this
    // is an offer rather than a warning.
    val foundNothing = run?.finished == true && run?.found == 0 && run?.total == 0

    if (offerToCreate) {
        AlertDialog(
            onDismissRequest = { offerToCreate = false },
            title = { Text("Create metadata files?") },
            text = {
                Text(
                    "Roam found no album.json anywhere in your library. It can write " +
                        "what it already knows — one index per album and a file per " +
                        "track — so there is something to consolidate from.\n\n" +
                        "Tracks whose tags have never been read are left out, because " +
                        "writing a title guessed from a filename would record the guess " +
                        "and stop the real tags ever being read.\n\n" +
                        "Nothing already on Drive is deleted or overwritten in place."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    offerToCreate = false
                    vm.consolidateMetadata(ConsolidateWorker.MODE_CREATE)
                }) { Text("Create them") }
            },
            dismissButton = {
                TextButton(onClick = { offerToCreate = false }) { Text("Not now") }
            },
        )
    }

    // Named for the ACTION, not the subject. "Metadata files" describes what
    // the section is about and is therefore invisible to anyone looking for the
    // thing they were told to run.
    SectionHeader("Consolidate metadata")

    Row(
        Modifier.fillMaxWidth().padding(bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Button(
            onClick = { vm.consolidateMetadata(ConsolidateWorker.MODE_QUICK) },
            enabled = run?.running != true,
        ) { Text("Quick scan") }

        OutlinedButton(
            onClick = { vm.consolidateMetadata(ConsolidateWorker.MODE_FULL) },
            enabled = run?.running != true,
        ) { Text("Full scan") }

        if (run?.running == true) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
        }
    }

    Text(
        // Says what the difference actually IS rather than "fast" and "slow",
        // because the choice is about who you trust, not how long you will wait.
        "\"Quick scan\" skips files Roam has already read and that have not " +
            "changed since. \"Full scan\" re-reads every one — the right choice " +
            "after editing them with another tool, because \"unchanged\" is only " +
            "ever a claim about Roam's own bookkeeping.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(bottom = 8.dp),
    )

    run?.let { state ->
        val line = when {
            state.error != null -> state.error
            state.running && state.total > 0 -> "Writing ${state.done} of ${state.total} albums"
            state.running -> "Looking through your library…"
            state.written > 0 -> "Wrote ${state.written} files"
            foundNothing -> "No metadata files found"
            state.finished ->
                "Read ${state.read} of ${state.found} files, updated ${state.applied} tracks" +
                    if (state.unreadable > 0) " · ${state.unreadable} could not be read" else ""
            else -> null
        }
        line?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodyMedium,
                color = if (state.error != null) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }

        if (foundNothing) {
            TextButton(onClick = { offerToCreate = true }) { Text("Create them from what Roam knows") }
        }
    }
}
