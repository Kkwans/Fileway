package io.github.kkwans.nasfilebrowser.data

import io.github.kkwans.nasfilebrowser.core.TransportException
import org.json.JSONException
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

private val ipPortPattern = Regex("""\b\d{1,3}(?:\.\d{1,3}){3}(?::\d+)?\b""")
private val forbiddenTokens = listOf(
    "://",
    "Exception",
    "java.",
    "kotlin.",
    "android.",
    "okhttp3.",
    "No value for ",
)

private fun hasCjk(text: String): Boolean = text.any { it in '\u4E00'..'\u9FFF' }

/** Returns true only when [raw] is clean, human-readable Chinese free of stack/address leaks. */
internal fun isSafeUserMessage(raw: String?): Boolean {
    val text = raw?.trim().orEmpty()
    if (text.isEmpty()) return false
    if (!hasCjk(text)) return false
    if (forbiddenTokens.any { text.contains(it, ignoreCase = false) }) return false
    if (ipPortPattern.containsMatchIn(text)) return false
    return true
}

/** Converts arbitrary network/parse/service throwables into safe user-facing Chinese text. */
fun sanitizeUserErrorMessage(error: Throwable, fallback: String): String {
    sanitizeUserErrorDetail(error)?.let { return it }
    return fallback
}

/** Returns a safe user-facing detail string, or null when no safe detail exists. */
fun sanitizeUserErrorDetail(error: Throwable): String? {
    val chain = generateSequence(error) { it.cause }.take(8).toList()

    val service = chain.filterIsInstance<ServiceException>().firstOrNull()
    if (service != null) {
        if (isSafeUserMessage(service.message)) return service.message!!.trim()
        return when (service.status) {
            401 -> "登录已失效，请重新登录"
            403 -> "没有此操作权限"
            404 -> "目标不存在或已被移除"
            409 -> "状态已变化，请刷新后重试"
            429 -> "请求过于频繁，请稍后重试"
            in 500..599 -> "服务器暂时不可用，请稍后重试"
            else -> null
        }
    }

    for (cause in chain) {
        when (cause) {
            is SocketTimeoutException, is InterruptedIOException -> return "请求超时，请检查网络后重试"
            is UnknownHostException, is ConnectException, is NoRouteToHostException -> return "无法连接服务器，请检查网络或线路"
            is SSLException -> return "安全连接失败，请检查证书或系统时间"
            is JSONException -> return null
            is SecurityException -> return "缺少访问权限，请重新授权后重试"
        }
        if (cause is TransportException || cause is IOException) {
            classifyTransportMessage(cause.message)?.let { return it }
        }
    }

    return chain.firstNotNullOfOrNull { cause ->
        val msg = cause.message?.trim()
        if (isSafeUserMessage(msg)) msg else null
    }
}

private fun classifyTransportMessage(raw: String?): String? {
    val lower = raw?.trim()?.lowercase() ?: return null
    if (lower.isEmpty()) return null
    return when {
        "session expired" in lower || "sign in again" in lower -> "登录已失效，请重新登录"
        "timeout" in lower || "timed out" in lower || "deadline exceeded" in lower -> "连接服务器超时，请检查网络或线路后重试"
        "not an approved tailnet route" in lower || "tailnet" in lower || "embedded network" in lower -> "Tailscale 节点未连接或路由不可达，请检查内嵌网络"
        "network is unreachable" in lower || "no route to host" in lower || "host is unreachable" in lower -> "当前网络无法访问服务器，请切换 Wi-Fi 或开启 Tailscale"
        "connection refused" in lower -> "服务器拒绝连接，请确认服务已启动"
        "no such host" in lower || "unable to resolve host" in lower -> "无法解析服务器地址，请检查网络设置"
        "connection reset" in lower || "broken pipe" in lower || "unexpected eof" in lower || lower == "eof" -> "网络连接中断，请重试"
        "tls" in lower || "x509" in lower || "certificate" in lower -> "安全连接失败，请检查证书或系统时间"
        else -> null
    }
}
