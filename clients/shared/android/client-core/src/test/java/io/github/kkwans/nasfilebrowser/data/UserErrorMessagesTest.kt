package io.github.kkwans.nasfilebrowser.data

import io.github.kkwans.nasfilebrowser.core.TransportException
import org.json.JSONException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.net.ConnectException
import java.net.SocketTimeoutException
import javax.net.ssl.SSLException

class UserErrorMessagesTest {
    @Test fun hidesJsonAndRawEnglishExceptions() {
        assertEquals("读取失败", sanitizeUserErrorMessage(JSONException("No value for id"), "读取失败"))
        assertEquals("读取失败", sanitizeUserErrorMessage(IllegalStateException("unexpected null token"), "读取失败"))
        assertNull(sanitizeUserErrorDetail(JSONException("No value for id")))
    }

    @Test fun mapsNetworkAndSecurityExceptionsWithoutLeakingAddresses() {
        assertEquals(
            "无法连接服务器，请检查网络或线路",
            sanitizeUserErrorMessage(ConnectException("failed to connect to /100.64.0.1 (port 8443)"), "失败"),
        )
        assertEquals(
            "请求超时，请检查网络后重试",
            sanitizeUserErrorMessage(SocketTimeoutException("timeout"), "失败"),
        )
        assertEquals(
            "安全连接失败，请检查证书或系统时间",
            sanitizeUserErrorMessage(SSLException("handshake failed"), "失败"),
        )
        assertEquals(
            "缺少访问权限，请重新授权后重试",
            sanitizeUserErrorMessage(SecurityException("Permission Denial: reading com.android.externalstorage"), "失败"),
        )
    }

    @Test fun preservesSafeChineseAndMapsServiceStatuses() {
        assertEquals("权限不足", sanitizeUserErrorMessage(ServiceException(403, "权限不足"), "失败"))
        assertEquals("服务器暂时不可用，请稍后重试", sanitizeUserErrorMessage(ServiceException(502, "Bad Gateway"), "失败"))
        assertEquals(
            "仅支持编辑 2 MB 以内的文本文件",
            sanitizeUserErrorMessage(IllegalStateException("仅支持编辑 2 MB 以内的文本文件"), "失败"),
        )
        assertEquals(
            "无法连接",
            sanitizeUserErrorMessage(IllegalStateException("无法连接 100.64.0.1:8443"), "无法连接"),
        )
    }

    @Test fun mapsTransportExceptionsWithoutLeakingRawMessagesOrAddresses() {
        assertEquals(
            "连接服务器超时，请检查网络或线路后重试",
            sanitizeUserErrorMessage(TransportException("context deadline exceeded waiting for 10.0.0.1:8888"), "失败"),
        )
        assertEquals(
            "Tailscale 节点未连接或路由不可达，请检查内嵌网络",
            sanitizeUserErrorMessage(TransportException("destination is not an approved tailnet route"), "失败"),
        )
        assertEquals(
            "当前网络无法访问服务器，请切换 Wi-Fi 或开启 Tailscale",
            sanitizeUserErrorMessage(TransportException("dial tcp 10.0.0.1:8888: connect: network is unreachable"), "失败"),
        )
        assertEquals(
            "服务器拒绝连接，请确认服务已启动",
            sanitizeUserErrorMessage(TransportException("dial tcp 10.0.0.1:8888: connect: connection refused"), "失败"),
        )
        assertEquals(
            "登录已失效，请重新登录",
            sanitizeUserErrorMessage(TransportException("session expired; sign in again"), "失败"),
        )
    }
}
