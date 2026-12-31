package app.roam.feature.library

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material.icons.filled.UnfoldLess
import androidx.compose.material.icons.filled.UnfoldMore
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.coroutines.launch
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import androidx.paging.PagingData
import kotlinx.coroutines.flow.Flow
import app.roam.core.database.AlbumListItem
import app.roam.core.database.ArtistListItem
import app.roam.core.database.TrackListItem
import app.roam.core.model.AlbumSort
import app.roam.core.model.ArtistSort
import app.roam.core.model.LibraryTab
import app.roam.core.model.TrackSort
import app.roam.core.model.ViewMode
import androidx.compose.foundation.background
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import app.roam.data.catalog.artwork.ArtworkProvider
import app.roam.data.acquire.AddLedger
import app.roam.data.acquire.AddState
import app.roam.data.acquire.DownloadStatus
import kotlinx.coroutines.delay
import coil.compose.AsyncImage

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryRoute(
    onOpenPlayer: () -> Unit,
    onOpenSettings: () -> Unit,
    /** Set when arriving from a track in Settings that needs a look. Consumed once. */
    revealTrackId: Long? = null,
    revealForEditing: Boolean = false,
    /** A YouTube video id shared in from another app, offered for adding once on arrival. */
    sharedVideoId: String? = null,
    onSharedHandled: () -> Unit = {},
    /** Any other link shared in, put in the search box once on arrival. */
    sharedLink: String? = null,
    onSharedLinkHandled: () -> Unit = {},
    vm: LibraryViewModel = hiltViewModel(),
    addVm: AddMusicViewModel = hiltViewModel(),
) {
    // Keyed on the id so returning with a different track works, but not
    // re-run on every recomposition -- this navigates and opens a dialog.
    LaunchedEffect(revealTrackId) {
        revealTrackId?.let { vm.revealTrack(it, revealForEditing) }
    }

    val state by vm.state.collectAsStateWithLifecycle()
    val nowPlaying by vm.nowPlaying.collectAsStateWithLifecycle()
    val photoMessage by vm.photoMessage.collectAsStateWithLifecycle()
    // Collected up here rather than beside its usage: the top bar needs to know
    // whether an artist page is open to decide which layout its button flips.
    val artistPage by vm.artistPage.collectAsStateWithLifecycle()

    // Both halves of the page close together: music you do not have is asked
    // for by the same box, and a search left running behind a closed page
    // still costs requests.
    val closeSearch: () -> Unit = {
        vm.closeSearch()
        addVm.onQueryChanged("")
    }

    // Keyed on the id so a SECOND share is acted on too, and cleared at once
    // so a rotation does not offer the same video again. The search page opens
    // under the Adding list unless a drill is up, which a share should not
    // take down -- the list and its question open over whatever is there.
    LaunchedEffect(sharedVideoId) {
        val id = sharedVideoId ?: return@LaunchedEffect
        if (state.drillTitle == null) vm.openSearch()
        addVm.showAdding()
        addVm.addSharedVideo(id)
        onSharedHandled()
    }

    // Any other link is read where a pasted one is: in the search box, whose
    // rows are the question -- a playlist has no one video to offer. Unlike a
    // video, this takes the drills and sheets down, because the results ARE
    // the answer and anything left over them would hide it.
    LaunchedEffect(sharedLink) {
        val link = sharedLink ?: return@LaunchedEffect
        // Each call closes one layer and says whether there was one; capped
        // so a drill that will not close cannot hold this here.
        for (layer in 1..MAX_DRILL_DEPTH) if (!vm.closeDrill()) break
        addVm.closeAlbum()
        addVm.closeArtist()
        addVm.hideAdding()
        vm.openSearch()
        vm.onSearchQueryChanged(link)
        addVm.onQueryChanged(link)
        onSharedLinkHandled()
    }

    // Back closes a drill-down before it leaves the screen. enabled = false when
    // there is nothing to close, so the system handles it normally.
    //
    // The search page is a layer under every drill opened from it, so a press
    // closes the drill if there is one and only then the search.
    BackHandler(enabled = state.drillTitle != null || state.searchOpen) {
        if (!vm.closeDrill()) closeSearch()
    }

    // Hoisted deliberately. Drilling into an artist swaps ArtistList out of
    // composition entirely, which takes any state remembered inside it -- so
    // coming back landed you at the top. The route itself stays composed, so
    // holding the positions here is what makes them survive the round trip.
    val artistsState = rememberLazyListState()
    val albumsState = rememberLazyListState()
    val tracksState = rememberLazyListState()
    // The grid needs its own type of state, so switching layout keeps two
    // positions rather than trying to translate a row index into a cell index.
    val artistsGridState = rememberLazyGridState()

    // The results' place, kept while an artist or album opened from them is on
    // screen -- the route stays composed, the page does not. Back to the top
    // for a new term, and only then: keyed on the term the results answer,
    // which a refresh after returning from a drill leaves alone.
    val searchState = rememberLazyListState()
    val searched by vm.searchResults.collectAsStateWithLifecycle()
    LaunchedEffect(searched.query) { searchState.scrollToItem(0) }
    // See all lists keep their place the same way, one per kind, and start
    // fresh for a new term.
    val seeAllLists = remember(searched.query) {
        SearchKind.entries.associateWith { LazyListState() }
    }
    val seeAllGrid = remember(searched.query) { LazyGridState() }

    val snackbars = remember { SnackbarHostState() }
    LaunchedEffect(photoMessage) {
        photoMessage?.let {
            snackbars.showSnackbar(it)
            vm.clearPhotoMessage()
        }
    }
    val addMessage by addVm.message.collectAsStateWithLifecycle()
    LaunchedEffect(addMessage) {
        addMessage?.let {
            snackbars.showSnackbar(it)
            addVm.clearMessage()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbars) },
        topBar = {
            if (state.searchOpen && state.drillTitle == null) {
                val query by vm.searchQuery.collectAsStateWithLifecycle()
                val downloads by addVm.downloads.collectAsStateWithLifecycle()
                SearchTopBar(
                    query = query,
                    // One box, two searches: your own music answers as you
                    // type, the catalogues once you stop.
                    onQueryChange = {
                        vm.onSearchQueryChanged(it)
                        addVm.onQueryChanged(it)
                    },
                    onBack = closeSearch,
                    adding = downloads.count { !it.finished },
                    onOpenAdding = addVm::showAdding,
                    onUpdateYtDlp = { addVm.updateYtDlp() },
                )
            } else TopAppBar(
                title = { Text(state.drillTitle ?: "Roam") },
                navigationIcon = {
                    if (state.drillTitle != null) {
                        IconButton(onClick = { vm.closeDrill() }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    }
                },
                actions = {
                    ViewModeButton(
                        state = state,
                        vm = vm,
                        onArtistPage = artistPage != null && state.openAlbumId == null &&
                            state.drillTitle != null,
                    )
                    SortMenu(state, vm)
                    // The library screen's own, as docs/SEARCH.md has it. Not
                    // offered inside a drill: the search is a layer UNDER
                    // drills, so opening it from one would have to take the
                    // drill down first, and Back would then not return to it.
                    if (state.drillTitle == null) {
                        IconButton(onClick = vm::openSearch) {
                            Icon(Icons.Filled.Search, contentDescription = "Search")
                        }
                    }
                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Filled.Settings, contentDescription = "Settings")
                    }
                },
            )
        },
        bottomBar = {
            if (nowPlaying.hasItem) {
                MiniPlayer(
                    title = nowPlaying.title,
                    artist = nowPlaying.artist,
                    isPlaying = nowPlaying.isPlaying,
                    onToggle = vm::togglePlayPause,
                    onNext = vm::next,
                    onExpand = onOpenPlayer,
                )
            }
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            // Tabs are hidden inside a drill-down: the list is no longer "all
            // tracks", so a highlighted Tracks tab would be a lie.
            if (state.drillTitle == null && !state.searchOpen) {
                PrimaryTabRow(selectedTabIndex = state.tab.ordinal) {
                    LibraryTab.entries.forEach { tab ->
                        Tab(
                            selected = state.tab == tab,
                            onClick = { vm.selectTab(tab) },
                            text = { Text(tab.label) },
                        )
                    }
                }
            }

            when {
                // The artist's own page, shown until one of their albums is
                // opened -- at which point the drill takes over and Back
                // returns here rather than all the way out.
                // openAlbumId, NOT a name comparison. Matching drillTitle
                // against the artist's name made a self-titled album -- Royal
                // Blood by Royal Blood -- take this branch and become
                // impossible to open.
                // drillTitle as well as openAlbumId. The artist page is only
                // ever on screen INSIDE a drill, and requiring that stops a
                // stale artistPage from outliving the drill it belonged to.
                artistPage != null && state.openAlbumId == null &&
                    state.drillTitle != null ->
                    key(artistPage?.detail?.id) {
                        val page = artistPage!!
                        ArtistPage(
                            detail = page.detail,
                            albums = page.albums,
                            appearsOn = page.appearsOn,
                            viewMode = state.artistAlbumViewMode,
                            listState = rememberLazyListState(),
                            gridState = rememberLazyGridState(),
                            onPlay = { vm.playArtist(shuffled = false) },
                            onShuffle = { vm.playArtist(shuffled = true) },
                            onOpenAlbum = { vm.openAlbum(it.id, it.title) },
                            // Carries whose page it was opened from, which is
                            // what makes the album open on their track.
                            onOpenAppearance = {
                                vm.openAlbum(it.id, it.title, focusArtistId = page.detail.id)
                            },
                            onAlbumLongPress = { vm.openAlbum(it.id, it.title) },
                            onBannerPicked = { vm.setArtistBanner(it) },
                            onBannerSave = { vm.saveBannerToDevice() },
                            onBannerClear = { vm.clearArtistBanner() },
                            onWholeDiscography = { addVm.openArtistByName(page.detail.name) },
                        )
                    }

                // Keyed on the drill target so each one starts at its own top:
                // opening an album should show its first track, not wherever
                // the previously opened album happened to be scrolled to.
                state.drillTitle != null -> when (state.searchList) {
                    // See all, from the search page. The tabs' own lists over
                    // a different source, so a row does what it does there.
                    SearchKind.ARTISTS -> ArtistList(
                        vm,
                        seeAllLists.getValue(SearchKind.ARTISTS),
                        seeAllGrid,
                        state.artistViewMode,
                        source = vm.pagedSearchArtists,
                    )
                    SearchKind.ALBUMS -> AlbumList(
                        vm,
                        seeAllLists.getValue(SearchKind.ALBUMS),
                        source = vm.pagedSearchAlbums,
                    )
                    SearchKind.SONGS -> TrackList(vm, seeAllLists.getValue(SearchKind.SONGS))
                    // Keyed on identity too: two albums can share a title, and
                    // keying on the title alone would hand the second one the
                    // first one's scroll position.
                    null -> key(state.openAlbumId, state.drillTitle) {
                        val albumId = state.openAlbumId
                        // The artist page took its branch above; an id here is an album.
                        if (albumId != null) {
                            AlbumDrill(albumId, state.drillTitle.orEmpty(), vm, addVm)
                        } else {
                            TrackList(vm, rememberLazyListState())
                        }
                    }
                }
                state.searchOpen -> SearchHost(
                    vm = vm,
                    addVm = addVm,
                    listState = searchState,
                )
                state.tab == LibraryTab.TRACKS -> TrackList(vm, tracksState)
                state.tab == LibraryTab.ARTISTS ->
                    ArtistList(vm, artistsState, artistsGridState, state.artistViewMode)
                state.tab == LibraryTab.ALBUMS -> AlbumList(vm, albumsState)
                else -> PlaylistList(vm)
            }
        }
    }

    AddMusicHost(
        addVm = addVm,
        onPlayTrack = { vm.playAlbumFrom(it) },
        onOpenTrack = { id, edit -> vm.revealTrack(id, edit) },
    )
}

