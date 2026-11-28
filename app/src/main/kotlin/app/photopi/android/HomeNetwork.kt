package app.photopi.android

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import app.photopi.core.Addresses
import java.net.Inet4Address
import java.net.InetAddress

enum class Route {
    /** On the Pi's own network. */
    HOME,

    /** Away from home, through Tailscale. */
    TAILSCALE,

    /** Not reachable: nothing is attempted. */
    AWAY,
}

/**
 * Decides whether this phone is on the same local network as the Pi:
 * it has Wi-Fi (or Ethernet), and the Pi's address is inside that network's
 * subnet, so traffic goes straight across the home LAN, never over mobile
 * data. The TLS layer then proves the other end really is *your* Pi.
 * No location permission or Wi-Fi name needed (a name anyone can copy).
 */
class HomeNetwork(context: Context, private val settings: Settings) {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)

    enum class Status { HOME, NO_LOCAL_NETWORK, OTHER_NETWORK }

    private data class Snapshot(val hasLocal: Boolean, val subnets: List<Pair<Long, Int>>, val tailscale: Boolean)

    @Suppress("DEPRECATION") // allNetworks is the simplest synchronous view, fine for a background check
    private fun snapshot(): Snapshot {
        var hasLocal = false
        var tailscale = false
        val subnets = ArrayList<Pair<Long, Int>>()
        for (network in connectivity.allNetworks) {
            val caps = connectivity.getNetworkCapabilities(network) ?: continue
            val props = connectivity.getLinkProperties(network) ?: continue
            val ipv4 = props.linkAddresses.mapNotNull { link ->
                (link.address as? Inet4Address)?.let { toLong(it) to link.prefixLength }
            }
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                if (ipv4.any { Addresses.isTailscaleIPv4(it.first) }) tailscale = true
                continue
            }
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) {
                hasLocal = true
                subnets += ipv4
            }
        }
        return Snapshot(hasLocal, subnets, tailscale)
    }

    fun status(host: String): Status {
        val snap = snapshot()
        if (!snap.hasLocal) return Status.NO_LOCAL_NETWORK
        val literal = Addresses.parseIPv4(host)
        if (literal == null) {
            // A hostname would be looked up on whatever network we're on, announcing
            // it to strangers' networks. Only resolve it where we last reached the Pi.
            val home = rememberedHome()
            if (home != null && snap.subnets.none { it.second == home.second && Addresses.sameSubnet(it.first, home.first, it.second) }) {
                return Status.OTHER_NETWORK
            }
        }
        val server = literal ?: resolve(host) ?: return Status.OTHER_NETWORK
        return if (snap.subnets.any { Addresses.sameSubnet(it.first, server, it.second) }) Status.HOME else Status.OTHER_NETWORK
    }

    fun tailscaleConnected(): Boolean = snapshot().tailscale

    /** Which way to reach the Pi right now. */
    fun route(): Route {
        val prefs = settings.value
        if (!prefs.homeOnly) return if (prefs.wifiOnly && !snapshot().hasLocal) Route.AWAY else Route.HOME
        val status = status(prefs.host)
        if (status == Status.HOME) return Route.HOME
        if (!prefs.remoteUploads || !Addresses.isTailscale(prefs.remoteHost) || !tailscaleConnected()) return Route.AWAY
        // Only mobile data available and it isn't allowed: wait for Wi-Fi.
        if (status == Status.NO_LOCAL_NETWORK && !prefs.cellularWhenAway) return Route.AWAY
        return Route.TAILSCALE
    }

    /** Records the local subnet the Pi was reached on (after an authenticated connection). */
    fun rememberHome(host: String) {
        val server = Addresses.parseIPv4(host) ?: resolve(host) ?: return
        val net = snapshot().subnets.firstOrNull { Addresses.sameSubnet(it.first, server, it.second) } ?: return
        settings.putLong("home.network", net.first)
        settings.putLong("home.prefix", net.second.toLong())
    }

    private fun rememberedHome(): Pair<Long, Int>? {
        val prefix = settings.getLong("home.prefix").toInt()
        if (prefix !in 1..32) return null
        return settings.getLong("home.network") to prefix
    }

    private fun resolve(host: String): Long? = try {
        InetAddress.getAllByName(host).firstOrNull { it is Inet4Address }?.let { toLong(it as Inet4Address) }
    } catch (e: Exception) {
        null
    }

    private fun toLong(address: Inet4Address): Long =
        address.address.fold(0L) { acc, byte -> (acc shl 8) or (byte.toLong() and 0xFF) }
}
