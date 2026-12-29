package io.github.kkwans.nasfilebrowser.core

import io.github.kkwans.nasfilebrowser.data.ConnectionMode
import io.github.kkwans.nasfilebrowser.data.NasSession
import io.github.kkwans.nasfilebrowser.data.ServiceException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

enum class SpeedTestPhase(val label: String) {
    IDLE("待测速"),
    LATENCY("测延迟"),
    DOWNLOAD("测下载"),
    UPLOAD("测上传"),
    DONE("已完成"),
    STOPPED("已停止"),
    ERROR("测速失败"),
}

enum class SpeedTestPreset(val label: String, val downloadMb: Int, val uploadMb: Int, val phaseDurationMs: Long) {
    QUICK("快速", 32, 12, 4_500L),
    STANDARD("标准", 64, 24, 6_500L),
    DEEP("深度", 128, 48, 9_000L),
}

data class ThroughputSample(
    val elapsedMs: Long,
    val phase: SpeedTestPhase,
    val downloadBps: Double,
    val uploadBps: Double,
    val timestampMs: Long = 0L,
)

data class NetworkSpeedTestState(
    val running: Boolean = false,
    val latencyRunning: Boolean = false,
    val phase: SpeedTestPhase = SpeedTestPhase.IDLE,
    val preset: SpeedTestPreset = SpeedTestPreset.QUICK,
    val channelLabel: String = "",
    val p2pInsight: String = "",
    val serverPingMs: Double? = null,
    val serverJitterMs: Double? = null,
    val tailscaleLatency: TailscaleSpeedTestResult? = null,
    val currentDownloadBps: Double = 0.0,
    val avgDownloadBps: Double = 0.0,
    val peakDownloadBps: Double = 0.0,
    val downloadedBytes: Long = 0L,
    val currentUploadBps: Double = 0.0,
    val avgUploadBps: Double = 0.0,
    val peakUploadBps: Double = 0.0,
    val uploadedBytes: Long = 0L,
    val samples: List<ThroughputSample> = emptyList(),
    val progress: Float = 0f,
    val measuredAtMs: Long = 0L,
    val error: String? = null,
)

fun p2pConnectionInsight(
    activeTransport: ConnectionMode?,
    network: NetworkState,
    serverPingMs: Double? = null,
    serverJitterMs: Double? = null,
): String {
    if (activeTransport != ConnectionMode.TAILNET) {
        return when {
            serverPingMs != null && serverPingMs < 20.0 -> "局域网直连延迟极低，适合原画与大文件传输"
            serverPingMs != null -> "局域网直连已就绪"
            else -> "当前通过内网直连访问服务器"
        }
    }
    if (!network.connected) return "内嵌 Tailscale 未连接"
    val peer = network.activeConnections?.peers?.maxByOrNull { it.rxBytes + it.txBytes }
    return when (peer?.mode) {
        "direct" -> when {
            serverPingMs == null -> "P2P 已直连；刚建链时仍可能在探测最优路径，带宽会在数秒内爬升"
            serverPingMs <= 45.0 && (serverJitterMs ?: 0.0) <= 15.0 -> "优质 P2P 直连（低延迟低抖动），带宽通常优于中继"
            serverPingMs <= 120.0 -> "普通 P2P 直连，若受运营商 UDP 限速，速度可能慢于自建 DERP"
            else -> "高延迟/弱直连 P2P，可尝试「重试 P2P」或切至「强制自建」中转"
        }
        "peer-relay" -> "当前经 Peer Relay 节点中继，速度取决于中继节点上行带宽"
        "derp" -> {
            val region = peer.relayName.ifBlank { peer.relayCode }
            val kind = if (peer.relayCustom) "自建 DERP" else "官方 DERP"
            if (region.isNotBlank()) "当前经 $kind（$region）中转，可点「重试 P2P」重新打洞"
            else "当前经 $kind 中转，刚连接时正在协商打洞"
        }
        else -> "正在协商直连与中继路径"
    }
}