@Composable
private fun SortMenu(state: LibraryUiState, vm: LibraryViewModel) {
    var open by remember { mutableStateOf(false) }

    // Playlists is a fixed list of one; nothing to order.
    if (state.tab == LibraryTab.PLAYLISTS && state.drillTitle == null) return
    // Nor See all, which keeps the search's own order -- what starts with the
    // term first -- and nothing in the menu would change it.
    if (state.searchList != null) return
    // Nor the results page, which is not a list of one kind.
    if (state.searchOpen && state.drillTitle == null) return

    IconButton(onClick = { open = true }) {
        Icon(Icons.Filled.Sort, contentDescription = "Sort")
    }
    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
        val showTrackSorts = state.drillTitle != null || state.tab == LibraryTab.TRACKS
        when {
            showTrackSorts -> TrackSort.entries.forEach { sort ->
                SortItem(sort.label, state.trackSort == sort) { vm.setTrackSort(sort); open = false }
            }
            state.tab == LibraryTab.ARTISTS -> ArtistSort.entries.forEach { sort ->
                SortItem(sort.label, state.artistSort == sort) { vm.setArtistSort(sort); open = false }
            }
            state.tab == LibraryTab.ALBUMS -> AlbumSort.entries.forEach { sort ->
                SortItem(sort.label, state.albumSort == sort) { vm.setAlbumSort(sort); open = false }
            }
        }

        // Only inside a drill-down, where the album headers are and where the
        // whole thing is a few hundred tracks.
        //
        // Deliberately NOT offered on the full Tracks tab. Collapsed rows still
        // have to be paged in to know where the album boundaries are, so a
        // collapsed library would render thousands of empty items and fetch
        // page after page to fill one screen. The Albums tab is the album index
        // for the whole library, and it is a query over albums rather than a
        // track list with most of it hidden.
        if (state.drillTitle != null) {
            HorizontalDivider()
            val collapsed = state.collapseAlbumsByDefault
            DropdownMenuItem(
                text = { Text(if (collapsed) "Expand all albums" else "Collapse all albums") },
                onClick = { vm.setAllAlbumsCollapsed(!collapsed); open = false },
                leadingIcon = {
                    Icon(
                        if (collapsed) Icons.Filled.UnfoldMore else Icons.Filled.UnfoldLess,
                        contentDescription = null,
                    )
                },
            )
        }
    }
}

