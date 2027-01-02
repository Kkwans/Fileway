package io.github.kkwans.nasfilebrowser.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import io.github.kkwans.nasfilebrowser.ui.adaptive.FilewayBackHandler as BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import io.github.kkwans.fileway.remote.*
import io.github.kkwans.fileway.design.R as Art
import io.github.kkwans.nasfilebrowser.R
import io.github.kkwans.nasfilebrowser.app.*
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayTopAppBar
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewaySpace
import io.github.kkwans.nasfilebrowser.ui.designsystem.FilewayTheme
import io.github.kkwans.nasfilebrowser.ui.designsystem.drawMediaProgressTrack
import io.github.kkwans.nasfilebrowser.ui.medialibrary.LocalMediaArtworkBinding
import io.github.kkwans.nasfilebrowser.ui.medialibrary.MediaImage
import org.json.JSONObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal val LocalTvPagerSwipeLock = staticCompositionLocalOf<(Boolean) -> Unit> { {} }

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun TvControlScreen(phone:ClientModel,onClose:()->Unit,controlModel:TvControlModel?=null){
    val model=controlModel?:rememberTvControlModel()
    val viewOwner=remember{Any()}
    val connection by model.connection.collectAsStateWithLifecycle()
    val paired by model.paired.collectAsStateWithLifecycle()
    val discovery by model.discovery.collectAsStateWithLifecycle()
    val notice by model.notice.collectAsStateWithLifecycle()
    val busy by model.busy.collectAsStateWithLifecycle()
    val moreFiles by model.moreFiles.collectAsStateWithLifecycle()
    val browse = remember(connection.snapshot?.connectionId, connection.snapshot?.sessionEpoch) { TvBrowseState() }
    val browsePresentation = key(connection.snapshot?.connectionId, connection.snapshot?.sessionEpoch) {
        rememberSaveableStateHolder()
    }
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var permitted by remember{mutableStateOf(Build.VERSION.SDK_INT<37||context.checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK)==PackageManager.PERMISSION_GRANTED)}
    var scanning by remember{mutableStateOf(false)}
    var cameraError by remember{mutableStateOf<String?>(null)}
    var input by remember{mutableStateOf("")}
    var searchInput by remember{mutableStateOf("")}
    var searchOpen by remember{mutableStateOf(false)}
    var inputOpen by remember{mutableStateOf(false)}
    var lastSyncedFieldId by remember{mutableStateOf<String?>(null)}
    LaunchedEffect(connection.device?.id,connection.snapshot?.sessionEpoch){inputOpen=false;searchOpen=false;lastSyncedFieldId=null}
    val sections=listOf("遥控","文件","播放","设置")
    var section by remember(connection.device?.id){mutableStateOf(if(connection.snapshot?.scene in setOf("VIDEO","AUDIO","IMAGE"))"播放"else"遥控")}
    var selectedTab by remember(connection.device?.id){mutableStateOf(false)}
    val sectionScroll=remember(connection.device?.id){List(sections.size){LazyListState()}}
    LaunchedEffect(connection.snapshot?.scene) {
        when (connection.snapshot?.scene) {
            "LOGIN" -> { section = "遥控"; selectedTab = false }
            "VIDEO", "AUDIO", "IMAGE" -> if (!selectedTab) section = "播放"
            else -> Unit
        }
    }
    var devicesOpen by remember{mutableStateOf(false)}
    var seekDragging by remember(connection.device?.id, connection.snapshot?.mediaEpoch) { mutableStateOf(false) }
    var pagerLockCount by remember(connection.device?.id) { mutableIntStateOf(0) }
    val setPagerLocked: (Boolean) -> Unit = remember(connection.device?.id) {
        { locked ->
            pagerLockCount = (pagerLockCount + if (locked) 1 else -1).coerceAtLeast(0)
        }
    }
    var connectionNotice by remember{mutableStateOf<String?>(null)}
    var hadRemoteState by remember(connection.device?.id) { mutableStateOf(false) }
    val snapshot = connection.snapshot.takeIf { connection.phase == RemotePhase.CONNECTED }
    SideEffect {
        if (snapshot != null) hadRemoteState = true
    }
    val recovering = hadRemoteState && (connection.phase == RemotePhase.CONNECTING ||
        (connection.phase == RemotePhase.FAILED && connection.retryable))
    LaunchedEffect(connection.phase,connection.error){
        if(connection.phase in setOf(RemotePhase.CONNECTED,RemotePhase.OFFLINE))connectionNotice=null
        else connection.error?.let{connectionNotice=it}
    }
    FilewayToast(connectionNotice?.takeIf { connection.device == null || scanning })
    FilewayToast(notice?.takeUnless{it==connection.error||it==connectionNotice})
    val tvNotice=snapshot?.content?.optString("notice")?.takeIf{it!="null"&&it.isNotBlank()}
    FilewayToast(tvNotice)
    val lan=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){permitted=it}
    val camera=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){if(it){scanning=true;cameraError=null}else cameraError="扫码需要相机权限"}
    val image=rememberLauncherForActivityResult(ActivityResultContracts.GetContent()){uri->if(uri!=null)scope.launch{
        try{scanning=false;cameraError=null;model.pair(tvQrFromImage(context,uri))}
        catch(error:Exception){if(error is kotlinx.coroutines.CancellationException)throw error;cameraError=io.github.kkwans.nasfilebrowser.data.operationFeedback(error, "二维码读取失败，请重新选择清晰截图")}
    }}
    fun scan(){if(context.checkSelfPermission(Manifest.permission.CAMERA)==PackageManager.PERMISSION_GRANTED){scanning=true;cameraError=null}else camera.launch(Manifest.permission.CAMERA)}
    fun closeControl(){if(connection.phase==RemotePhase.PAIRING)model.disconnect();onClose()}
    LaunchedEffect(permitted){if(!permitted)lan.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)}
    LifecycleStartEffect(permitted){
        if(permitted)model.startView(viewOwner)
        onStopOrDispose{model.stopView(viewOwner)}
    }
    Dialog(onDismissRequest=::closeControl,properties=DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=false)){
        TvPhoneSystemBars()
        Surface(Modifier.fillMaxSize(),color=MaterialTheme.colorScheme.background){
            BoxWithConstraints(Modifier.fillMaxSize().systemBarsPadding()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)).imePadding()) {
            val landscape = maxWidth >= 560.dp && maxWidth > maxHeight * 1.35f
            val keepRemoteLayout = connection.device != null && (hadRemoteState || snapshot != null)
            val hasRail = landscape && !scanning && keepRemoteLayout
            Column(Modifier.fillMaxSize()) {
                if (scanning) {
                    FilewayTopAppBar("扫描 TV 二维码", null, R.drawable.ic_arrow_back, "返回", { scanning = false }) {
                        FilewayTextButton(onClick = { image.launch("image/*") }) { Text("从图片识别") }
                    }
                } else TvPhoneHeader(connection, recovering, hasRail, ::closeControl) { devicesOpen = true }
                if(scanning){
                    BackHandler{scanning=false}
                    TvQrScanner(Modifier.fillMaxWidth().weight(1f),onCode={scanning=false;model.pair(it)},onError={cameraError=it;scanning=false})
                }else{
                    if (keepRemoteLayout || (!landscape && connection.device != null)) {
                        val pager=rememberFilewayPager(sections.indexOf(section).coerceAtLeast(0),sections.size){index->section=sections[index];selectedTab=true}
                        CompositionLocalProvider(LocalTvPagerSwipeLock provides setPagerLocked) {
                        TvPhonePages(pager, sections, landscape, Modifier.weight(1f),
                            connected = snapshot != null,
                            swipeTabs = pagerLockCount == 0 && !seekDragging && (snapshot?.scene != "IMAGE" || section != "播放")) { page, pageHeight ->
                            val compactHeight = pageHeight < 360.dp
                            val currentSection=sections[page]
                            if (currentSection == "遥控") {
                                TvPhoneRemote(phone, model, connection, snapshot, busy, recovering, landscape,
                                    onSearch = { searchInput = ""; searchOpen = true },
                                    onKeyboard = {
                                        val active = snapshot?.content?.optJSONObject("activeInput")
                                        val fieldId = active?.optString("fieldId")?.takeIf { it.isNotBlank() }
                                        val isPwd = active?.optBoolean("password") == true
                                        lastSyncedFieldId = fieldId
                                        input = if (active == null || isPwd) "" else active.optString("value")
                                        inputOpen = true
                                    },
                                    onBrowse = {
                                        if (!browse.busy && browse.category != "FILES") {
                                            browse.category = "FILES"
                                            browse.pages = emptyList()
                                            browse.error = null
                                        }
                                        section = "文件"; selectedTab = true
                                    },
                                    onPlayback = { section = "播放"; selectedTab = true })
                                return@TvPhonePages
                            }
                            if (snapshot == null) {
                                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                                    verticalArrangement = Arrangement.spacedBy(TvRemoteStyle.gap)) {
                                    item { TvPhoneTargetState(connection, model, recovering) }
                                    if (currentSection == "设置") item { TvRemoteLocalSettings(model) }
                                }
                                return@TvPhonePages
                            }
                            if (currentSection == "文件" && snapshot.capabilities.optInt("fileBrowse") > 0 &&
                                snapshot.content.optBoolean("connected")) {
                                browsePresentation.SaveableStateProvider(snapshot.connectionId + "/" + snapshot.sessionEpoch) {
                                    TvRemoteFiles(model, snapshot, browse)
                                }
                                return@TvPhonePages
                            }
                            if (currentSection == "设置") {
                                TvRemoteSettings(model, phone, snapshot, busy, connection.device?.name ?: "TV")
                                return@TvPhonePages
                            }
                            LazyColumn(Modifier.fillMaxSize(),state=sectionScroll[page],contentPadding=PaddingValues(horizontal=16.dp,vertical=12.dp),
                                horizontalAlignment=Alignment.CenterHorizontally,
                                verticalArrangement=Arrangement.spacedBy(12.dp)){
                            when(currentSection){
                                "文件"->{
                                    item { Text("此 TV 版本的目录浏览会同步切换 TV 页面",
                                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                                    item{FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                                        val routes=listOf("FILES" to "文件","VIDEO" to "视频","MUSIC" to "音乐","IMAGES" to "图片","FAVORITES" to "收藏","RECENT" to "最近播放")+
                                            if(snapshot.capabilities.optInt("recentAccessPage",0)>0)listOf("RECENT_ACCESS" to "最近访问")else emptyList()
                                        routes.forEach{(route,title)->FilterChip(selected=snapshot.content.optString("route")==route,onClick={model.command("app.navigate",JSONObject().put("route",route))},label={Text(title)},shape=RoundedCornerShape(12.dp))}
                                    }}
                                    snapshot.content.optString("directory").takeIf{it.isNotBlank()&&it!="null"}?.let{directory->item{Text(directory,style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)}}
                                    val files=snapshot.content.optJSONArray("files")
                                    if(files!=null)items(files.length(),key={files.getJSONObject(it).getString("id")}){i->val file=files.getJSONObject(i);TvPhoneDeviceRow(file.getString("name"),tvFileKind(file),tvFileIcon(file)){model.command("media.open",JSONObject().put("id",file.getString("id")))}}
                                    items(moreFiles,key={"more/"+it.getString("id")}){file->TvPhoneDeviceRow(file.getString("name"),tvFileKind(file),tvFileIcon(file)){model.command("media.open",JSONObject().put("id",file.getString("id")))}}
                                    if((files?.length()?:0)+moreFiles.size<snapshot.content.optInt("total"))item{FilewayOutlinedButton(onClick=model::loadMore,Modifier.fillMaxWidth()){Text("更多文件")}}
                                }
                                "播放" -> item(key = "playback", contentType = "playback") {
                                    key(snapshot.connectionId, snapshot.sessionEpoch, snapshot.mediaEpoch) {
                                        Box(Modifier.widthIn(max = TvRemoteStyle.panelWidth).fillMaxWidth()) {
                                            TvPhoneMediaControls(
                                                phone, model, snapshot,
                                                compact = landscape && compactHeight,
                                                onSeekDraggingChange = { seekDragging = it },
                                            ) {
                                                section = "文件"
                                                selectedTab = true
                                            }
                                        }
                                    }
                                }
                            }
                            snapshot.content.optString("error").takeIf{it!="null"&&it.isNotBlank()}?.let{message->item{Text(message,color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodyMedium)}}
                            }
                        }
                        }
                    }else{
                        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.TopCenter) {
                            LazyColumn(Modifier.widthIn(max = 680.dp).fillMaxSize(),contentPadding=PaddingValues(horizontal=16.dp,vertical=12.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
                                if(connection.device!=null) {
                                    item{TvPhoneTargetState(connection,model,recovering)}
                                }
                                else {
                                    item{Text("选择 TV",style=MaterialTheme.typography.titleMedium)}
                                    tvDeviceChoices(paired,discovery,model,permitted,
                                        onSearch={if(permitted)model.search()else lan.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)},
                                        onScan=::scan,onImage={image.launch("image/*")})
                                }
                                item { TvRemoteLocalSettings(model) }
                                cameraError?.let{message->item{Text(message,color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodyMedium)}}
                            }
                        }
                    }
                }
            }
            }
        }
    }
    if (searchOpen) FileOperationSheet("搜索 TV 内容", { searchOpen = false }) {
        Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(
                value = searchInput,
                onValueChange = { searchInput = it.take(4096) },
                label = { Text("输入片名、演员或关键词") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            )
            FilewayButton(
                onClick = {
                    if (searchInput.isNotBlank()) {
                        model.command("app.inputText", JSONObject().put("target", "search").put("text", searchInput))
                        searchOpen = false
                    }
                },
                enabled = searchInput.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
            ) { Text("在 TV 搜索") }
        }
    }
    if (inputOpen) {
        val active = snapshot?.content?.optJSONObject("activeInput")
        val activeFieldId = active?.optString("fieldId")?.takeIf { it.isNotBlank() }
        val activeLabel = active?.optString("label")?.takeIf { it.isNotBlank() } ?: "当前输入框"
        val isPassword = active?.optBoolean("password") == true
        val tvValue = active?.optString("value").orEmpty()
        LaunchedEffect(activeFieldId) {
            if (activeFieldId != lastSyncedFieldId) {
                lastSyncedFieldId = activeFieldId
                input = if (active == null || isPassword) "" else tvValue
            }
        }
        LaunchedEffect(input, activeFieldId) {
            if (activeFieldId != null && !isPassword && input != tvValue) {
                kotlinx.coroutines.delay(140)
                model.command("app.inputText", JSONObject()
                    .put("target", "focused")
                    .put("fieldId", activeFieldId)
                    .put("text", input))
            }
        }
        FileOperationSheet("遥控输入", { inputOpen = false }) {
            Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    if (active != null) "正在同步：$activeLabel" else "请先用方向键将电视光标移到输入框",
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (active != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it.take(4096) },
                    label = { Text(if (active != null) activeLabel else "输入内容") },
                    visualTransformation = if (isPassword) androidx.compose.ui.text.input.PasswordVisualTransformation()
                        else androidx.compose.ui.text.input.VisualTransformation.None,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                    maxLines = if (isPassword) 1 else 4,
                    trailingIcon = if (input.isNotEmpty()) {
                        {
                            FilewayTextButton(onClick = { input = "" }) { Text("清空") }
                        }
                    } else null,
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (isPassword) {
                        FilewayButton(
                            onClick = {
                                val payload = JSONObject().put("target", "focused").put("text", input)
                                if (activeFieldId != null) payload.put("fieldId", activeFieldId)
                                model.command("app.inputText", payload)
                                inputOpen = false
                            },
                            modifier = Modifier.weight(1f),
                        ) { Text("发送到 TV") }
                    } else {
                        FilewayButton(
                            onClick = {
                                val payload = JSONObject().put("target", "focused").put("text", input)
                                if (activeFieldId != null) payload.put("fieldId", activeFieldId)
                                model.command("app.inputText", payload)
                                inputOpen = false
                            },
                            modifier = Modifier.weight(1f),
                        ) { Text("完成") }
                    }
                }
            }
        }
    }
    if(devicesOpen)FileOperationSheet(if(connection.device!=null)"当前 TV"else"选择 TV",{devicesOpen=false}) {
        LazyColumn(Modifier.fillMaxWidth().weight(1f,fill=false),verticalArrangement=Arrangement.spacedBy(12.dp)){
            if(connection.device!=null)item{TvPhoneTargetState(connection,model,recovering){model.disconnect();devicesOpen=false}}
            else tvDeviceChoices(paired,discovery,model,permitted,
                onSearch={if(permitted)model.search()else lan.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)},
                onScan={devicesOpen=false;scan()},onImage={devicesOpen=false;image.launch("image/*")},onSelected={devicesOpen=false})
            cameraError?.let{message->item{Text(message,color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodyMedium)}}
        }
    }
}

