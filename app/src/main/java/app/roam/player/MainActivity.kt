package app.roam.player

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.activity.enableEdgeToEdge
import app.roam.core.designsystem.RoamTheme
import app.roam.data.acquire.ManualQuery
import app.roam.data.acquire.YoutubeLink
import app.roam.player.ui.RoamNavHost
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    // Instantiating it runs the launch-time sync and update check. Activity
    // scoped, so a rotation does not re-trigger either.
    private val startup: StartupViewModel by viewModels()

    /**
     * A video id shared in from another app, waiting to be queued.
     *
     * Held as Compose state rather than read from the intent inside the
     * composable: the intent is not observable, so a share arriving while Roam
     * is already open would never recompose anything.
     */
    private var sharedVideoId by mutableStateOf<String?>(null)

    /**
     * Any other link shared in -- SoundCloud, Bandcamp, a playlist, a
     * catalogue's page -- for the search box, where it is read as a pasted one
     * is (docs/SEARCH.md, "Links and ids").
     */
    private var sharedLink by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        startup   // touch it so the ViewModel is created
        requestNotificationPermission()
        // Only on a fresh start. A rotation recreates the activity with the
        // SAME intent, so reading it again would offer a share that was
        // already handled -- clearing the state in onSharedHandled cannot
        // reach an intent the system hands back.
        if (savedInstanceState == null) readShare(intent)

        setContent {
            RoamTheme {
                RoamNavHost(
                    sharedVideoId = sharedVideoId,
                    onSharedHandled = { sharedVideoId = null },
                    sharedLink = sharedLink,
                    onSharedLinkHandled = { sharedLink = null },
                )
            }
        }
    }

    /**
     * The activity is singleTop, so a share while Roam is ALREADY open reuses
     * this instance and onCreate never runs again. Without this the second
     * share of the session is silently dropped -- and the first one is the only
     * one anybody tests.
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        readShare(intent)
    }

    /**
     * One YouTube video is offered for adding straight away, as it always
     * was. Anything else with a link in it opens the search page on that
     * link, because there is no one video to offer: a playlist is rows to
     * choose from, and a catalogue's page names a record rather than a file.
     */
    private fun readShare(intent: Intent?) {
        val text = sharedText(intent) ?: return
        val videoId = YoutubeLink.videoId(text)
        if (videoId != null) {
            sharedVideoId = videoId
            return
        }
        ManualQuery.linkIn(text)?.let { sharedLink = it }
    }

    /**
     * YouTube shares a link as EXTRA_TEXT, sometimes with the title in front of
     * it. EXTRA_SUBJECT holds the title alone on some apps, which is no use
     * here, so only the text is read.
     */
    private fun sharedText(intent: Intent?): String? =
        if (intent?.action == Intent.ACTION_SEND) {
            intent.getStringExtra(Intent.EXTRA_TEXT)
        } else null

    /**
     * Media playback runs as a foreground service, which needs a notification.
     * Without this permission on Android 13+ the notification is suppressed and
     * the transport controls never appear on the lock screen.
     */
    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT < 33) return
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { /* optional */ }
}