/**
 * Flips list and grid for whichever list is in front.
 *
 * Absent everywhere else rather than disabled: a button that does nothing is
 * worse than no button, and tracks have no grid worth drawing.
 */
@Composable
private fun ViewModeButton(state: LibraryUiState, vm: LibraryViewModel, onArtistPage: Boolean) {
    val mode = when {
        onArtistPage -> state.artistAlbumViewMode
        state.drillTitle == null && state.tab == LibraryTab.ARTISTS -> state.artistViewMode
        else -> return
    }

    var open by remember { mutableStateOf(false) }

    // A menu rather than a cycling button: four states is one too many to
    // discover by tapping, and the same shape as the sort menu beside it.
    IconButton(onClick = { open = true }) {
        Icon(
            if (mode.isGrid) Icons.Filled.GridView else Icons.AutoMirrored.Filled.ViewList,
            contentDescription = "Layout",
        )
    }
    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
        ViewMode.entries.forEach { option ->
            SortItem(option.label, mode == option) {
                if (onArtistPage) vm.setArtistAlbumViewMode(option)
                else vm.setArtistViewMode(option)
                open = false
            }
        }
    }
}

@Composable
private fun SortItem(label: String, selected: Boolean, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(label) },
        onClick = onClick,
        leadingIcon = {
            RadioButton(selected = selected, onClick = null)
        },
    )
}

/**
 * Draws the reason a list is empty, and returns whether it handled it.
 *
 * One message used to do three jobs: nothing here, still loading, and the query
 * THREW. The third is a fault and the copy insisted it was normal -- which is
 * how a library that is fine at the data layer, 2132 rows counted through the
 * very same joins, reads as gone.
 *
 * The retry is the part that matters. **Paging does not recover from a failed
 * refresh on its own.** One load that fails -- a database busy behind a write,
 * anything momentary -- leaves the list in Error until something invalidates it
 * again, which during a quiet period is never. That turns a blip into a library
 * that is empty until the app is restarted, and it is the shape of the bug
 * being chased: everything is back, and then it just is not, and it stays that
 * way.
 *
 * So a failed refresh is retried a few times with a widening gap before
 * anything is said, and what is finally said carries the real message and a
 * button rather than a shrug.
 */
