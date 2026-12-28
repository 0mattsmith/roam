package app.roam.player.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.navigation.NavType
import androidx.navigation.navArgument
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import app.roam.feature.library.LibraryRoute
import app.roam.feature.nowplaying.NowPlayingRoute
import app.roam.feature.settings.FrozenTracksRoute
import app.roam.feature.settings.RemovedTracksRoute
import app.roam.feature.settings.SettingsRoute

object Routes {
    const val LIBRARY = "library"
    /** The library, told to jump to one track. Both arguments optional. */
    const val LIBRARY_AT = "library?track={track}&edit={edit}"
    fun libraryAt(trackId: Long, edit: Boolean) = "library?track=$trackId&edit=$edit"
    const val SETTINGS = "settings"
    const val REMOVED = "settings/removed"
    const val FROZEN = "settings/frozen"
}

/**
 * The hardware/gesture Back button is handled by NavHost, which pops this back
 * stack. The on-screen arrows call the same `back` lambda, so both routes
 * through the app behave identically -- important for anyone using the
 * three-button navigation bar rather than gestures.
 *
 * `launchSingleTop` stops a screen stacking on itself if a button is
 * double-tapped, which would otherwise need two presses of Back to escape.
 */
@Composable
fun RoamNavHost(
    /** Set when another app shared a YouTube video into Roam. */
    sharedVideoId: String? = null,
    onSharedHandled: () -> Unit = {},
    /** Any other shared link, for the search box. */
    sharedLink: String? = null,
    onSharedLinkHandled: () -> Unit = {},
) {
    val nav = rememberNavController()

    // A share comes home to the library wherever the app happened to be: the
    // search page and its Adding list are part of it (docs/SEARCH.md). Popped
    // back to rather than navigated to, because the library is the start
    // destination and already on the stack -- a second copy would sit behind
    // whatever was open.
    LaunchedEffect(sharedVideoId, sharedLink) {
        if (sharedVideoId != null || sharedLink != null) {
            nav.popBackStack(Routes.LIBRARY_AT, inclusive = false)
        }
    }

    // Pop only if this destination is still the current one. Without the guard
    // a fast double-tap on a Back arrow pops twice and skips a screen.
    val back: () -> Unit = { if (!nav.popBackStack()) Unit }

    fun go(route: String) = nav.navigate(route) { launchSingleTop = true }

    // A Column rather than an overlay: the banner sits below the content so it
    // cannot cover the mini-player or a screen's own bottom bar.
    //
    // navigationBarsPadding applies once, here, so whatever happens to be
    // bottom-most clears the system bar. Putting it on the mini-player and the
    // banner separately would double up whenever both are visible.
    Column(
        Modifier
            .fillMaxSize()
            .navigationBarsPadding()
    ) {
        NavHost(
            navController = nav,
            startDestination = Routes.LIBRARY_AT,
            modifier = Modifier.weight(1f),
        ) {
            composable(
                Routes.LIBRARY_AT,
                arguments = listOf(
                    navArgument("track") { type = NavType.StringType; nullable = true; defaultValue = null },
                    navArgument("edit") { type = NavType.BoolType; defaultValue = false },
                ),
            ) { entry ->
                // Now Playing is an overlay ON the library, not a destination of
                // its own. As a route the NavHost disposes the library while it
                // is showing, so dragging the panel down would reveal the window
                // background rather than the list you came from -- and revealing
                // what is behind is the whole point of the gesture.
                var playerExpanded by rememberSaveable { mutableStateOf(false) }

                Box(Modifier.fillMaxSize()) {
                    LibraryRoute(
                        revealTrackId = entry.arguments?.getString("track")?.toLongOrNull(),
                        revealForEditing = entry.arguments?.getBoolean("edit") == true,
                        onOpenPlayer = { playerExpanded = true },
                        onOpenSettings = { go(Routes.SETTINGS) },
                        sharedVideoId = sharedVideoId,
                        onSharedHandled = onSharedHandled,
                        sharedLink = sharedLink,
                        onSharedLinkHandled = onSharedLinkHandled,
                    )

                    if (playerExpanded) {
                        // Back collapses the panel before it leaves the screen,
                        // matching what the drag and the chevron do.
                        BackHandler { playerExpanded = false }
                        NowPlayingRoute(onCollapse = { playerExpanded = false })
                    }
                }
            }
            composable(Routes.SETTINGS) {
                SettingsRoute(
                    onBack = back,
                    onOpenRemoved = { go(Routes.REMOVED) },
                    onOpenFrozen = { go(Routes.FROZEN) },
                )
            }
            composable(Routes.REMOVED)     { RemovedTracksRoute(onBack = back) }
            composable(Routes.FROZEN) {
                FrozenTracksRoute(
                    onBack = back,
                    // Straight into the editor for that track. Roam has
                    // nothing left to offer these files; a person does.
                    //
                    // popUpTo: the library is the start destination and
                    // already on the stack, so launchSingleTop would not match
                    // it and a second copy would be pushed behind Settings.
                    onOpenTrack = { id ->
                        nav.navigate(Routes.libraryAt(id, edit = true)) {
                            popUpTo(Routes.LIBRARY_AT) { inclusive = true }
                        }
                    },
                )
            }
        }

        // Work somebody started in Settings and walked away from. Above the
        // banner because it is transient and the banner is not.
        //
        // Tracks that need a look have no bar of their own down here: a bar
        // over every screen for something that waits happily was in the way
        // more than it helped. Settings -> Library counts them, in red.
        ConsolidateProgressHost()

        UpdateBannerHost()
    }
}