object NetworkSpeedTestRunner {
    private val httpClient = OkHttpClient.Builder()
        .cache(null)
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    private val uploadChunkBytes = 768 * 1024
    private val uploadPayloadJson by lazy {
        JSONObject().put("d", "x".repeat(uploadChunkBytes))
    }

    suspend fun runLatencyOnly(
        api: NasSession,
        network: EmbeddedNetwork,
        networkState: NetworkState,
        activeTransport: ConnectionMode?,
        previous: NetworkSpeedTestState,
        onUpdate: (NetworkSpeedTestState) -> Unit,
    ) = withContext(Dispatchers.IO) {
        onUpdate(previous.copy(latencyRunning = true, error = null))
        try {
            val tailscaleDeferred = if (networkState.connected) {
                async { runCatching { network.speedTest() }.getOrNull() }
            } else null

            val rtts = ArrayList<Double>(4)
            repeat(4) {
                try {
                    rtts += api.speedTestPing()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // keep remaining probes
                }
            }
            val avgRtt = if (rtts.isNotEmpty()) rtts.average() else null
            val jitter = if (rtts.size >= 2) {
                var diffSum = 0.0
                for (i in 1 until rtts.size) diffSum += abs(rtts[i] - rtts[i - 1])
                diffSum / (rtts.size - 1)
            } else null
            val tsLatency = tailscaleDeferred?.await()
            onUpdate(
                previous.copy(
                    latencyRunning = false,
                    serverPingMs = avgRtt,
                    serverJitterMs = jitter,
                    tailscaleLatency = tsLatency ?: previous.tailscaleLatency,
                    p2pInsight = p2pConnectionInsight(activeTransport, networkState, avgRtt, jitter),
                    error = if (avgRtt == null && tsLatency == null) "延迟探测失败，请检查网络连接" else null,
                ),
            )
        } catch (e: CancellationException) {
            onUpdate(previous.copy(latencyRunning = false))
            throw e
        } catch (e: Exception) {
            onUpdate(previous.copy(latencyRunning = false, error = "延迟探测失败：${e.message ?: "网络异常"}"))
        }
    }

