package app.roam.feature.player

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Whether there is a network worth trying, and whether it is metered.
 *
 * "Worth trying", not "working". A phone in a dead spot often still holds a
 * nominal connection, so `connected` is an invitation to attempt something,
 * never a promise that it will work. Failures are what back off.
 */
data class NetworkState(val connected: Boolean, val metered: Boolean) {
    companion object {
        val NONE = NetworkState(connected = false, metered = true)
    }
}

/**
 * The default network, as the player's own requests see it.
 *
 * Registered once for the life of the process. The default network is the one
 * a request with no network specified goes out on, so its changes are the only
 * ones that matter here -- including on wireless Android Auto, where the phone
 * joins the car's wifi but that network carries no internet and so never
 * becomes the default.
 */
@Singleton
class NetworkMonitor @Inject constructor(
    @ApplicationContext ctx: Context,
) {
    private val manager: ConnectivityManager? = ctx.getSystemService(ConnectivityManager::class.java)

    private val _state = MutableStateFlow(current())
    val state: StateFlow<NetworkState> = _state.asStateFlow()

    /** The default network as last announced. Callbacks arrive on one thread. */
    @Volatile private var network: Network? = null

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            this@NetworkMonitor.network = network
        }

        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            this@NetworkMonitor.network = network
            _state.value = from(networkCapabilities)
        }

        override fun onLost(network: Network) {
            // Only the network we are on. When the default moves from wifi to
            // mobile, the loss of the old one can arrive after the new one.
            if (network == this@NetworkMonitor.network) {
                this@NetworkMonitor.network = null
                _state.value = NetworkState.NONE
            }
        }
    }

    init {
        // Throws without ACCESS_NETWORK_STATE, or past the per-app callback
        // limit. Neither should take playback down with it: an unwatched
        // network just means the prefetcher tries and backs off.
        runCatching { manager?.registerDefaultNetworkCallback(callback) }
    }

    private fun current(): NetworkState {
        val manager = manager ?: return NetworkState.NONE
        val active = manager.activeNetwork ?: return NetworkState.NONE
        val capabilities = manager.getNetworkCapabilities(active) ?: return NetworkState.NONE
        return from(capabilities)
    }

    /**
     * NOT_SUSPENDED rather than VALIDATED. Mobile data out of range is
     * reported suspended, which is exactly the signal wanted; validation fails
     * on some perfectly good networks and would hold the prefetcher back on
     * them for good.
     */
    private fun from(capabilities: NetworkCapabilities): NetworkState {
        val unmetered = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_TEMPORARILY_NOT_METERED))
        return NetworkState(
            connected = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_SUSPENDED),
            metered = !unmetered,
        )
    }
}
