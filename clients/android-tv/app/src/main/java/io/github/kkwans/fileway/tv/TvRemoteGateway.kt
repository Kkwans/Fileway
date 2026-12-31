package io.github.kkwans.fileway.tv

import android.content.Context
import android.os.SystemClock
import android.view.KeyEvent
import androidx.lifecycle.viewModelScope
import io.github.kkwans.fileway.remote.*
import io.github.kkwans.nasfilebrowser.app.*
import io.github.kkwans.nasfilebrowser.data.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

internal inline fun remoteVisibleFiles(
    ui: TvState,
    visible: () -> List<ResourceRef>,
    favorites: () -> List<ResourceRef>,
    recentAccess: () -> List<ResourceRef>,
): List<ResourceRef> = when {
    ui.search -> visible()
    ui.route == TvRoute.HOME -> ui.rootEntries.tvFolderVisibility(ui.hideHashFolders)
    ui.route == TvRoute.RECENT -> ui.recentPlayback.distinctBy { it.resourceKey }
        .map { ResourceRef(it.path, it.wirePath, it.name, false, "", 0) }
    ui.route == TvRoute.RECENT_ACCESS -> recentAccess().tvFolderVisibility(ui.hideHashFolders)
    ui.route == TvRoute.FAVORITES -> favorites()
    else -> visible()
}

internal fun remoteNativeSubtitleVisible(hasSourceTracks: Boolean, importedKey: String?): Boolean =
    !hasSourceTracks || (importedKey != null && !importedKey.startsWith("source:"))

internal val TvMediaState.remoteHdrModeAvailable: Boolean
    get() = fileSource && file?.mediaKind() == MediaKind.VIDEO

internal fun TvMediaState.requireRemoteHdrMode(mode: TvHdrMode) {
    check(remoteHdrModeAvailable) { "当前片源不支持切换动态范围" }
    check(mode != TvHdrMode.SDR || sdrAvailable) { "当前服务端不支持 SDR 兼容" }
}

internal fun TextSubtitleAppearance.remotePatch(
    patch: JSONObject, resolveFont: (String) -> String,
): TextSubtitleAppearance {
    // Older remotes only reset text style. Never move an authored subtitle
    // unless the sender explicitly supplied a position (zero restores it).
    val base = if (patch.optBoolean("reset")) TextSubtitleAppearance() else this
    val position = if (patch.has("verticalOffset")) {
        val number = (patch.opt("verticalOffset") as? Number)?.toDouble()
        require(number != null && number in -1.0..1.0) { "字幕位置超出范围" }
        number.toFloat()
    } else verticalOffset
    return base.copy(
        scale = patch.optDouble("scale", base.scale.toDouble()).toFloat(),
        bottomPadding = patch.optDouble("bottomPadding", base.bottomPadding.toDouble()).toFloat(),
        backgroundOpacity = patch.optDouble("backgroundOpacity", base.backgroundOpacity.toDouble()).toFloat(),
        fontKey = if (patch.has("fontId")) resolveFont(patch.getString("fontId")) else base.fontKey,
        area = TextSubtitleArea.valueOf(patch.optString("area", base.area.name)),
        verticalOffset = position,
    )
}

internal data class TvGrantScope(val controller: String, val connection: String, val session: Long) {
    companion object {
        fun from(command: JSONObject) = TvGrantScope(command.getString("controllerId"),
            command.getString("connectionId"), command.getLong("sessionEpoch"))
    }
}

/** Runs on Main and shares the model/player's public actions with touch and
 * D-pad UI. LAN clients never get to choose a URL, token, lease or filesystem. */