    suspend fun run(
        api: NasSession,
        network: EmbeddedNetwork,
        networkState: NetworkState,
        activeTransport: ConnectionMode?,
        preset: SpeedTestPreset,
        onUpdate: (NetworkSpeedTestState) -> Unit,
    ) = withContext(Dispatchers.IO) {
        val channelLabel = when {
            activeTransport == ConnectionMode.TAILNET -> {
                val tag = networkState.shortChannelTag
                if (!tag.isNullOrBlank()) "Tailscale · $tag" else "Tailscale"
            }
            else -> "内网直连"
        }
        var current = NetworkSpeedTestState(
            running = true,
            phase = SpeedTestPhase.LATENCY,
            preset = preset,
            channelLabel = channelLabel,
            p2pInsight = p2pConnectionInsight(activeTransport, networkState),
            progress = 0.05f,
        )
        onUpdate(current)

        val startTime = System.nanoTime()
        fun elapsedMs(): Long = ((System.nanoTime() - startTime) / 1_000_000L).coerceAtLeast(1L)
        val samples = ArrayList<ThroughputSample>()

        try {
            // Phase 1: Latency (NAS HTTP RTT + jitter, plus Tailscale peer/DERP latency if connected)
            val tailscaleDeferred = if (networkState.connected) {
                async { runCatching { network.speedTest() }.getOrNull() }
            } else null

            val rtts = ArrayList<Double>(3)
            var throughputUnsupported = false
            repeat(3) {
                try {
                    rtts += api.speedTestPing()
                } catch (e: ServiceException) {
                    if (e.status == 404) {
                        throughputUnsupported = true
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // keep collecting remaining probes
                }
            }
            val avgRtt = if (rtts.isNotEmpty()) rtts.average() else null
            val jitter = if (rtts.size >= 2) {
                var diffSum = 0.0
                for (i in 1 until rtts.size) diffSum += abs(rtts[i] - rtts[i - 1])
                diffSum / (rtts.size - 1)
            } else null
            val tsLatency = tailscaleDeferred?.await()
            current = current.copy(
                serverPingMs = avgRtt,
                serverJitterMs = jitter,
                tailscaleLatency = tsLatency,
                p2pInsight = p2pConnectionInsight(activeTransport, networkState, avgRtt, jitter),
                progress = 0.18f,
            )
            onUpdate(current)

            if (throughputUnsupported) {
                current = current.copy(
                    running = false,
                    phase = SpeedTestPhase.DONE,
                    progress = 1f,
                    measuredAtMs = System.currentTimeMillis(),
                    error = "当前服务器尚未支持吞吐量测速，已保留延迟检测结果",
                )
                onUpdate(current)
                return@withContext
            }

            // Phase 2: Download throughput (2 concurrent streams via assetLease)
            val dlTargetBytes = preset.downloadMb.toLong() * 1024L * 1024L
            val perStreamBytes = (dlTargetBytes / 2L).coerceAtLeast(1L * 1024L * 1024L)
            val dlBytes = AtomicLong(0L)
            val dlStart = System.nanoTime()
            var peakDl = 0.0
            var lastSampleBytes = 0L
            var lastSampleNs = dlStart

            current = current.copy(phase = SpeedTestPhase.DOWNLOAD, progress = 0.22f)
            onUpdate(current)

            coroutineScope {
                val workers = List(2) {
                    launch(Dispatchers.IO) {
                        val lease = try {
                            api.assetLease("/api/network/speedtest/download?bytes=$perStreamBytes")
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            return@launch
                        }
                        try {
                            val req = Request.Builder().url(lease.url).get().build()
                            httpClient.newCall(req).execute().use { resp ->
                                if (!resp.isSuccessful) return@use
                                val body = resp.body ?: return@use
                                val buf = ByteArray(64 * 1024)
                                body.byteStream().use { input ->
                                    while (isActive) {
                                        val elapsedPhaseMs = (System.nanoTime() - dlStart) / 1_000_000L
                                        if (elapsedPhaseMs >= preset.phaseDurationMs) break
                                        val read = input.read(buf)
                                        if (read <= 0) break
                                        dlBytes.addAndGet(read.toLong())
                                    }
                                }
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            // worker ended early
                        } finally {
                            runCatching { lease.release() }
                        }
                    }
                }
                while (workers.any { it.isActive }) {
                    delay(250L)
                    val nowNs = System.nanoTime()
                    val totalB = dlBytes.get()
                    val dtSec = ((nowNs - lastSampleNs) / 1_000_000_000.0).coerceAtLeast(0.05)
                    val instBps = ((totalB - lastSampleBytes).coerceAtLeast(0L)) / dtSec
                    lastSampleBytes = totalB
                    lastSampleNs = nowNs
                    val totalSec = ((nowNs - dlStart) / 1_000_000_000.0).coerceAtLeast(0.05)
                    val avgBps = totalB / totalSec
                    if (instBps > peakDl) peakDl = instBps
                    val phaseProg = ((nowNs - dlStart) / 1_000_000.0 / preset.phaseDurationMs).toFloat().coerceIn(0f, 1f)
                    samples += ThroughputSample(elapsedMs(), SpeedTestPhase.DOWNLOAD, instBps, 0.0)
                    current = current.copy(
                        currentDownloadBps = instBps,
                        avgDownloadBps = avgBps,
                        peakDownloadBps = peakDl,
                        downloadedBytes = totalB,
                        samples = samples.toList(),
                        progress = 0.22f + phaseProg * 0.38f,
                    )
                    onUpdate(current)
                    if ((nowNs - dlStart) / 1_000_000L >= preset.phaseDurationMs + 500L) {
                        workers.forEach { it.cancel() }
                    }
                }
                workers.joinAll()
            }

            val dlElapsedSec = ((System.nanoTime() - dlStart) / 1_000_000_000.0).coerceAtLeast(0.05)
            val finalDlBytes = dlBytes.get()
            val finalDlAvg = finalDlBytes / dlElapsedSec
            if (finalDlAvg > peakDl) peakDl = finalDlAvg
            current = current.copy(
                currentDownloadBps = finalDlAvg,
                avgDownloadBps = finalDlAvg,
                peakDownloadBps = peakDl,
                downloadedBytes = finalDlBytes,
                progress = 0.62f,
            )
            onUpdate(current)

            // Phase 3: Upload throughput (2 concurrent chunk uploaders via NasSession.speedTestUploadChunk)
            val ulTargetBytes = preset.uploadMb.toLong() * 1024L * 1024L
            val ulBytes = AtomicLong(0L)
            val ulStart = System.nanoTime()
            var peakUl = 0.0
            lastSampleBytes = 0L
            lastSampleNs = ulStart

            current = current.copy(phase = SpeedTestPhase.UPLOAD, progress = 0.62f)
            onUpdate(current)

            coroutineScope {
                val workers = List(2) {
                    launch(Dispatchers.IO) {
                        while (isActive) {
                            val elapsedPhaseMs = (System.nanoTime() - ulStart) / 1_000_000L
                            if (elapsedPhaseMs >= preset.phaseDurationMs || ulBytes.get() >= ulTargetBytes) break
                            try {
                                val res = api.speedTestUploadChunk(uploadPayloadJson)
                                val received = res.optLong("receivedBytes", uploadChunkBytes.toLong()).coerceAtLeast(0L)
                                ulBytes.addAndGet(received)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                break
                            }
                        }
                    }
                }
                while (workers.any { it.isActive }) {
                    delay(250L)
                    val nowNs = System.nanoTime()
                    val totalB = ulBytes.get()
                    val dtSec = ((nowNs - lastSampleNs) / 1_000_000_000.0).coerceAtLeast(0.05)
                    val instBps = ((totalB - lastSampleBytes).coerceAtLeast(0L)) / dtSec
                    lastSampleBytes = totalB
                    lastSampleNs = nowNs
                    val totalSec = ((nowNs - ulStart) / 1_000_000_000.0).coerceAtLeast(0.05)
                    val avgBps = totalB / totalSec
                    if (instBps > peakUl) peakUl = instBps
                    val phaseProg = ((nowNs - ulStart) / 1_000_000.0 / preset.phaseDurationMs).toFloat().coerceIn(0f, 1f)
                    samples += ThroughputSample(elapsedMs(), SpeedTestPhase.UPLOAD, 0.0, instBps)
                    current = current.copy(
                        currentUploadBps = instBps,
                        avgUploadBps = avgBps,
                        peakUploadBps = peakUl,
                        uploadedBytes = totalB,
                        samples = samples.toList(),
                        progress = 0.62f + phaseProg * 0.36f,
                    )
                    onUpdate(current)
                    if ((nowNs - ulStart) / 1_000_000L >= preset.phaseDurationMs + 1500L) {
                        workers.forEach { it.cancel() }
                    }
                }
                workers.joinAll()
            }

            val ulElapsedSec = ((System.nanoTime() - ulStart) / 1_000_000_000.0).coerceAtLeast(0.05)
            val finalUlBytes = ulBytes.get()
            val finalUlAvg = finalUlBytes / ulElapsedSec
            if (finalUlAvg > peakUl) peakUl = finalUlAvg
            onUpdate(
                current.copy(
                    running = false,
                    phase = SpeedTestPhase.DONE,
                    currentUploadBps = finalUlAvg,
                    avgUploadBps = finalUlAvg,
                    peakUploadBps = peakUl,
                    uploadedBytes = finalUlBytes,
                    progress = 1f,
                    measuredAtMs = System.currentTimeMillis(),
                    error = if (finalDlBytes == 0L && finalUlBytes == 0L) "测速未获取到有效数据，请检查网络连接" else null,
                ),
            )
        } catch (e: CancellationException) {
            onUpdate(current.copy(running = false, phase = SpeedTestPhase.STOPPED, progress = 0f))
            throw e
        } catch (e: Exception) {
            onUpdate(
                current.copy(
                    running = false,
                    phase = SpeedTestPhase.ERROR,
                    error = e.message?.takeIf { it.isNotBlank() } ?: "测速失败，请重试",
                ),
            )
        }
    }
}