@Composable
private fun pagingBlocked(items: LazyPagingItems<*>, emptyMessage: String): Boolean {
    if (items.itemCount > 0) return false

    return when (val refresh = items.loadState.refresh) {
        is LoadState.Loading -> { EmptyState("Loading\u2026"); true }

        is LoadState.Error -> {
            // Keyed on the list, so switching album resets the budget rather
            // than inheriting the last one's exhausted count.
            var attempts by remember(items) { mutableIntStateOf(0) }
            LaunchedEffect(refresh, attempts) {
                if (attempts < PAGING_RETRIES) {
                    delay(RETRY_DELAY_MS * (attempts + 1))
                    attempts++
                    items.retry()
                }
            }
            if (attempts < PAGING_RETRIES) {
                EmptyState("Loading\u2026")
            } else {
                EmptyState(
                    "Could not read your library.\n\n" +
                        (refresh.error.message
                            ?: refresh.error::class.simpleName
                            ?: "Unknown error") +
                        "\n\nTap to try again."
                ) { attempts = 0; items.retry() }
            }
            true
        }

        else -> { EmptyState(emptyMessage); true }
    }
}

private const val PAGING_RETRIES = 3
private const val RETRY_DELAY_MS = 400L

/**
 * The most layers a share has to close to reach the search page: an album on
 * an artist page, the artist page, a See all list -- with one to spare.
 */
private const val MAX_DRILL_DEPTH = 4

