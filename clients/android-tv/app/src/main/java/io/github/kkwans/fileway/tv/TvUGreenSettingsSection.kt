package io.github.kkwans.fileway.tv

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.kkwans.nasfilebrowser.data.MediaReadResult
import io.github.kkwans.nasfilebrowser.data.MediaWriteJournal
import io.github.kkwans.nasfilebrowser.data.MediaLibraryRepository
import io.github.kkwans.nasfilebrowser.data.UGreenConnection
import io.github.kkwans.nasfilebrowser.data.normalizeUGreenEndpoint
import kotlinx.coroutines.launch

@Composable
internal fun TvUGreenSettingsSection(model: TvModel) {
    val owner = model.context
    val repoState by produceState<MediaLibraryRepository?>(null, owner?.owner, owner?.generation, owner?.api?.identity?.deviceSessionId) {
        value = if (owner == null) null else runCatching { model.catalogRepository(owner) }.getOrNull()
    }
    val repo = repoState
    if (repo == null) {
        TvSettingsGroup("绿联云影视") {
            Text("请先登录栖卷服务器后再配置绿联影视源。", style = MaterialTheme.typography.bodyMedium,
                color = LocalTvSurfaces.current.secondaryText)
        }
        return
    }
    val scope = rememberCoroutineScope()
    var loading by remember(repo) { mutableStateOf(true) }
    var busy by remember(repo) { mutableStateOf(false) }
    var connection by remember(repo) { mutableStateOf<UGreenConnection?>(null) }
    var deviceSessionReadOnly by remember(repo) { mutableStateOf(false) }
    var healthyLibraryCount by remember(repo) { mutableStateOf<Int?>(null) }
    var feedback by remember(repo) { mutableStateOf<String?>(null) }
    var isError by remember(repo) { mutableStateOf(false) }

    var host by remember { mutableStateOf("") }
    var port by remember { mutableStateOf("9443") }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var insecure by remember { mutableStateOf(true) }

    suspend fun refreshStatus() {
        loading = true
        feedback = null
        isError = false
        when (val result = repo.ugreenConnection()) {
            is MediaReadResult.Success -> {
                connection = result.value
                deviceSessionReadOnly = false
                if (host.isBlank()) host = result.value.host
                port = (result.value.port.takeIf { it in 1..65535 } ?: 9443).toString()
                if (username.isBlank()) username = result.value.username
                insecure = result.value.insecureSkipVerify
                if (result.value.configured) {
                    when (val libs = repo.ugreenLibraries()) {
                        is MediaReadResult.Success -> healthyLibraryCount = libs.value.size
                        is MediaReadResult.Failure -> healthyLibraryCount = null
                    }
                } else healthyLibraryCount = null
            }
            is MediaReadResult.Failure -> {
                val libs = repo.ugreenLibraries()
                if (libs is MediaReadResult.Success) {
                    deviceSessionReadOnly = true
                    healthyLibraryCount = libs.value.size
                } else if (result.error.status == 403) {
                    deviceSessionReadOnly = true
                    healthyLibraryCount = null
                    feedback = "当前为扫码设备会话，无法在电视上修改服务端绿联凭据，请在手机端或网页端配置。"
                    isError = false
                } else {
                    deviceSessionReadOnly = false
                    healthyLibraryCount = null
                    feedback = "无法读取绿联连接配置，请检查网络或稍后重试。"
                    isError = true
                }
            }
        }
        loading = false
    }

    LaunchedEffect(repo) { refreshStatus() }

    val statusText = when {
        loading -> "正在检测绿联连接…"
        healthyLibraryCount != null -> "已连接 · 可访问 $healthyLibraryCount 个媒体库"
        connection?.configured == true -> "已保存配置，暂无法连接绿联服务"
        deviceSessionReadOnly -> "设备会话仅支持浏览已配置的绿联影视"
        else -> "尚未配置"
    }
    val statusColor = when {
        healthyLibraryCount != null -> MaterialTheme.colorScheme.primary
        isError -> MaterialTheme.colorScheme.error
        else -> LocalTvSurfaces.current.secondaryText
    }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        TvSettingsGroup("连接状态") {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(statusText, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = statusColor)
                TvButton("刷新状态", { scope.launch { refreshStatus() } }, enabled = !loading && !busy)
            }
            Text("连通正常时，片库顶部会自动出现「栖卷影视 / 绿联影视」切换入口。",
                style = MaterialTheme.typography.bodyMedium, color = LocalTvSurfaces.current.secondaryText)
            feedback?.let { message ->
                Text(message, style = MaterialTheme.typography.bodyMedium,
                    color = if (isError) MaterialTheme.colorScheme.error else LocalTvSurfaces.current.secondaryText)
            }
        }

        if (!deviceSessionReadOnly) {
            val normalizedPreview = remember(host, port) {
                runCatching { normalizeUGreenEndpoint(host, port.toIntOrNull() ?: 9443) }.getOrNull()
            }
            val canSave = normalizedPreview != null &&
                normalizedPreview.first.isNotBlank() &&
                username.isNotBlank() &&
                (password.isNotBlank() || connection?.configured == true)

            TvSettingsGroup("绿联云连接配置") {
                Text("移动光标到输入框后按确定键再弹出键盘，也可直接用手机遥控同步输入。",
                    style = MaterialTheme.typography.bodySmall, color = LocalTvSurfaces.current.secondaryText)
                TvField(
                    label = "绿联云 IP 地址",
                    value = host,
                    onValueChange = { host = it },
                    placeholder = "例如 192.168.5.110（无需填写 http://）",
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TvField(
                        label = "端口",
                        value = port,
                        onValueChange = { port = it.filter(Char::isDigit).take(5) },
                        modifier = Modifier.width(160.dp),
                        options = KeyboardOptions(keyboardType = KeyboardType.Number),
                        placeholder = "9443",
                    )
                    TvField(
                        label = "账号",
                        value = username,
                        onValueChange = { username = it },
                        modifier = Modifier.weight(1f),
                        placeholder = "绿联云管理员账号",
                    )
                }
                TvField(
                    label = "密码",
                    value = password,
                    onValueChange = { password = it },
                    password = true,
                    placeholder = if (connection?.configured == true) "留空保持原密码不变" else "输入绿联云密码",
                )
                TvOptionRow("允许自签名 HTTPS 证书", { insecure = !insecure }, selected = insecure, dense = true)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    TvButton(if (busy) "正在保存…" else "保存并测试", {
                        val (cleanHost, cleanPort) = normalizedPreview ?: return@TvButton
                        busy = true
                        feedback = null
                        isError = false
                        scope.launch {
                            when (val saved = repo.saveUGreenConnection(cleanHost, cleanPort, username.trim(), password,
                                connection?.revision ?: 0L, insecure)) {
                                is MediaReadResult.Success -> {
                                    connection = saved.value
                                    host = saved.value.host
                                    port = saved.value.port.toString()
                                    password = ""
                                    when (val checked = repo.checkUGreenConnection()) {
                                        is MediaReadResult.Success -> {
                                            if (checked.value) {
                                                val libs = repo.ugreenLibraries()
                                                healthyLibraryCount = (libs as? MediaReadResult.Success)?.value?.size ?: 0
                                                feedback = "连接成功！现在可以在片库切换「绿联影视」。"
                                                isError = false
                                            } else {
                                                healthyLibraryCount = null
                                                feedback = "配置已保存，但绿联服务检查未通过，请确认 IP、端口与账号密码。"
                                                isError = true
                                            }
                                        }
                                        is MediaReadResult.Failure -> {
                                            healthyLibraryCount = null
                                            feedback = "配置已保存，但检查绿联服务失败，请稍后重试。"
                                            isError = true
                                        }
                                    }
                                }
                                is MediaReadResult.Failure -> {
                                    feedback = when (saved.error.status) {
                                        403 -> "当前为扫码设备会话，无权修改服务端绿联配置。"
                                        400 -> "IP 地址或端口格式无效，请检查后重试。"
                                        409 -> "配置已被其他设备更新，请点击「刷新状态」后重试。"
                                        else -> "保存失败，请检查绿联云 IP、端口、账号与密码。"
                                    }
                                    isError = true
                                }
                            }
                            busy = false
                        }
                    }, enabled = !busy && canSave)
                }
            }
        }
    }
}
