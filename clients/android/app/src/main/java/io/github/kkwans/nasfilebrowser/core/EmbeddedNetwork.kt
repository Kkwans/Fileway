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

data class DerpRegionInfo(
    val id: Int,
    val code: String,
    val name: String,
    val custom: Boolean,
)

data class NetworkState(
    val state: String = "Unconfigured",
    val authUrl: String = "",
    val ips: List<String> = emptyList(),
    val acceptSubnets: Boolean = false,
    val health: List<String> = emptyList(),
    val error: String? = null,
    val authenticated: Boolean = false,
    val activeConnections: ActiveConnections? = null,
    val homeDerpId: Int = 0,
    val homeDerpCode: String = "",
    val homeDerpName: String = "",
    val homeDerpCustom: Boolean = false,
    val preferCustomDerp: Boolean = true,
    val customDerps: List<DerpRegionInfo> = emptyList(),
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
    val channelSummary: String? get() {
        if (!connected) return null
        val peer = activeConnections?.peers?.maxByOrNull { it.rxBytes + it.txBytes }
        return when (peer?.mode) {
            "direct" -> "P2P 打洞直连"
            "peer-relay" -> "Peer Relay 中转"
            "derp" -> {
                val region = peer.relayName.ifBlank { peer.relayCode }
                if (peer.relayCustom) "自建 DERP 中转" + (if (region.isNotBlank()) " · $region" else "")
                else "官方 DERP 中转" + (if (region.isNotBlank()) " · $region" else "")
            }
            else -> {
                val home = homeDerpName.ifBlank { homeDerpCode }
                if (home.isBlank()) null
                else if (homeDerpCustom) "默认中继：自建 DERP · $home"
                else "默认中继：官方 DERP · $home"
            }
        }
    }
}

data class ActivePeerSummary(
    val ip: String,
    val mode: String,
    val txBytes: Long = 0L,
    val rxBytes: Long = 0L,
    val relayCode: String = "",
    val relayName: String = "",
    val relayRegionId: Int = 0,
    val relayCustom: Boolean = false,
)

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
        if (ip.isNotEmpty()) summaries += ActivePeerSummary(
            ip = ip,
            mode = mode,
            txBytes = tx,
            rxBytes = rx,
            relayCode = peer.optString("relayCode", ""),
            relayName = peer.optString("relayName", ""),
            relayRegionId = peer.optInt("relayRegionId", 0),
            relayCustom = peer.optBoolean("relayCustom", false),
        )
    }
    return ActiveConnections(direct, derp, peerRelay, unknown, totalTx, totalRx, summaries)
}

class EmbeddedNetwork(context: Context) {
    private val application = context.applicationContext
    private val prefs = application.getSharedPreferences("embedded-network-prefs", Context.MODE_PRIVATE)
    private val mutex = Mutex()
    fun preferCustomDerp(): Boolean = prefs.getBoolean("prefer_custom_derp", true)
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
            .put("hostname", keyAndName.second)
            .put("storageKey", keyAndName.first)
            .put("preferCustomDerp", preferCustomDerp()))
    }
    suspend fun status(): NetworkState { ensureConfigured(); return parse(NativeTransport.call(JSONObject().put("op", "network_status")) as JSONObject) }
    suspend fun start(): NetworkState { ensureConfigured(); return parse(NativeTransport.call(JSONObject().put("op", "network_start")) as JSONObject) }
    suspend fun setPreferCustomDerp(prefer: Boolean): NetworkState {
        prefs.edit().putBoolean("prefer_custom_derp", prefer).apply()
        ensureConfigured()
        return parse(NativeTransport.call(JSONObject().put("op", "network_set_prefer_custom_derp").put("preferCustomDerp", prefer)) as JSONObject)
    }
    suspend fun stop() { NativeTransport.call(JSONObject().put("op", "network_stop")) }
    suspend fun logout() { NativeTransport.call(JSONObject().put("op", "network_logout")) }
    private fun parse(json: JSONObject): NetworkState {
        fun strings(key: String): List<String> { val values = json.optJSONArray(key) ?: return emptyList(); return (0 until values.length()).map { values.optString(it) } }
        val customArr = json.optJSONArray("customDerps")
        val customDerps = if (customArr == null) emptyList() else (0 until customArr.length()).mapNotNull { i ->
            val obj = customArr.optJSONObject(i) ?: return@mapNotNull null
            DerpRegionInfo(
                id = obj.optInt("id", 0),
                code = obj.optString("code", ""),
                name = obj.optString("name", ""),
                custom = obj.optBoolean("custom", true),
            )
        }
        return NetworkState(
            state = json.optString("state"),
            authUrl = json.optString("authUrl"),
            ips = strings("ips"),
            acceptSubnets = json.optBoolean("acceptSubnets"),
            health = strings("health"),
            authenticated = json.optBoolean("authenticated"),
            activeConnections = parseActiveConnections(json),
            homeDerpId = json.optInt("homeDerpId", 0),
            homeDerpCode = json.optString("homeDerpCode", ""),
            homeDerpName = json.optString("homeDerpName", ""),
            homeDerpCustom = json.optBoolean("homeDerpCustom", false),
            preferCustomDerp = json.optBoolean("preferCustomDerp", preferCustomDerp()),
            customDerps = customDerps,
        )
    }
}