@Composable
private fun TrackList(vm: LibraryViewModel, listState: LazyListState) {
    val tracks = vm.pagedTracks.collectAsLazyPagingItems()
    val nowPlaying by vm.nowPlaying.collectAsStateWithLifecycle()
    val state by vm.state.collectAsStateWithLifecycle()

    // "No tracks here yet" was being shown for three different things: an
    // empty list, a list still loading, and a query that THREW. The third is a
    // fault and the copy claimed it was normal, which is how a library that
    // was fine at the data layer -- 2132 rows, counted through the same joins
    // -- read as simply gone. Paging knows which of the three it is; nothing
    // was asking it.
    if (pagingBlocked(tracks, "No tracks here yet")) return

    var sheetFor by remember { mutableStateOf<TrackListItem?>(null) }
    var sheetEdited by remember { mutableStateOf(false) }
    var headerSheetFor by remember { mutableStateOf<TrackListItem?>(null) }

    // Asked per album as its header scrolls into view, not per row. Only a
    // couple of headers are on screen at once, so this is a handful of indexed
    // counts rather than a column on every track.
    val albumLoved = remember { mutableStateMapOf<Long, Boolean>() }
    var bulkCount by remember { mutableIntStateOf(0) }
    val editing by vm.editing.collectAsStateWithLifecycle()
    val bulkEditing by vm.bulkEditing.collectAsStateWithLifecycle()
    val pastCovers by vm.pastCovers.collectAsStateWithLifecycle()

    // Album-major orderings get one big cover per album instead of the same
    // thumbnail repeated down every row. The sort says whether it is one, so a
    // new album-major order needs no change here.
    //
    // Never on a See all list: it is in the search's order, where nearly every
    // row would start an album of its own.
    val grouped = state.searchList == null &&
        (state.trackSort.groupByAlbum || state.drillTitle != null)

    LazyColumn(Modifier.fillMaxSize(), state = listState) {
        items(count = tracks.itemCount, key = tracks.itemKey { it.id }) { index ->
            val row = tracks[index]
            // A row that has not loaded yet still takes up its space. Rendering
            // nothing would collapse it to zero height, which is exactly the
            // geometry problem placeholders exist to avoid.
            if (row == null) PlaceholderRow()
            row?.let { track ->
                // Collapsed albums still have to be paged in -- the boundaries
                // are only visible once the rows are loaded -- so this hides
                // the tracks rather than skipping the query.
                val collapsed =
                    if (state.focusedAlbum) !state.albumFocusExpanded
                    else grouped && state.albumCollapsed(track.albumId)

                if (grouped) {
                    // peek, not get: reading the previous row with the indexed
                    // accessor would tell Paging that row is in view and drag
                    // the load window backwards as you scroll.
                    val previous = if (index == 0) null else tracks.peek(index - 1)
                    // At index 0 there is genuinely no previous row, so the
                    // header belongs. Anywhere else a null previous means "not
                    // loaded yet", NOT "different album" -- inventing a header
                    // there would repeat one at every page boundary.
                    val newAlbum =
                        if (index == 0) true
                        else previous != null && previous.albumId != track.albumId
                    if (newAlbum) {
                        LaunchedEffect(track.albumId, track.loved) {
                            albumLoved[track.albumId] = vm.isAlbumLoved(track.albumId)
                        }
                        AlbumHeader(
                            track = track,
                            loved = albumLoved[track.albumId],
                            collapsed = collapsed,
                            onPlay = { vm.playFrom(track) },
                            onShuffle = { vm.shuffleAlbum(track.albumId) },
                            onToggleCollapsed = {
                                // In a focused album the same control means
                                // "show me the rest of the record" rather than
                                // "hide these", because there is nothing here
                                // worth hiding -- it is already the short list.
                                if (state.focusedAlbum) vm.toggleAlbumFocus()
                                else vm.toggleAlbumCollapsed(track.albumId)
                            },
                            onLongPress = { headerSheetFor = track },
                            onToggleLoved = {
                                val next = albumLoved[track.albumId] != true
                                albumLoved[track.albumId] = next
                                vm.toggleAlbumLoved(track.albumId, next)
                            },
                        )
                    }
                    // Only for genuine multi-disc sets, and only where the disc
                    // actually changes -- a single-disc album labelled "Disc 1"
                    // is noise. The list is already ordered by disc, so a
                    // boundary here is a real one.
                    if (!collapsed && track.albumDiscTotal > 1) {
                        val disc = track.discNo ?: 1
                        if (newAlbum || previous?.discNo != track.discNo) {
                            DiscHeader(disc)
                        }
                    }
                }
                if (!collapsed) {
                    TrackRow(
                        track = track,
                        isCurrent = track.title == nowPlaying.title,
                        showArtwork = !grouped,
                        onClick = { vm.playFrom(track) },
                        onLongClick = { sheetFor = track },
                        onToggleLoved = { vm.toggleLoved(track) },
                    )
                }
            }
        }
    }

    // Asked once when the sheet opens: whether to offer "undo my edits" is the
    // only thing that needs it, and querying per row would be a read per item.
    LaunchedEffect(sheetFor) {
        sheetEdited = sheetFor?.let { vm.isEdited(it.id) } ?: false
    }

    sheetFor?.let { track ->
        TrackActionSheet(
            track = track,
            edited = sheetEdited,
            onDismiss = { sheetFor = null },
            onPlayNext = { sheetFor = null; vm.playNext(track) },
            onAddToQueue = { sheetFor = null; vm.addToQueue(track) },
            onGoToAlbum = { sheetFor = null; vm.openAlbum(track.albumId, track.albumTitle) },
            onGoToArtist = { sheetFor = null; vm.openArtistByName(track.artistName) },
            onEdit = { sheetFor = null; vm.openTrackEditor(track) },
            onRevert = { sheetFor = null; vm.revertTrackEdits(track.id) },
            onRemove = { sheetFor = null; vm.removeTrack(track) },
            onArtworkPicked = { uri -> sheetFor = null; vm.setTrackArtwork(track, uri) },
        )
    }

    editing?.let { (track, state) ->
        // Asked once per target rather than per recomposition; an arrow that
        // does nothing is worse than one that is visibly disabled.
        var canPrev by remember(track.id) { mutableStateOf(false) }
        var canNext by remember(track.id) { mutableStateOf(false) }
        // Asked per album rather than per track: the checkbox says how many
        // files it will write, and that is a fact about the album.
        var knownGenres by remember { mutableStateOf(emptyList<String>()) }
        LaunchedEffect(track.id) {
            canPrev = vm.hasSiblingTrack(track, -1)
            canNext = vm.hasSiblingTrack(track, 1)
            knownGenres = vm.knownGenres()
            vm.clearPastCovers()
        }

        TrackEditDialog(
            trackId = track.id,
            initial = state.edits,
            source = state.source,
            tagState = state.tagState,
            artworkId = track.albumArtworkId,
            mimeType = state.mimeType,
            knownGenres = knownGenres,
            canGoPrevious = canPrev,
            canGoNext = canNext,
            onDismiss = vm::closeTrackEditor,
            onSave = { edits, cutFile -> vm.saveTrackEdits(track.id, edits, cutFile) },
            onFetchLyrics = { vm.fetchLyricsNow(track.id) },
            onStep = { edits, delta -> vm.stepTrackEditor(track, edits, delta) },
            onCoverSave = { vm.saveAlbumCoverFor(track) },
            onCoverRemove = { vm.removeAlbumCover(track) },
            onCoverPicked = { uri -> vm.setAlbumArtwork(track, uri) },
            onCoverMessage = vm::reportEditorMessage,
            pastCovers = pastCovers,
            onLoadPastCovers = { vm.loadPastCovers(track) },
            onSavePastCover = vm::savePastCover,
            onRestorePastCover = { cover -> vm.restorePastCover(track, cover) },
        )
    }

    headerSheetFor?.let { track ->
        AlbumHeaderSheet(
            track = track,
            onDismiss = { headerSheetFor = null },
            onPlayNext = { headerSheetFor = null; vm.playAlbumNext(track.albumId, track.albumTitle) },
            onAddToQueue = { headerSheetFor = null; vm.addAlbumToQueue(track.albumId, track.albumTitle) },
            onOpenAlbum = { headerSheetFor = null; vm.openAlbum(track.albumId, track.albumTitle) },
            onGoToArtist = { headerSheetFor = null; vm.openArtistByName(track.albumArtistName) },
            onBulkEdit = { headerSheetFor = null; vm.openAlbumBulkEditor(track) },
            onFetchLyrics = {
                headerSheetFor = null
                vm.fetchLyricsForAlbum(track.albumId, track.albumTitle)
            },
            onWriteMetadataFiles = {
                headerSheetFor = null
                vm.writeAlbumMetadataFiles(track.albumId)
            },
            onRemoveAlbum = {
                headerSheetFor = null
                vm.removeAlbum(track.albumId, track.albumTitle)
            },
            onArtworkPicked = { uri -> headerSheetFor = null; vm.setAlbumArtwork(track, uri) },
        )
    }

    // Counted once when the form opens rather than per recomposition: it is
    // only there to say "Edit 12 tracks" honestly.
    LaunchedEffect(bulkEditing) {
        bulkCount = bulkEditing?.let { vm.albumTrackCount(it.albumId) } ?: 0
    }

    bulkEditing?.let { track ->
        var canPrev by remember(track.albumId) { mutableStateOf(false) }
        var canNext by remember(track.albumId) { mutableStateOf(false) }
        LaunchedEffect(track.albumId) {
            canPrev = vm.hasSiblingAlbum(track, -1)
            canNext = vm.hasSiblingAlbum(track, 1)
            vm.clearPastCovers()
        }

        AlbumBulkEditDialog(
            albumId = track.albumId,
            albumTitle = track.albumTitle,
            trackCount = bulkCount,
            initialArtist = track.albumArtistName,
            artworkId = track.albumArtworkId,
            canGoPrevious = canPrev,
            canGoNext = canNext,
            onDismiss = vm::closeAlbumBulkEditor,
            onSave = { edits -> vm.applyAlbumEdits(track, edits) },
            onStep = { edits, delta -> vm.stepAlbumEditor(track, edits, delta) },
            onCoverSave = { vm.saveAlbumCoverFor(track) },
            onCoverRemove = { vm.removeAlbumCover(track) },
            onCoverPicked = { uri -> vm.setAlbumArtwork(track, uri) },
            onCoverMessage = vm::reportEditorMessage,
            pastCovers = pastCovers,
            onLoadPastCovers = { vm.loadPastCovers(track) },
            onSavePastCover = vm::savePastCover,
            onRestorePastCover = { cover -> vm.restorePastCover(track, cover) },
        )
    }
}

