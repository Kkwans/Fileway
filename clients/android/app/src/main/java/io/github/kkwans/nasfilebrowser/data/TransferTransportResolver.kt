package io.github.kkwans.nasfilebrowser.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import io.github.kkwans.nasfilebrowser.core.EmbeddedNetwork
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.util.concurrent.ConcurrentHashMap

/**
 * Process-wide helper to resolve the effective network transport (DIRECT vs TAILNET)
 * for both interactive sessions and background file/media transfers.
 * Keeps single-address LAN profiles working seamlessly over Tailscale on cellular networks.
 */
object TransferTransportResolver {
    private val activeProfileTransports = ConcurrentHashMap<String, ConnectionMode>()

    fun setActiveTransport(profileId: String, mode: ConnectionMode) {
        if (profileId.isNotBlank()) activeProfileTransports[profileId] = mode
    }

    fun clearActiveTransport(profileId: String) {
        if (profileId.isNotBlank()) activeProfileTransports.remove(profileId)
    }

    fun activeTransport(profileId: String): ConnectionMode? =
        profileId.takeIf { it.isNotBlank() }?.let { activeProfileTransports[it] }

    fun isPrivateLanAddress(address: String): Boolean {
        val host = runCatching { URI(address.trim()).host?.lowercase() }.getOrNull() ?: return false
        if (host == "localhost" || host.endsWith(".local") || host.endsWith(".lan") || host.startsWith("127.")) return true
        if (host.startsWith("192.168.") || host.startsWith("10.")) return true
        if (host.startsWith("172.")) {
            val second = host.split('.').getOrNull(1)?.toIntOrNull() ?: return false
            if (second in 16..31) return true
        }
        return false
    }

    fun isOnWifiOrEthernet(context: Context): Boolean {
        val cm = context.applicationContext.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    fun hasSystemVpn(context: Context): Boolean {
        val cm = context.applicationContext.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
    }

    suspend fun isTcpReachable(address: String, timeoutMs: Int): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val uri = URI(address.trim())
            val host = uri.host ?: return@runCatching false
            val port = when {
                uri.port > 0 -> uri.port
                uri.scheme.equals("https", ignoreCase = true) -> 443
                else -> 80
            }
            Socket().use { socket ->
                socket.connect(InetSocketAddress(host, port), timeoutMs)
            }
            true
        }.getOrDefault(false)
    }

    suspend fun resolveTransferTransport(
        context: Context,
        profile: ServerProfile,
        network: EmbeddedNetwork,
    ): ConnectionMode {
        if (profile.network == ConnectionMode.TAILNET) return ConnectionMode.TAILNET
        if (profile.network == ConnectionMode.DIRECT && isPrivateLanAddress(profile.address)) {
            if (activeProfileTransports[profile.id] == ConnectionMode.TAILNET) {
                return ConnectionMode.TAILNET
            }
            val onLanLink = isOnWifiOrEthernet(context)
            val reachable = if (onLanLink) isTcpReachable(profile.address, timeoutMs = 400)
            else if (hasSystemVpn(context)) isTcpReachable(profile.address, timeoutMs = 500)
            else false
            if (!reachable) {
                val hasTailnet = network.hasSavedAccount() || runCatching { network.status() }.getOrNull()
                    ?.let { it.authenticated || it.connected || it.state in setOf("Starting", "Running") } == true
                if (hasTailnet) return ConnectionMode.TAILNET
            }
        }
        return profile.network
    }

    suspend fun ensureTailnetReadyForTransfer(network: EmbeddedNetwork, timeoutMs: Long = 15_000L) {
        var state = network.start()
        if (!state.connected && state.state !in setOf("NeedsLogin", "NeedsMachineAuth", "Error")) {
            withTimeoutOrNull(timeoutMs) {
                while (!state.connected && state.state !in setOf("NeedsLogin", "NeedsMachineAuth", "Error")) {
                    delay(150L)
                    state = network.status()
                }
            }
        }
        check(state.connected) { "内嵌 Tailscale 尚未连接，请先完成登录或检查网络后重试" }
    }
}