private val tvAddressInName = Regex("""(?:\d{1,3}\.){3}\d{1,3}|:|@|[/\\]|[a-fA-F0-9]{32}""")

@Composable
private fun TvPhoneHeader(
    connection: RemoteConnectionState, recovering: Boolean, rail: Boolean, onBack: () -> Unit, onDevices: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val status = if (recovering) "正在重连" else tvConnectionStatusLabel(connection.phase, connection.snapshot != null)
    val device = connection.device?.name?.takeIf { it.isNotBlank() && !tvAddressInName.containsMatchIn(it) }
    Row(Modifier.fillMaxWidth().heightIn(min = FilewaySpace.appBar), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(if (rail) TvPhoneRailWidth else 56.dp), contentAlignment = Alignment.Center) {
            FilewayIconButton(onBack, Modifier.size(FilewaySpace.target)) {
                FilewayIcon(Art.drawable.fileway_ic_arrow_back, "返回", Modifier.size(24.dp), tint = colors.onBackground)
            }
        }
        Column(Modifier.weight(1f).padding(start = if (rail) FilewaySpace.page else 0.dp, end = 8.dp, top = 4.dp, bottom = 4.dp)) {
            Text("TV 遥控", Modifier.semantics { heading() }, style = FilewayTheme.text.appBar,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(device ?: status, style = FilewayTheme.text.metadata, color = colors.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Box(Modifier.padding(end = FilewaySpace.page).heightIn(min = FilewaySpace.target)
            .clip(TvRemoteStyle.shape).clickable(role = Role.Button, onClick = onDevices)
            .semantics {
                contentDescription = "设备"
                stateDescription = status
            }, contentAlignment = Alignment.Center) {
            Row(Modifier.background(colors.surfaceContainer, CircleShape).padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                FilewayIcon(Art.drawable.fileway_ic_cast, null, Modifier.size(18.dp),
                    tint = if (connection.phase == RemotePhase.CONNECTED && !recovering) colors.primary else colors.onSurfaceVariant)
                Text(if (device == null) "设备" else status, Modifier.clearAndSetSemantics {},
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1, color = colors.onSurface)
                FilewayIcon(R.drawable.ic_expand_more, null, Modifier.size(16.dp), tint = colors.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun TvPhoneRemote(
    phone: ClientModel,
    model: TvControlModel,
    connection: RemoteConnectionState,
    snapshot: RemoteSnapshot?,
    busy: Boolean,
    recovering: Boolean,
    landscape: Boolean,
    onSearch: () -> Unit,
    onKeyboard: () -> Unit,
    onBrowse: () -> Unit,
    onPlayback: () -> Unit,
) {
    val detailsKey = snapshot?.scene == "BROWSE" && snapshot.capabilities.optInt("fileDetailsKey") > 0
    val connected = snapshot != null
    val hasVolume = snapshot?.scene == "VIDEO" || snapshot?.scene == "AUDIO"
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val viewport = constraints.maxHeight
        val gap = if (maxHeight < 520.dp) 8.dp else TvRemoteStyle.gap
        val type = MaterialTheme.typography
        val density = LocalDensity.current
        val gutter = 16.dp
        val minActions = with(density) { (type.labelMedium.fontSize.toDp() * 2 + 12.dp) * 3 + 20.dp }
            .coerceAtLeast(220.dp)
        val width = minOf(maxWidth, if (landscape) 608.dp else 416.dp) - TvRemoteStyle.pageInset * 2
        val split = landscape && width >= minActions + gutter + 168.dp
        // Slot sizes depend on the window and typography, never the current TV scene.
        val quickHeight = with(density) { type.labelMedium.lineHeight.toDp() + 38.dp }.coerceAtLeast(56.dp)
        val mediaHeight = with(density) { type.titleSmall.lineHeight.toDp() + type.bodySmall.lineHeight.toDp() + 26.dp }
            .coerceAtLeast(70.dp)
        val topHeight = if (split) maxOf(quickHeight, mediaHeight, 80.dp) else quickHeight + gap + mediaHeight
        val volumeHeight = with(density) { type.titleSmall.lineHeight.toDp().coerceAtLeast(48.dp) }
        Layout(
            modifier = Modifier.widthIn(max = if (landscape) 608.dp else 416.dp).fillMaxWidth()
                .verticalScroll(rememberScrollState()).padding(horizontal = TvRemoteStyle.pageInset, vertical = gap),
            content = {
                Box(Modifier.fillMaxWidth().height(topHeight).verticalScroll(rememberScrollState()),
                    contentAlignment = Alignment.Center) {
                    when {
                        snapshot == null -> TvPhoneInlineConnection(connection, model, recovering)
                        snapshot.scene == "LOGIN" -> TvPhoneLoginAction(phone, model, busy)
                        split && hasVolume -> {
                            val name = snapshot.content.optJSONObject("media")?.optString("name")
                                ?.takeIf { it.isNotBlank() && it != "null" } ?: "TV 媒体"
                            val playing = snapshot.content.optJSONObject("playback")?.opt("playing") as? Boolean
                            TvPhoneQuickPlayback(phone, model, snapshot, name, playing == true, onPlayback,
                                compact = true, showProgress = true, enabled = playing != null)
                        }
                        split -> TvPhoneNavigationShortcuts(model, onSearch)
                        else -> Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                            TvPhoneNavigationShortcuts(model, onSearch)
                            TvPhonePortraitMedia(phone, model, snapshot, true, onBrowse, onPlayback)
                        }
                    }
                }
                BoxWithConstraints {
                    TvPhoneDpad(model, diameter = maxWidth, compact = maxWidth < 192.dp, landscape = split,
                        detailsKey = detailsKey, enabled = connected)
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(gap)) {
                    Box(Modifier.fillMaxWidth().height(volumeHeight), contentAlignment = Alignment.Center) {
                        if (hasVolume) TvPhoneVolumeRocker(model, snapshot, connected)
                    }
                    TvPhoneActionRow(model, enabled = connected, onKeyboard = onKeyboard)
                }
            },
        ) { children, bounds ->
            val space = gap.roundToPx()
            val panelWidth = if (split) maxOf(minActions.roundToPx(), bounds.maxWidth - gutter.roundToPx() - 248.dp.roundToPx())
                else bounds.maxWidth
            val panel = Constraints.fixedWidth(panelWidth)
            val top = children[0].measure(panel)
            val bottom = children[2].measure(panel)
            val dialWidth = if (split) bounds.maxWidth - panelWidth - gutter.roundToPx() else bounds.maxWidth
            val geometry = tvRemoteGeometry(viewport, dialWidth, top.height, bottom.height, space, 168.dp.roundToPx(), split)
            val dial = children[1].measure(Constraints.fixed(geometry.diameter, geometry.diameter))
            layout(bounds.maxWidth, geometry.height) {
                top.placeRelative(bounds.maxWidth - panelWidth, 0)
                dial.placeRelative((dialWidth - geometry.diameter) / 2, geometry.dialTop)
                bottom.placeRelative(bounds.maxWidth - panelWidth, geometry.buttonsTop)
            }
        }
    }
}

@Composable
private fun TvPhonePortraitMedia(
    phone: ClientModel,
    model: TvControlModel,
    snapshot: RemoteSnapshot?,
    connected: Boolean,
    onBrowse: () -> Unit,
    onPlayback: () -> Unit,
) {
    if (snapshot == null || snapshot.scene == "LOGIN") return
    val active = snapshot.scene == "VIDEO" || snapshot.scene == "AUDIO"
    val media = snapshot.content.optJSONObject("media")
    val player = snapshot.content.optJSONObject("playback")
    val name = media?.optString("name")?.takeIf { it.isNotBlank() && it != "null" }
    val playing = player?.optBoolean("playing") == true
    val ready = connected && player != null && !player.optBoolean("preparing")
    val view = LocalView.current
    var recentPage by remember(snapshot.connectionId, snapshot.sessionEpoch, snapshot.mediaEpoch, active) {
        mutableStateOf<TvBrowsePage?>(null)
    }
    var opening by remember(snapshot.connectionId, snapshot.sessionEpoch, snapshot.mediaEpoch) { mutableStateOf(false) }
    LaunchedEffect(snapshot.connectionId, snapshot.sessionEpoch, snapshot.mediaEpoch, active, connected) {
        if (!active && connected && snapshot.capabilities.optInt("fileBrowse") > 0) {
            try {
                recentPage = TvBrowsePage.decode(model.remoteRequest(snapshot, "browse.list", JSONObject().put("category", "RECENT")))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                recentPage = null
            }
        }
    }
    val recent = recentPage?.rows?.firstOrNull { it.mediaKind() in setOf(MediaKind.VIDEO, MediaKind.AUDIO) }
    val artworkId = if (active) media?.optString("id").orEmpty() else recent?.wirePath.orEmpty()
    val title = if (active) name ?: "TV 媒体" else recent?.name ?: "从电视文件选片"
    val duration = if (active) player?.optLong("durationMs") ?: 0L else 0L
    val position = player?.optLong("positionMs")?.coerceIn(0L, duration.coerceAtLeast(0L)) ?: 0L
    val activate: () -> Unit = {
        when {
            active -> onPlayback()
            recent == null -> onBrowse()
            !opening -> {
                opening = true
                model.work {
                    try {
                        val payload = JSONObject().put("browseId", recentPage?.id).put("id", recent.wirePath)
                        model.remoteRequest(snapshot, "browse.open", payload, mediaBound = true)
                    } finally {
                        opening = false
                    }
                }
            }
        }
    }
    Surface(shape = TvRemoteStyle.shape, color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f).heightIn(min = 54.dp).clip(RoundedCornerShape(8.dp))
                    .clickable(enabled = connected && !opening, role = Role.Button, onClick = activate),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (connected && (active || recent != null)) {
                        TvPhoneArtwork(phone, model, snapshot, artworkId, title,
                            browseId = recentPage?.id.takeUnless { active },
                            revision = if (active) media?.optString("modified").orEmpty() else recent?.modified.orEmpty())
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        if (active) TvRemoteNowPlayingTitle(title, MaterialTheme.typography.titleSmall)
                        else Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val subtitle = when {
                            !connected -> "等待重新连接"
                            opening || active && player?.optBoolean("preparing") == true -> "正在准备"
                            active && duration > 0 -> "${tvRemoteTime(position)} / ${tvRemoteTime(duration)}"
                            active && playing -> "正在播放"
                            active -> "已暂停"
                            recent != null -> "继续播放"
                            else -> "在 TV 上打开"
                        }
                        Text(subtitle, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (active && duration > 0L) {
                            val fraction = (position.toDouble() / duration).toFloat()
                            val colors = MaterialTheme.colorScheme
                            val buffered = player?.optLong("bufferedMs")?.toDouble()?.div(duration)?.toFloat()
                            val cached = remoteCacheRanges(snapshot.content.optJSONObject("cache"), duration)
                            Canvas(Modifier.padding(start = 2.dp, end = 2.dp, top = 2.dp).fillMaxWidth().height(3.dp)) {
                                drawMediaProgressTrack(fraction, colors.outlineVariant, colors.primary,
                                    buffered = buffered, bufferedColor = colors.onSurfaceVariant.copy(alpha = .55f),
                                    downloadedColor = colors.primary.copy(alpha = .35f), cachedRanges = cached,
                                    bufferedFrom = fraction)
                            }
                        }
                    }
                }
                Spacer(Modifier.width(4.dp))
                FilledIconButton(
                    onClick = {
                        if (active) {
                            view.tvRemoteHaptic(HapticFeedbackConstants.VIRTUAL_KEY)
                            model.commandFor(snapshot, if (playing) "playback.pause" else "playback.play")
                        } else activate()
                    },
                    enabled = if (active) ready else connected && !opening,
                    modifier = Modifier.size(48.dp),
                ) {
                    val icon = when {
                        active && playing -> Art.drawable.fileway_ic_pause
                        active || recent != null -> Art.drawable.fileway_ic_play_arrow
                        else -> R.drawable.ic_arrow_forward
                    }
                    val description = when {
                        active && playing -> "暂停 TV 播放"
                        active -> "播放 TV 媒体"
                        recent != null -> "在 TV 继续播放"
                        else -> "浏览 TV 文件"
                    }
                    FilewayIcon(icon, description, Modifier.size(22.dp))
                }
            }
        }
    }
}

@Composable
private fun TvPhoneVolumeRocker(model: TvControlModel, snapshot: RemoteSnapshot?, connected: Boolean) {
    val colors = MaterialTheme.colorScheme
    val view = LocalView.current
    val player = snapshot?.content?.optJSONObject("playback")
    val limit = snapshot?.capabilities?.optInt("volumeMax", 100)?.coerceIn(100, 200) ?: 100
    val volume = player?.optInt("volume", -1)?.takeIf { it in 0..limit }
    val enabled = connected && player != null && !player.optBoolean("preparing") &&
        snapshot.scene in setOf("VIDEO", "AUDIO")
    fun change(delta: Int) {
        if (snapshot != null && volume != null) {
            view.tvDirectionHaptic()
            adjustTvPhoneVolume(model, snapshot, volume, limit, delta)
        }
    }
    Surface(shape = TvRemoteStyle.shape, color = colors.surface) {
        Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            TvPhoneVolumeKey(increase = false, enabled = enabled && volume != null && volume > 0) { change(-5) }
            Row(Modifier.weight(1f, fill = false).widthIn(min = 108.dp).padding(horizontal = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically) {
                FilewayIcon(Art.drawable.fileway_ic_volume_up, if (volume != null) "TV 音量" else null,
                    Modifier.size(20.dp), tint = colors.onSurfaceVariant)
                Text(volume?.let { "$it%" } ?: "音量",
                    style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                    color = if (enabled) colors.onSurface else colors.onSurfaceVariant, maxLines = 1)
            }
            TvPhoneVolumeKey(increase = true, enabled = enabled && volume != null && volume < limit) { change(5) }
        }
    }
}

@Composable
private fun TvPhoneVolumeKey(increase: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val description = if (increase) "提高 TV 音量 5%" else "降低 TV 音量 5%"
    val tint = if (enabled) colors.onSurface else colors.onSurfaceVariant.copy(alpha = .50f)
    FilewayIconButton(onClick, Modifier.width(52.dp).height(48.dp)
        .semantics { contentDescription = description }, enabled = enabled) {
        Text(if (increase) "+" else "−", modifier = Modifier.clearAndSetSemantics {},
            style = MaterialTheme.typography.titleLarge, color = tint)
    }
}

private fun adjustTvPhoneVolume(model: TvControlModel, snapshot: RemoteSnapshot, volume: Int, limit: Int, delta: Int) {
    val payload = if (snapshot.capabilities.has("volumeMax")) JSONObject().put("delta", delta)
    else JSONObject().put("volume", (volume + delta).coerceIn(0, limit))
    model.commandFor(snapshot, "playback.setVolume", payload)
}

@Composable
internal fun TvPhoneVolumeKeys(model: TvControlModel, snapshot: RemoteSnapshot, volume: Int, limit: Int, enabled: Boolean) {
    val colors = MaterialTheme.colorScheme
    val view = LocalView.current
    fun change(delta: Int) {
        view.tvDirectionHaptic()
        adjustTvPhoneVolume(model, snapshot, volume, limit, delta)
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("音量", Modifier.padding(start = 2.dp).weight(1f), style = MaterialTheme.typography.labelMedium,
            color = colors.onSurfaceVariant)
        Surface(shape = RoundedCornerShape(12.dp), color = colors.surface,
            border = BorderStroke(1.dp, colors.outlineVariant)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FilewayIconButton({ change(-5) }, Modifier.size(48.dp).semantics { contentDescription = "降低 TV 音量 5%" },
                    enabled = enabled && volume > 0) {
                    Text("−", style = MaterialTheme.typography.titleLarge, modifier = Modifier.clearAndSetSemantics {})
                }
                Text("$volume%", Modifier.widthIn(min = 56.dp), style = MaterialTheme.typography.labelLarge,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                FilewayIconButton({ change(5) }, Modifier.size(48.dp).semantics { contentDescription = "提高 TV 音量 5%" },
                    enabled = enabled && volume < limit) {
                    Text("+", style = MaterialTheme.typography.titleLarge, modifier = Modifier.clearAndSetSemantics {})
                }
            }
        }
    }
}

@Composable
private fun TvPhoneInlineConnection(connection: RemoteConnectionState, model: TvControlModel, recovering: Boolean) {
    val phase = connection.phase
    val pending = recovering || phase == RemotePhase.PAIRING || phase == RemotePhase.CONNECTING || phase == RemotePhase.CONNECTED
    val message = if (recovering) "连接中断，正在恢复" else when (phase) {
        RemotePhase.PAIRING -> "等待 TV 允许连接"
        RemotePhase.CONNECTING -> "正在连接 TV"
        RemotePhase.CONNECTED -> "正在同步 TV 状态"
        RemotePhase.FAILED, RemotePhase.BUSY -> connection.error ?: "暂时无法连接 TV"
        RemotePhase.OFFLINE -> "未连接"
    }
    val failed = phase == RemotePhase.FAILED || phase == RemotePhase.BUSY
    val colors = MaterialTheme.colorScheme
    Surface(color = colors.surface, shape = TvRemoteStyle.shape) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (pending) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                else FilewayIcon(Art.drawable.fileway_ic_cast, null, Modifier.size(20.dp),
                    tint = if (failed) colors.error else colors.onSurfaceVariant)
                Text(message, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
                    color = if (failed && !pending) colors.error else colors.onSurface)
                if (!failed) {
                    FilewayTextButton(onClick = model::disconnect) { Text(if (pending) "取消" else "断开") }
                }
            }
            if (failed) {
                Spacer(Modifier.height(8.dp))
                FilewayButton(onClick = model::reconnectNow, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(if (connection.needsPairing) "重新申请授权" else "重试")
                }
            }
        }
    }
}