@Composable
private fun ArtistList(
    vm: LibraryViewModel,
    listState: LazyListState,
    gridState: LazyGridState,
    viewMode: ViewMode,
    /** The tab's list, or a search's See all. */
    source: Flow<PagingData<ArtistListItem>> = vm.pagedArtists,
) {
    val artists = source.collectAsLazyPagingItems()

    // Long-press target. Held here rather than in the ViewModel because it is
    // pure view state -- it should not survive a rotation mid-gesture.
    var sheetFor by remember { mutableStateOf<ArtistListItem?>(null) }
    var viewing by remember { mutableStateOf<ArtistListItem?>(null) }

    if (pagingBlocked(artists, "No artists yet")) return

    if (viewMode.isGrid) {
        // Fixed, not adaptive: how many across is the user's choice now, and an
        // adaptive minimum width would quietly overrule it on a wide screen.
        LazyVerticalGrid(
            columns = GridCells.Fixed(viewMode.columns),
            state = gridState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(count = artists.itemCount, key = artists.itemKey { it.id }) { index ->
                val cell = artists[index]
                if (cell == null) PlaceholderCell()
                cell?.let { artist ->
                    ArtistCell(
                        artist = artist,
                        dense = viewMode.columns >= 5,
                        onClick = { vm.openArtist(artist.id, artist.name) },
                        onLongClick = { sheetFor = artist },
                    )
                }
            }
        }
    } else {
        LazyColumn(Modifier.fillMaxSize(), state = listState) {
            items(count = artists.itemCount, key = artists.itemKey { it.id }) { index ->
                val row = artists[index]
                if (row == null) PlaceholderRow()
                row?.let { artist ->
                    ArtistRow(
                        artist = artist,
                        onClick = { vm.openArtist(artist.id, artist.name) },
                        onLongClick = { sheetFor = artist },
                    )
                }
            }
        }
    }

    sheetFor?.let { artist ->
        ArtworkSheet(
            target = artist.asTarget(),
            onDismiss = { sheetFor = null },
            onView = { sheetFor = null; viewing = artist },
            onSave = { sheetFor = null; vm.saveArtistPhoto(artist) },
            onPicked = { uri -> sheetFor = null; vm.setArtistPhoto(artist, uri) },
            onToggleAlternate = { useLogo ->
                sheetFor = null
                vm.setArtistPreferLogo(artist, useLogo)
            },
        )
    }

    viewing?.let { artist ->
        ArtworkViewer(target = artist.asTarget(), onDismiss = { viewing = null })
    }
}

@Composable
private fun AlbumList(
    vm: LibraryViewModel,
    listState: LazyListState,
    /** The tab's list, or a search's See all. */
    source: Flow<PagingData<AlbumListItem>> = vm.pagedAlbums,
) {
    val albums = source.collectAsLazyPagingItems()

    var sheetFor by remember { mutableStateOf<AlbumListItem?>(null) }
    var viewing by remember { mutableStateOf<AlbumListItem?>(null) }

    if (pagingBlocked(albums, "No albums yet")) return

    LazyColumn(Modifier.fillMaxSize(), state = listState) {
        items(count = albums.itemCount, key = albums.itemKey { it.id }) { index ->
            val row = albums[index]
            if (row == null) PlaceholderRow()
            row?.let { album ->
                AlbumRow(
                    album = album,
                    onClick = { vm.openAlbum(album.id, album.title) },
                    onLongClick = { sheetFor = album },
                )
            }
        }
    }

    sheetFor?.let { album ->
        ArtworkSheet(
            target = album.asTarget(),
            onDismiss = { sheetFor = null },
            onView = { sheetFor = null; viewing = album },
            onSave = { sheetFor = null; vm.saveAlbumCover(album) },
            onPicked = { uri -> sheetFor = null; vm.setAlbumCover(album, uri) },
        )
    }

    viewing?.let { album ->
        ArtworkViewer(target = album.asTarget(), onDismiss = { viewing = null })
    }
}

internal fun ArtistListItem.asTarget(): ArtworkTarget {
    // Captured locally: Kotlin will not smart-cast a property declared in
    // another module, because it cannot prove the getter is stable.
    val logo = logoArtworkId
    val photo = artworkId
    val showingLogo = preferLogo && logo != null
    return ArtworkTarget(
        title = name,
        subtitle = null,
        artworkId = if (showingLogo) logo else photo,
        noun = if (showingLogo) "logo" else "photo",
        alternate = if (logo != null && photo != null) {
            ArtworkTarget.Alternate(usingLogo = showingLogo)
        } else null,
    )
}