class TvRemoteGateway(private val model:TvModel,context:Context){
    private val browser = TvRemoteBrowse(model)
    private val handoff=TvMediaHandoff(model)
    private val authorization=DeviceAuthorization(context)
    private val subtitleBrowser = TvRemoteSubtitleBrowser(
        scope = model.viewModelScope,
        source = ::subtitleSource,
        authorize = { peer -> model.remote.authorized(JSONObject().put("controllerId", peer.controller).put("connectionId", peer.connection)) },
        elapsed = SystemClock::elapsedRealtime,
        prepare = { entry, epoch, selection, authorized ->
            model.media.prepareRemoteScopedSubtitle(entry, epoch, selection, authorized)?.let { operation ->
                TvRemoteSubtitleBrowser.Import({ operation.result.await() }, operation::cancel)
            }
        },
    )
    private fun subtitleSource(): TvRemoteSubtitleBrowser.Source? {
        val (owner, file) = model.media.serverSubtitleSource() ?: return null
        if (owner !== model.context || owner.api.sessionHealth.value?.code in setOf(SessionHealthCode.EXPIRED, SessionHealthCode.ACCOUNT_CHANGED)) return null
        val account = owner.account.key
        val storage = model.media.localSubtitles
        val local = TvRemoteSubtitleBrowser.LocalSource(
            revision = storage::remoteRevision,
            list = { node, offset, anchor ->
                if (node == null) {
                    val roots = storage.remoteRoots(account).sortedWith(compareBy({ it.label }, { it.id }))
                    if (offset > 0 && roots.getOrNull(offset - 1)?.key != anchor)
                        throw TvLocalSubtitleFailure("电视目录已变化，请重新读取", TvLocalSubtitleIssue.DIRECTORY_CHANGED)
                    val rows = roots.drop(offset).take(32)
                    val next = offset + rows.size
                    val after = (offset + 1..next).toList()
                    TvRemoteSubtitleBrowser.LocalPage(rows, after, next.takeIf { it < roots.size },
                        after.zip(rows) { cursor, row -> cursor to row.key }.toMap())
                } else {
                    val page = storage.remotePage(account, node as TvLocalSubtitleStorage.Node, offset, anchor)
                    TvRemoteSubtitleBrowser.LocalPage(page.rows, page.afterRow, page.next, page.anchors)
                }
            },
            verify = { storage.remoteReadableUri(account, it as TvLocalSubtitleStorage.Node) },
            prepare = { node, epoch, selection, authorized ->
                model.media.prepareRemoteLocalSubtitle(node as TvLocalSubtitleStorage.Node, epoch, selection, authorized)?.let { operation ->
                    TvRemoteSubtitleBrowser.Import({ operation.result.await() }, operation::cancel)
                }
            },
        )
        return TvRemoteSubtitleBrowser.Source(owner, owner.api.identity.id, model.sessionEpoch, model.media.controlEpoch,
            model.media.player.state.value.mediaGeneration, file, model.media.localSubtitleFence()?.selection, local,
            scoped = if (model.media.state.value.scopedSubtitlePages) ({ ScopedSubtitleResources(owner.api) }) else null)
    }
    private class Grant(val scope: TvGrantScope, val request: DeviceGrantRequest)
    private var pending: Grant? = null
    var key:((Int)->Unit)?=null
    var back:(()->Unit)?=null
    var input:((String)->Unit)?=null
    @Volatile var activeInput: TvActiveInput? = null
        private set
    var onActiveInputChanged: (() -> Unit)? = null
    fun setActiveInput(next: TvActiveInput) {
        val prev = activeInput
        activeInput = next
        if (prev?.fieldId != next.fieldId || prev.value != next.value || prev.editing != next.editing || prev.label != next.label || prev.password != next.password) {
            onActiveInputChanged?.invoke()
        }
    }
    fun clearActiveInput(fieldId: String) {
        if (activeInput?.fieldId == fieldId) {
            activeInput = null
            onActiveInputChanged?.invoke()
        }
    }
    val imageTransform=MutableStateFlow(JSONObject().put("revision",0))
    private var imageEpoch=-1L
    private var imageView=JSONObject().put("scale",1).put("x",0).put("y",0)
    private var imageRevision=0L
    private fun fileJson(file:ResourceRef)=remoteFileJson(file, file.name.take(120))
    private fun files(): List<ResourceRef> {
        val owner = model.context ?: return emptyList()
        if (owner.api.sessionHealth.value?.code in setOf(SessionHealthCode.EXPIRED, SessionHealthCode.ACCOUNT_CHANGED))
            return emptyList()
        return remoteVisibleFiles(model.state.value, model::visibleFiles,
            favorites = { model.favorites.state.value.items.filter { it.openable }.map { ResourceRef(it.path,it.wirePath,it.name,false,"",0) } },
            recentAccess = { tvRecentAccessResources(model.recentAccess.state.value.items) })
    }
    private fun find(rows: List<ResourceRef>, id:String) = rows.firstOrNull { remoteFileId(it)==id }
        ?: error("文件列表已变化，请刷新")
    private fun fontId(key:String)=MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8)).take(16).joinToString(""){"%02x".format(it)}
    private fun audioRows():List<JSONObject> {
        val media=model.media.state.value
        return if(media.compatible)media.sourceAudio.map{JSONObject().put("id",it.index).put("title",it.title.take(240)).put("codec",it.codec.take(40)).put("language",it.language.take(40)).put("source",true)}
        else model.media.player.state.value.audio.map{JSONObject().put("id",it.id).put("title",it.title.take(240)).put("codec",it.codec.take(40)).put("language",it.language.take(40)).put("source",false)}
    }
    private fun subtitleRows():List<JSONObject> {
        val media=model.media.state.value;val player=model.media.player
        val source=media.sourceText.takeIf{media.sourceSubtitles}.orEmpty()
        val native=player.state.value.subtitles.filter { track ->
            track.id >= 0 && model.media.subtitleTrackPublished(track.id) &&
                remoteNativeSubtitleVisible(source.isNotEmpty(), player.importedSubtitleIdentity(track.id)?.sourceKey)
        }
        return source.map{JSONObject().put("id",it.index).put("title",it.title.take(240)).put("codec",it.codec.take(40)).put("language",it.language.take(40)).put("source",true)}+
            native.map{JSONObject().put("id",it.id).put("title",it.title.take(240)).put("codec",it.codec.take(40)).put("language",it.language.take(40)).put("source",false)}
    }
    fun reportImageView(epoch:Long,scale:Float,x:Float,y:Float) {
        if(epoch==model.media.controlEpoch){resetImageEpoch();imageView=JSONObject().put("scale",scale).put("x",x).put("y",y)}
    }
    private fun resetImageEpoch() {
        if(imageEpoch==model.media.controlEpoch)return
        imageEpoch=model.media.controlEpoch;imageView=JSONObject().put("scale",1).put("x",0).put("y",0)
        imageTransform.value=JSONObject(imageView.toString()).put("revision",++imageRevision)
    }
    private fun listMedia(kind:String,offset:Int,count:Int):JSONObject {
        if(kind=="queue") {
            val items=model.media.state.value.queue?.items.orEmpty()
            return JSONObject().put("items",JSONArray(items.drop(offset).take(count).mapIndexed{index,file->fileJson(file).put("index",offset+index)}))
                .put("total",items.size).put("mediaEpoch",model.media.controlEpoch)
        }
        val rows=when(kind) {
            "audio"->audioRows();"subtitles"->subtitleRows();"sidecars"->model.media.state.value.sidecars.map(::fileJson)
            "fonts"->{SubtitleFontCatalog.request();SubtitleFontCatalog.state.value.options.map{JSONObject().put("id",fontId(it.key)).put("title",it.label.take(240))}}
            else->error("列表类型不支持")
        }
        return JSONObject().put("items",JSONArray(rows.drop(offset).take(count))).put("total",rows.size)
            .put("loading",kind=="fonts"&&SubtitleFontCatalog.state.value.loading).put("mediaEpoch",model.media.controlEpoch)
    }
    fun snapshot():JSONObject{
        val ui=model.state.value;val media=model.media.state.value;val player=model.media.player.state.value
        val scene=if(!ui.connected)"LOGIN"else media.file?.mediaKind()?.name?.takeIf{it in setOf("VIDEO","AUDIO","IMAGE")}?:"BROWSE"
        resetImageEpoch()
        val filePreview = remoteBrowsePage(files(), offset = 0, count = 24)
        val content=JSONObject().put("route",ui.route.name).put("directory",ui.path.take(400)).put("busy",ui.busy||media.busy)
            .put("connected",ui.connected).put("error",media.error?:player.error?:ui.error?:JSONObject.NULL)
            .put("notice",media.subtitleError?:media.subtitleNotice?:player.subtitleFontNotice?:media.notice?:player.operationError?:ui.notice?:JSONObject.NULL)
            .put("files",filePreview.getJSONArray("files")).put("total",filePreview.getInt("total"))
            .put("preferences", JSONObject()
                .put("dark", ui.dark).put("gridColumns", ui.gridColumns).put("safePercent", ui.safePercent)
                .put("hideHashFolders", ui.hideHashFolders)
                .put("fontPercent", ui.display.fontPercent).put("motionMode", ui.display.motionMode.key)
                .put("castAvatarCircle", ui.display.castAvatarCircle)
                .put("autoPlayNext", ui.display.autoPlayNext)
                .put("libraryColumns", ui.display.libraryColumns)
                .put("homeColumns", ui.display.homeColumns)
                .put("speedPercent", ui.display.speedPercent).put("focusPercent", ui.display.focusPercent)
                .put("fadeBackground", ui.display.fadeBackground).put("rotateHome", ui.display.rotateHome)
                .put("homeRotateSeconds", ui.display.homeRotateSeconds)
                .put("transparency", ui.display.transparency)
                .put("overlayStyle", ui.display.overlayStyle.key)
                .put("buttonStyle", ui.display.buttonStyle.key)
                .put("overlayOpacityPercent", ui.display.overlayOpacityPercent)
                .put("overlayBlurDp", ui.display.overlayBlurDp)
                .put("themeMode", ui.display.themeMode.key)
                .put("focusAccent", ui.display.focusAccent.key)
                .put("homeMediaSource", ui.display.homeMediaSource.key)
                .put("libraryMediaSource", ui.display.libraryMediaSource.key)
                .put("backdropScrimMode", ui.display.backdropScrimMode.key)
                .put("backdropBlurMode", ui.display.backdropBlurMode.key)
                .put("fileGridTitleCenter", ui.display.fileGridTitleCenter)
                .put("photoColumns", ui.display.photoColumns)
                .put("clockAlways", ui.clockAlways).put("speedAlways", ui.speedAlways)
                .put("clockDisplay", ui.clockDisplay.name).put("speedDisplay", ui.speedDisplay.name)
                .put("timeReadoutKind", ui.timeReadoutKind.name)
                .put("bottomProgressBar", ui.bottomProgressBar)
                .put("hudTextSize", ui.hudTextSize)
                .put("readoutCorners", ui.readoutCorners.json())
                .put("pauseInfoMode", ui.pauseInfoMode.name)
                .put("seekStepSeconds", ui.seekStepSeconds).put("controlsTimeoutSeconds", ui.controlsTimeoutSeconds)
                .put("detailsHoldMillis", ui.detailsHoldMillis))
        if (scene == "VIDEO") content.put("subtitleStorageRevision", model.media.localSubtitles.remoteRevision())
        model.context?.let{content.put("session",JSONObject().put("origin",it.profile.address.take(512)).put("username",it.api.identity.username.take(120)))}
        media.file?.let{content.put("media",fileJson(it).put("name",it.name.take(1024)))}
        if (scene == "VIDEO") model.media.currentCatalogItem()?.let { item ->
            content.put("catalog", JSONObject().put("libraryId", item.libraryId).put("itemId", item.itemId))
        }
        if(scene=="IMAGE")content.put("image",JSONObject(imageView.toString()))
        val appearance = model.media.subtitleAppearance.value
        val subtitleChoices = subtitleRows()
        val cache=model.media.cache.state.value
        content.put("cache",JSONObject().put("limitBytes",cache.limitBytes).put("usedBytes",cache.usedBytes)
            .put("ahead", cache.io.ahead.name)
            .put("bytesPerSecond",cache.bytesPerSecond).put("error",cache.error?:JSONObject.NULL)
            .put("clearing",cache.clearing || cache.releasing).put("prefetchPaused",cache.prefetchPaused)
            .put("rewindMinutes",cache.retention?.rewindMinutes).put("exitMinutes",cache.retention?.exitMinutes)
            .put("rewindForever", cache.retention?.rewindForever)
            .put("exitForever", cache.retention?.exitForever)
            .put("minMiB",TvVideoCache.MIN_MIB).put("maxMiB",TvVideoCache.MAX_MIB)
            .put("ranges",JSONArray(cache.ranges.take(40).map{JSONObject().put("startMs",it.startMs).put("endMs",it.endMs)})))
        content.getJSONObject("preferences").put("decoder", model.media.playbackPreferences.videoDecodePolicy.value.name)
        val updates = model.updates.state.value
        content.put("updates", JSONObject().put("phase", updates.phase.name).put("received", updates.received)
            .put("total", updates.total ?: JSONObject.NULL).put("message", updates.message ?: JSONObject.NULL)
            .put("directory", updates.directory)
            .put("offers", JSONArray(updates.offers.take(8).map {
                JSONObject().put("id", it.id).put("version", it.manifest.versionName)
            })))
        content.put("playback",JSONObject().put("playing",player.playing).put("positionMs",model.media.sourcePosition()).put("durationMs",media.sourceDurationMs)
            .put("positionLocalMs",player.positionMs).put("sourceOffsetMs",media.sourceOffsetMs).put("sdrActive",media.compatible)
            .put("bufferedMs",player.bufferedPositionMs+media.sourceOffsetMs).put("volume",player.volume).put("rate",player.rate).put("seekable",model.media.canSeek)
            .put("ratio",model.media.ratioIndex.value)
            .put("seeking",player.seeking).put("seekError",player.seekError).put("buffering",player.buffering).put("preparing",media.busy)
            .put("firstFrameRendered",player.firstFrameRendered).put("audioDecoder",player.audioDecoder.take(120)).put("subtitleLoading",player.subtitleLoading||media.subtitleLoading).put("waitingForBuffer",player.waitingForBuffer)
            .put("subtitleLoadDetail", media.subtitleLoadDetail.takeIf { media.subtitleLoading })
            .put("audioRenderedBuffers",player.audioRenderedBuffers).put("audioSkippedBuffers",player.audioSkippedBuffers)
            .put("hdrMode",media.mode.name).put("hdrModeAvailable", scene == "VIDEO" && media.remoteHdrModeAvailable)
            .put("sdrAvailable",media.sdrAvailable).put("subtitleDelayMs",player.subtitleDelayMs)
            .put("audioCount",audioRows().size).put("subtitleCount",subtitleChoices.size).put("sidecarCount",media.sidecars.size)
            .put("subtitleAppearance", JSONObject().put("scale", appearance.scale).put("bottomPadding", appearance.bottomPadding)
                .put("backgroundOpacity", appearance.backgroundOpacity).put("area", appearance.area.name)
                .put("verticalOffset", appearance.verticalOffset).put("fontId", fontId(appearance.fontKey))
                .put("fontLabel", SubtitleFontCatalog.state.value.resolve(appearance.fontKey).label.take(120)))
            .put("audio",JSONArray(if(media.compatible)media.sourceAudio.take(16).map{JSONObject().put("id",it.index).put("title",it.title.take(120)).put("codec",it.codec.take(40)).put("language",it.language.take(40)).put("source",true)} else player.audio.take(16).map{JSONObject().put("id",it.id).put("title",it.title.take(120)).put("codec",it.codec.take(40)).put("language",it.language.take(40)).put("source",false)}))
            .put("subtitles",JSONArray(subtitleChoices.filterNot { it.getBoolean("source") }.take(16).map {
                JSONObject().put("id", it.getInt("id")).put("title", it.getString("title").take(120))
            }))
            .put("sourceSubtitles",JSONArray(media.sourceText.takeIf{media.sourceSubtitles}.orEmpty().take(16).map{JSONObject().put("id",it.index).put("title",it.title.take(120)).put("language",it.language.take(40))}))
            .put("sidecars",JSONArray(media.sidecars.take(8).map(::fileJson))).put("selectedAudio",if(media.compatible)media.selectedSourceAudio?:-1 else player.selectedAudio)
            .put("selectedSubtitle",player.selectedSubtitle).put("selectedSourceSubtitle",media.selectedSourceSubtitle))
        media.queue?.let { q ->
            val queue = JSONObject().put("index", q.index).put("count", q.items.size)
                .put("items", JSONArray(q.items.take(8).map(::fileJson)))
            if (scene == "IMAGE") queue.put("imageWindow", JSONArray(
                (maxOf(0, q.index - 1)..minOf(q.items.lastIndex, q.index + 1)).map { index ->
                    fileJson(q.items[index]).put("index", index)
                }))
            content.put("queue", queue)
        }
        handoff.snapshot()?.let{content.put("handoff",it)}
        activeInput?.let { field ->
            content.put("activeInput", JSONObject()
                .put("fieldId", field.fieldId)
                .put("label", field.label.take(80))
                .put("value", if (field.password) "" else field.value.take(2048))
                .put("length", field.value.length)
                .put("password", field.password)
                .put("editing", field.editing))
        }
        val capabilities = JSONObject().put("navigation",true).put("input",true).put("inputSync",1).put("deviceAuth",true).put("media",true).put("nativeHandoff",1).put("mediaPanels",1).put("fileDetailsKey",1).put("recentAccessPage",1)
            .put("fileBrowse", 1).put("mediaPreview", 1).put("cacheControl", 1).put("settingsControl", 1)
            .put("catalogEpisodeControl", 1).put("preferenceReset", 1)
            .put("volumeMax", model.media.player.maximumVolume)
        if (scene == "VIDEO" && subtitleBrowser.available) capabilities.put("subtitleBrowseServer", 1)
        if (scene == "VIDEO" && subtitleBrowser.available) capabilities.put("subtitleBrowseServerCursor", 1)
        if (scene == "VIDEO" && subtitleBrowser.serverUpgradeRequired) capabilities.put("subtitleBrowseServerReason", "SERVER_UPGRADE_REQUIRED")
        if (scene == "VIDEO" && subtitleBrowser.localAvailable) capabilities.put("subtitleBrowseLocal", 1)
        return JSONObject().put("sessionEpoch",model.sessionEpoch).put("mediaEpoch",model.media.controlEpoch).put("scene",scene)
            .put("capabilities",capabilities).put("content",content).also(::boundRemoteSnapshot)
    }
    suspend fun execute(command:JSONObject):JSONObject{
        val operation=command.getString("operation");val p=command.getJSONObject("payload")
        if (operation.startsWith("subtitle.browse.")) return subtitleBrowser.execute(operation, command, p)
        if (operation.startsWith("browse.") || operation.startsWith("preview.")) return browser.execute(operation, command, p)
        check(command.getLong("sessionEpoch")==model.sessionEpoch){"TV账号或服务器已变化，请刷新"}
        if(operation.startsWith("playback.")||operation.startsWith("subtitle.")||operation.startsWith("audio.")||operation.startsWith("queue.")||operation.startsWith("image.")){
            check(command.getLong("mediaEpoch")==model.media.controlEpoch){"播放内容已变化，请刷新"}
        }
        val player=model.media.player
        when(operation){
            "session.requestGrant"->{
                val request=authorization.request(p.getString("origin"),p.getJSONObject("instance"),command.getString("controllerId"))
                check(model.remote.authorized(command)&&model.sessionEpoch==command.getLong("sessionEpoch")){"TV登录或控制授权已变化"}
                pending=Grant(TvGrantScope.from(command), request)
                return JSONObject().put("request",request.request).put("instance",request.instance)
            }
            "session.adopt"->{
                val grant = pending?.takeIf { it.scope == TvGrantScope.from(command) }
                    ?: error("授权请求已失效，请重新授权")
                val request = grant.request
                check(request.controllerId==command.getString("controllerId")&&request.request.getString("id")==p.getString("requestId")){"授权请求不匹配"}
                check(request.request.getLong("expiresAt")*1000>System.currentTimeMillis()){"授权请求已过期"}
                suspend fun valid() = model.remote.authorized(command) && pending === grant &&
                    model.sessionEpoch == grant.scope.session
                check(valid()) { "TV登录或控制授权已变化" }
                val credential=authorization.exchange(request)
                check(valid()) { "TV登录或控制授权已变化" }
                model.adoptDeviceCredential(credential, ::valid)
                if (pending === grant) pending = null
            }
            "session.cancelSwitch"->if (pending?.scope == TvGrantScope.from(command)) pending=null
            "app.navigate"->{model.navigate(TvRoute.valueOf(p.getString("route")))}
            "app.list"->{val start=p.optInt("offset").coerceAtLeast(0);val count=p.optInt("count",32).coerceIn(1,32);val kind=p.optString("kind","files");if(kind!="files"){check(command.getLong("mediaEpoch")==model.media.controlEpoch){"播放内容已变化"};return listMedia(kind,start,count)};return remoteBrowsePage(files(),start,count)}
            "app.back"->(back?:error("TV界面尚未就绪"))()
            "app.key"->{val code=when(p.getString("key")){"up"->KeyEvent.KEYCODE_DPAD_UP;"down"->KeyEvent.KEYCODE_DPAD_DOWN;"left"->KeyEvent.KEYCODE_DPAD_LEFT;"right"->KeyEvent.KEYCODE_DPAD_RIGHT;"ok"->KeyEvent.KEYCODE_DPAD_CENTER;"details"->KeyEvent.KEYCODE_INFO;else->error("按键不支持")};(key?:error("TV界面尚未就绪"))(code)}
            "app.inputText"->{
                val text=p.getString("text")
                require(text.length<=4096){"输入过长"}
                if(p.optString("target")=="search") {
                    model.search(text,SearchScope.valueOf(p.optString("scope","GLOBAL")))
                } else {
                    val requestedFieldId = p.optString("fieldId").takeIf { it.isNotBlank() }
                    val currentField = activeInput
                    if (requestedFieldId != null && currentField != null && currentField.fieldId != requestedFieldId) {
                        error("TV 当前聚焦的输入框已切换，请重新打开输入")
                    }
                    when {
                        currentField != null -> currentField.onSetText(text)
                        input != null -> input!!.invoke(text)
                        else -> error("请先选择TV中的输入框")
                    }
                }
            }
            "app.setPreference"->when(p.getString("key")){
                "hideHashFolders" -> model.setHideHashFolders(p.get("value") as? Boolean ?: error("文件夹设置无效"))
                "dark"->model.setDark(p.getBoolean("value"));"gridColumns"->model.setColumns(p.getInt("value"));"safePercent"->model.setSafePercent(p.getInt("value"))
                "clockAlways"->model.setClockAlways(p.getBoolean("value"));"speedAlways"->model.setSpeedAlways(p.getBoolean("value"))
                "clockDisplay" -> model.setClockDisplay(TvReadoutMode.valueOf(p.getString("value")))
                "speedDisplay" -> model.setSpeedDisplay(TvReadoutMode.valueOf(p.getString("value")))
                "timeReadoutKind" -> model.setTimeReadoutKind(TvTimeReadoutKind.valueOf(p.getString("value")))
                "bottomProgressBar" -> model.setBottomProgressBar(p.get("value") as? Boolean ?: error("底部进度条设置无效"))
                "hudTextSize" -> {
                    val size = p.getDouble("value")
                    require(size == size.toInt().toDouble() && size.toInt() in tvHudSizes) { "读数字号超出范围" }
                    model.setHudTextSize(size.toInt())
                }
                "readoutCorners" -> {
                    val next = requireNotNull(TvReadoutCorners.from(p.opt("value"))) { "常驻位置无效" }
                    // A phone may hold an older snapshot while another controller edits the opposite side.
                    val current = model.state.value.readoutCorners
                    model.setReadoutCorners(when (p.opt("side")) {
                        null -> next
                        "left" -> current.withSide(true, next)
                        "right" -> current.withSide(false, next)
                        else -> error("常驻角落无效")
                    })
                }
                "pauseInfoMode" -> model.setPauseInfoMode(TvPauseInfoMode.valueOf(p.getString("value")))
                "fontPercent" -> {
                    // JSONObject.getInt truncates fractions and can wrap a Long into a valid step.
                    val percent = p.getDouble("value")
                    require(percent in 90.0..115.0 && percent % 5.0 == 0.0) { "字号超出范围" }
                    model.setDisplayPreferences(model.state.value.display.copy(fontPercent = percent.toInt()))
                }
                "castAvatarCircle" -> model.setDisplayPreferences(
                    model.state.value.display.copy(castAvatarCircle = p.get("value") as? Boolean ?: error("演职人员头像设置无效")))
                "autoPlayNext" -> model.setDisplayPreferences(
                    model.state.value.display.copy(autoPlayNext = p.get("value") as? Boolean ?: error("自动连播设置无效")))
                "libraryColumns" -> {
                    val cols = p.getDouble("value")
                    require(cols == cols.toInt().toDouble() && (cols.toInt() == 0 || cols.toInt() in 4..8)) { "片库列数超出范围" }
                    model.setDisplayPreferences(model.state.value.display.copy(libraryColumns = cols.toInt()))
                }
                "homeColumns" -> {
                    val cols = p.getDouble("value")
                    require(cols == cols.toInt().toDouble() && (cols.toInt() == 0 || cols.toInt() in 5..9)) { "首页列数超出范围" }
                    model.setDisplayPreferences(model.state.value.display.copy(homeColumns = cols.toInt()))
                }
                "motionMode" -> {
                    val mode = TvMotionMode.entries.firstOrNull { it.key == p.getString("value") } ?: error("不支持此动效")
                    model.setDisplayPreferences(model.state.value.display.copy(motionMode = mode))
                }
                "speedPercent" -> {
                    val speed = p.getDouble("value")
                    require(speed in 60.0..160.0 && speed % 10.0 == 0.0) { "动效速度超出范围" }
                    model.setDisplayPreferences(model.state.value.display.copy(speedPercent = speed.toInt()))
                }
                "focusPercent" -> {
                    val scale = p.getDouble("value")
                    require(scale == scale.toInt().toDouble() && scale.toInt() in 100..105) { "焦点放大超出范围" }
                    model.setDisplayPreferences(model.state.value.display.copy(focusPercent = scale.toInt()))
                }
                "fadeBackground" -> model.setDisplayPreferences(
                    model.state.value.display.copy(fadeBackground = p.get("value") as? Boolean ?: error("背景淡入淡出设置无效")))
                "rotateHome" -> model.setDisplayPreferences(
                    model.state.value.display.copy(rotateHome = p.get("value") as? Boolean ?: error("首页自动轮播设置无效")))
                "transparency" -> model.setDisplayPreferences(
                    model.state.value.display.copy(transparency = p.get("value") as? Boolean ?: error("面板透明效果设置无效")))
                "overlayStyle" -> {
                    val style = TvOverlayStyle.entries.firstOrNull { it.key == p.getString("value") }
                        ?: error("不支持此弹窗材质")
                    model.setDisplayPreferences(model.state.value.display.copy(
                        overlayStyle = style,
                        transparency = style != TvOverlayStyle.SOLID,
                    ))
                }
                "buttonStyle" -> {
                    val style = TvButtonStyle.entries.firstOrNull { it.key == p.getString("value") }
                        ?: error("不支持此按钮样式")
                    model.setDisplayPreferences(model.state.value.display.copy(buttonStyle = style))
                }
                "overlayOpacityPercent" -> {
                    val value = p.getInt("value")
                    require(value in 55..100 && value % 5 == 0) { "面板不透明度超出范围" }
                    model.setDisplayPreferences(model.state.value.display.copy(
                        overlayOpacityPercent = value,
                        transparency = value < 95,
                    ))
                }
                "overlayBlurDp" -> {
                    val value = p.getInt("value")
                    require(value in 0..24 && value % 2 == 0) { "背景模糊度超出范围" }
                    model.setDisplayPreferences(model.state.value.display.copy(overlayBlurDp = value))
                }
                "themeMode" -> {
                    val mode = TvThemeMode.entries.firstOrNull { it.key == p.getString("value") }
                        ?: error("不支持此外观主题")
                    model.setDisplayPreferences(model.state.value.display.copy(themeMode = mode))
                    model.setDark(mode != TvThemeMode.LIGHT)
                }
                "focusAccent" -> {
                    val accent = TvFocusAccent.entries.firstOrNull { it.key == p.getString("value") }
                        ?: error("不支持此焦点高亮色")
                    model.setDisplayPreferences(model.state.value.display.copy(focusAccent = accent))
                }
                "homeMediaSource" -> {
                    val source = TvMediaSource.entries.firstOrNull { it.key == p.getString("value") }
                        ?: error("不支持此首页数据源")
                    model.setDisplayPreferences(model.state.value.display.copy(homeMediaSource = source))
                }
                "libraryMediaSource" -> {
                    val source = TvMediaSource.entries.firstOrNull { it.key == p.getString("value") }
                        ?: error("不支持此片库数据源")
                    model.setDisplayPreferences(model.state.value.display.copy(libraryMediaSource = source))
                }
                "backdropScrimMode" -> {
                    val scrim = TvBackdropScrimMode.entries.firstOrNull { it.key == p.getString("value") }
                        ?: error("不支持此背景遮罩")
                    model.setDisplayPreferences(model.state.value.display.copy(backdropScrimMode = scrim))
                }
                "backdropBlurMode" -> {
                    val blur = TvBackdropBlurMode.entries.firstOrNull { it.key == p.getString("value") }
                        ?: error("不支持此背景模糊")
                    model.setDisplayPreferences(model.state.value.display.copy(
                        backdropBlurMode = blur,
                        overlayBlurDp = blur.blurDp,
                    ))
                }
                "fileGridTitleCenter" -> model.setDisplayPreferences(
                    model.state.value.display.copy(fileGridTitleCenter = p.get("value") as? Boolean ?: error("网格名称对齐设置无效")))
                "photoColumns" -> {
                    val cols = p.getInt("value")
                    require(cols in 2..6) { "图片列数超出范围" }
                    model.setDisplayPreferences(model.state.value.display.copy(photoColumns = cols))
                }
                "homeRotateSeconds" -> {
                    val value = p.getInt("value")
                    require(value in 5..30)
                    model.setDisplayPreferences(model.state.value.display.copy(homeRotateSeconds = value))
                }
                "seekStepSeconds"->{val value=p.getInt("value");require(value in 3..30);model.setSeekStep(value)}
                "controlsTimeoutSeconds"->{val value=p.getInt("value");require(value in 2..30);model.setControlsTimeout(value)}
                "detailsHoldMillis"->{val value=p.getInt("value");require(value in 500..2000);model.setDetailsHold(value)}
                "cacheMiB"->model.media.cache.setLimitConfirmed(p.getLong("value"))
                "cacheRewindMinutes"->model.media.cache.setRetentionConfirmed(rewindMinutes=p.getInt("value"))
                "cacheRewindForever" -> model.media.cache.setRetentionConfirmed(
                    rewindForever = p.get("value") as? Boolean ?: error("回退保留设置无效"))
                "cacheExitMinutes"->model.media.cache.setRetentionConfirmed(exitMinutes=p.getInt("value"))
                "cacheExitForever" -> model.media.cache.setRetentionConfirmed(
                    exitForever = p.get("value") as? Boolean ?: error("退出后保留设置无效"))
                "decoder"->model.media.setVideoDecodePolicy(VideoDecodePolicy.valueOf(p.getString("value")))
                else->error("设置不支持")
            }
            "app.resetPreferences" -> {
                val defaults = TvState()
                val display = model.state.value.display
                when (p.getString("section")) {
                    "INTERFACE" -> {
                        model.setDark(defaults.dark)
                        model.setSafePercent(defaults.safePercent)
                        model.setColumns(defaults.gridColumns)
                        model.setHideHashFolders(defaults.hideHashFolders)
                        model.setDisplayPreferences(display.copy(
                            fontPercent = defaults.display.fontPercent,
                            castAvatarCircle = defaults.display.castAvatarCircle,
                        ))
                    }
                    "MOTION" -> model.setDisplayPreferences(display.resetMotion())
                    "PLAYBACK" -> {
                        model.setPauseInfoMode(defaults.pauseInfoMode)
                        model.setSeekStep(defaults.seekStepSeconds)
                        model.setControlsTimeout(defaults.controlsTimeoutSeconds)
                        model.setDetailsHold(defaults.detailsHoldMillis)
                        model.setClockDisplay(defaults.clockDisplay)
                        model.setSpeedDisplay(defaults.speedDisplay)
                        model.setTimeReadoutKind(defaults.timeReadoutKind)
                        model.setBottomProgressBar(defaults.bottomProgressBar)
                        model.setHudTextSize(defaults.hudTextSize)
                        model.setReadoutCorners(defaults.readoutCorners)
                        if (model.media.playbackPreferences.videoDecodePolicy.value != io.github.kkwans.nasfilebrowser.data.VideoDecodePolicy.AUTO) {
                            model.media.setVideoDecodePolicy(io.github.kkwans.nasfilebrowser.data.VideoDecodePolicy.AUTO)
                        }
                    }
                    else -> error("不支持重置此设置分组")
                }
            }
            "media.open","image.open"->when {p.has("cancelHandoff")->return handoff.cancel(command,p.getString("cancelHandoff"));p.has("handoff")->return handoff.open(command,p);else->files().let { model.open(find(it, p.getString("id")),it) }}
            "playback.play"->if(!player.playWhenReady)model.media.togglePlayback()
            "playback.pause"->player.pause()
            "playback.stop"->model.media.closeAndSave()
            "playback.seekTo"->{check(model.media.canSeek){"视频尚未准备好，请稍后调整进度"};model.media.seek(p.getLong("positionMs"))}
            "playback.seekBy"->{check(model.media.canSeek){"视频尚未准备好，请稍后调整进度"};val delta=p.getLong("deltaMs");require(delta in -3600000..3600000);model.media.seekBy(delta)}
            "playback.setRate"->{val rate=p.getDouble("rate").toFloat();require(rate.isFinite()&&rate in .1f..5f);player.rate(rate)}
            "playback.setVolume" -> {
                val volume = if (p.has("delta")) {
                    val delta = p.getInt("delta")
                    require(delta in -100..100)
                    (player.state.value.volume + delta).coerceIn(0, player.maximumVolume)
                } else p.getInt("volume").also { require(it in 0..player.maximumVolume) }
                player.volume(volume)
            }
            "playback.setHdrMode" -> {
                val mode = TvHdrMode.valueOf(p.getString("mode"))
                model.media.state.value.requireRemoteHdrMode(mode)
                model.media.switchMode(mode)
            }
            "playback.setRatio"->model.media.setRatio(p.getInt("index"))
            "playback.selectCatalogEpisode" -> model.media.selectCatalogEpisode(p.getString("episodeId")) {
                val authorized = model.remote.authorized(command)
                authorized && command.getLong("sessionEpoch") == model.sessionEpoch &&
                    command.getLong("mediaEpoch") == model.media.controlEpoch
            }
            "cache.clear"->{ require(p.getBoolean("confirmed")); model.media.cache.clear() }
            "cache.resume"->model.media.cache.resumePrefetch()
            "settings.deviceInfo"->return JSONObject().put("details", withContext(Dispatchers.IO) {
                tvDeviceInfo(model.getApplication()).take(4096)
            })
            "settings.updates"->when(p.getString("action")) {
                "check"->model.updates.check()
                "directory"->return JSONObject().put("directory", model.updates.state.value.directory)
                "setDirectory"->{
                    check(model.updates.setDirectory(p.getString("path"))){"目录无效或正在下载"}
                    return JSONObject().put("directory", model.updates.state.value.directory)
                }
                "download"->model.updates.download(model.updates.state.value.offers.firstOrNull {
                    it.id == p.getString("id")
                } ?: error("更新列表已变化，请重新检查"))
                "cancel"->model.updates.cancelDownload()
                else->error("请在 TV 上确认系统安装")
            }
            "audio.select"->{val id=p.getInt("id");if(p.optBoolean("source")){check(model.media.state.value.compatible&&model.media.state.value.sourceAudio.any{it.index==id}){"音轨已变化"};model.media.selectSourceAudio(id)}else{check(id==-1||player.state.value.audio.any{it.id==id}){"音轨已变化"};model.media.selectAudio(id)}}
            "subtitle.disable"->model.media.subtitlesOff()
            "subtitle.select" -> {
                val id = p.getInt("id")
                val source = p.optBoolean("source")
                check(!model.media.state.value.busy && subtitleRows().any {
                    it.getInt("id") == id && it.getBoolean("source") == source
                }) { "字幕轨道已变化或尚未准备好，请刷新" }
                if (source) model.media.selectSourceSubtitle(id) else model.media.selectPlayerSubtitle(id)
            }
            "subtitle.selectNasFile"->{val file=model.media.state.value.sidecars.firstOrNull{remoteFileId(it)==p.getString("id")}?:error("字幕列表已变化");model.media.selectExternalSubtitle(file)}
            "subtitle.setDelay"->{val delay=p.getLong("delayMs");require(delay in -600000..600000);player.subtitleDelay(delay)}
            "subtitle.setAppearance" -> {
                val next = model.media.subtitleAppearance.value.remotePatch(p) { id ->
                    SubtitleFontCatalog.state.value.options.singleOrNull { fontId(it.key) == id }?.key
                        ?: error("字体列表已变化，请重新选择")
                }
                model.media.updateSubtitleAppearanceConfirmed(next)
            }
            "queue.next","image.next"->model.media.navigateQueue(1)
            "queue.previous","image.previous"->model.media.navigateQueue(-1)
            "queue.select","image.selectIndex"->{val q=model.media.state.value.queue?:error("队列为空");val index=p.getInt("index");val selected=q.select(index)?:error("队列已变化");model.open(selected.current,selected.items)}
            "queue.set"->{if(p.has("handoffId"))return handoff.append(command,p);val ids=p.getJSONArray("ids");require(ids.length() in 1..100);val rows=files();val items=(0 until ids.length()).map{find(rows,ids.getString(it))};val index=p.optInt("index");require(index in items.indices);model.open(items[index],items)}
            "image.setTransform"->{val scale=p.getDouble("scale").toFloat();val x=p.optDouble("x").toFloat();val y=p.optDouble("y").toFloat();require(scale.isFinite()&&scale in 1f..3f&&x.isFinite()&&y.isFinite()&&x in -1f..1f&&y in -1f..1f);resetImageEpoch();if(scale>1)model.media.requestOriginalImage();imageTransform.value=JSONObject().put("revision",++imageRevision).put("scale",scale).put("x",x).put("y",y)}
            else->error("此操作尚不支持")
        }
        return JSONObject().put("applied",true)
    }
}