private val TvPhoneRailWidth = 110.dp
private val TvPhoneRailDivider = 1.dp

@Composable
private fun TvPhonePages(
    pager: PagerState, sections: List<String>, landscape: Boolean, modifier: Modifier, connected: Boolean, swipeTabs: Boolean,
    page: @Composable (Int, Dp) -> Unit,
) {
    Column(modifier.fillMaxWidth()) {
        if (!landscape) FilewayPagerTabs(pager, sections, enabled = connected, singleLine = true)
        Row(Modifier.fillMaxSize()) {
            if (landscape) {
                val scope = rememberCoroutineScope()
                Column(
                    Modifier.width(TvPhoneRailWidth).fillMaxHeight().verticalScroll(rememberScrollState())
                        .selectableGroup().padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
                ) {
                    sections.forEachIndexed { index, label ->
                        val selected = pager.currentPage == index
                        val shape = RoundedCornerShape(12.dp)
                        Box(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(shape)
                                .background(if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.background)
                                .selectable(selected, enabled = connected, role = Role.Tab, onClick = { scope.launch { pager.animateScrollToPage(index) } })
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(label, style = MaterialTheme.typography.labelLarge,
                                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                VerticalDivider(Modifier.fillMaxHeight().padding(vertical = 16.dp), thickness = TvPhoneRailDivider,
                    color = MaterialTheme.colorScheme.outlineVariant)
            }
            BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()) {
                val pageHeight = maxHeight
                HorizontalPager(pager, Modifier.fillMaxSize(), userScrollEnabled = connected && swipeTabs) { index -> page(index, pageHeight) }
            }
        }
    }
}

internal fun tvConnectionStatusLabel(phase: RemotePhase, snapshotAvailable: Boolean): String = when (phase) {
    RemotePhase.OFFLINE -> "未连接"
    RemotePhase.PAIRING -> "正在配对"
    RemotePhase.CONNECTING -> "正在连接"
    RemotePhase.CONNECTED -> if (snapshotAvailable) "已连接" else "正在同步"
    RemotePhase.BUSY -> "连接暂不可用"
    RemotePhase.FAILED -> "连接失败"
}

private fun tvFileKind(file:JSONObject):String = if(file.optBoolean("directory"))"文件夹"else when(file.optString("kind")){
    "VIDEO"->"视频";"AUDIO"->"音乐";"IMAGE"->"图片";else->"文件"
}

private fun tvFileIcon(file:JSONObject):Int = if(file.optBoolean("directory"))R.drawable.ic_folder else when(file.optString("kind")){
    "VIDEO"->R.drawable.ic_video;"AUDIO"->R.drawable.ic_audio;"IMAGE"->R.drawable.ic_image;else->R.drawable.ic_file
}

/** Keep the current target visible until the user explicitly ends the attempt or connection. */
@Composable private fun TvPhoneTargetState(connection:RemoteConnectionState,model:TvControlModel,recovering:Boolean,onDisconnect:()->Unit=model::disconnect){
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(12.dp)){
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(44.dp).background(MaterialTheme.colorScheme.primaryContainer, TvRemoteStyle.shape),
                contentAlignment = Alignment.Center) {
                FilewayIcon(Art.drawable.fileway_ic_cast, null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
            }
            Text(connection.device?.name.orEmpty(), Modifier.weight(1f), style=MaterialTheme.typography.titleMedium)
        }
        when(connection.phase){
            RemotePhase.PAIRING->{
                Text("等待 TV 允许连接", style = MaterialTheme.typography.bodyMedium)
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            RemotePhase.CONNECTING->{Text(if(recovering)"连接中断，正在恢复"else"正在连接…",style=MaterialTheme.typography.bodyMedium);LinearProgressIndicator(Modifier.fillMaxWidth())}
            RemotePhase.CONNECTED->{
                Text(if(connection.snapshot==null)"正在同步 TV 状态…"else"已连接",style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                if(connection.snapshot==null)LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            RemotePhase.FAILED,RemotePhase.BUSY->{
                if (recovering) {
                    Text("连接中断，正在恢复", style = MaterialTheme.typography.bodyMedium)
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                } else {
                    Text(connection.error?:"连接暂不可用",style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.error)
                }
                FilewayButton(onClick=model::reconnectNow,modifier=Modifier.fillMaxWidth()){Text(if (connection.needsPairing) "重新申请授权" else "重新连接")}
            }
            RemotePhase.OFFLINE->Text("未连接",style=MaterialTheme.typography.bodyMedium)
        }
        FilewayOutlinedButton(onClick=onDisconnect,modifier=Modifier.fillMaxWidth().heightIn(min = 48.dp)){
            Text(if(connection.phase in setOf(RemotePhase.PAIRING,RemotePhase.CONNECTING))"取消连接"else"断开连接")
        }
    }
}

private fun LazyListScope.tvDeviceChoices(paired:List<PairedTv>,discovery:TvDiscoveryState,model:TvControlModel,permitted:Boolean,
    onSearch:()->Unit,onScan:()->Unit,onImage:()->Unit,onSelected:()->Unit={}){
    item{Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
        FilewayOutlinedButton(onClick=onSearch,modifier=Modifier.weight(1f)){Text(if(permitted)"重新搜索"else"允许局域网访问")}
        FilewayButton(onClick=onScan,modifier=Modifier.weight(1f)){Text("扫码配对")}
    }}
    item{FilewayTextButton(onClick=onImage,modifier=Modifier.fillMaxWidth()){Text("从图片识别二维码")}}
    if(paired.isNotEmpty()){
        item{Text("已配对",style=MaterialTheme.typography.labelLarge,color=MaterialTheme.colorScheme.onSurfaceVariant)}
        items(paired,key={"saved/"+it.id}){device->
            val found=discovery.devices.firstOrNull{permitted&&it.id==device.id&&it.fingerprint==device.fingerprint}
            val changed=if(found==null)discovery.devices.firstOrNull{permitted&&it.id==device.id}else null
            val subtitle=when{
                changed!=null->"TV 身份已变化 · 点击重新配对"
                !device.trusted->"配对待确认"
                found!=null->"局域网可用"
                else->"已配对"
            }
            TvPhoneDeviceRow(device.name,subtitle,Art.drawable.fileway_ic_cast){
                when{
                    changed!=null->model.requestPairing(changed)
                    device.trusted->model.connect(if(found!=null)device.descriptor().at(found.address,found.port)else device.descriptor())
                    else->model.requestPairing(if(found!=null)device.descriptor().at(found.address,found.port)else device.descriptor())
                }
                onSelected()
            }
        }
    }
    val discovered=if(permitted)discovery.devices.filter{candidate->paired.none{it.id==candidate.id}}else emptyList()
    if(discovered.isNotEmpty()){
        item{Text("发现的 TV",style=MaterialTheme.typography.labelLarge,color=MaterialTheme.colorScheme.onSurfaceVariant)}
        items(discovered,key={"found/"+it.id}){device->TvPhoneDeviceRow(device.name,"请求连接",Art.drawable.fileway_ic_cast){model.requestPairing(device);onSelected()}}
    }
    if(!permitted)item{Text("未获得局域网访问权限，无法搜索局域网中的 TV",style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.error)}
    if(permitted&&discovery.searching)item{Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
        CircularProgressIndicator(Modifier.size(20.dp),strokeWidth=2.dp)
        Text("正在搜索 TV…",style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
    }}
    if(permitted&&!discovery.searching&&discovered.isEmpty()&&paired.isEmpty())item{
        Text(discovery.error?:"未发现 TV",style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if(permitted&&(discovered.isNotEmpty()||paired.isNotEmpty()))discovery.error?.let{message->item{
        Text(message,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.error)
    }}
}

@Composable internal fun rememberTvControlModel():TvControlModel {
    val owner=requireNotNull(LocalViewModelStoreOwner.current)
    return remember(owner){ViewModelProvider(owner)[TvControlModel::class.java]}
}

@Composable
private fun TvPhoneLoginAction(phone: ClientModel, model: TvControlModel, busy: Boolean) {
    val state by phone.state.collectAsStateWithLifecycle()
    val source = if (state.connected) phone.tvAuthorizationContext() else null
    val tint = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth().heightIn(min = 32.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilewayIcon(Art.drawable.fileway_ic_person, null, Modifier.size(18.dp), tint = tint)
            Text("TV 尚未登录", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
                color = tint, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            Spacer(Modifier.width(18.dp))
        }
        if (source != null) {
            FilewayTextButton(onClick = { model.authorize(phone, source) }, enabled = !busy,
                modifier = Modifier.heightIn(min = FilewaySpace.target)) {
                Text(if (busy) "正在授权…" else "用手机账号登录")
            }
        }
    }
}

@Composable private fun TvPhoneDeviceRow(title:String,subtitle:String,leading:Int?=null,onClick:()->Unit){
    Surface(onClick=onClick,shape=RoundedCornerShape(12.dp),color=MaterialTheme.colorScheme.surface,modifier=Modifier.fillMaxWidth()){
        Row(Modifier.heightIn(min=56.dp).padding(horizontal=16.dp,vertical=12.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
            if(leading!=null)FilewayIcon(leading,null,Modifier.size(24.dp),tint=MaterialTheme.colorScheme.onSurfaceVariant)
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(2.dp)){
                Text(title,style=MaterialTheme.typography.bodyMedium)
                if(subtitle.isNotBlank())Text(subtitle,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            FilewayIcon(R.drawable.ic_arrow_forward,null,Modifier.size(18.dp),tint=MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
/** Catalog art requires a matching phone session. File previews stay TV-authorized. */
@Composable
private fun TvPhoneArtwork(
    phone: ClientModel, model: TvControlModel, snapshot: RemoteSnapshot, id: String, title: String,
    browseId: String? = null, revision: String = "",
) {
    val catalog = browseId == null && snapshot.content.optJSONObject("catalog") != null
    val preview = id.isNotBlank() && id != "null" && snapshot.capabilities.optInt("mediaPreview") > 0
    if (!catalog && !preview) return
    val colors = MaterialTheme.colorScheme
    Box(Modifier.size(48.dp).clip(RoundedCornerShape(8.dp))
        .background(Brush.linearGradient(listOf(colors.primaryContainer, colors.surfaceContainerHigh, colors.secondaryContainer)))
        .clearAndSetSemantics {}) {
        val matched = if (catalog) rememberTvMatchedMedia(phone, snapshot, title) else null
        val loader = phone.previewImageLoader
        val artwork = matched?.backdrop
        if (matched != null && artwork != null && loader != null) {
            CompositionLocalProvider(LocalMediaArtworkBinding provides matched.binding) {
                MediaImage(artwork, loader, Modifier.fillMaxSize(), framed = false, maxDecodePx = 256,
                    showPlaceholder = false)
            }
        } else if (!catalog && preview) {
            TvRemoteArtwork(model, snapshot, id, title, Modifier.fillMaxSize(), scale = ContentScale.Crop,
                browseId = browseId, contentRevision = revision, imageOnly = true)
        }
    }
}

/** The visible media and its action come from the same source-fenced snapshot. */
@Composable private fun TvPhoneQuickPlayback(phone:ClientModel,model:TvControlModel,snapshot:RemoteSnapshot,name:String,playing:Boolean,onOpen:()->Unit,
    modifier:Modifier=Modifier,compact:Boolean=false,showProgress:Boolean=false,enabled:Boolean=true){
    val playback = snapshot.content.optJSONObject("playback")
    val duration = playback?.optLong("durationMs") ?: 0
    val view = LocalView.current
    val colors = MaterialTheme.colorScheme
    Surface(modifier, shape = RoundedCornerShape(12.dp),
        color = colors.surface) {
        Row(Modifier.fillMaxWidth().padding(start=12.dp,end=4.dp,top=4.dp,bottom=4.dp),verticalAlignment=Alignment.CenterVertically){
            Row(Modifier.weight(1f).heightIn(min=48.dp).clickable(enabled=enabled,role=Role.Button,onClick=onOpen),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val media = snapshot.content.optJSONObject("media")
                TvPhoneArtwork(phone, model, snapshot, media?.optString("id").orEmpty(), name,
                    revision = media?.optString("modified").orEmpty())
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    TvRemoteNowPlayingTitle(name,
                        style = if (showProgress) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyMedium,
                        maxLines = if (compact) 1 else 2)
                    if (showProgress && playback != null && duration > 0) {
                        val position = playback.optLong("positionMs").coerceIn(0L, duration)
                        val progress = (position.toDouble() / duration).toFloat()
                        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().height(3.dp))
                        Text("${tvRemoteTime(position)} / ${tvRemoteTime(duration)}",
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            FilewayIconButton(onClick={
                view.tvRemoteHaptic(HapticFeedbackConstants.VIRTUAL_KEY)
                model.commandFor(snapshot,if(playing)"playback.pause"else"playback.play")
            },modifier=Modifier.size(48.dp),enabled=enabled && playback?.optBoolean("preparing") != true){
                FilewayIcon(if(playing)Art.drawable.fileway_ic_pause else Art.drawable.fileway_ic_play_arrow,if(playing)"暂停 TV 播放"else"播放 TV 媒体")
            }
        }
    }
}

@Composable
private fun TvPhoneNavigationShortcuts(model: TvControlModel, onSearch: () -> Unit) {
    val view = LocalView.current
    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface, TvRemoteStyle.shape),
        horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        TvRemoteAction("TV 文件", Art.drawable.fileway_ic_folder, Modifier.weight(1f)) {
            view.tvRemoteHaptic(HapticFeedbackConstants.CONTEXT_CLICK)
            model.command("app.navigate", JSONObject().put("route", "FILES"))
        }
        TvRemoteAction("TV 搜索", Art.drawable.fileway_ic_search, Modifier.weight(1f)) {
            view.tvRemoteHaptic(HapticFeedbackConstants.KEYBOARD_TAP)
            onSearch()
        }
        TvRemoteAction("TV 设置", Art.drawable.fileway_ic_settings, Modifier.weight(1f)) {
            view.tvRemoteHaptic(HapticFeedbackConstants.CONTEXT_CLICK)
            model.command("app.navigate", JSONObject().put("route", "SETTINGS"))
        }
    }
}

@Composable
private fun TvPhoneActionRow(model: TvControlModel, enabled: Boolean = true, onKeyboard: () -> Unit) {
    val view = LocalView.current
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        TvRemoteAction("返回", Art.drawable.fileway_ic_arrow_back, Modifier.weight(1f), enabled, standalone = true) {
            view.tvBackHaptic()
            model.command("app.back")
        }
        TvRemoteAction("首页", Art.drawable.fileway_ic_home, Modifier.weight(1f), enabled, standalone = true) {
            view.tvRemoteHaptic(HapticFeedbackConstants.CONTEXT_CLICK)
            model.command("app.navigate", JSONObject().put("route", "HOME"))
        }
        TvRemoteAction("键盘", Art.drawable.fileway_ic_edit, Modifier.weight(1f), enabled, standalone = true) {
            view.tvRemoteHaptic(HapticFeedbackConstants.KEYBOARD_TAP)
            onKeyboard()
        }
    }
}

private fun View.tvDirectionHaptic() {
    tvRemoteHaptic(if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.SEGMENT_FREQUENT_TICK else HapticFeedbackConstants.CLOCK_TICK)
}

private fun View.tvConfirmHaptic() {
    tvRemoteHaptic(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY)
}

private fun View.tvBackHaptic() {
    tvRemoteHaptic(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.GESTURE_END else HapticFeedbackConstants.VIRTUAL_KEY_RELEASE)
}

/** The full-screen Dialog owns its system bars independently of the Activity. */
@Composable private fun TvPhoneSystemBars(){
    val view=LocalView.current
    val window=(view.parent as? DialogWindowProvider)?.window
    val light=MaterialTheme.colorScheme.background.luminance()>.5f
    SideEffect {
        window?.let{
            @Suppress("DEPRECATION")
            it.statusBarColor=android.graphics.Color.TRANSPARENT
            @Suppress("DEPRECATION")
            it.navigationBarColor=android.graphics.Color.TRANSPARENT
            if(Build.VERSION.SDK_INT>=29)it.isNavigationBarContrastEnforced=false
            val bars=WindowCompat.getInsetsController(it,view)
            bars.isAppearanceLightStatusBars=light
            bars.isAppearanceLightNavigationBars=light
        }
    }
}

@Composable
private fun TvPhoneDpad(
    model: TvControlModel,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    detailsKey: Boolean = false,
    landscape: Boolean = false,
    diameter: Dp? = null,
    enabled: Boolean = true,
) {
    val padSize = diameter ?: if (compact) 168.dp else 192.dp
    val view = LocalView.current
    val colors = MaterialTheme.colorScheme
    val keySize = (padSize * .32f).coerceAtLeast(48.dp)
    val light = colors.surface.luminance() > .5f
    val directions = remember { List(4) { MutableInteractionSource() } }
    val pressed = directions.map { it.collectIsPressedAsState() }
    val iconOnly = landscape || keySize < with(LocalDensity.current) {
        MaterialTheme.typography.labelLarge.fontSize.toDp() * 2 + 12.dp
    }
    Box(
        modifier.size(padSize).clip(CircleShape).drawWithCache {
            val rim = Brush.verticalGradient(listOf(colors.outlineVariant, colors.outline.copy(alpha = .60f)))
            val face = Brush.verticalGradient(if (light) listOf(colors.surface, colors.surfaceContainerHigh)
                else listOf(colors.surfaceContainerHigh, colors.surfaceContainerLow))
            val socket = Brush.verticalGradient(listOf(colors.outlineVariant, colors.surface),
                startY = size.height * .31f, endY = size.height * .69f)
            val radius = size.minDimension / 2f
            val inset = 3.dp.toPx()
            val diagonal = (radius - inset) * .7071f
            val seam = 1.5.dp.toPx()
            val inner = radius * .39f
            val stroke = Stroke(radius - inset - inner)
            val start = inset + stroke.width / 2f
            val arcSize = Size(size.width - 2 * start, size.height - 2 * start)
            onDrawBehind {
                drawCircle(rim)
                drawCircle(face, radius = radius - inset)
                for (index in pressed.indices) {
                    if (pressed[index].value) drawArc(
                        colors.primary.copy(alpha = .18f), 225f + 90f * index, 90f, false,
                        topLeft = Offset(start, start), size = arcSize, style = stroke,
                    )
                }
                val slash = Offset(diagonal, diagonal)
                val backslash = Offset(diagonal, -diagonal)
                drawLine(colors.outlineVariant, center - slash, center + slash, seam)
                drawLine(colors.outlineVariant, center - backslash, center + backslash, seam)
                drawCircle(socket, inner)
            }
        },
        contentAlignment = Alignment.Center,
    ) {
        @Composable
        fun direction(index: Int, key: String, label: String, alignment: Alignment) {
            // Keep the five accessibility rectangles disjoint, even on compact displays.
            FilewayIconButton(
                modifier = Modifier.align(alignment).size(padSize * .33f),
                interactionSource = directions[index],
                enabled = enabled,
                onClick = {
                    view.tvDirectionHaptic()
                    model.command("app.key", JSONObject().put("key", key))
                },
            ) {
                FilewayIcon(Art.drawable.fileway_ic_expand_more, label,
                    Modifier.size(if (landscape) 32.dp else 36.dp).rotate(180f + index * 90f),
                    tint = if (enabled) colors.onSurface else colors.onSurface.copy(alpha = .38f))
            }
        }
        direction(0, "up", "上", Alignment.TopCenter)
        direction(3, "left", "左", AbsoluteAlignment.CenterLeft)
        direction(1, "right", "右", AbsoluteAlignment.CenterRight)
        direction(2, "down", "下", Alignment.BottomCenter)
        Box(Modifier.size(keySize), propagateMinConstraints = true) {
            TvPhoneConfirmKey(
                compact = compact, detailsKey = detailsKey,
                onConfirm = { model.command("app.key", JSONObject().put("key", "ok")) },
                onDetails = { model.command("app.key", JSONObject().put("key", "details")) },
                iconOnly = iconOnly, enabled = enabled,
            )
        }
    }
}

@Composable internal fun TvPhoneConfirmKey(compact:Boolean,detailsKey:Boolean,onConfirm:()->Unit,onDetails:()->Unit,
    iconOnly:Boolean=false,enabled:Boolean=true){
    val size = when {
        iconOnly -> if (compact) 48.dp else 64.dp
        compact -> 76.dp
        else -> 104.dp
    }
    val view = LocalView.current
    val confirm = { view.tvConfirmHaptic(); onConfirm() }
    val content: @Composable () -> Unit = {
        if (iconOnly) FilewayIcon(Art.drawable.fileway_ic_check, null, Modifier.size(24.dp))
        else Text("确定",modifier=Modifier.clearAndSetSemantics{},style=MaterialTheme.typography.labelLarge,
            maxLines=1,softWrap=false)
    }
    if(detailsKey && enabled) Box(Modifier.size(size).clip(CircleShape)
        .background(MaterialTheme.colorScheme.primary)
        .combinedClickable(role = Role.Button, onLongClickLabel = "查看详情", onClick = confirm,
            hapticFeedbackEnabled = false, onLongClick = {
                view.tvRemoteHaptic(HapticFeedbackConstants.LONG_PRESS)
                onDetails()
            })
        .semantics{contentDescription="确认"},contentAlignment=Alignment.Center){
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onPrimary, content = content)
    } else FilledIconButton(onClick=confirm,Modifier.size(size).semantics{contentDescription="确认"},enabled=enabled){
        content()
    }
}