/** What the row actually draws: the chosen image, falling back to the other. */
private fun ArtistListItem.displayArtworkId(): String? =
    if (preferLogo) logoArtworkId ?: artworkId else artworkId ?: logoArtworkId

internal fun AlbumListItem.asTarget() =
    ArtworkTarget(title = title, subtitle = artistName, artworkId = artworkId, noun = "cover")

@Composable
private fun PlaylistList(vm: LibraryViewModel) {
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            ListItem(
                modifier = Modifier.clickable { vm.openLoved() },
                headlineContent = { Text("Loved") },
                supportingContent = { Text("Tracks you have hearted") },
                leadingContent = {
                    Icon(
                        Icons.Filled.Favorite,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                },
            )
        }
        item {
            ListItem(
                headlineContent = {
                    Text("Custom playlists", color = MaterialTheme.colorScheme.onSurfaceVariant)
                },
                supportingContent = { Text("Coming in a later phase") },
            )
        }
    }
}

@Composable
@OptIn(ExperimentalFoundationApi::class)
internal fun TrackRow(
    track: TrackListItem,
    isCurrent: Boolean,
    showArtwork: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onToggleLoved: () -> Unit,
    /**
     * In place of the heart. The search page puts what the row can do there,
     * so the column reads the same all the way down its groups.
     */
    trailing: (@Composable () -> Unit)? = null,
) {
    ListItem(
        modifier = Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick),
        headlineContent = {
            Text(
                track.title,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = if (isCurrent) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurface,
            )
        },
        supportingContent = {
            Text(
                "${track.artistName} · ${track.albumTitle}",
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        leadingContent = {
            if (showArtwork) {
                Artwork(track.artworkId)
            } else {
                // The track number takes the artwork's place, which is what
                // makes a grouped album read as a track listing.
                Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                    Text(
                        track.trackNo?.toString().orEmpty(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        trailingContent = {
            if (trailing != null) {
                trailing()
            } else {
                IconButton(onClick = onToggleLoved) {
                    Icon(
                        if (track.loved) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                        contentDescription = if (track.loved) "Remove from Loved" else "Add to Loved",
                        tint = if (track.loved) MaterialTheme.colorScheme.primary
                               else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
    )
}

@Composable
@OptIn(ExperimentalFoundationApi::class)
internal fun ArtistRow(
    artist: ArtistListItem,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    trailing: (@Composable () -> Unit)? = null,
) {
    ListItem(
        modifier = Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick),
        headlineContent = { Text(artist.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = {
            Text("${artist.albumCount} albums · ${artist.trackCount} tracks")
        },
        leadingContent = { Artwork(artist.displayArtworkId(), circular = true) },
        trailingContent = trailing,
    )
}

/**
 * One artist as a round picture with their name underneath.
 *
 * The circle is the whole point of the grid -- a square would just be a
 * smaller list row. Falls back to a tinted disc with an icon so a shelf of
 * artists stays an even grid rather than a ragged one.
 */
@Composable
@OptIn(ExperimentalFoundationApi::class)
private fun ArtistCell(
    artist: ArtistListItem,
    /** Five across leaves a circle too small to carry a name at body size. */
    dense: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val ctx = LocalContext.current
    Column(
        Modifier
            .clip(MaterialTheme.shapes.medium)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val artworkId = artist.displayArtworkId()
        if (artworkId != null) {
            AsyncImage(
                model = ArtworkProvider.uri(ctx, artworkId, size = 320),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .clip(CircleShape),
            )
        } else {
            Box(
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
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

        Spacer(Modifier.height(if (dense) 4.dp else 8.dp))
        Text(
            artist.name,
            style = if (dense) MaterialTheme.typography.labelSmall
                    else MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 2.dp),
        )
    }
}

@Composable
@OptIn(ExperimentalFoundationApi::class)
internal fun AlbumRow(
    album: AlbumListItem,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    trailing: (@Composable () -> Unit)? = null,
) {
    ListItem(
        modifier = Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick),
        headlineContent = {
            Text(
                albumTitleWithYear(album.title, album.year),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        supportingContent = {
            Text("${album.artistName} · ${album.trackCount} tracks",
                 maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
        leadingContent = { Artwork(album.artworkId) },
        trailingContent = trailing,
    )
}

@Composable
private fun Artwork(artworkId: String?, circular: Boolean = false) {
    val ctx = LocalContext.current
    val shape = if (circular) MaterialTheme.shapes.extraLarge else MaterialTheme.shapes.small

    // Captured locally: Kotlin will not smart-cast a property declared in
    // another module, because it cannot prove the getter is stable.
    val id = artworkId
    if (id != null) {
        AsyncImage(
            // content:// rather than a bitmap. The same URI the car will use --
            // Android Auto cannot take bitmaps, so both surfaces share one path.
            model = ArtworkProvider.uri(ctx, id, size = 320),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(44.dp).clip(shape),
        )
    } else {
        Surface(Modifier.size(44.dp), shape = shape, color = MaterialTheme.colorScheme.surfaceVariant) {}
    }
}

@Composable
private fun MiniPlayer(
    title: String,
    artist: String,
    isPlaying: Boolean,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onExpand: () -> Unit,
) {
    Surface(tonalElevation = 3.dp) {
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onExpand)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                     style = MaterialTheme.typography.titleMedium)
                Text(artist, maxLines = 1, overflow = TextOverflow.Ellipsis,
                     style = MaterialTheme.typography.bodyMedium,
                     color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = onToggle) {
                Icon(
                    if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    contentDescription = if (isPlaying) "Pause" else "Play",
                )
            }
            IconButton(onClick = onNext) {
                Icon(Icons.Filled.SkipNext, contentDescription = "Next")
            }
        }
    }
}

@Composable
private fun EmptyState(message: String, onTap: (() -> Unit)? = null) {
    Column(
        Modifier
            .fillMaxSize()
            .then(if (onTap != null) Modifier.clickable(onClick = onTap) else Modifier)
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            message,
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
        // Suppressed when the caller has already explained itself. "Connect
        // Google Drive" under a database error is advice for a different
        // problem, and following it would make this one worse.
        if (onTap == null && !message.contains("Loading")) {
            Spacer(Modifier.height(8.dp))
            Text(
                "Connect Google Drive in settings, then refresh your library.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/**
 * Stands in for a row Paging has not fetched yet.
 *
 * Deliberately blank rather than a shimmer: these sit well outside the
 * viewport almost always -- prefetchDistance pulls the real rows in thirty
 * ahead -- so the only job here is to occupy the right amount of space so the
 * scrollbar and the scroll position stay honest.
 */
@Composable
private fun PlaceholderRow() {
    Spacer(Modifier.fillMaxWidth().height(PLACEHOLDER_ROW_HEIGHT))
}

@Composable
private fun PlaceholderCell() {
    Spacer(Modifier.fillMaxWidth().aspectRatio(1f))
}

/** Matches a ListItem with two lines of text, which is what every row here is. */
private val PLACEHOLDER_ROW_HEIGHT = 72.dp

/**
 * An album opened from the library: your tracks, and above them a fold that
 * opens the WHOLE album, in order, from the catalogues -- what you have
 * where it falls, the rest with a + -- and folds back to only yours.
 *
 * The fold-out is the album sheet's own state ([AddMusicViewModel.foldOutAlbum])
 * drawn here instead, so every add works exactly as it does on the search
 * page. It goes when the album is left, so it cannot open as a sheet over
 * whatever comes next.
 */
@Composable
private fun AlbumDrill(albumId: Long, title: String, vm: LibraryViewModel, addVm: AddMusicViewModel) {
    var open by rememberSaveable(albumId) { mutableStateOf(false) }
    val album by addVm.album.collectAsStateWithLifecycle()
    val inline by addVm.albumInline.collectAsStateWithLifecycle()
    val ledger by addVm.ledger.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    LaunchedEffect(albumId, open) {
        if (open) {
            addVm.foldOutAlbum(title, vm.albumArtistName(albumId).orEmpty())
        } else if (addVm.albumInline.value) {
            addVm.closeAlbum()
        }
    }
    DisposableEffect(albumId) {
        onDispose { if (addVm.albumInline.value) addVm.closeAlbum() }
    }

    Column(Modifier.fillMaxSize()) {
        ListItem(
            headlineContent = { Text(if (open) "Show only yours" else "Show the whole album") },
            supportingContent = {
                if (!open) Text("Every track in order, with the ones you have not got yet to add")
            },
            leadingContent = {
                Icon(if (open) Icons.Filled.UnfoldLess else Icons.Filled.UnfoldMore, contentDescription = null)
            },
            modifier = Modifier.clickable { open = !open },
        )
        HorizontalDivider()

        Box(Modifier.weight(1f)) {
            val whole = album?.takeIf { inline }
            if (!open) {
                TrackList(vm, rememberLazyListState())
            } else if (whole == null || whole.loading) {
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp))
            } else {
                WholeAlbum(
                    album = whole,
                    ledger = ledger,
                    addVm = addVm,
                    onPlay = { vm.playAlbumFrom(it) },
                    onFound = { jobs ->
                        scope.launch { addVm.findAdded(jobs)?.let { vm.revealTrack(it, false) } }
                    },
                )
            }
        }
    }
}

@Composable
private fun WholeAlbum(
    album: AlbumUiState,
    ledger: AddLedger,
    addVm: AddMusicViewModel,
    onPlay: (Long) -> Unit,
    onFound: (List<DownloadStatus>) -> Unit,
) {
    LazyColumn(Modifier.fillMaxSize()) {
        album.message?.let { message ->
            item(key = "message") {
                Text(
                    message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
            }
        }
        if (album.missing.isNotEmpty()) {
            item(key = "missing") {
                TextButton(onClick = addVm::addMissing, modifier = Modifier.padding(horizontal = 8.dp)) {
                    Text("Add ${album.missing.size} missing")
                }
            }
        }
        // Keyed on the index, as the sheet's are: disc and position are not
        // unique on a vinyl tracklist, and a duplicate key is a crash.
        items(album.tracks.size, key = { it }) { index ->
            val row = album.tracks[index]
            val track = row.track
            val url = addVm.searchUrlFor(track, album.artist)
            val held = row.heldId
            ListItem(
                headlineContent = {
                    Text(
                        track.title,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        // Yours at full strength here: this is your library,
                        // and the gaps are the thing to see.
                        color = if (row.inLibrary) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                },
                supportingContent = {
                    Text(
                        listOfNotNull(
                            if (row.inLibrary) "In your library" else "Not in your library",
                            track.artist.takeIf { it != album.artist && it.isNotBlank() },
                        ).joinToString(" · "),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                leadingContent = {
                    Text(
                        "${track.position}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
                trailingContent = {
                    AddStateButton(
                        state = if (held != null) AddState.Ready(held) else ledger.forUrl(url),
                        onAdd = { addVm.addTrack(track) },
                        onPlay = onPlay,
                        onFound = { onFound(ledger.jobsForUrl(url)) },
                        onFailed = addVm::showFailure,
                    )
                },
            )
        }
    }
}

