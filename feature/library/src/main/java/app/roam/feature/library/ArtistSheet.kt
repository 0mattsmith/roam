package app.roam.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.GridView
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.roam.data.catalog.metadata.ReleaseMatch
import coil.compose.AsyncImage

/**
 * Everything a catalogue lists under one artist.
 *
 * Deliberately the catalogue's list rather than YouTube's: it includes records
 * you do not have and records YouTube does not carry, which is the point of
 * looking an artist up rather than scrolling search results.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ArtistSheet(
    artist: ArtistUiState,
    onDismiss: () -> Unit,
    onOpenRelease: (ReleaseMatch) -> Unit,
    onSort: (ReleaseSort) -> Unit,
    onIncludeCompilations: (Boolean) -> Unit,
    onStudioOnly: (Boolean) -> Unit,
    onGrid: (Boolean) -> Unit,
    /**
     * The discography's place. Held by the caller, because this sheet leaves
     * the composition while an album opened from it is up, and the caller
     * starts it over whenever the order changes.
     */
    listState: LazyListState,
) {
    var sortOpen by remember { mutableStateOf(false) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.navigationBarsPadding()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 24.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val image = artist.imageUrl
                if (image != null) {
                    AsyncImage(
                        model = image,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(72.dp).clip(CircleShape),
                    )
                } else {
                    Box(
                        Modifier
                            .size(72.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Filled.Person,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                Spacer(Modifier.width(16.dp))

                Column(Modifier.weight(1f)) {
                    Text(
                        artist.name,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        listOfNotNull(
                            artist.detail,
                            artist.releases.size.takeIf { it > 0 }?.let { "$it releases" },
                            artist.source.label,
                        ).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (artist.loading) {
                Box(
                    Modifier.fillMaxWidth().padding(32.dp),
                    contentAlignment = Alignment.Center,
                ) { CircularProgressIndicator() }
            }

            artist.message?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(24.dp),
                )
            }

            if (artist.allReleases.isNotEmpty()) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Button and menu inside one Box so the menu anchors to the
                    // button rather than to the whole row.
                    Box {
                        TextButton(onClick = { sortOpen = true }) {
                            Icon(Icons.Filled.Sort, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text(artist.sort.label)
                        }
                        DropdownMenu(sortOpen, onDismissRequest = { sortOpen = false }) {
                            ReleaseSort.entries.forEach { option ->
                                val popularity = option == ReleaseSort.POPULARITY_ASC ||
                                    option == ReleaseSort.POPULARITY_DESC
                                DropdownMenuItem(
                                    text = { Text(option.label) },
                                    // Disabled rather than hidden, so it is
                                    // clear the option exists and why it cannot
                                    // be used: MusicBrainz publishes no
                                    // popularity data of any kind.
                                    enabled = !popularity || artist.supportsPopularity,
                                    onClick = { sortOpen = false; onSort(option) },
                                    leadingIcon = {
                                        RadioButton(
                                            selected = artist.sort == option,
                                            onClick = null,
                                        )
                                    },
                                )
                            }
                            if (!artist.supportsPopularity) {
                                Text(
                                    "Popularity needs Discogs",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                                )
                            }
                        }
                    }

                    Spacer(Modifier.weight(1f))

                    Row(
                        Modifier.clickable { onStudioOnly(!artist.studioOnly) },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = artist.studioOnly, onCheckedChange = onStudioOnly)
                        Text("Studio releases", style = MaterialTheme.typography.bodyMedium)
                    }
                    // Only meaningful with everything showing: studio
                    // releases already leave compilations out.
                    if (!artist.studioOnly) {
                        Row(
                            Modifier.clickable {
                                onIncludeCompilations(!artist.includeCompilations)
                            },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = artist.includeCompilations,
                                onCheckedChange = onIncludeCompilations,
                            )
                            Text("Compilations", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    IconButton(onClick = { onGrid(!artist.grid) }) {
                        Icon(
                            if (artist.grid) Icons.AutoMirrored.Filled.ViewList else Icons.Filled.GridView,
                            contentDescription = if (artist.grid) "Show as a list" else "Show as a grid",
                        )
                    }
                }
            }

            if (artist.grid) {
                // Its own state: a row index does not translate to a cell.
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(140.dp),
                    modifier = Modifier.heightIn(max = 520.dp),
                    state = rememberLazyGridState(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    items(artist.releases.size, key = { artist.releases[it].id }) { index ->
                        val release = artist.releases[index]
                        Column(Modifier.clickable { onOpenRelease(release) }) {
                            Box(
                                Modifier.fillMaxWidth().aspectRatio(1f)
                                    .clip(MaterialTheme.shapes.medium)
                                    .background(MaterialTheme.colorScheme.surfaceVariant),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Filled.MusicNote, contentDescription = null)
                                release.coverUrl?.let { cover ->
                                    AsyncImage(
                                        model = cover,
                                        contentDescription = null,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                }
                            }
                            Text(
                                release.title,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 6.dp),
                            )
                            release.year?.let {
                                Text(
                                    "$it",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            } else {
            LazyColumn(Modifier.heightIn(max = 420.dp), state = listState) {
                items(artist.releases.size, key = { artist.releases[it].id }) { index ->
                    val release = artist.releases[index]
                    ListItem(
                        modifier = Modifier.clickable { onOpenRelease(release) },
                        headlineContent = {
                            Text(
                                release.year?.let { "${release.title} ($it)" } ?: release.title,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        supportingContent = {
                            Text(
                                listOfNotNull(
                                    release.format,
                                    release.trackCount.takeIf { it > 0 }?.let { "$it tracks" },
                                ).joinToString(" · "),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        leadingContent = {
                            val cover = release.coverUrl
                            if (cover != null) {
                                AsyncImage(
                                    model = cover,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.size(48.dp).clip(MaterialTheme.shapes.small),
                                )
                            } else {
                                Icon(Icons.Filled.MusicNote, contentDescription = null)
                            }
                        },
                    )
                }
            }
            }

            Spacer(Modifier.height(12.dp))
        }
    }
}
