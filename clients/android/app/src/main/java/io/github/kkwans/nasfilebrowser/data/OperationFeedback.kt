package io.github.kkwans.nasfilebrowser.data

import io.github.kkwans.nasfilebrowser.core.TransportException
import kotlinx.coroutines.CancellationException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/** Only local validation text can be shown verbatim. Server, transport and
 * decoder exceptions may contain paths, request data or implementation details. */
internal class OperationProblem(val feedback: String) : IllegalStateException(feedback)

internal inline fun checkOperation(condition: Boolean, message: () -> String) {
    if (!condition) throw OperationProblem(message())
}

internal fun operationFeedback(failure: Exception, fallback: String): String = when (failure) {
    is CancellationException -> throw failure
    is OperationProblem -> failure.feedback
    is ServiceException -> when (failure.status) {
        400 -> "请检查名称、路径或操作选项后重试"
        401 -> "登录已过期，请重新连接服务器"
        403 -> "当前账号没有操作权限，请检查共享设置"
        404 -> "内容已移动或不可用，请刷新后重新选择"
        409, 412 -> "内容已变化，请刷新核对后重试"
        429 -> "请求过于频繁，请稍后重试"
        in 500..599 -> "服务器暂时无法处理请求，请稍后重试"
        else -> fallback
    }
    is SocketTimeoutException -> "请求超时，请检查连接后重试"
    is UnknownHostException, is ConnectException, is TransportException -> "无法连接服务器，请检查网络和连接设置"
    is SecurityException -> "没有访问权限，请检查授权后重试"
    else -> fallback
}
