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

enum class TailscaleRoutingMode {
    SMART_CUSTOM,
    FORCE_CUSTOM_DERP,
    OFFICIAL_AUTO,
}

data class PeerSpeedResult(
    val ip: String,
    val nodeName: String = "",
    val mode: String = "unknown",
    val directKind: String = "",
    val relayCode: String = "",
    val relayName: String = "",
    val relayRegionId: Int = 0,
    val relayCustom: Boolean = false,
    val latencyMs: Double = 0.0,
    val error: String = "",
)

/** Ranked best (1) to worst (6) by expected latency, stability, and throughput. */
enum class LinkQualityTier(
    val rank: Int,
    val shortLabel: String,
    val fullLabel: String,
    val qualityBadge: String,
    val description: String,
) {
    LOCAL_LAN(1, "内网直连", "内网直连", "极佳", "局域网直通，无隧道开销"),
    LAN_P2P(2, "局域网 P2P", "局域网 P2P 直连", "极速", "同局域网 P2P 直通，极低延迟"),
    IPV6_P2P(3, "IPv6 直连", "IPv6 公网 P2P 直连", "高速", "公网 IPv6 直连，免 NAT 限速"),
    IPV4_P2P(4, "IPv4 打洞", "IPv4 UDP 打洞直连", "良好", "IPv4 NAT 打洞直连，受运营商 UDP 策略影响"),
    CUSTOM_DERP(5, "自建 DERP", "自建 DERP 中转", "稳定", "自建 TCP/443 中转，受服务器出口带宽上限限制"),
    OFFICIAL_DERP(6, "官方 DERP", "官方 DERP 中转", "兜底", "官方中继节点转发，建议尝试重试 P2P 或启用自建节点"),
}

fun peerQualityTier(mode: String, directKind: String, relayCustom: Boolean): LinkQualityTier = when (mode) {
    "direct" -> when (directKind.lowercase()) {
        "lan" -> LinkQualityTier.LAN_P2P
        "ipv6" -> LinkQualityTier.IPV6_P2P
        "ipv4" -> LinkQualityTier.IPV4_P2P
        else -> LinkQualityTier.IPV4_P2P
    }
    "peer-relay" -> LinkQualityTier.CUSTOM_DERP
    "derp" -> if (relayCustom) LinkQualityTier.CUSTOM_DERP else LinkQualityTier.OFFICIAL_DERP
    else -> LinkQualityTier.OFFICIAL_DERP
}

fun resolveLinkQualityTier(
    connected: Boolean,
    activeTransport: io.github.kkwans.nasfilebrowser.data.ConnectionMode?,
    network: NetworkState,
): LinkQualityTier? {
    if (!connected) return null
    if (activeTransport != io.github.kkwans.nasfilebrowser.data.ConnectionMode.TAILNET) {
        return LinkQualityTier.LOCAL_LAN
    }
    val peer = network.activeConnections?.peers?.maxByOrNull { it.rxBytes + it.txBytes }
    return if (peer != null) {
        peerQualityTier(peer.mode, peer.directKind, peer.relayCustom)
    } else if (network.homeDerpCustom) {
        LinkQualityTier.CUSTOM_DERP
    } else {
        LinkQualityTier.OFFICIAL_DERP
    }
}

data class DerpSpeedResult(
    val regionId: Int,
    val code: String = "",
    val name: String = "",
    val custom: Boolean = false,
    val latencyMs: Double = 0.0,
    val error: String = "",
)

