package io.github.kkwans.nasfilebrowser.core

import android.content.Context
import android.util.Base64
import io.github.kkwans.nasfilebrowser.data.CredentialVault
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class NetworkState(
    val state: String = "Unconfigured",
    val authUrl: String = "",
    val ips: List<String> = emptyList(),
    val acceptSubnets: Boolean = false,
    val health: List<String> = emptyList(),
    val error: String? = null,
    val authenticated: Boolean = false,
    val activeConnections: ActiveConnections? = null,
) {
    val connected get() = state == "Running"
    val canLogout get() = authenticated && state != "Starting"
    val label get() = when (state) {
        "Running" -> "已连接"
        "NeedsLogin" -> "等待登录"
        "NeedsMachineAuth" -> "等待设备批准"
        "Starting" -> "正在连接"
        "Error" -> "连接失败"
        "Stopped", "Configured", "Unconfigured", "Closed" -> "未连接"
        else -> "正在准备连接"
    }
}

data class ActivePeerSummary(val ip: String, val mode: String, val txBytes: Long = 0L, val rxBytes: Long = 0L)

data class ActiveConnections(
    val direct: Int,
    val derp: Int,
    val peerRelay: Int,
    val unknown: Int,
    val totalTxBytes: Long = 0L,
    val totalRxBytes: Long = 0L,
    val peers: List<ActivePeerSummary> = emptyList(),
) {
    /** Match only by exact peer IP without exposing the IP string in UI or logs. */
    fun modeForHost(host: String?): String? {
        val target = host?.trim().orEmpty()
        if (target.isEmpty()) return null
        return peers.firstOrNull { it.ip == target }?.mode
    }
}

internal fun parseActiveConnections(status: JSONObject): ActiveConnections? {
    // Go uses omitempty for zero active peers. Older bridges also omit the field.
    val peers = status.optJSONArray("connections") ?: return null
    var direct = 0
    var derp = 0
    var peerRelay = 0
    var unknown = 0
    var totalTx = 0L
    var totalRx = 0L
    val summaries = ArrayList<ActivePeerSummary>(peers.length())
    for (index in 0 until peers.length()) {
        val peer = peers.optJSONObject(index) ?: return null
        val mode = when (peer.opt("mode")) {
            "direct" -> { direct++; "direct" }
            "derp" -> { derp++; "derp" }
            "peer-relay" -> { peerRelay++; "peer-relay" }
            else -> { unknown++; "unknown" }
        }
        val tx = peer.optLong("txBytes", 0L).coerceAtLeast(0L)
        val rx = peer.optLong("rxBytes", 0L).coerceAtLeast(0L)
        totalTx += tx
        totalRx += rx
        val ip = peer.optString("ip", "").trim()
        if (ip.isNotEmpty()) summaries += ActivePeerSummary(ip, mode, tx, rx)
    }
    return ActiveConnections(direct, derp, peerRelay, unknown, totalTx, totalRx, summaries)
}

class EmbeddedNetwork(context: Context) {
    private val application = context.applicationContext
    private val mutex = Mutex()
    private suspend fun ensureConfigured() = mutex.withLock {
        AndroidNetworkPlatform.refresh(application)
        val status = NativeTransport.call(JSONObject().put("op", "network_status")) as JSONObject
        if (status.optString("state") != "Unconfigured") return@withLock
        val keyAndName = withContext(Dispatchers.IO) {
            val vault = CredentialVault(application)
            val identity = vault.read("installation-id")?.toString(Charsets.UTF_8) ?: UUID.randomUUID().toString().also { vault.write("installation-id", it.toByteArray()) }
            val key = vault.nodeDataKey()
            val encoded = Base64.encodeToString(key, Base64.NO_WRAP); key.fill(0)
            encoded to "nfb-android-${identity.take(8)}"
        }
        NativeTransport.call(JSONObject().put("op", "network_configure")
            .put("stateDir", File(application.noBackupFilesDir, "tailnet").absolutePath)
            .put("hostname", keyAndName.second).put("storageKey", keyAndName.first))
    }
    suspend fun status(): NetworkState { ensureConfigured(); return parse(NativeTransport.call(JSONObject().put("op", "network_status")) as JSONObject) }
    suspend fun start(): NetworkState { ensureConfigured(); return parse(NativeTransport.call(JSONObject().put("op", "network_start")) as JSONObject) }
    suspend fun stop() { NativeTransport.call(JSONObject().put("op", "network_stop")) }
    suspend fun logout() { NativeTransport.call(JSONObject().put("op", "network_logout")) }
    private fun parse(json: JSONObject): NetworkState {
        fun strings(key: String): List<String> { val values = json.optJSONArray(key) ?: return emptyList(); return (0 until values.length()).map { values.optString(it) } }
        return NetworkState(
            json.optString("state"), json.optString("authUrl"), strings("ips"),
            json.optBoolean("acceptSubnets"), strings("health"),
            authenticated = json.optBoolean("authenticated"),
            activeConnections = parseActiveConnections(json),
        )
    }
}
