package io.github.kkwans.fileway.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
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
import io.github.kkwans.nasfilebrowser.data.MediaLibraryRepository
import io.github.kkwans.nasfilebrowser.data.MediaReadResult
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
        TvSettingsGroup("连接状态") {
            Text("请先登录栖卷服务器", style = MaterialTheme.typography.bodyMedium,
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
                } else {
                    deviceSessionReadOnly = false
                    healthyLibraryCount = null
                    feedback = "读取配置失败"
                    isError = true
                }
            }
        }
        loading = false
    }

    LaunchedEffect(repo) { refreshStatus() }

    val statusText = when {
        loading -> "正在检测…"
        healthyLibraryCount != null -> "已连接 · $healthyLibraryCount 个媒体库"
        connection?.configured == true -> "连接异常"
        deviceSessionReadOnly -> "仅支持浏览"
        else -> "未配置"
    }
    val dotColor = when {
        healthyLibraryCount != null -> Color(0xFF4CD99A)
        loading -> Color(0xFFF2C96B)
        isError || connection?.configured == true -> MaterialTheme.colorScheme.error
        else -> LocalTvSurfaces.current.secondaryText.copy(alpha = .5f)
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        TvSettingsGroup("连接状态") {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.size(9.dp).clip(CircleShape).background(dotColor))
                Text(statusText, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                    color = if (healthyLibraryCount != null) MaterialTheme.colorScheme.onSurface else LocalTvSurfaces.current.secondaryText)
                TvButton("刷新", { scope.launch { refreshStatus() } }, enabled = !loading && !busy)
            }
            feedback?.let { message ->
                Text(message, style = MaterialTheme.typography.bodySmall,
                    color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
            }
        }

        val display = LocalTvDisplay.current
        val sourceLabels = remember { TvMediaSource.entries.associateWith { it.label } }
        TvSettingsGroup("影视数据源") {
            PreferenceChoices(sourceLabels, display.homeMediaSource, remember { androidx.compose.ui.focus.FocusRequester() }, title = "首页数据源") {
                model.setDisplayPreferences(display.copy(homeMediaSource = it))
            }
            PreferenceChoices(sourceLabels, display.libraryMediaSource, remember { androidx.compose.ui.focus.FocusRequester() }, title = "默认片库") {
                model.setDisplayPreferences(display.copy(libraryMediaSource = it))
            }
            if (!loading && healthyLibraryCount == null &&
                (display.homeMediaSource == TvMediaSource.UGREEN || display.libraryMediaSource == TvMediaSource.UGREEN)
            ) {
                Text("绿联未连接时将自动回退至栖卷影视", style = MaterialTheme.typography.bodySmall,
                    color = LocalTvSurfaces.current.secondaryText)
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

            TvSettingsGroup("服务配置") {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TvField(
                        label = "绿联云 IP 地址",
                        value = host,
                        onValueChange = { host = it },
                        modifier = Modifier.weight(0.72f),
                        placeholder = "192.168.5.110",
                    )
                    TvField(
                        label = "端口",
                        value = port,
                        onValueChange = { port = it.filter(Char::isDigit).take(5) },
                        modifier = Modifier.weight(0.28f),
                        options = KeyboardOptions(keyboardType = KeyboardType.Number),
                        placeholder = "9443",
                    )
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TvField(
                        label = "账号",
                        value = username,
                        onValueChange = { username = it },
                        modifier = Modifier.weight(1f),
                        placeholder = "绿联云账号",
                    )
                    TvField(
                        label = "密码",
                        value = password,
                        onValueChange = { password = it },
                        modifier = Modifier.weight(1f),
                        password = true,
                        placeholder = if (connection?.configured == true) "留空不修改" else "输入密码",
                    )
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.weight(1f)) {
                        TvOptionRow("允许自签名 HTTPS", { insecure = !insecure }, selected = insecure, dense = true)
                    }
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
                                                feedback = "已连接"
                                                isError = false
                                            } else {
                                                healthyLibraryCount = null
                                                feedback = "连接未通过，请核对地址与账号密码"
                                                isError = true
                                            }
                                        }
                                        is MediaReadResult.Failure -> {
                                            healthyLibraryCount = null
                                            feedback = "检查失败，请重试"
                                            isError = true
                                        }
                                    }
                                }
                                is MediaReadResult.Failure -> {
                                    feedback = when (saved.error.status) {
                                        403 -> "当前设备无修改权限"
                                        400 -> "IP 或端口格式无效"
                                        409 -> "配置已变更，请刷新后重试"
                                        else -> "保存失败，请核对地址与账号密码"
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