data class TailscaleSpeedTestResult(
    val measuredAtMs: Long = 0L,
    val homeDerpCode: String = "",
    val homeDerpName: String = "",
    val homeDerpCustom: Boolean = false,
    val peers: List<PeerSpeedResult> = emptyList(),
    val derps: List<DerpSpeedResult> = emptyList(),
)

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
    val forceCustomDerp: Boolean = false,
    val customDerps: List<DerpRegionInfo> = emptyList(),
) {
    val routingMode: TailscaleRoutingMode get() = when {
        forceCustomDerp -> TailscaleRoutingMode.FORCE_CUSTOM_DERP
        preferCustomDerp -> TailscaleRoutingMode.SMART_CUSTOM
        else -> TailscaleRoutingMode.OFFICIAL_AUTO
    }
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
    val shortChannelTag: String? get() {
        if (!connected) return null
        val peer = activeConnections?.peers?.maxByOrNull { it.rxBytes + it.txBytes }
        return when (peer?.mode) {
            "direct" -> when (peer.directKind.lowercase()) {
                "lan" -> LinkQualityTier.LAN_P2P.shortLabel
                "ipv6" -> LinkQualityTier.IPV6_P2P.shortLabel
                "ipv4" -> LinkQualityTier.IPV4_P2P.shortLabel
                else -> "P2P 直连"
            }
            "peer-relay" -> "Peer Relay"
            "derp" -> if (peer.relayCustom) "自建 DERP" else "官方 DERP"
            else -> when {
                homeDerpCode.isNotBlank() || homeDerpName.isNotBlank() -> if (homeDerpCustom) "自建 DERP" else "官方 DERP"
                else -> "Tailscale"
            }
        }
    }
    val channelSummary: String? get() {
        if (!connected) return null
        val peer = activeConnections?.peers?.maxByOrNull { it.rxBytes + it.txBytes }
        return when (peer?.mode) {
            "direct" -> when (peer.directKind.lowercase()) {
                "lan" -> LinkQualityTier.LAN_P2P.fullLabel
                "ipv6" -> LinkQualityTier.IPV6_P2P.fullLabel
                "ipv4" -> LinkQualityTier.IPV4_P2P.fullLabel
                else -> "P2P 打洞直连"
            }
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
    /** Returns a human-readable relay label if active traffic for [targetHost] (or dominant peer) is relayed. */
    fun activeRelayChannelLabel(targetHost: String? = null): String? {
        if (!connected) return null
        val ac = activeConnections ?: return null
        val host = targetHost?.trim().orEmpty()
        val peer = if (host.isNotEmpty()) {
            ac.peers.firstOrNull { it.ip == host }
        } else {
            ac.peers.maxByOrNull { it.rxBytes + it.txBytes }
        }
        if (peer != null) {
            return when (peer.mode) {
                "direct" -> null
                "peer-relay" -> "Peer Relay 中继"
                "derp" -> {
                    val kind = if (peer.relayCustom) "自建 DERP" else "官方 DERP"
                    val region = peer.relayName.ifBlank { peer.relayCode }
                    if (region.isNotBlank()) "$kind · $region" else kind
                }
                else -> null
            }
        }
        if (ac.direct == 0 && (ac.derp > 0 || ac.peerRelay > 0)) {
            return if (ac.peerRelay > 0 && ac.derp == 0) "Peer Relay 中继"
            else if (homeDerpCustom) "自建 DERP"
            else "官方 DERP"
        }
        return null
    }
}

data class ActivePeerSummary(
    val ip: String,
    val mode: String,
    val directKind: String = "",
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
            directKind = peer.optString("directKind", ""),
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
    fun forceCustomDerp(): Boolean = prefs.getBoolean("force_custom_derp", false)
    fun p2pOnlyForHeavyTraffic(): Boolean = prefs.getBoolean("p2p_only_heavy_traffic", false)
    fun setP2pOnlyForHeavyTraffic(enabled: Boolean) {
        prefs.edit().putBoolean("p2p_only_heavy_traffic", enabled).apply()
    }
    fun hasSavedAccount(): Boolean {
        if (prefs.getBoolean("has_saved_account", false)) return true
        val stateFile = File(application.noBackupFilesDir, "tailnet/node.state")
        return stateFile.isFile && stateFile.length() > 0L
    }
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
            .put("preferCustomDerp", preferCustomDerp())
            .put("forceCustomDerp", forceCustomDerp()))
    }
    suspend fun status(): NetworkState { ensureConfigured(); return parse(NativeTransport.call(JSONObject().put("op", "network_status")) as JSONObject) }
    suspend fun start(): NetworkState { ensureConfigured(); return parse(NativeTransport.call(JSONObject().put("op", "network_start")) as JSONObject) }
    suspend fun setPreferCustomDerp(prefer: Boolean): NetworkState = setDerpPolicy(prefer, forceCustomDerp())
    suspend fun setDerpPolicy(preferCustom: Boolean, forceCustom: Boolean): NetworkState {
        val effectivePrefer = preferCustom || forceCustom
        prefs.edit()
            .putBoolean("prefer_custom_derp", effectivePrefer)
            .putBoolean("force_custom_derp", forceCustom)
            .apply()
        ensureConfigured()
        return parse(
            NativeTransport.call(
                JSONObject()
                    .put("op", "network_set_derp_policy")
                    .put("preferCustomDerp", effectivePrefer)
                    .put("forceCustomDerp", forceCustom),
            ) as JSONObject,
        )
    }
    suspend fun speedTest(): TailscaleSpeedTestResult {
        ensureConfigured()
        val json = NativeTransport.call(JSONObject().put("op", "network_speed_test")) as JSONObject
        val peersArr = json.optJSONArray("peers")
        val peers = if (peersArr == null) emptyList() else (0 until peersArr.length()).mapNotNull { i ->
            val obj = peersArr.optJSONObject(i) ?: return@mapNotNull null
            PeerSpeedResult(
                ip = obj.optString("ip", ""),
                nodeName = obj.optString("nodeName", ""),
                mode = obj.optString("mode", "unknown"),
                directKind = obj.optString("directKind", ""),
                relayCode = obj.optString("relayCode", ""),
                relayName = obj.optString("relayName", ""),
                relayRegionId = obj.optInt("relayRegionId", 0),
                relayCustom = obj.optBoolean("relayCustom", false),
                latencyMs = obj.optDouble("latencyMs", 0.0).takeIf { it.isFinite() } ?: 0.0,
                error = obj.optString("error", ""),
            )
        }
        val derpsArr = json.optJSONArray("derps")
        val derps = if (derpsArr == null) emptyList() else (0 until derpsArr.length()).mapNotNull { i ->
            val obj = derpsArr.optJSONObject(i) ?: return@mapNotNull null
            DerpSpeedResult(
                regionId = obj.optInt("regionId", 0),
                code = obj.optString("code", ""),
                name = obj.optString("name", ""),
                custom = obj.optBoolean("custom", false),
                latencyMs = obj.optDouble("latencyMs", 0.0).takeIf { it.isFinite() } ?: 0.0,
                error = obj.optString("error", ""),
            )
        }
        return TailscaleSpeedTestResult(
            measuredAtMs = json.optLong("measuredAtMs", System.currentTimeMillis()),
            homeDerpCode = json.optString("homeDerpCode", ""),
            homeDerpName = json.optString("homeDerpName", ""),
            homeDerpCustom = json.optBoolean("homeDerpCustom", false),
            peers = peers,
            derps = derps,
        )
    }
    suspend fun stop() { NativeTransport.call(JSONObject().put("op", "network_stop")) }
    suspend fun retryDirect(): NetworkState {
        ensureConfigured()
        return parse(NativeTransport.call(JSONObject().put("op", "network_retry_direct")) as JSONObject)
    }
    suspend fun logout() {
        prefs.edit().putBoolean("has_saved_account", false).apply()
        NativeTransport.call(JSONObject().put("op", "network_logout"))
    }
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
        val authenticated = json.optBoolean("authenticated")
        val state = json.optString("state")
        if (authenticated || state == "Running") {
            if (!prefs.getBoolean("has_saved_account", false)) {
                prefs.edit().putBoolean("has_saved_account", true).apply()
            }
        }
        return NetworkState(
            state = state,
            authUrl = json.optString("authUrl"),
            ips = strings("ips"),
            acceptSubnets = json.optBoolean("acceptSubnets"),
            health = strings("health"),
            authenticated = authenticated,
            activeConnections = parseActiveConnections(json),
            homeDerpId = json.optInt("homeDerpId", 0),
            homeDerpCode = json.optString("homeDerpCode", ""),
            homeDerpName = json.optString("homeDerpName", ""),
            homeDerpCustom = json.optBoolean("homeDerpCustom", false),
            preferCustomDerp = json.optBoolean("preferCustomDerp", preferCustomDerp()),
            forceCustomDerp = json.optBoolean("forceCustomDerp", forceCustomDerp()),
            customDerps = customDerps,
        )
    }
}
