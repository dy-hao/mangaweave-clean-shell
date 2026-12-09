package app.mangaweave.ui.screens

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.os.BatteryManager
import android.os.Build
import android.util.Log
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.mandatorySystemGestures
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.mangaweave.VolumeKeyPaging
import app.mangaweave.data.Chapter
import app.mangaweave.data.DownloadState
import app.mangaweave.data.DownloadStatus
import app.mangaweave.data.readerAutoTurnIntervalMs
import app.mangaweave.data.readerAutoTurnIntervalTenths
import app.mangaweave.data.ReaderBackground
import app.mangaweave.data.ReaderLongPressAction
import app.mangaweave.data.ReaderMode
import app.mangaweave.data.ReaderTapAction
import app.mangaweave.data.ReaderTapCell
import app.mangaweave.data.ReaderTapZones
import app.mangaweave.data.ReadingDirection
import app.mangaweave.data.PreferencesRepository
import app.mangaweave.data.SourceEntry
import app.mangaweave.data.Work
import app.mangaweave.data.WorkRepository
import app.mangaweave.net.ImageResult
import app.mangaweave.rule.GalleryPage
import app.mangaweave.rule.RequestGuard
import app.mangaweave.rule.StaleChapterException
import app.mangaweave.ui.components.ErrorCard
import app.mangaweave.ui.components.rememberApp
import app.mangaweave.util.Perf
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** 本次进入阅读器的起点；第一张图解码成功时打点，用于「点开→第一页可见」计时。 */
private var readerOpenAt = 0L
private var firstReaderImageLogged = false

/** 预取当前页前后各 N 页。 */
/** 预加载前瞻页数：后台下载并解码进内存，翻到之前就备好。 */
private const val PRELOAD_AHEAD = 12
/** 预加载后顾页数：回翻时同样直接命中。 */
private const val PRELOAD_BEHIND = 2

/** 距本章末尾还剩几页时开始预取下一章。 */
private const val NEXT_PREFETCH_TRIGGER = 3
private const val PREV_PREFETCH_TRIGGER = 2

/** 条漫模式在章尾衔接处预渲染的下一章页数。 */
private const val WEBTOON_NEXT_PREVIEW = 4

/** 后台超过该时长，回阅读页时主动刷新章节目录；避免继续使用隔夜签名 URL。 */
private const val DIRECTORY_STALE_BACKGROUND_MS = 2 * 60 * 1000L
private const val DIRECTORY_CHECK_INTERVAL_MS = 5 * 60 * 1000L

private enum class NextChapterStatus { IDLE, LOADING, READY, FAILED }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReaderScreen(
    entryId: Long,
    chapterId: Long,
    initialPage: Int,
    onBack: () -> Unit,
    onToast: (String) -> Unit,
) {
    val app = rememberApp()
    val scope = rememberCoroutineScope()
    var chapterIdState by remember(entryId) { mutableLongStateOf(chapterId) }
    var images by remember { mutableStateOf<List<String>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var chapter by remember { mutableStateOf<Chapter?>(null) }
    var entry by remember { mutableStateOf<SourceEntry?>(null) }
    var work by remember { mutableStateOf<Work?>(null) }
    var chapters by remember { mutableStateOf<List<Chapter>>(emptyList()) }
    var reloadKey by remember(chapterIdState) { mutableIntStateOf(0) }
    val readingDirection by app.container.preferences.readingDirection.collectAsStateWithLifecycle()
    val readerBackground by app.container.preferences.readerBackground.collectAsStateWithLifecycle()
    val readerBrightness by app.container.preferences.readerBrightness.collectAsStateWithLifecycle()
    val autoTurnEnabled by app.container.preferences.autoTurnEnabled.collectAsStateWithLifecycle()
    val autoTurnIntervalMs by app.container.preferences.autoTurnIntervalMs.collectAsStateWithLifecycle()
    val immersiveFullscreen by app.container.preferences.immersiveFullscreen.collectAsStateWithLifecycle()
    val autoHideChrome by app.container.preferences.autoHideChrome.collectAsStateWithLifecycle()
    val storedTapZones by app.container.preferences.tapZones.collectAsStateWithLifecycle()
    // 未自定义时按阅读方向镜像；面板展示和实际点击都使用这份生效映射。
    val tapZones = storedTapZones.effective(readingDirection)
    val readerBackgroundColor = Color(readerBackground.color)
    var readerMode by remember { mutableStateOf(ReaderMode.PAGED) }
    var showReaderSettings by remember { mutableStateOf(false) }
    var showTapZoneEditor by remember { mutableStateOf(false) }
    var showChapterPicker by remember { mutableStateOf(false) }
    // 面板是阅读页内的自绘浮层，返回键先关子页/面板而不是直接退出阅读
    BackHandler(enabled = showTapZoneEditor) { showTapZoneEditor = false }
    BackHandler(enabled = showReaderSettings && !showTapZoneEditor) { showReaderSettings = false }
    /**
     * 工具栏显隐提到 ReaderScreen 层：ReaderPager 以 chapterIdState 为 key 重建，
     * 显隐状态若放在 ReaderPager 内部会被 remember 重置；放在这里才能跨章保持。
     */
    var chrome by remember { mutableStateOf(true) }
    var chromeResetToken by remember { mutableIntStateOf(0) }
    // 截止时间放在 ReaderScreen：ReaderPager 会随换章 key 重建，不能让跨章操作重置 idle 计时。
    var chromeDeadline by remember { mutableLongStateOf(0L) }
    val downloadStates by app.container.downloads.statesFlow
        .collectAsStateWithLifecycle(initialValue = emptyMap())
    var galleryWarning by remember { mutableStateOf<String?>(null) }
    var chapterPaging by remember { mutableStateOf(false) }
    /** 页列表是否已完整解析。未完成时不能用 images.size 覆盖进度的总页数，否则会留下「1/1」。 */
    var galleryComplete by remember { mutableStateOf(false) }
    /** 本章剩余页加载偏慢（超过阈值），章末占位给出可点击重试。 */
    var gallerySlow by remember(chapterIdState, reloadKey) { mutableStateOf(false) }
    /** 站点声明的总页数（来自首屏解析或页缓存），用于章尾占位显示「已加载 n/总数」。 */
    var galleryTotal by remember(chapterIdState, reloadKey) { mutableIntStateOf(0) }
    /** 逐页结果（页号 → 图片地址），断点续抓/缺失页重试/后台补齐都只更新这个映射。 */
    var pageResults by remember(chapterIdState, reloadKey) { mutableStateOf<Map<Int, List<String>>>(emptyMap()) }
    /** 本次没有取到的页号；非空时章尾与顶部提示都提供「重试缺失页」。 */
    var failedPages by remember(chapterIdState, reloadKey) { mutableStateOf<List<Int>>(emptyList()) }
    var retryingMissing by remember(chapterIdState, reloadKey) { mutableStateOf(false) }
    /** 首次解析已结束（无论成功/有缺失页），用于启动整话后台预取。 */
    var gallerySettled by remember(chapterIdState, reloadKey) { mutableStateOf(false) }
    /** 当前阅读页（供抓取调度器做优先级/取消；快速连翻时会把远处待抓页移出队列）。 */
    var readingFocus by remember(chapterIdState, reloadKey) { mutableIntStateOf(initialPage.coerceAtLeast(0)) }

    // —— 跨章无缝衔接 ——
    var nextStatus by remember(chapterIdState) { mutableStateOf(NextChapterStatus.IDLE) }
    var nextImages by remember(chapterIdState) { mutableStateOf<List<String>>(emptyList()) }
    var nextError by remember(chapterIdState) { mutableStateOf<String?>(null) }
    var nextRetryKey by remember(chapterIdState) { mutableIntStateOf(0) }
    var prevStatus by remember(chapterIdState) { mutableStateOf(NextChapterStatus.IDLE) }
    var prevImages by remember(chapterIdState) { mutableStateOf<List<String>>(emptyList()) }
    var prevError by remember(chapterIdState) { mutableStateOf<String?>(null) }
    var prevRetryKey by remember(chapterIdState) { mutableIntStateOf(0) }
    /** 衔接上一章后需要把阅读位置落到该章末页。 */
    var pendingToEnd by remember { mutableStateOf(false) }
    /** 手动/自动切章时的起始页；null 表示沿用该章上次进度。 */
    var pendingStartPage by remember { mutableStateOf<Int?>(null) }
    /** 正在做「上一章末页 → 下一章首页」的接续，避免清空图片闪 loading。 */
    var seamless by remember { mutableStateOf(false) }
    var initialOffsetPx by remember { mutableIntStateOf(0) }
    /** 后台返回后刷新目录/废弃旧预取的计数器；普通 recompose 不触发。 */
    var sessionRefreshKey by remember { mutableIntStateOf(0) }
    var recoveringChapter by remember { mutableStateOf<Long?>(null) }
    /** chapterId → 已成功触发恢复的旧图片 URL；同一旧地址不反复重解析。 */
    val recoveredImageUrls = remember { HashMap<Long, String>() }

    LaunchedEffect(work?.id) {
        work?.let { readerMode = app.container.preferences.readerModeFor(it.id) }
    }

    /**
     * 章节/签名地址失效后的统一恢复：先刷新详情目录，再按章节 id、章节号和标题找回同章。
     * 返回的 Chapter 可能保留原 id、但 remoteUrl 已更新；forceRefresh 会绕过旧页地址缓存。
     */
    suspend fun resolveGallery(
        sourceId: String,
        entry: SourceEntry,
        target: Chapter,
        focusPage: Int = 0,
        focusProvider: (() -> Int)? = null,
        onProgress: ((List<String>, Int?) -> Unit)? = null,
        forceRefresh: Boolean = false,
    ): Pair<Chapter, GalleryPage> {
        suspend fun fetch(c: Chapter, force: Boolean) = app.container.gateway.gallery(
            sourceId,
            c.remoteUrl,
            focusPage = focusPage,
            focusProvider = focusProvider,
            onProgress = onProgress,
            forceRefresh = force,
        )

        if (forceRefresh) {
            // 先尝试强制重解析；若旧章节 URL 本身已 404，再刷新目录换 URL。
            return try {
                target to fetch(target, true)
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                if (!RequestGuard.isStaleAddressError(t)) throw t
                val fresh = app.container.gateway.refreshChapters(sourceId, entry.id, entry.remoteUrl)
                chapters = fresh
                val updated = fresh.find { it.id == target.id }
                    ?: fresh.find { it.chapterId.isNotBlank() && it.chapterId == target.chapterId }
                    ?: fresh.filter { it.number == target.number && target.number > 0 }
                        .minByOrNull { kotlin.math.abs(it.title.length - target.title.length) }
                    ?: throw StaleChapterException("刷新目录后仍未找到这一话，可能已下架或换源")
                updated to fetch(updated, true)
            }
        }

        return try {
            target to fetch(target, false)
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            if (!RequestGuard.isStaleAddressError(t)) throw t
            Perf.mark("reader.stale.refresh", "chapter=${target.id} old=${target.remoteUrl.take(90)}")
            val fresh = app.container.gateway.refreshChapters(sourceId, entry.id, entry.remoteUrl)
            chapters = fresh
            val updated = fresh.find { it.id == target.id }
                ?: fresh.find { it.chapterId.isNotBlank() && it.chapterId == target.chapterId }
                ?: fresh.filter { it.number == target.number && target.number > 0 }
                    .minByOrNull { kotlin.math.abs(it.title.length - target.title.length) }
                ?: throw StaleChapterException("刷新目录后仍未找到这一话，可能已下架或换源")
            val page = fetch(updated, true)
            updated to page
        }
    }

    LaunchedEffect(chapterIdState, reloadKey) {
        val continuing = seamless
        seamless = false
        readerOpenAt = Perf.now()
        firstReaderImageLogged = false
        Perf.mark("reader.open", "chapter=$chapterIdState seamless=$continuing")
        loading = !continuing
        error = null
        if (!continuing) images = emptyList()
        galleryWarning = null
        chapterPaging = false
        galleryComplete = false
        gallerySlow = false
        galleryTotal = 0
        pageResults = emptyMap()
        failedPages = emptyList()
        retryingMissing = false
        gallerySettled = false
        val works = app.container.workRepository
        val target = works.chapterById(chapterIdState)
        if (target == null) {
            error = "章节不存在"
            loading = false
            galleryComplete = true
            return@LaunchedEffect
        }
        chapter = target
        val boundEntry = works.entryById(target.entryId)
        if (boundEntry == null) {
            error = "章节所属的源已被删除"
            loading = false
            galleryComplete = true
            return@LaunchedEffect
        }
        entry = boundEntry
        app.container.sourceRepository.touchUsed(boundEntry.sourceId)
        work = works.getWork(boundEntry.workId)
        chapters = works.chapters(boundEntry.id)
        chapterPaging = app.container.gateway.supportsChapterPaging(boundEntry.sourceId)
        // 已离线下载的章节优先读本地文件：断网也能正常翻页，且不再解析、不再联网。
        val localPages = withContext(Dispatchers.IO) { app.container.downloads.completedPages(target.id) }
        if (!localPages.isNullOrEmpty()) {
            images = localPages
            pageResults = mapOf(1 to localPages)
            failedPages = emptyList()
            galleryTotal = localPages.size
            loading = false
            galleryComplete = true
            gallerySettled = true
            if (pendingToEnd) pendingStartPage = localPages.lastIndex
            Log.i(Perf.TAG, "[reader.offline] chapter=${target.id} n=${localPages.size}")
            return@LaunchedEffect
        }
        val ruleVersion = app.container.gateway.ruleVersion(boundEntry.sourceId)
        // 页地址缓存命中：重进同一话直接出图，不重新解析（key 含规则版本，规则变更后旧结果自动失效）
        val cachedPages = if (reloadKey == 0 && sessionRefreshKey == 0) {
            app.container.pageCache.get(boundEntry.sourceId, target.remoteUrl, ruleVersion)
        } else {
            null
        }
        if (!cachedPages?.images.isNullOrEmpty()) {
            images = cachedPages.images
            pageResults = mapOf(1 to cachedPages.images)
            failedPages = emptyList()
            galleryTotal = cachedPages.images.size
            loading = false
            galleryComplete = true
            gallerySettled = true
            // 往回翻上一话：缓存命中时直接在首帧定位到该话最后一页
            if (pendingToEnd) pendingStartPage = cachedPages.images.lastIndex
            Log.i(
                Perf.TAG,
                "[reader.cacheHit] chapter=${target.id} n=${cachedPages.images.size} " +
                    "toEnd=$pendingToEnd rule=$ruleVersion",
            )
            return@LaunchedEffect
        }
        val galleryStarted = Perf.now()
        Perf.mark("reader.gallery.start", "chapter=${target.id}")
        var firstPartial = true
        var page10Logged = false
        try {
            // 渐进式：连续前缀一旦就绪就交给界面，首屏/第10页都不再等整话
            val (updatedChapter, page) = resolveGallery(
                boundEntry.sourceId,
                boundEntry,
                target,
                focusPage = initialPage.coerceAtLeast(0),
                focusProvider = { readingFocus },
                forceRefresh = reloadKey > 0 || sessionRefreshKey > 0,
                onProgress = { partial, total ->
                if (total != null && total > 0) galleryTotal = total
                if (partial.isNotEmpty()) {
                    images = partial
                    if (loading) loading = false
                    if (firstPartial) {
                        firstPartial = false
                        Perf.since("reader.gallery.first", galleryStarted, "n=${partial.size}")
                    }
                    if (!page10Logged && partial.size >= 10) {
                        page10Logged = true
                        Perf.since("reader.gallery.page10", galleryStarted, "n=${partial.size}")
                    }
                }
            },
            )
            chapter = updatedChapter
            images = page.images
            pageResults = page.pageResults
            failedPages = page.failedPages
            galleryTotal = maxOf(galleryTotal, page.totalPages ?: 0)
            // 有缺失页或解析告警都不算完成：章尾保留「加载剩余页」，避免把半章当成整章而提前跨章
            galleryComplete = page.failedPages.isEmpty() && page.warning == null
            Perf.since(
                "reader.gallery.done", galleryStarted,
                "n=${page.images.size} total=${page.totalPages} failed=${page.failedPages.size} " +
                    "network=${page.networkRequests} cache=${page.cacheHits}",
            )
            galleryWarning = page.warning
            if (page.images.isEmpty()) {
                error = "没有解析到图片，可能是 galleryRule 不匹配"
            } else if (page.failedPages.isEmpty()) {
                // 只有整话取齐才写页缓存；缺页时按页缓存的增量结果留给下次续抓
                app.container.pageCache.put(boundEntry.sourceId, updatedChapter.remoteUrl, page.images, ruleVersion)
            }
        } catch (t: Throwable) {
            // 切章时旧协程被取消不是加载失败，交给新章节的 effect
            if (t is kotlinx.coroutines.CancellationException) throw t
            error = t.message ?: "图片加载失败"
        } finally {
            loading = false
        }
        // 被取消时会在 catch 里重新抛出，不会走到这里
        gallerySettled = true
    }

    // 整话后台预取：解析结束后按页序把整话图片落到磁盘，重进直接命中；与可见页请求共用并发上限
    LaunchedEffect(chapterIdState, gallerySettled, images.size) {
        val e = entry ?: return@LaunchedEffect
        if (!gallerySettled || images.isEmpty()) return@LaunchedEffect
        // 先让首屏/当前页的请求排在前面
        delay(1_500)
        val loader = app.container.imageLoader
        val started = Perf.now()
        var downloaded = 0
        var diskHits = 0
        for (url in images) {
            if (loader.isDiskCached(url)) {
                diskHits++
                continue
            }
            if (loader.prefetch(url, e.sourceId)) downloaded++
            delay(120)
        }
        Perf.mark(
            "reader.prefetch.chapter",
            "chapter=$chapterIdState n=${images.size} downloaded=$downloaded " +
                "diskHits=$diskHits ms=${Perf.now() - started}",
        )
    }

    // 本章剩余页迟迟未到时，章末占位从「正在加载」升级为可重试
    LaunchedEffect(chapterIdState, reloadKey, galleryComplete) {
        if (galleryComplete) return@LaunchedEffect
        delay(15_000)
        if (!galleryComplete) gallerySlow = true
    }

    val startPage = remember(chapterIdState, reloadKey, pendingStartPage) {
        // 首次进入沿用路由里的页码；从章节弹层/跨章衔接进入时以 pendingStartPage 为准（0 = 该章第一页）。
        if (chapterIdState == chapterId && pendingStartPage == null) initialPage.coerceAtLeast(0)
        else pendingStartPage ?: (app.container.workRepository.chapterById(chapterIdState)?.lastPage ?: 0)
    }
    var resumePage by remember(chapterIdState) { mutableIntStateOf(startPage) }

    val chapterIndex = chapters.indexOfFirst { it.id == chapterIdState }
    val prevChapter = chapters.getOrNull(chapterIndex - 1)
    val nextChapter = chapters.getOrNull(chapterIndex + 1)
    val isLastChapter = chapters.isNotEmpty() && chapterIndex == chapters.lastIndex

    // 本章未解析完成前不预取下一章：否则页数还是 1 时滑到底就被当成「读完了」
    val nearEnd = galleryComplete && images.isNotEmpty() && nextChapter != null &&
        resumePage >= images.size - NEXT_PREFETCH_TRIGGER
    // 注意：不要把 readerMode 放进 key。打开时会先按默认值组合、再读作品偏好，
    // 放进来会在开章瞬间重启 effect，既可能重复抓取，也可能把上一章预取打断。
    LaunchedEffect(chapterIdState, nearEnd, nextChapter?.id, nextChapter?.remoteUrl, nextRetryKey, sessionRefreshKey) {
        val nc = nextChapter ?: return@LaunchedEffect
        if (!nearEnd || images.isEmpty()) return@LaunchedEffect
        // 只跳过已就绪的；遗留的 LOADING 可能是被上一次 effect 取消留下的，必须继续抓
        if (nextStatus == NextChapterStatus.READY && nextImages.isNotEmpty()) return@LaunchedEffect
        val sourceId = entry?.sourceId ?: return@LaunchedEffect
        nextStatus = NextChapterStatus.LOADING
        nextError = null
        val started = Perf.now()
        try {
            val ruleVersion = app.container.gateway.ruleVersion(sourceId)
            val cached = if (sessionRefreshKey == 0) {
                app.container.pageCache.get(sourceId, nc.remoteUrl, ruleVersion)
            } else {
                null
            }
            val local = withContext(Dispatchers.IO) { app.container.downloads.completedPages(nc.id) }
            val pages = local?.takeIf { it.isNotEmpty() } ?: cached?.images?.takeIf { it.isNotEmpty() } ?: run {
                val boundEntry = entry ?: return@run emptyList()
                val (updated, fetched) = resolveGallery(
                    sourceId, boundEntry, nc, forceRefresh = sessionRefreshKey > 0,
                )
                if (updated.remoteUrl != nc.remoteUrl) chapters = app.container.workRepository.chapters(boundEntry.id)
                if (fetched.warning == null && fetched.images.isNotEmpty()) {
                    app.container.pageCache.put(sourceId, updated.remoteUrl, fetched.images, ruleVersion)
                }
                fetched.images
            }
            if (pages.isEmpty()) throw IllegalStateException("下一话没有解析到图片")
            nextImages = pages
            val previewCount = when (readerMode) {
                ReaderMode.WEBTOON -> WEBTOON_NEXT_PREVIEW
                ReaderMode.DOUBLE -> 2
                else -> 1
            }
            coroutineScope {
                pages.take(previewCount).map { url ->
                    launch { app.container.imageLoader.load(url, sourceId) }
                }.joinAll()
            }
            nextStatus = NextChapterStatus.READY
            Perf.since(
                "reader.next.ready", started,
                "chapter=${nc.id} pages=${pages.size} preview=$previewCount",
            )
        } catch (t: Throwable) {
            // 组合被取消（翻页/切模式）不是失败；状态交给重启后的新 effect，避免它看到 LOADING 直接跳过
            if (t is kotlinx.coroutines.CancellationException) throw t
            nextStatus = NextChapterStatus.FAILED
            nextError = t.message ?: "下一话加载失败"
            Perf.mark("reader.next.failed", "chapter=${nc.id} ${t.message}")
        }
    }

    /** 开头往回划：预取上一章页列表 + 末尾 N 张图（与下一章共用缓存/ImageLoader）。 */
    val nearStart = images.isNotEmpty() && prevChapter != null && resumePage <= PREV_PREFETCH_TRIGGER
    LaunchedEffect(chapterIdState, nearStart, prevChapter?.id, prevChapter?.remoteUrl, prevRetryKey, sessionRefreshKey) {
        val pc = prevChapter ?: return@LaunchedEffect
        if (!nearStart || images.isEmpty()) return@LaunchedEffect
        // 同上：只跳过已就绪的，避免被取消的旧预取把状态留在 LOADING 后彻底卡住
        if (prevStatus == NextChapterStatus.READY && prevImages.isNotEmpty()) return@LaunchedEffect
        val sourceId = entry?.sourceId ?: return@LaunchedEffect
        prevStatus = NextChapterStatus.LOADING
        prevError = null
        val started = Perf.now()
        try {
            val ruleVersion = app.container.gateway.ruleVersion(sourceId)
            val cached = if (sessionRefreshKey == 0) {
                app.container.pageCache.get(sourceId, pc.remoteUrl, ruleVersion)
            } else {
                null
            }
            val local = withContext(Dispatchers.IO) { app.container.downloads.completedPages(pc.id) }
            val pages = local?.takeIf { it.isNotEmpty() } ?: cached?.images?.takeIf { it.isNotEmpty() } ?: run {
                val boundEntry = entry ?: return@run emptyList()
                // 反向衔接先要上一章末页，优先抓末页
                val (updated, fetched) = resolveGallery(
                    sourceId, boundEntry, pc, focusPage = Int.MAX_VALUE,
                    forceRefresh = sessionRefreshKey > 0,
                )
                if (updated.remoteUrl != pc.remoteUrl) chapters = app.container.workRepository.chapters(boundEntry.id)
                if (fetched.warning == null && fetched.images.isNotEmpty()) {
                    app.container.pageCache.put(sourceId, updated.remoteUrl, fetched.images, ruleVersion)
                }
                fetched.images
            }
            if (pages.isEmpty()) throw IllegalStateException("上一话没有解析到图片")
            prevImages = pages
            val previewCount = when (readerMode) {
                ReaderMode.WEBTOON -> WEBTOON_NEXT_PREVIEW
                ReaderMode.DOUBLE -> 2
                else -> 1
            }
            coroutineScope {
                pages.takeLast(previewCount).map { url ->
                    launch { app.container.imageLoader.load(url, sourceId) }
                }.joinAll()
            }
            prevStatus = NextChapterStatus.READY
            Perf.since(
                "reader.prev.ready", started,
                "chapter=${pc.id} pages=${pages.size} preview=$previewCount",
            )
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            prevStatus = NextChapterStatus.FAILED
            prevError = t.message ?: "上一话加载失败"
            Perf.mark("reader.prev.failed", "chapter=${pc.id} ${t.message}")
        }
    }

    /** 在首页继续往回划：切到上一章并把位置落到末页。 */
    fun commitPrev(offsetPx: Int) {
        val pc = prevChapter ?: return
        if (prevStatus != NextChapterStatus.READY || prevImages.isEmpty()) return
        Perf.mark("reader.commit.prev", "chapter=${pc.id} n=${prevImages.size}")
        seamless = true
        pendingStartPage = prevImages.lastIndex
        pendingToEnd = true
        initialOffsetPx = offsetPx
        chapter = pc
        images = prevImages
        loading = false
        resumePage = prevImages.lastIndex
        chapterIdState = pc.id
    }

    /** 末页继续翻：直接把阅读器切到下一章首页（图片与页列表已预取，画面不中断）。 */
    fun commitNext(offsetPx: Int) {
        // 本章还没解析完就绝不能跳章：此时 images.size 可能只有首屏 1 张
        if (!galleryComplete) return
        val nc = nextChapter ?: return
        if (nextStatus != NextChapterStatus.READY || nextImages.isEmpty()) return
        Perf.mark("reader.commit.next", "chapter=${nc.id} n=${nextImages.size}")
        seamless = true
        pendingStartPage = 0
        pendingToEnd = false
        initialOffsetPx = offsetPx
        chapter = nc
        images = nextImages
        loading = false
        // 立刻把「当前页」归零，避免新章节的预取按旧页码（如 15）提前下载中后段
        resumePage = 0
        chapterIdState = nc.id
    }

    /** [toEnd] 为 true 时进入后落到该话最后一页（往回翻上一话的默认落点）。 */
    fun goChapter(target: Chapter?, toEnd: Boolean = false) {
        target ?: return
        pendingStartPage = null
        pendingToEnd = toEnd
        initialOffsetPx = 0
        chapterIdState = target.id
    }

    /** 章节弹层跳转：始终从目标章第一页开始，避免带着上一章的页码进新章。 */
    fun jumpToChapter(target: Chapter?) {
        target ?: return
        showChapterPicker = false
        if (target.id == chapterIdState) return
        pendingStartPage = 0
        pendingToEnd = false
        initialOffsetPx = 0
        chapterIdState = target.id
    }

    /** 打开章节弹层前刷新一次列表：已读状态在翻到章末后才写库，内存里的 chapters 可能是旧的。 */
    fun openChapterPicker() {
        showChapterPicker = true
        val e = entry ?: return
        scope.launch {
            val fresh = withContext(Dispatchers.IO) { app.container.workRepository.chapters(e.id) }
            if (fresh.isNotEmpty()) chapters = fresh
        }
    }

    fun saveProgress(page: Int) {
        val c = chapter ?: return
        val e = entry ?: return
        val w = work ?: return
        if (images.isEmpty()) return
        val known = if (galleryTotal > 0) galleryTotal else c.pageCount
        // 与阅读器展示同一口径：总页数未知时返回 0，不把已加载页数当总数写进进度/历史
        val total = effectivePageTotal(galleryComplete, images.size, known)
        if (total <= 0) return
        // 未解析完且只拿到 1 页、站点也没给页数时，不写 1/1，保留旧进度
        if (!galleryComplete && total <= 1) return
        app.container.progressRepository.save(w.id, e.id, c, page, total)
        app.container.historyRepository.record(
            workId = w.id,
            workTitle = w.title,
            entryId = e.id,
            chapterId = c.id,
            chapterTitle = c.title,
            chapterNumber = c.number,
            page = page,
            pageCount = total,
        )
    }

    // 跳章/无缝接续落在第一页时，图片一就绪就落一次进度：
    // 否则用户只看第一页就退出，详情页的「继续阅读」仍会停在上一章。
    LaunchedEffect(chapterIdState, images.size, gallerySettled, pendingStartPage) {
        if (pendingStartPage != 0 || !gallerySettled || images.isEmpty()) return@LaunchedEffect
        saveProgress(resumePage.coerceAtLeast(0))
    }

    /**
     * 只补缺失页：再次调用 gallery 时，已取到的页全部命中逐页缓存，
     * 只有 [failedPages] 里的页会真正发网络请求；已加载的图片与当前阅读位置都不动。
     */
    fun retryMissingPages() {
        val e = entry ?: return
        val c = chapter ?: return
        if (retryingMissing) return
        retryingMissing = true
        scope.launch {
            val started = Perf.now()
            try {
                val (updated, page) = resolveGallery(
                    e.sourceId,
                    e,
                    c,
                    focusPage = resumePage,
                    focusProvider = { readingFocus },
                    forceRefresh = true,
                    onProgress = { _, total ->
                        if (total != null && total > 0) galleryTotal = maxOf(galleryTotal, total)
                    },
                )
                chapter = updated
                if (updated.remoteUrl != c.remoteUrl) chapters = app.container.workRepository.chapters(e.id)
                val merged = LinkedHashMap(pageResults)
                merged.putAll(page.pageResults)
                pageResults = merged
                failedPages = page.failedPages
                galleryTotal = maxOf(galleryTotal, page.totalPages ?: 0)
                val prefix = contiguousImages(merged)
                if (prefix.isNotEmpty()) images = prefix
                galleryComplete = page.failedPages.isEmpty() && page.warning == null
                galleryWarning = page.warning
                if (galleryComplete) {
                    val ruleVersion = app.container.gateway.ruleVersion(e.sourceId)
                    app.container.pageCache.put(e.sourceId, updated.remoteUrl, images, ruleVersion)
                }
                Perf.mark(
                    "reader.retryMissing",
                    "chapter=${c.id} network=${page.networkRequests} cache=${page.cacheHits} " +
                        "failed=${page.failedPages.size} n=${images.size} ms=${Perf.now() - started}",
                )
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                onToast(t.message ?: "重试失败")
            } finally {
                retryingMissing = false
                gallerySettled = true
            }
        }
    }

    // 签名图片 URL 过期：按旧 URL 找到所属章节，强制重新解析并用新地址替换当前列表。
    LaunchedEffect(Unit) {
        app.container.imageLoader.expiredImages.collect { expired ->
            val e = entry ?: return@collect
            if (expired.sourceId != null && expired.sourceId != e.sourceId) return@collect
            val expiredUrl = if (expired.url.startsWith("//")) "https:${expired.url}" else expired.url
            fun sameUrl(candidate: String) = candidate == expiredUrl ||
                (candidate.startsWith("//") && "https:$candidate" == expiredUrl)
            val owned = when {
                images.any(::sameUrl) -> chapter
                nextImages.any(::sameUrl) -> nextChapter
                prevImages.any(::sameUrl) -> prevChapter
                else -> null
            } ?: return@collect
            if (recoveredImageUrls[owned.id] == expiredUrl || recoveringChapter != null) return@collect
            recoveredImageUrls[owned.id] = expiredUrl
            recoveringChapter = owned.id
            try {
                val currentList = when (owned.id) {
                    chapter?.id -> images
                    nextChapter?.id -> nextImages
                    prevChapter?.id -> prevImages
                    else -> emptyList()
                }
                val expectedIndex = currentList.indexOfFirst(::sameUrl).coerceAtLeast(0)
                val (updated, page) = resolveGallery(
                    e.sourceId, e, owned,
                    focusPage = expectedIndex,
                    focusProvider = { if (owned.id == chapter?.id) readingFocus else expectedIndex },
                    forceRefresh = true,
                )
                if (page.images.isEmpty()) return@collect
                if (page.images == currentList) {
                    onToast("站点仍返回已失效的图片地址，请刷新章节或重新验证该源")
                    return@collect
                }
                when (owned.id) {
                    chapter?.id, chapterIdState -> {
                        chapter = updated
                        images = page.images
                        pageResults = page.pageResults
                        failedPages = page.failedPages
                        galleryComplete = page.failedPages.isEmpty() && page.warning == null
                        galleryWarning = page.warning
                        galleryTotal = maxOf(galleryTotal, page.totalPages ?: 0)
                        val ruleVersion = app.container.gateway.ruleVersion(e.sourceId)
                        app.container.pageCache.put(e.sourceId, updated.remoteUrl, page.images, ruleVersion)
                    }
                    nextChapter?.id -> {
                        nextImages = page.images
                        nextStatus = NextChapterStatus.READY
                    }
                    prevChapter?.id -> {
                        prevImages = page.images
                        prevStatus = NextChapterStatus.READY
                    }
                }
                if (updated.remoteUrl != owned.remoteUrl) chapters = app.container.workRepository.chapters(e.id)
                onToast("图片链接已过期，已重新获取")
                Perf.mark("reader.image.expired.recovered", "chapter=${owned.id} status=${expired.status}")
            } catch (t: CancellationException) {
                throw t
            } catch (t: Throwable) {
                recoveredImageUrls.remove(owned.id)
                onToast(t.message ?: "重新获取图片地址失败")
            } finally {
                recoveringChapter = null
            }
        }
    }

    val view = LocalView.current
    val activity = view.context as? Activity

    // 沉浸安全区：状态栏/导航栏隐藏后 insets 为 0，改用 ignoringVisibility + 刘海 insets，
    // 把漫画内容和页面上缘浮层放回安全区，避开圆角/挖孔/手势区，不依赖写死的 padding。
    val immersiveSafeInsets = if (immersiveFullscreen) {
        WindowInsets.statusBarsIgnoringVisibility
            .union(WindowInsets.displayCutout)
            .union(WindowInsets.navigationBarsIgnoringVisibility)
            .union(WindowInsets.mandatorySystemGestures)
    } else {
        WindowInsets(0, 0, 0, 0)
    }
    val density = LocalDensity.current
    val topStatusBarPx = WindowInsets.statusBarsIgnoringVisibility.getTop(density)
    val topCutoutPx = WindowInsets.displayCutout.getTop(density)
    val topRoundedCornerPx = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val insets = view.rootWindowInsets
        val topLeft = insets?.getRoundedCorner(android.view.RoundedCorner.POSITION_TOP_LEFT)?.radius ?: 0
        val topRight = insets?.getRoundedCorner(android.view.RoundedCorner.POSITION_TOP_RIGHT)?.radius ?: 0
        maxOf(topLeft, topRight)
    } else {
        0
    }
    val overlayTopPx = readerTopSafeInsetPx(topStatusBarPx, topCutoutPx, topRoundedCornerPx)
    // 内容层在沉浸模式下已消费一部分顶部 inset；浮层位于该层内部，只补尚未避让的差值，
    // 既不能重复叠加状态栏高度，也不能在圆角半径更大时贴着圆角。
    val contentTopInsetPx = if (immersiveFullscreen) immersiveSafeInsets.getTop(density) else 0
    val overlayTopAdjustmentPx = readerTopOverlayAdjustmentPx(overlayTopPx, contentTopInsetPx)

    // 沉浸全屏：受设置开关控制；开启时隐藏状态栏/导航栏并允许内容延伸到刘海短边，
    // 由上面的 WindowInsets 负责避让。关闭或退出阅读时恢复系统栏与窗口 cutout 模式。
    DisposableEffect(immersiveFullscreen) {
        val window = activity?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        val prevBehavior = controller?.systemBarsBehavior
        val prevCutout = if (window != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes.layoutInDisplayCutoutMode
        } else {
            null
        }
        if (window != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && immersiveFullscreen) {
            val attributes = window.attributes
            attributes.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            window.attributes = attributes
        }
        controller?.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (immersiveFullscreen) {
            controller?.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller?.show(WindowInsetsCompat.Type.systemBars())
        }
        Log.i(Perf.TAG, "[reader.immersive] enabled=$immersiveFullscreen")
        onDispose {
            controller?.show(WindowInsetsCompat.Type.systemBars())
            if (prevBehavior != null) controller?.systemBarsBehavior = prevBehavior
            if (window != null && prevCutout != null) {
                val attributes = window.attributes
                attributes.layoutInDisplayCutoutMode = prevCutout
                window.attributes = attributes
            }
            Log.i(Perf.TAG, "[reader.immersive] restored")
        }
    }

    // 阅读器底色均为深色：状态栏 / 导航栏图标必须切到浅色，否则浅色主题下会出现黑底深字
    DisposableEffect(Unit) {
        val window = activity?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        val prevStatus = controller?.isAppearanceLightStatusBars
        val prevNav = controller?.isAppearanceLightNavigationBars
        controller?.isAppearanceLightStatusBars = false
        controller?.isAppearanceLightNavigationBars = false
        onDispose {
            if (prevStatus != null) controller?.isAppearanceLightStatusBars = prevStatus
            if (prevNav != null) controller?.isAppearanceLightNavigationBars = prevNav
        }
    }

    // 只有「切换工具栏」与状态栏区域触摸推进 deadline；翻页、长按、设置操作都不重置。
    LaunchedEffect(chrome, autoHideChrome) {
        if (!chrome || !autoHideChrome) {
            chromeDeadline = 0L
        } else if (chromeDeadline <= 0L) {
            chromeDeadline = android.os.SystemClock.elapsedRealtime() + READER_CHROME_AUTO_HIDE_MS
        }
    }
    LaunchedEffect(chromeResetToken, chrome, autoHideChrome) {
        if (chromeResetToken > 0 && chrome && autoHideChrome) {
            chromeDeadline = android.os.SystemClock.elapsedRealtime() + READER_CHROME_AUTO_HIDE_MS
        }
    }
    LaunchedEffect(chrome, autoHideChrome, chromeDeadline) {
        if (!chrome || !autoHideChrome || chromeDeadline <= 0L) return@LaunchedEffect
        val remain = (chromeDeadline - android.os.SystemClock.elapsedRealtime()).coerceAtLeast(0L)
        delay(remain)
        if (readerChromeShouldHide(android.os.SystemClock.elapsedRealtime(), chromeDeadline, chrome)) {
            Perf.mark("reader.chrome.autohide", "after=${READER_CHROME_AUTO_HIDE_MS}ms")
            chromeDeadline = 0L
            chrome = false
        }
    }

    // 自动收起同时处理系统状态栏：沉浸模式本就由上面的效果隐藏全部系统栏；
    // 非沉浸模式仅在应用工具栏收起时隐藏状态栏，恢复工具栏或关闭开关后恢复。
    LaunchedEffect(immersiveFullscreen, autoHideChrome, chrome) {
        val window = activity?.window ?: return@LaunchedEffect
        val controller = WindowCompat.getInsetsController(window, view)
        if (readerStatusBarHidden(immersiveFullscreen, autoHideChrome, chrome)) {
            controller.hide(WindowInsetsCompat.Type.statusBars())
        } else {
            controller.show(WindowInsetsCompat.Type.statusBars())
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            activity?.window?.let { window ->
                WindowCompat.getInsetsController(window, view)
                    .show(WindowInsetsCompat.Type.statusBars())
            }
        }
    }

    // 屏幕亮度只在阅读页生效；-1 表示跟随系统，退出阅读恢复进入前的系统亮度。
    val originalScreenBrightness = remember { activity?.window?.attributes?.screenBrightness }
    LaunchedEffect(readerBrightness) {
        val window = activity?.window ?: return@LaunchedEffect
        val attributes = window.attributes
        attributes.screenBrightness = if (readerBrightness > 0f) readerBrightness else -1f
        window.attributes = attributes
        Log.i(Perf.TAG, "[reader.brightness] value=$readerBrightness")
    }
    DisposableEffect(Unit) {
        onDispose {
            val window = activity?.window
            if (window != null) {
                val attributes = window.attributes
                attributes.screenBrightness = originalScreenBrightness ?: -1f
                window.attributes = attributes
            }
        }
    }

    // 熄屏 / 退到后台时自动翻页必须暂停，回到阅读时不会莫名翻过很多页。
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        var stoppedAt = 0L
        var lastDirectoryCheck = 0L
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                stoppedAt = System.currentTimeMillis()
                if (app.container.preferences.autoTurnEnabled.value) {
                    app.container.preferences.setAutoTurnEnabled(false)
                    Log.i(Perf.TAG, "[reader.auto] paused screen-off")
                }
            } else if (event == Lifecycle.Event.ON_RESUME && stoppedAt > 0L) {
                val backgroundMs = System.currentTimeMillis() - stoppedAt
                stoppedAt = 0L
                val now = System.currentTimeMillis()
                // 长时间后台后，章节 URL 签名/会话可能已过期；主动刷新目录，不依赖用户反复点 404。
                if (backgroundMs >= DIRECTORY_STALE_BACKGROUND_MS &&
                    now - lastDirectoryCheck >= DIRECTORY_CHECK_INTERVAL_MS
                ) {
                    lastDirectoryCheck = now
                    sessionRefreshKey++
                    val e = entry
                    if (e != null) {
                        scope.launch {
                            try {
                                val fresh = app.container.gateway.refreshChapters(
                                    e.sourceId, e.id, e.remoteUrl,
                                )
                                if (fresh.isNotEmpty()) {
                                    chapters = fresh
                                    val currentId = chapter?.id ?: chapterIdState
                                    chapter = fresh.firstOrNull { it.id == currentId } ?: chapter
                                    // URL 更新后，旧预取中的签名图片不能继续复用。
                                    nextImages = emptyList()
                                    prevImages = emptyList()
                                    nextStatus = NextChapterStatus.IDLE
                                    prevStatus = NextChapterStatus.IDLE
                                    nextRetryKey++
                                    prevRetryKey++
                                    sessionRefreshKey++
                                    Perf.mark(
                                        "reader.resume.directory",
                                        "n=${fresh.size} backgroundMs=$backgroundMs",
                                    )
                                }
                            } catch (t: CancellationException) {
                                throw t
                            } catch (t: Throwable) {
                                lastDirectoryCheck = 0L
                                Perf.mark("reader.resume.directory.failed", t.message.orEmpty())
                            }
                        }
                    }
                }
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    /** 自动翻页停止：关闭开关，并给出可选的轻提示（熄屏/退出时不提示）。 */
    fun stopAutoTurn(reason: String?) {
        if (app.container.preferences.autoTurnEnabled.value) {
            app.container.preferences.setAutoTurnEnabled(false)
        }
        if (!reason.isNullOrBlank()) onToast(reason)
    }

    Box(modifier = Modifier.fillMaxSize().background(readerBackgroundColor)) {
        // 阅读内容单独一层安全区：沉浸时避开刘海/挖孔/手势区，非沉浸时该 insets 为 0，
        // 保持原来的边到边布局；设置面板仍在安全区之外，自身用 ignoringVisibility 处理底栏。
        Box(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(immersiveSafeInsets),
        ) {
        when {
            // images 暂空（重试/首帧）时也走加载态，避免 ReaderPager 在 0 页上取范围
            loading || (images.isEmpty() && error == null) -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = Color.White, strokeWidth = 2.5.dp)
                        Spacer(Modifier.height(12.dp))
                        Text(
                            if (chapterPaging) "正在逐页解析图片，长章节需要一些时间…" else "正在解析图片…",
                            color = Color.White.copy(alpha = 0.7f),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }

            error != null -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    ErrorCard(
                        message = "本章加载失败",
                        detail = error,
                        onRetry = { reloadKey++ },
                        secondaryLabel = "返回",
                        onSecondary = onBack,
                    )
                }
            }

            else -> key(chapterIdState, reloadKey, readerMode) {
                ReaderPager(
                    images = images,
                    complete = galleryComplete,
                    slow = gallerySlow,
                    knownPageCount = if (galleryTotal > 0) galleryTotal else (chapter?.pageCount ?: 0),
                    failedPages = failedPages,
                    retryingMissing = retryingMissing,
                    onRetryMissing = { retryMissingPages() },
                    onRetryLoad = { reloadKey++ },
                    // 用起始页做定位基准：渐进加载时 resumePage 会被首屏页 0 覆盖，不能拿它当跳转目标
                    initialPage = startPage,
                    sourceId = entry?.sourceId.orEmpty(),
                    title = chapter?.title.orEmpty(),
                    chapterIndex = chapterIndex,
                    totalChapters = chapters.size,
                    hasPrev = prevChapter != null,
                    hasNext = nextChapter != null,
                    mode = readerMode,
                    direction = readingDirection,
                    tapZones = tapZones,
                    onPageSettled = { page ->
                        resumePage = page
                        // 渐进加载早期还停在 0 页时不要覆盖原进度（否则会把 16/27 写成 3/27）
                        if (startPage == 0 || page > 0 || images.size > startPage) saveProgress(page)
                    },
                    onReadingFocus = { readingFocus = it },
                    isLastChapter = isLastChapter,
                    nextTitle = nextChapter?.title.orEmpty(),
                    nextImages = nextImages,
                    nextStatus = nextStatus,
                    nextError = nextError,
                    initialOffsetPx = initialOffsetPx,
                    jumpToEnd = pendingToEnd,
                    chrome = chrome,
                    onToggleChrome = {
                        if (chrome) {
                            chromeDeadline = 0L
                            chrome = false
                        } else {
                            chromeDeadline = android.os.SystemClock.elapsedRealtime() +
                                READER_CHROME_AUTO_HIDE_MS
                            chrome = true
                        }
                    },
                    overlayTopAdjustmentPx = overlayTopAdjustmentPx,
                    onCommitNext = { offset -> commitNext(offset) },
                    onRetryNext = {
                        nextStatus = NextChapterStatus.IDLE
                        nextRetryKey++
                    },
                    prevTitle = prevChapter?.title.orEmpty(),
                    prevImages = prevImages,
                    prevStatus = prevStatus,
                    prevError = prevError,
                    onCommitPrev = { offset -> commitPrev(offset) },
                    onRetryPrev = {
                        prevStatus = NextChapterStatus.IDLE
                        prevRetryKey++
                    },
                    onPrev = {
                        // 上一话已预取就直接无缝接过去（末页）；否则进入上一话并落到最后一页
                        if (prevStatus == NextChapterStatus.READY && prevImages.isNotEmpty()) {
                            commitPrev(0)
                        } else {
                            goChapter(prevChapter, toEnd = true)
                        }
                    },
                    onNext = { goChapter(nextChapter) },
                    onBack = onBack,
                    backgroundColor = readerBackgroundColor,
                    // 面板/章节弹层打开时不自动前进，关闭后按开关状态继续
                    autoTurn = autoTurnEnabled && !showReaderSettings && !showTapZoneEditor && !showChapterPicker,
                    autoTurnIntervalMs = autoTurnIntervalMs,
                    onAutoStop = { reason -> stopAutoTurn(reason) },
                    onOpenSettings = {
                        // 配置面板打开时先停下自动翻页，避免设置过程中画面自己前进
                        app.container.preferences.setAutoTurnEnabled(false)
                        showReaderSettings = true
                    },
                    onOpenChapters = {
                        stopAutoTurn(null)
                        openChapterPicker()
                    },
                )
            }
        }

        // 缺页/章内失败：保留已取到的图片，给出缺失页清单与「只补这些页」的入口
        if (failedPages.isNotEmpty() || galleryWarning != null) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 12.dp, start = 16.dp, end = 16.dp)
                    .background(Color(0xE6222222), RoundedCornerShape(12.dp))
                    .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    if (failedPages.isNotEmpty()) {
                        failedPagesLabel(failedPages, galleryTotal)
                    } else {
                        galleryWarning.orEmpty()
                    },
                    color = Color.White.copy(alpha = 0.92f),
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (failedPages.isNotEmpty()) {
                    TextButton(
                        onClick = { retryMissingPages() },
                        enabled = !retryingMissing,
                    ) {
                        Text(
                            if (retryingMissing) "正在重试…" else "重试缺失页",
                            color = MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                } else {
                    TextButton(onClick = { galleryWarning = null }) {
                        Text("知道了", color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }

        }

        // 只观察顶部状态栏区域的触摸并刷新自动收起计时；放在内容层之上但不消费事件，
        // 因而不会挡住标题栏按钮，系统状态栏下拉、返回手势等仍由系统处理。
        // 设置面板/九宫格编辑器在更上层，打开后其触摸不会被当成状态栏操作。
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .height(with(density) { topStatusBarPx.toDp() })
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        chromeResetToken++
                        Perf.mark("reader.chrome.status_touch", "reset=$chromeResetToken")
                        // 同一根手指的移动/抬起只算一次操作，避免连续重置。
                        while (true) {
                            val event = awaitPointerEvent()
                            if (event.changes.none { it.pressed }) break
                        }
                    }
                },
        )

        // 操作面板画在阅读页同一窗口内（不用 Dialog），打开时沉浸模式不会被系统栏打断。
        if (showReaderSettings) {
            ReaderSettingsSheet(
                direction = readingDirection,
                mode = readerMode,
                background = readerBackground,
                brightness = readerBrightness,
                autoTurn = autoTurnEnabled,
                autoTurnInterval = autoTurnIntervalMs,
                immersive = immersiveFullscreen,
                autoHideChrome = autoHideChrome,
                tapZones = tapZones,
                onDirectionChange = app.container.preferences::setReadingDirection,
                onModeChange = { chosen ->
                    readerMode = chosen
                    work?.let { app.container.preferences.setReaderModeFor(it.id, chosen) }
                },
                onBackgroundChange = app.container.preferences::setReaderBackground,
                onBrightnessChange = app.container.preferences::setReaderBrightness,
                onAutoTurnChange = app.container.preferences::setAutoTurnEnabled,
                onAutoTurnIntervalChange = app.container.preferences::setAutoTurnIntervalSeconds,
                onImmersiveChange = app.container.preferences::setImmersiveFullscreen,
                onAutoHideChromeChange = app.container.preferences::setAutoHideChrome,
                onTapZonesClick = { showTapZoneEditor = true },
                onResetTapZones = app.container.preferences::resetTapZones,
                onDismiss = { showReaderSettings = false },
            )
        }

        if (showTapZoneEditor) {
            ReaderTapZoneEditorScreen(
                direction = readingDirection,
                zones = tapZones,
                onBack = { showTapZoneEditor = false },
                onReset = app.container.preferences::resetTapZones,
                onTapAction = { cell, action ->
                    // tapZones 已是当前方向下的生效值；第一次编辑先冻结整份布局。
                    app.container.preferences.setTapZones(tapZones.withCellTap(cell, action))
                },
                onLongPressAction = { cell, action ->
                    app.container.preferences.setTapZones(tapZones.withCellLongPress(cell, action))
                },
            )
        }
    }

    if (showChapterPicker) {
        ChapterPickerSheet(
            chapters = chapters,
            currentChapterId = chapterIdState,
            downloads = downloadStates,
            hasPrev = prevChapter != null,
            hasNext = nextChapter != null,
            onSelect = { jumpToChapter(it) },
            onPrev = { jumpToChapter(prevChapter) },
            onNext = { jumpToChapter(nextChapter) },
            onDismiss = { showChapterPicker = false },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReaderSettingsSheet(
    direction: ReadingDirection,
    mode: ReaderMode,
    background: ReaderBackground,
    brightness: Float,
    autoTurn: Boolean,
    autoTurnInterval: Int,
    immersive: Boolean,
    autoHideChrome: Boolean,
    tapZones: ReaderTapZones,
    onDirectionChange: (ReadingDirection) -> Unit,
    onModeChange: (ReaderMode) -> Unit,
    onBackgroundChange: (ReaderBackground) -> Unit,
    onBrightnessChange: (Float) -> Unit,
    onAutoTurnChange: (Boolean) -> Unit,
    onAutoTurnIntervalChange: (Int) -> Unit,
    onImmersiveChange: (Boolean) -> Unit,
    onAutoHideChromeChange: (Boolean) -> Unit,
    onTapZonesClick: () -> Unit,
    onResetTapZones: () -> Unit,
    onDismiss: () -> Unit,
) {
    val maxHeight = (LocalConfiguration.current.screenHeightDp * 0.9f).dp
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.55f))
            .clickable(onClick = onDismiss),
    ) {
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .heightIn(max = maxHeight)
                .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                .background(MaterialTheme.colorScheme.surface)
                // 面板自身的空白区域吃掉点击，避免点面板也触发遮罩关闭
                .pointerInput(Unit) { detectTapGestures { } }
                // 沉浸时导航栏隐藏，insets 会变成 0；用 ignoringVisibility 保证面板底部不落在手势区。
                .windowInsetsPadding(WindowInsets.navigationBarsIgnoringVisibility)
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 24.dp),
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .padding(top = 4.dp, bottom = 8.dp)
                    .size(width = 36.dp, height = 4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "阅读设置",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.weight(1f))
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = "关闭")
                }
            }

            Text("浏览方式", style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ReaderMode.entries.forEach { item ->
                    FilterChip(
                        selected = mode == item,
                        onClick = { onModeChange(item) },
                        label = { Text(item.label) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
                        ),
                    )
                }
            }

            Spacer(Modifier.height(14.dp))
            Text("翻页方向", style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ReadingDirection.entries.forEach { item ->
                    FilterChip(
                        selected = direction == item,
                        onClick = { onDirectionChange(item) },
                        label = { Text(item.label) },
                    )
                }
            }

            Spacer(Modifier.height(14.dp))
            Text("背景色", style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ReaderBackground.entries.forEach { item ->
                    FilterChip(
                        selected = background == item,
                        onClick = { onBackgroundChange(item) },
                        label = { Text(item.label) },
                        leadingIcon = {
                            Box(
                                modifier = Modifier
                                    .size(14.dp)
                                    .clip(CircleShape)
                                    .background(Color(item.color)),
                            )
                        },
                    )
                }
            }

            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("屏幕亮度", style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.weight(1f))
                Text(
                    if (brightness > 0f) "${(brightness * 100).roundToInt()}%" else "跟随系统",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (brightness > 0f) {
                    TextButton(onClick = { onBrightnessChange(-1f) }) {
                        Text("跟随系统", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
            Slider(
                value = if (brightness > 0f) brightness else 0.7f,
                onValueChange = onBrightnessChange,
                valueRange = 0.05f..1f,
            )

            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("自动翻页", style = MaterialTheme.typography.labelLarge)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "到章末自动进入下一话；点击屏幕、音量键或熄屏会暂停。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = autoTurn, onCheckedChange = onAutoTurnChange)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "翻页间隔",
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    "%.1f 秒".format(autoTurnInterval / 1000f),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Slider(
                value = readerAutoTurnIntervalTenths(autoTurnInterval).toFloat(),
                onValueChange = { tenths ->
                    onAutoTurnIntervalChange(readerAutoTurnIntervalMs(tenths.roundToInt()))
                },
                valueRange = readerAutoTurnIntervalTenths(PreferencesRepository.AUTO_TURN_MIN_MS)
                    .toFloat()..readerAutoTurnIntervalTenths(PreferencesRepository.AUTO_TURN_MAX_MS).toFloat(),
                steps = (PreferencesRepository.AUTO_TURN_MAX_MS - PreferencesRepository.AUTO_TURN_MIN_MS) /
                    PreferencesRepository.AUTO_TURN_STEP_MS - 1,
            )

            Spacer(Modifier.height(14.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.12f))
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("沉浸全屏", style = MaterialTheme.typography.labelLarge)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        if (immersive) "隐藏系统状态栏和导航栏" else "保留系统状态栏和导航栏",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = immersive, onCheckedChange = onImmersiveChange)
            }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("工具栏自动收起", style = MaterialTheme.typography.labelLarge)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "显示后 5 秒未点「切换工具栏」则收起；翻页、长按不重置计时。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = autoHideChrome, onCheckedChange = onAutoHideChromeChange)
            }

            Spacer(Modifier.height(16.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("点击区域", style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onResetTapZones) {
                    Text("恢复默认", style = MaterialTheme.typography.labelSmall)
                }
            }
            Text(
                if (tapZones.customized) {
                    "九个区域可分别设置点按与长按；当前使用已保存布局，不再随阅读方向镜像。"
                } else {
                    "默认九宫格在右开本中左右镜像。第一次修改任意格子时，会先固定当前整份布局，" +
                        "之后每格独立执行，不再随方向变化。旧三列自定义已迁移为每列三格。"
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(onClick = onTapZonesClick)
                    .padding(horizontal = 4.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Rounded.GridView,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text("配置九个区域", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "逐格设置点按动作与长按动作",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Icon(
                    Icons.Rounded.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Spacer(Modifier.height(8.dp))
            Text(
                "浏览方式按作品记忆；阅读方向、背景色、亮度、沉浸全屏与点击区域为全局设置，下次阅读继续生效。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** 长按动作的中文标签；与示意图一致，无动作显示「无」。 */
private val ReaderLongPressAction.label: String
    get() = when (this) {
        ReaderLongPressAction.NONE -> "无"
        ReaderLongPressAction.SHOW_MENU -> "显示菜单"
    }

/**
 * 九宫格阅读操作配置页。格子位置就是实际屏幕分区；点任意格分别修改点按与长按。
 * 使用 LTR 排列编辑网格，避免 RTL 语言布局把配置顺序再次镜像。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun ReaderTapZoneEditorScreen(
    direction: ReadingDirection,
    zones: ReaderTapZones,
    onBack: () -> Unit,
    onReset: () -> Unit,
    onTapAction: (ReaderTapCell, ReaderTapAction) -> Unit,
    onLongPressAction: (ReaderTapCell, ReaderLongPressAction) -> Unit,
) {
    var selectedCell by remember { mutableStateOf<ReaderTapCell?>(null) }
    val current = selectedCell?.let { zones.cellActions(it) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF101014))
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.Rounded.ArrowBack, contentDescription = "返回", tint = Color.White)
            }
            Text(
                "阅读操作",
                color = Color.White,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onReset) {
                Text("恢复默认", color = Color.White.copy(alpha = 0.82f))
            }
        }
        Text(
            text = if (zones.customized) {
                "每格独立生效，不随阅读方向镜像。点击格子修改。"
            } else {
                "当前为${if (direction == ReadingDirection.RTL) " RTL 镜像默认值" else "默认布局"}；" +
                    "第一次修改会固定整份布局，之后不再自动镜像。"
            },
            color = Color.White.copy(alpha = 0.68f),
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            repeat(3) { row ->
                Row(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    repeat(3) { column ->
                        val cell = ReaderTapCell.entries[row * 3 + column]
                        val actions = zones.cellActions(cell)
                        val cellColor = when {
                            cell == ReaderTapCell.MIDDLE_CENTER -> Color(0xFFD7E3F5)
                            column == 0 -> Color(0xFFF3DAD7)
                            else -> Color(0xFFDCECD8)
                        }
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .background(cellColor)
                                .clickable { selectedCell = cell }
                                .padding(6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Text(
                                "点按操作",
                                color = Color.Black.copy(alpha = 0.55f),
                                style = MaterialTheme.typography.labelSmall,
                                textAlign = TextAlign.Center,
                            )
                            Text(
                                actions.tap.label,
                                color = Color(0xFF202024),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                textAlign = TextAlign.Center,
                                maxLines = 2,
                            )
                            Spacer(Modifier.height(18.dp))
                            Text(
                                "长按操作",
                                color = Color.Black.copy(alpha = 0.55f),
                                style = MaterialTheme.typography.labelSmall,
                                textAlign = TextAlign.Center,
                            )
                            Text(
                                actions.longPress.label,
                                color = Color(0xFF202024),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                textAlign = TextAlign.Center,
                                maxLines = 2,
                            )
                        }
                    }
                }
            }
        }
    }

    selectedCell?.let { cell ->
        val actions = current ?: return@let
        AlertDialog(
            onDismissRequest = { selectedCell = null },
            title = { Text("${cell.label} · 阅读操作") },
            text = {
                Column {
                    Text("点按操作", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ReaderTapAction.entries.forEach { action ->
                            FilterChip(
                                selected = actions.tap == action,
                                onClick = { onTapAction(cell, action) },
                                label = { Text(action.label) },
                            )
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Text("长按操作", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ReaderLongPressAction.entries.forEach { action ->
                            FilterChip(
                                selected = actions.longPress == action,
                                onClick = { onLongPressAction(cell, action) },
                                label = { Text(action.label) },
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { selectedCell = null }) { Text("完成") }
            },
        )
    }
}

const val READER_CHROME_AUTO_HIDE_MS = 5_000L
private const val PAGER_STEP_ANIMATION_MS = 320
private const val WEBTOON_STEP_ANIMATION_MS = 420

internal fun readerChromeDeadline(
    now: Long,
    previousDeadline: Long,
    reset: Boolean,
    timeoutMs: Long = READER_CHROME_AUTO_HIDE_MS,
): Long = if (reset || previousDeadline <= 0L) now + timeoutMs else previousDeadline

internal fun readerChromeShouldHide(now: Long, deadline: Long, chromeVisible: Boolean): Boolean =
    chromeVisible && deadline > 0L && now >= deadline

internal fun readerStatusBarHidden(
    immersive: Boolean,
    autoHideChrome: Boolean,
    chromeVisible: Boolean,
): Boolean = immersive || (autoHideChrome && !chromeVisible)

/** 顶部浮层只向下避让，取状态栏、刘海和圆角真实 inset 的最大值，不写死高度。 */
internal fun readerTopSafeInsetPx(statusBar: Int, cutout: Int, roundedCorner: Int): Int =
    maxOf(0, statusBar, cutout, roundedCorner)

/** 内容父层已经消费 [alreadyApplied] 时，浮层还需补的顶部距离，避免重复叠加 inset。 */
internal fun readerTopOverlayAdjustmentPx(target: Int, alreadyApplied: Int): Int =
    (target - alreadyApplied).coerceAtLeast(0)

/**
 * 本章总页数的唯一口径：页码、进度条、已加载计数、进度/历史写入都走这里。
 * - 站点/章节列表已声明页数：取 max(声明, 已加载)，图片陆续到达时总页数只增不减，进度条不会先涨后退
 * - 没有声明页数且已完整解析：取实际页数
 * - 都没有（未完成）：返回 0，界面显示「…」，且不写进度
 */
private fun effectivePageTotal(complete: Boolean, loaded: Int, known: Int): Int {
    if (loaded <= 0) return 0
    if (known > 0) return maxOf(known, loaded)
    return if (complete) loaded else 0
}

/** 从「页号 → 图片」映射拼出连续前缀：只显示从第 1 页起没有缺口的页，缺页之后的页等补齐后再接上。 */
private fun contiguousImages(pageResults: Map<Int, List<String>>): List<String> {
    val out = ArrayList<String>()
    val seen = HashSet<String>()
    var pageNo = 1
    while (true) {
        val page = pageResults[pageNo] ?: break
        for (image in page) if (seen.add(image)) out.add(image)
        pageNo++
    }
    return out
}

/** 「第 4、14 页未取到」这类提示；页数多时只列前几个，避免横幅占满屏幕。 */
private fun failedPagesLabel(pages: List<Int>, total: Int): String {
    val head = pages.take(6).joinToString("、")
    val more = if (pages.size > 6) " 等 ${pages.size} 页" else " 页"
    val suffix = if (total > 0) "（共 $total 页）" else ""
    return "第 $head${more}未取到$suffix"
}

@Composable
private fun ReaderPager(
    images: List<String>,
    /** 本章页列表是否已完整解析；false 时章尾只给「正在加载剩余页」占位，绝不接下一章。 */
    complete: Boolean,
    slow: Boolean,
    knownPageCount: Int,
    failedPages: List<Int>,
    retryingMissing: Boolean,
    onRetryMissing: () -> Unit,
    onRetryLoad: () -> Unit,
    initialPage: Int,
    sourceId: String,
    title: String,
    chapterIndex: Int,
    totalChapters: Int,
    hasPrev: Boolean,
    hasNext: Boolean,
    isLastChapter: Boolean,
    nextTitle: String,
    nextImages: List<String>,
    nextStatus: NextChapterStatus,
    nextError: String?,
    initialOffsetPx: Int,
    jumpToEnd: Boolean,
    /** 工具栏是否显示；由 ReaderScreen 持有，避免换章重建 ReaderPager 时被重置。 */
    chrome: Boolean,
    onToggleChrome: () -> Unit,
    mode: ReaderMode,
    direction: ReadingDirection,
    /** 已按阅读方向处理过的点击区域映射：左/中/右分别绑定动作。 */
    tapZones: ReaderTapZones,
    overlayTopAdjustmentPx: Int,
    /** 阅读页底色；图片留白与加载占位都铺这个颜色。 */
    backgroundColor: Color,
    autoTurn: Boolean,
    autoTurnIntervalMs: Int,
    /** 自动翻页停止；参数为提示文案，null 表示静默（熄屏/退出）。 */
    onAutoStop: (String?) -> Unit,
    onPageSettled: (Int) -> Unit,
    /** 当前可见页（0 基），用于抓取调度器的优先级与抢占。 */
    onReadingFocus: (Int) -> Unit,
    onCommitNext: (Int) -> Unit,
    onRetryNext: () -> Unit,
    prevTitle: String,
    prevImages: List<String>,
    prevStatus: NextChapterStatus,
    prevError: String?,
    onCommitPrev: (Int) -> Unit,
    onRetryPrev: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenChapters: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val isWebtoon = mode == ReaderMode.WEBTOON
    val isDouble = mode == ReaderMode.DOUBLE
    val knownTotal = effectivePageTotal(complete, images.size, knownPageCount)
    // 已知总页数时从首帧就按总页数铺满：后续图片到达只替换同索引占位，不插入条目。
    // 这样 Pager 的页索引不会随加载变化（旧实现把「加载更多」放在章尾，条目增长时会把位置带到章尾）。
    val pageSlots = if (complete || knownTotal <= 0) images.size else maxOf(images.size, knownTotal)
    val baseSpreads = (pageSlots + 1) / 2
    // 章首/章尾衔接位：首章之外开头多一个「上一章」，末尾多一个「下一章/结尾」。
    // 只在整话解析完成后出现章尾衔接，未完成时不再插入「加载整章」页。
    val boundaryVisible = complete && (hasNext || isLastChapter)
    val prevSlot = if (hasPrev) 1 else 0
    val endSlot = if (boundaryVisible) 1 else 0
    val loadingSlot = if (complete) 0 else 1
    val spreadCount = baseSpreads + prevSlot + endSlot
    val pagedCount = pageSlots + prevSlot + endSlot
    val nextReady = nextStatus == NextChapterStatus.READY && nextImages.isNotEmpty()
    val prevReady = prevStatus == NextChapterStatus.READY && prevImages.isNotEmpty()
    val webtoonPreview = if (complete && nextReady) nextImages.take(WEBTOON_NEXT_PREVIEW) else emptyList()
    val webtoonPrev = if (prevReady) prevImages.takeLast(WEBTOON_NEXT_PREVIEW) else emptyList()
    val webtoonStart = if (hasPrev && !prevReady) 1 else 0
    val webtoonFooter = if (complete && webtoonPreview.isEmpty() && boundaryVisible) 1 else 0
    val webtoonCount = webtoonStart + webtoonPrev.size + images.size + webtoonPreview.size +
        webtoonFooter + loadingSlot

    val pagerState = rememberPagerState(
        initialPage = (prevSlot + if (isDouble) initialPage / 2 else initialPage)
            .coerceIn(0, ((if (isDouble) spreadCount else pagedCount) - 1).coerceAtLeast(0)),
    ) { if (isDouble) spreadCount else pagedCount }
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = (webtoonStart + webtoonPrev.size + initialPage)
            .coerceIn(0, (webtoonCount - 1).coerceAtLeast(0)),
    )

    // 跨章接续时保持条漫滚动偏移，视觉上不跳
    LaunchedEffect(Unit) {
        if (isWebtoon && images.isNotEmpty()) {
            val chapterStart = webtoonStart + webtoonPrev.size
            if (jumpToEnd) {
                listState.scrollToItem((chapterStart + images.size - 1).coerceAtLeast(0))
            } else if (initialOffsetPx > 0) {
                listState.scrollToItem(chapterStart, initialOffsetPx)
            }
        }
    }

    // 落点是「该话最后一页」时（往回翻上一话）：完整解析后再校正到真正的末页。
    // 缓存命中时 ReaderPager 首帧就用末页做 initialPage，这里只兜底非缓存路径。
    var jumpedToChapterEnd by remember { mutableStateOf(false) }
    LaunchedEffect(complete, images.size, jumpToEnd) {
        if (!jumpToEnd || jumpedToChapterEnd) return@LaunchedEffect
        if (!complete || images.isEmpty()) return@LaunchedEffect
        jumpedToChapterEnd = true
        withFrameNanos { }
        if (isWebtoon) {
            listState.scrollToItem(
                (webtoonStart + webtoonPrev.size + images.size - 1)
                    .coerceIn(0, (webtoonCount - 1).coerceAtLeast(0)),
            )
        } else if (pagerState.pageCount > 0) {
            val target = if (isDouble) prevSlot + (baseSpreads - 1) else prevSlot + pageSlots - 1
            pagerState.scrollToPage(target.coerceIn(0, pagerState.pageCount - 1))
        }
    }
    val app = rememberApp()
    val imageLoader = app.container.imageLoader
    val volumeKeyPaging by app.container.preferences.volumeKeyPaging.collectAsStateWithLifecycle()
    // DisposableEffect 的闭包不会随重组更新；用 UpdatedState 让音量键/点击区拿到最新状态。
    val nextStatusNow by rememberUpdatedState(nextStatus)
    val autoTurnNow by rememberUpdatedState(autoTurn)
    val onAutoStopNow by rememberUpdatedState(onAutoStop)

    /**
     * 前进/后退一步，点击左右区域与音量键共用同一套翻页逻辑：
     * 分页模式翻一页（双页模式翻一跨页），条漫模式滚一屏；
     * 章末衔接页加载失败时继续前进等同「重试下一话」。
     */
    fun stepPage(forward: Boolean) {
        if (isWebtoon) {
            scope.launch {
                val viewport = listState.layoutInfo.viewportSize.height.takeIf { it > 0 } ?: 1
                val delta = viewport * 0.85f
                listState.animateScrollBy(
                    value = if (forward) delta else -delta,
                    animationSpec = tween(WEBTOON_STEP_ANIMATION_MS, easing = FastOutSlowInEasing),
                )
            }
            return
        }
        scope.launch {
            val last = (pagerState.pageCount - 1).coerceAtLeast(0)
            // 章末衔接页加载失败时，继续前进等同「重试下一话」，避免用户以为翻页失效。
            if (forward && pagerState.currentPage >= last &&
                nextStatusNow == NextChapterStatus.FAILED
            ) {
                Perf.mark(
                    "reader.step.retry",
                    "next=failed page=${pagerState.currentPage}",
                )
                onRetryNext()
                return@launch
            }
            // 连按时 currentPage 还在上一段动画途中，只按 currentPage 计算会把多次操作
            // 合并成一次；以 targetPage 为基准排队，保证每次点击都前进/后退一页。
            val base = if (forward) {
                maxOf(pagerState.currentPage, pagerState.targetPage)
            } else {
                minOf(pagerState.currentPage, pagerState.targetPage)
            }
            val target = (base + if (forward) 1 else -1).coerceIn(0, last)
            if (target != pagerState.currentPage) {
                Perf.mark(
                    "reader.step",
                    "dir=${if (forward) "next" else "prev"} " +
                        "cur=${pagerState.currentPage} target=$target last=$last",
                )
                pagerState.animateScrollToPage(
                    page = target,
                    animationSpec = tween(PAGER_STEP_ANIMATION_MS, easing = FastOutSlowInEasing),
                )
            }
        }
    }

    /**
     * 默认九宫格按屏幕横、竖各三等分；旧版三列自定义仍让左/中/右映射作用于所有行。
     * 映射在 ReaderScreen 层已按阅读方向处理（未自定义时 RTL 左右镜像），这里只按物理区域取动作。
     * 条漫模式下「上一页/下一页」等价于上下滚一屏。
     */
    fun handleTap(x: Float, y: Float, widthPx: Float, heightPx: Float) {
        if (widthPx <= 0f || heightPx <= 0f) return
        // 点击屏幕即暂停自动翻页；随后仍执行本次点击原本的动作
        if (autoTurnNow) onAutoStopNow("自动翻页已暂停（点击屏幕）")
        val action = tapZones.tapAt(x, y, widthPx, heightPx)
        Perf.mark(
            "reader.tap",
            "action=$action x=${x.toInt()} y=${y.toInt()} w=${widthPx.toInt()} h=${heightPx.toInt()}",
        )
        when (action) {
            ReaderTapAction.PREV -> stepPage(forward = false)
            ReaderTapAction.NEXT -> stepPage(forward = true)
            ReaderTapAction.TOGGLE_CHROME -> onToggleChrome()
            ReaderTapAction.NONE -> Unit
        }
    }

    /** 长按动作逐格配置；旧默认仅正中格显示菜单。 */
    fun handleLongPress(x: Float, y: Float, widthPx: Float, heightPx: Float) {
        val action = tapZones.longPressAt(x, y, widthPx, heightPx)
        Perf.mark("reader.longpress", "action=$action x=${x.toInt()} y=${y.toInt()}")
        if (action == ReaderLongPressAction.SHOW_MENU) onOpenSettings()
    }

    // 音量下 = 下一页，音量上 = 上一页；只在阅读器可见且开关开启时接管，退出后恢复系统音量。
    DisposableEffect(volumeKeyPaging, isWebtoon, scope, listState, pagerState) {
        if (!volumeKeyPaging) {
            VolumeKeyPaging.handler = null
        } else {
            VolumeKeyPaging.handler = { keyCode ->
                if (autoTurnNow) onAutoStopNow("自动翻页已暂停（音量键）")
                stepPage(forward = keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)
                true
            }
        }
        onDispose { VolumeKeyPaging.handler = null }
    }
    var lastPreloadReport by remember { mutableStateOf(-1) }
    /** 当前停留页：用于量「翻到这一页 → 出图」的真实等待（logcat: reader.page.ready）。 */
    var displayPage by remember { mutableIntStateOf(initialPage) }

    /** 落页时记录「前方还需要但尚未解码」的页数，作为预取领先量的证据（logcat: reader.preload.ready）。 */
    fun reportPreload(page: Int) {
        if (page == lastPreloadReport) return
        lastPreloadReport = page
        if (images.isEmpty()) return
        var ahead = 0
        var decoded = 0
        for (i in page + 1..minOf(page + PRELOAD_AHEAD, images.lastIndex)) {
            ahead++
            if (imageLoader.cached(images[i]) != null) decoded++
        }
        Perf.mark("reader.preload.ready", "page=${page + 1} ahead=$ahead decoded=$decoded")
    }

    LaunchedEffect(
        mode, images.size, nextStatus, webtoonPreview.size,
        prevStatus, webtoonPrev.size, hasPrev, complete,
    ) {
        if (images.isEmpty()) return@LaunchedEffect
        var committed = false
        if (isWebtoon) {
            val chapterStart = webtoonStart + webtoonPrev.size
            val chapterEnd = chapterStart + images.size
            snapshotFlow { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
                .collect { (index, offset) ->
                    val inPrev = hasPrev && index < chapterStart
                    val inNextPreview = nextReady && webtoonPreview.isNotEmpty() &&
                        index >= chapterEnd && index < chapterEnd + webtoonPreview.size
                    if (index >= chapterStart) {
                        val focusMax = maxOf(images.size - 1, knownPageCount - 1).coerceAtLeast(0)
                        onReadingFocus((index - chapterStart).coerceIn(0, focusMax))
                    }
                    // 只有用户真正在滑动时才衔接上一章：上一章预览插入会让索引整体位移，
                    // 此时若无条件提交，就会「刚进章首又被弹回上一章」来回抖
                    if (inPrev && prevReady && !committed && listState.isScrollInProgress) {
                        committed = true
                        onCommitPrev(offset)
                    } else if (inNextPreview && !committed) {
                        // 下一话就绪时用户可能已经停在衔接位（动画已结束，isScrollInProgress=false）：
                        // 停在衔接位本身就说明用户已翻过本章末页，不能因为「当前没在滚」丢掉接续。
                        committed = true
                        onCommitNext(offset)
                    } else if (index >= chapterStart &&
                        (index < chapterStart + images.size || complete)
                    ) {
                        val pageIndex = (index - chapterStart).coerceIn(0, (images.size - 1).coerceAtLeast(0))
                        onReadingFocus(pageIndex)
                        // 到达章尾衔接位时也把进度记到末页，确保 nearEnd 触发下一章预取
                        onPageSettled(pageIndex)
                        displayPage = pageIndex
                        reportPreload(pageIndex)
                    }
                }
        } else {
            snapshotFlow { pagerState.currentPage to pagerState.isScrollInProgress }
                .collect { (page, scrolling) ->
                    val endBoundary = prevSlot + if (isDouble) baseSpreads else pageSlots
                    val index = page - prevSlot
                    if (index >= 0) {
                        // 快速连翻时可能已跳到尚未加载的页；焦点仍按用户意图上报，供调度器抢占
                        val focusMax = maxOf(pageSlots - 1, knownPageCount - 1).coerceAtLeast(0)
                        onReadingFocus(((if (isDouble) index * 2 else index)).coerceIn(0, focusMax))
                    }
                    if (hasPrev && page < prevSlot && prevReady && !committed) {
                        committed = true
                        Perf.mark("reader.settle.prev", "page=$page")
                        onCommitPrev(0)
                    } else if (complete && nextReady && page >= endBoundary && !committed) {
                        // 下一话可能在用户停在衔接页之后才就绪；此时 isScrollInProgress 已是 false，
                        // 旧实现会因此永远不提交，表现为「停在章末不动、再按也没反应」。
                        committed = true
                        Perf.mark(
                            "reader.settle.next",
                            "page=$page end=$endBoundary n=${images.size} scrolling=$scrolling",
                        )
                        onCommitNext(0)
                    } else if (index in 0 until pageSlots) {
                        // 页码只跟用户实际停留的页走：到达未加载的占位页也记这个页码，加载完成不会挪动位置
                        val settled = (if (isDouble) index * 2 else index)
                            .coerceIn(0, (pageSlots - 1).coerceAtLeast(0))
                        onPageSettled(settled)
                        if (!scrolling) displayPage = settled
                        reportPreload(settled)
                    }
                }
        }
    }

    // 「翻到这一页 → 图真的出画面」耗时：命中内存缓存记为 0，否则一直等到解码完成。
    // 这是验收「连翻每页等待」的直接证据；顺带记录该时刻前方还有几页没解码。
    LaunchedEffect(displayPage, images.size) {
        val idx = displayPage
        val url = images.getOrNull(idx) ?: return@LaunchedEffect
        val started = Perf.now()
        val hit = imageLoader.cached(url) != null
        var waited = 0L
        if (!hit) {
            while (Perf.now() - started < 15_000) {
                if (imageLoader.cached(url) != null) break
                delay(50)
            }
            waited = Perf.now() - started
        }
        var missingAhead = 0
        for (i in idx + 1..minOf(idx + PRELOAD_AHEAD, images.lastIndex)) {
            if (imageLoader.cached(images[i]) == null) missingAhead++
        }
        Perf.mark(
            "reader.page.ready",
            "page=${idx + 1} wait=${waited}ms fromCache=${if (hit) 1 else 0} missingAhead=$missingAhead",
        )
    }

    // 渐进加载：目标页（上次读到的页）在列表里出现后跳过去，只跳一次
    var jumpedToTarget by remember(initialPage) { mutableStateOf(initialPage <= 0) }
    LaunchedEffect(images.size) {
        if (!jumpedToTarget && images.isNotEmpty() && images.size > initialPage) {
            if (isWebtoon) {
                val chapterStart = webtoonStart + webtoonPrev.size
                listState.scrollToItem((chapterStart + initialPage).coerceIn(0, (listState.layoutInfo.totalItemsCount - 1).coerceAtLeast(0)))
            } else if (pagerState.pageCount > 0) {
                val target = (prevSlot + (if (isDouble) initialPage / 2 else initialPage))
                    .coerceIn(0, pagerState.pageCount - 1)
                pagerState.scrollToPage(target)
            }
            jumpedToTarget = true
        }
    }

    // 预加载：当前页 + 前方 PRELOAD_AHEAD 页 + 后方 PRELOAD_BEHIND 页，后台下载并解码进内存 LRU。
    // warm 不随翻页取消，快速连翻时不会被 collectLatest 反复打断；翻到该页时直接命中缓存，不转圈。
    LaunchedEffect(mode, images.size, images.lastOrNull()) {
        if (images.isEmpty()) return@LaunchedEffect
        val pages = if (isWebtoon) {
            snapshotFlow { listState.firstVisibleItemIndex }
        } else {
            snapshotFlow { pagerState.currentPage }
        }
        pages.collectLatest { raw ->
            val chapterStart = webtoonStart + webtoonPrev.size
            val current = when {
                isWebtoon -> raw - chapterStart
                isDouble -> (raw - prevSlot) * 2
                else -> raw - prevSlot
            }
            if (current < 0 || current > images.lastIndex) return@collectLatest
            val aheadEnd = minOf(current + PRELOAD_AHEAD, images.lastIndex)
            for (i in current..aheadEnd) imageLoader.warm(images[i], sourceId)
            for (i in maxOf(0, current - PRELOAD_BEHIND) until current) {
                imageLoader.warm(images[i], sourceId)
            }
            Perf.mark(
                "reader.preload.warm",
                "page=${current + 1} ahead=${aheadEnd - current} total=${images.size}",
            )
        }
    }

    val layoutDir = if (direction == ReadingDirection.RTL) LayoutDirection.Rtl else LayoutDirection.Ltr
    val chapterStartIndex = webtoonStart + webtoonPrev.size
    // 页码 / 进度条 / 已加载计数共用同一个总页数；完全未知时为 0，显示「…」而不是占位数字
    val totalPages = effectivePageTotal(complete, images.size, knownPageCount)
    val totalText = if (totalPages > 0) totalPages.toString() else "…"
    // 只在总页数未知时兜底；已知总页数时页码严格按用户停留的页算，不随已加载数量回缩
    val lastLoadedPage = images.size.coerceAtLeast(1)
    val pageUpper = if (totalPages > 0) totalPages else lastLoadedPage
    // 进度条按「页」计：value = 当前页码，范围 0..总页数 ⇒ 填充比例恒等于 页码/总页数
    // 总页数只随站点声明或完整解析确定，不随图片陆续到达而伸缩
    val currentPageNo = when {
        isWebtoon -> listState.firstVisibleItemIndex - chapterStartIndex + 1
        isDouble -> (pagerState.currentPage - prevSlot) * 2 + 1
        else -> pagerState.currentPage - prevSlot + 1
    }.coerceIn(1, pageUpper)
    val sliderValue = currentPageNo.toFloat()
    val pageLabel = when {
        isWebtoon -> "$currentPageNo / $totalText"
        isDouble -> {
            val end = (currentPageNo + 1).coerceAtMost(pageUpper)
            if (end <= currentPageNo) "$currentPageNo / $totalText" else "$currentPageNo-$end / $totalText"
        }
        else -> "$currentPageNo / $totalText"
    }

    // 沉浸阅读时页面边缘的必要信息；工具栏显示时这些信息合并到标题栏，不重复堆叠。
    val clockText = rememberClockText()
    val batteryPercent = rememberBatteryPercent()
    // 自动翻页停在章末等下一话时给出轻提示，避免看起来像卡住
    val autoEndBoundary = if (isWebtoon) {
        chapterStartIndex + images.size - 1
    } else {
        prevSlot + (if (isDouble) baseSpreads else pageSlots) - 1
    }
    val autoAtEnd = if (isWebtoon) {
        listState.firstVisibleItemIndex >= autoEndBoundary
    } else {
        pagerState.currentPage >= autoEndBoundary
    }
    val autoWaitingNext = autoTurn && autoAtEnd && hasNext && !nextReady
    val metaText = buildString {
        if (totalChapters > 0 && chapterIndex >= 0) {
            append("第 ${chapterIndex + 1} / $totalChapters 话 · ")
        }
        append(clockText)
        append(" · ")
        append(batteryPercent)
        append("%")
        when {
            autoWaitingNext -> append(" · 下一话加载中")
            autoTurn -> {
                append(" · 自动 ")
                append("%.1f".format(autoTurnIntervalMs / 1000f))
                append("s")
            }
        }
    }

    /** 章末等待下一话的拍数：超过约 10 秒仍未就绪就强制重启一次预取，避免遗留 LOADING 永久卡住。 */
    var autoEndWaitTicks by remember { mutableIntStateOf(0) }

    /**
     * 自动翻页：一次前进一页（双页模式一跨页、条漫一屏）。
     * - 目标页未解码时先 warm 并最多等 3 秒，避免和预加载抢资源时翻到空白页/卡页；
     * - 章末：下一话就绪后无缝接续，未就绪则本拍不翻、下个间隔再试，不会把占位页当正文。
     */
    suspend fun autoAdvanceOnce(): Boolean {
        if (isWebtoon) {
            val lastContentIndex = chapterStartIndex + images.size - 1
            if (listState.firstVisibleItemIndex >= lastContentIndex) {
                if (!hasNext) {
                    onAutoStopNow("自动翻页结束：已经是最后一话")
                    return false
                }
                if (nextReady) {
                    onCommitNext(listState.firstVisibleItemScrollOffset)
                    return true
                }
                if (nextStatus == NextChapterStatus.FAILED) {
                    onAutoStopNow("自动翻页已暂停：下一话加载失败")
                    return false
                }
                autoEndWaitTicks++
                if (autoEndWaitTicks == 4) onRetryNext()
                return true
            }
            val viewport = listState.layoutInfo.viewportSize.height.takeIf { it > 0 } ?: 1
            listState.animateScrollBy(
                value = viewport * 0.85f,
                animationSpec = tween(WEBTOON_STEP_ANIMATION_MS, easing = FastOutSlowInEasing),
            )
            return true
        }
        val last = (pagerState.pageCount - 1).coerceAtLeast(0)
        val contentEnd = prevSlot + (if (isDouble) baseSpreads else pageSlots) - 1
        val current = pagerState.currentPage
        if (current >= contentEnd) {
            if (!hasNext) {
                onAutoStopNow("自动翻页结束：已经是最后一话")
                return false
            }
            if (nextReady) onCommitNext(0)
            if (!nextReady && nextStatus == NextChapterStatus.FAILED) {
                onAutoStopNow("自动翻页已暂停：下一话加载失败")
                return false
            }
            autoEndWaitTicks++
            if (autoEndWaitTicks == 4) onRetryNext()
            return true
        }
        val nextIndex = if (isDouble) (current - prevSlot + 1) * 2 else current - prevSlot + 1
        val targetUrl = images.getOrNull(nextIndex)
        if (targetUrl != null && imageLoader.cached(targetUrl) == null) {
            imageLoader.warm(targetUrl, sourceId)
            var waited = 0
            while (waited < 3_000 && imageLoader.cached(targetUrl) == null) {
                delay(100)
                waited += 100
            }
        }
        val target = (current + 1).coerceAtMost(last)
        if (target > current) {
            Perf.mark("reader.auto.turn", "from=${current + 1} to=${target + 1}")
            pagerState.animateScrollToPage(
                page = target,
                animationSpec = tween(PAGER_STEP_ANIMATION_MS, easing = FastOutSlowInEasing),
            )
        }
        return true
    }

    val autoAdvanceNow by rememberUpdatedState<(suspend () -> Boolean)>({ autoAdvanceOnce() })

    LaunchedEffect(autoTurn, autoTurnIntervalMs) {
        if (!autoTurn) return@LaunchedEffect
        Log.i(Perf.TAG, "[reader.auto] start interval=${autoTurnIntervalMs}ms")
        while (true) {
            delay(autoTurnIntervalMs.toLong())
            // 熄屏时组合可能不再刷新，不能只依赖 autoTurn 重组取消定时器：
            // 每一拍都再读一次持久化开关，熄屏/暂停后不会再多翻一页。
            if (!autoTurnNow || !app.container.preferences.autoTurnEnabled.value) break
            if (!autoAdvanceNow()) break
        }
        Log.i(Perf.TAG, "[reader.auto] stop")
    }

    Box(modifier = Modifier.fillMaxSize()) {
        when {
            isWebtoon -> LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(tapZones, isWebtoon) {
                        val widthPx = size.width.toFloat()
                        val heightPx = size.height.toFloat()
                        detectTapGestures(
                            onTap = { offset ->
                                handleTap(offset.x, offset.y, widthPx, heightPx)
                            },
                            onLongPress = { offset ->
                                handleLongPress(offset.x, offset.y, widthPx, heightPx)
                            },
                        )
                    },
            ) {
                items(webtoonCount, key = { index ->
                    when {
                        index < webtoonStart -> "prev-boundary"
                        index < webtoonStart + webtoonPrev.size ->
                            "prev-${webtoonPrev[index - webtoonStart]}"
                        index < chapterStartIndex + images.size ->
                            // key 用章内相对序号：上一章预览插入/移除时 LazyColumn 仍能锚定当前页，避免来回跳
                            "cur-${index - chapterStartIndex}-${images[index - chapterStartIndex]}"
                        index < chapterStartIndex + images.size + webtoonPreview.size ->
                            "next-${webtoonPreview[index - chapterStartIndex - images.size]}"
                        // 加载占位与真正的章尾用不同 key：页数到达时 List 不会把占位当成章尾锚定
                        else -> if (!complete) "loading-more" else "footer"
                    }
                }) { index ->
                    when {
                        index < webtoonStart -> Box(Modifier.fillMaxWidth().fillParentMaxHeight(0.75f)) {
                            ChapterBoundary(
                                hasNext = false,
                                isLastChapter = false,
                                status = prevStatus,
                                error = prevError,
                                nextTitle = prevTitle,
                                onRetry = onRetryPrev,
                                previous = true,
                                backgroundColor = backgroundColor,
                            )
                        }
                        index < webtoonStart + webtoonPrev.size -> WebtoonImage(
                            url = webtoonPrev[index - webtoonStart],
                            sourceId = sourceId,
                            backgroundColor = backgroundColor,
                        )
                        index < chapterStartIndex + images.size -> WebtoonImage(
                            url = images[index - chapterStartIndex],
                            sourceId = sourceId,
                            backgroundColor = backgroundColor,
                        )
                        index < chapterStartIndex + images.size + webtoonPreview.size -> WebtoonImage(
                            url = webtoonPreview[index - chapterStartIndex - images.size],
                            sourceId = sourceId,
                            backgroundColor = backgroundColor,
                        )
                        else -> Box(Modifier.fillMaxWidth().fillParentMaxHeight(0.75f)) {
                            if (!complete) {
                                LoadingMorePage(
                                    slow = slow,
                                    loaded = images.size,
                                    total = totalPages,
                                    failedPages = failedPages,
                                    retrying = retryingMissing,
                                    onRetryMissing = onRetryMissing,
                                    onRetry = onRetryLoad,
                                    backgroundColor = backgroundColor,
                                )
                            } else {
                                ChapterBoundary(
                                    hasNext = hasNext,
                                    isLastChapter = isLastChapter,
                                    status = nextStatus,
                                    error = nextError,
                                    nextTitle = nextTitle,
                                    onRetry = onRetryNext,
                                    backgroundColor = backgroundColor,
                                )
                            }
                        }
                    }
                }
            }

            isDouble -> CompositionLocalProvider(LocalLayoutDirection provides layoutDir) {
                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(tapZones, isWebtoon) {
                            val widthPx = size.width.toFloat()
                            val heightPx = size.height.toFloat()
                            detectTapGestures(
                                onTap = { offset ->
                                    handleTap(offset.x, offset.y, widthPx, heightPx)
                                },
                                onLongPress = { offset ->
                                    handleLongPress(offset.x, offset.y, widthPx, heightPx)
                                },
                            )
                        },
                    key = { spread ->
                        when {
                            spread < prevSlot -> "prev-spread"
                            // 索引键不随图片到达而变化：占位 → 图片只换内容，Pager 位置不动
                            spread < prevSlot + baseSpreads -> "spread-$spread"
                            else -> "next-spread"
                        }
                    },
                ) { spread ->
                    if (hasPrev && spread < prevSlot) {
                        Row(modifier = Modifier.fillMaxSize().background(backgroundColor)) {
                            if (prevReady) {
                                val tail = prevImages.takeLast(2)
                                PageImage(
                                    url = tail[0],
                                    sourceId = sourceId,
                                    modifier = Modifier.weight(1f).fillMaxHeight(),
                                )
                                if (tail.size > 1) {
                                    PageImage(
                                        url = tail[1],
                                        sourceId = sourceId,
                                        modifier = Modifier.weight(1f).fillMaxHeight(),
                                    )
                                } else {
                                    Spacer(Modifier.weight(1f).fillMaxHeight())
                                }
                            } else {
                                ChapterBoundary(
                                    hasNext = false,
                                    isLastChapter = false,
                                    status = prevStatus,
                                    error = prevError,
                                    nextTitle = prevTitle,
                                    onRetry = onRetryPrev,
                                    previous = true,
                                    modifier = Modifier.weight(1f).fillMaxHeight(),
                                    backgroundColor = backgroundColor,
                                )
                            }
                        }
                    } else if (spread >= prevSlot + baseSpreads) {
                        // 章尾衔接页（只在整话解析完成后出现）：把下一章 1、2 页放进同一跨页，接续后配对不重复
                        Row(modifier = Modifier.fillMaxSize().background(backgroundColor)) {
                            if (nextReady) {
                                PageImage(
                                    url = nextImages[0],
                                    sourceId = sourceId,
                                    modifier = Modifier.weight(1f).fillMaxHeight(),
                                )
                                if (nextImages.size > 1) {
                                    PageImage(
                                        url = nextImages[1],
                                        sourceId = sourceId,
                                        modifier = Modifier.weight(1f).fillMaxHeight(),
                                    )
                                } else {
                                    Spacer(Modifier.weight(1f).fillMaxHeight())
                                }
                            } else {
                                ChapterBoundary(
                                    hasNext = hasNext,
                                    isLastChapter = isLastChapter,
                                    status = nextStatus,
                                    error = nextError,
                                    nextTitle = nextTitle,
                                    onRetry = onRetryNext,
                                    modifier = Modifier.weight(1f).fillMaxHeight(),
                                    backgroundColor = backgroundColor,
                                )
                            }
                        }
                    } else {
                        Row(modifier = Modifier.fillMaxSize()) {
                            val first = (spread - prevSlot) * 2
                            if (first < images.size) {
                                PageImage(
                                    url = images[first],
                                    sourceId = sourceId,
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                        .background(backgroundColor),
                                )
                            } else {
                                PagePlaceholder(first, backgroundColor, Modifier.weight(1f).fillMaxHeight())
                            }
                            val second = first + 1
                            when {
                                second < images.size -> PageImage(
                                    url = images[second],
                                    sourceId = sourceId,
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                        .background(backgroundColor),
                                )
                                second < pageSlots -> PagePlaceholder(second, backgroundColor, Modifier.weight(1f).fillMaxHeight())
                                else -> Spacer(Modifier.weight(1f).fillMaxHeight())
                            }
                        }
                    }
                }
            }

            else -> CompositionLocalProvider(LocalLayoutDirection provides layoutDir) {
                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(tapZones, isWebtoon) {
                            val widthPx = size.width.toFloat()
                            val heightPx = size.height.toFloat()
                            detectTapGestures(
                                onTap = { offset ->
                                    handleTap(offset.x, offset.y, widthPx, heightPx)
                                },
                                onLongPress = { offset ->
                                    handleLongPress(offset.x, offset.y, widthPx, heightPx)
                                },
                            )
                        },
                    key = { index ->
                        when {
                            index < prevSlot -> "prev-page"
                            // 索引键不随图片到达而变化：占位 → 图片只换内容，Pager 位置不动
                            index < prevSlot + pageSlots -> "page-$index"
                            else -> "next-page"
                        }
                    },
                ) { page ->
                    if (hasPrev && page < prevSlot) {
                        if (prevReady) {
                            // 章首衔接页 = 上一章最后一页，接续后画面一致
                            PageImage(
                                url = prevImages.last(),
                                sourceId = sourceId,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(backgroundColor),
                            )
                        } else {
                            ChapterBoundary(
                                hasNext = false,
                                isLastChapter = false,
                                status = prevStatus,
                                error = prevError,
                                nextTitle = prevTitle,
                                onRetry = onRetryPrev,
                                previous = true,
                                backgroundColor = backgroundColor,
                            )
                        }
                    } else if (page < prevSlot + pageSlots) {
                        val idx = page - prevSlot
                        if (idx < images.size) {
                            PageImage(
                                url = images[idx],
                                sourceId = sourceId,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(backgroundColor),
                            )
                        } else {
                            // 页码已确定但图片还没到：占位页保持页索引稳定，加载完成原地换成图片
                            PagePlaceholder(idx, backgroundColor)
                        }
                    } else if (nextReady) {
                        // 末页之后的衔接页 = 下一章第 1 页，接续后画面完全一致
                        PageImage(
                            url = nextImages[0],
                            sourceId = sourceId,
                            modifier = Modifier
                                .fillMaxSize()
                                .background(backgroundColor),
                        )
                    } else {
                        ChapterBoundary(
                            hasNext = hasNext,
                            isLastChapter = isLastChapter,
                            status = nextStatus,
                            error = nextError,
                            nextTitle = nextTitle,
                            onRetry = onRetryNext,
                            backgroundColor = backgroundColor,
                        )
                    }
                }
            }
        }

        // 底部进度：滑动时几乎隐去，静止后回到可见；拖动进度条本身时不淡出
        var seeking by remember { mutableStateOf(false) }
        val scrollingNow = if (isWebtoon) listState.isScrollInProgress else pagerState.isScrollInProgress
        val bottomAlpha by animateFloatAsState(
            targetValue = if (scrollingNow && !seeking) 0.08f else 1f,
            animationSpec = tween(if (scrollingNow) 160 else 280),
            label = "readerBottomAlpha",
        )

        AnimatedVisibility(
            visible = chrome,
            enter = fadeIn(tween(160)),
            exit = fadeOut(tween(140)),
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Black.copy(alpha = 0.78f), Color.Transparent),
                            ),
                        )
                        .statusBarsPadding()
                        .padding(horizontal = 4.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Rounded.ArrowBack, contentDescription = "返回", tint = Color.White)
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            title.ifBlank { "阅读" },
                            color = Color.White,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        // 章节名/页码/时间/电量/自动翻页状态合并在一行，避免与全屏浮层重复
                        Text(
                            metaText,
                            color = Color.White.copy(alpha = 0.66f),
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Rounded.Tune, contentDescription = "阅读设置", tint = Color.White)
                    }
                    Text(
                        pageLabel,
                        color = Color.White.copy(alpha = 0.9f),
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.padding(end = 12.dp),
                    )
                }

                Spacer(Modifier.weight(1f))

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .alpha(bottomAlpha)
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Transparent, Color.Black.copy(alpha = 0.55f)),
                            ),
                        )
                        .navigationBarsPadding()
                        .padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 2.dp),
                ) {
                    if (totalPages > 1) {
                        ThinSeekBar(
                            value = sliderValue,
                            total = totalPages,
                            onSeekingChange = { seeking = it },
                            onSeek = { target ->
                                // 条漫拖动落在已加载页内；分页模式可跳到占位页，由预加载补上图片
                                val upper = if (isWebtoon) minOf(totalPages, lastLoadedPage) else pageUpper
                                val page = target.coerceIn(1, upper)
                                if (isWebtoon) {
                                    scope.launch {
                                        listState.scrollToItem(
                                            (chapterStartIndex + page - 1)
                                                .coerceIn(0, (webtoonCount - 1).coerceAtLeast(0)),
                                        )
                                    }
                                } else if (isDouble) {
                                    val spread = (prevSlot + (page - 1) / 2)
                                        .coerceIn(0, (spreadCount - 1).coerceAtLeast(0))
                                    scope.launch { pagerState.scrollToPage(spread) }
                                } else {
                                    val slot = (prevSlot + page - 1)
                                        .coerceIn(0, (pagedCount - 1).coerceAtLeast(0))
                                    scope.launch { pagerState.scrollToPage(slot) }
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(onClick = onPrev, enabled = hasPrev) {
                            Icon(
                                Icons.Rounded.ChevronLeft,
                                contentDescription = null,
                                tint = Color.White.copy(alpha = if (hasPrev) 0.72f else 0.24f),
                            )
                            Text(
                                "上一话",
                                color = Color.White.copy(alpha = if (hasPrev) 0.72f else 0.24f),
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                        TextButton(onClick = onOpenChapters) {
                            Icon(
                                Icons.Rounded.MenuBook,
                                contentDescription = null,
                                tint = Color.White.copy(alpha = 0.72f),
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                "章节",
                                color = Color.White.copy(alpha = 0.8f),
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                        TextButton(onClick = onNext, enabled = hasNext) {
                            Text(
                                "下一话",
                                color = Color.White.copy(alpha = if (hasNext) 0.72f else 0.24f),
                                style = MaterialTheme.typography.labelMedium,
                            )
                            Icon(
                                Icons.Rounded.ChevronRight,
                                contentDescription = null,
                                tint = Color.White.copy(alpha = if (hasNext) 0.72f else 0.24f),
                            )
                        }
                    }
                }
            }
        }

        // 沉浸阅读（工具栏隐藏）时只在页面上缘保留一行低干扰信息；工具栏显示时同样的信息合并到标题栏。
        if (!chrome) {
            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Black.copy(alpha = 0.36f), Color.Transparent),
                        ),
                    )
                    .padding(
                        top = with(LocalDensity.current) { overlayTopAdjustmentPx.toDp() } + 4.dp,
                    )
                    .padding(start = 14.dp, end = 14.dp, bottom = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        title.ifBlank { "阅读" },
                        color = Color.White.copy(alpha = 0.62f),
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "$pageLabel · $clockText · $batteryPercent%",
                        color = Color.White.copy(alpha = 0.62f),
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                    )
                }
                if (autoTurn) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        if (autoWaitingNext) {
                            "自动翻页等待下一话加载… · 点按暂停"
                        } else {
                            "自动翻页 ${"%.1f".format(autoTurnIntervalMs / 1000f)}s 进行中 · 点按暂停"
                        },
                        color = Color.White.copy(alpha = 0.82f),
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier
                            .background(Color(0x99000000), RoundedCornerShape(50))
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }
        }
    }
}

/** 章尾衔接位：加载中 / 失败重试 / 已是最后一话。 */
@Composable
private fun ChapterBoundary(
    hasNext: Boolean,
    isLastChapter: Boolean,
    status: NextChapterStatus,
    error: String?,
    nextTitle: String,
    onRetry: () -> Unit,
    previous: Boolean = false,
    modifier: Modifier = Modifier.fillMaxSize(),
    backgroundColor: Color = Color.Black,
) {
    val label = if (previous) "上一话" else "下一话"
    Box(
        modifier = modifier.background(backgroundColor),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            when {
                !previous && !hasNext && isLastChapter -> {
                    Text("已经是最后一话了", color = Color.White, style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "可以返回目录选择其他章节",
                        color = Color.White.copy(alpha = 0.6f),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }

                status == NextChapterStatus.FAILED -> {
                    Text("${label}加载失败", color = Color.White, style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        error.orEmpty().ifBlank { "网络异常" },
                        color = Color.White.copy(alpha = 0.6f),
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(10.dp))
                    TextButton(onClick = onRetry) {
                        Text("重试", color = MaterialTheme.colorScheme.primary)
                    }
                }

                else -> {
                    CircularProgressIndicator(color = Color.White, strokeWidth = 2.5.dp)
                    Spacer(Modifier.height(12.dp))
                    Text(
                        if (nextTitle.isNotBlank()) "正在准备$label · $nextTitle" else "正在准备$label…",
                        color = Color.White.copy(alpha = 0.75f),
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 24.dp),
                    )
                }
            }
        }
    }
}

/** 已确定页码、图片尚未到达时的单页占位；只替换内容，不改变页索引。 */
@Composable
private fun PagePlaceholder(
    pageIndex: Int,
    backgroundColor: Color,
    modifier: Modifier = Modifier.fillMaxSize(),
) {
    Box(modifier.background(backgroundColor), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(
                color = Color.White.copy(alpha = 0.7f),
                strokeWidth = 2.dp,
                modifier = Modifier.size(24.dp),
            )
            Spacer(Modifier.height(10.dp))
            Text(
                "正在准备第 ${pageIndex + 1} 页…",
                color = Color.White.copy(alpha = 0.6f),
                style = MaterialTheme.typography.labelMedium,
            )
        }
    }
}

@Composable
private fun LoadingMorePage(
    slow: Boolean,
    loaded: Int,
    total: Int,
    failedPages: List<Int>,
    retrying: Boolean,
    onRetryMissing: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier.fillMaxSize(),
    backgroundColor: Color = Color.Black,
) {
    // 已知总页数时显示「已加载 n/总数」，而不是只有一个转圈
    val progressText = if (total > 0) "已加载 ${loaded.coerceAtMost(total)} / $total" else "已加载 $loaded 页"
    Box(modifier.background(backgroundColor), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            when {
                failedPages.isNotEmpty() -> {
                    Text("本章还差 ${failedPages.size} 页", color = Color.White, style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        progressText,
                        color = Color.White.copy(alpha = 0.75f),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        failedPagesLabel(failedPages, total),
                        color = Color.White.copy(alpha = 0.6f),
                        style = MaterialTheme.typography.labelSmall,
                    )
                    Spacer(Modifier.height(10.dp))
                    TextButton(onClick = onRetryMissing, enabled = !retrying) {
                        Text(
                            if (retrying) "正在重试缺失页…" else "重试缺失页",
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    TextButton(onClick = onRetry) {
                        Text("整章重新加载", color = Color.White.copy(alpha = 0.6f))
                    }
                }

                slow -> {
                    Text("本章剩余页加载较慢", color = Color.White, style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        progressText,
                        color = Color.White.copy(alpha = 0.75f),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "可以继续等待，或重试本章",
                        color = Color.White.copy(alpha = 0.6f),
                        style = MaterialTheme.typography.labelSmall,
                    )
                    Spacer(Modifier.height(10.dp))
                    TextButton(onClick = onRetry) {
                        Text("重试", color = MaterialTheme.colorScheme.primary)
                    }
                }

                else -> {
                    CircularProgressIndicator(color = Color.White, strokeWidth = 2.5.dp)
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "正在加载本章剩余页…",
                        color = Color.White.copy(alpha = 0.75f),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        progressText,
                        color = Color.White.copy(alpha = 0.6f),
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
        }
    }
}

@Composable
private fun rememberImageResult(url: String, sourceId: String): Pair<ImageResult?, () -> Unit> {
    val app = rememberApp()
    val loader = app.container.imageLoader
    var result by remember(url) {
        mutableStateOf<ImageResult?>(loader.cached(url)?.let { ImageResult.Success(it) })
    }
    var attempt by remember(url) { mutableIntStateOf(0) }
    LaunchedEffect(url, attempt) {
        if (result !is ImageResult.Success) {
            // 任何异常都落成可重试的失败态，避免协程被意外取消后页面永远转圈
            result = try {
                loader.loadResult(url, sourceId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                ImageResult.Failure(e.message ?: "图片加载异常")
            }
        }
    }
    return result to { attempt++ }
}

@Composable
private fun ImageFailure(reason: String, onRetry: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.padding(horizontal = 36.dp),
    ) {
        Text("图片加载失败", color = Color.White, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(6.dp))
        Text(
            reason,
            color = Color.White.copy(alpha = 0.6f),
            style = MaterialTheme.typography.labelSmall,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(10.dp))
        TextButton(onClick = onRetry) {
            Text("重试", color = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
private fun PageImage(
    url: String,
    sourceId: String,
    modifier: Modifier = Modifier.fillMaxSize(),
) {
    val (result, retry) = rememberImageResult(url, sourceId)
    LaunchedEffect(result) {
        if (result is ImageResult.Success && !firstReaderImageLogged) {
            firstReaderImageLogged = true
            Perf.since("reader.firstImage", readerOpenAt, url.take(70))
        }
    }
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        when (val current = result) {
            is ImageResult.Success -> Image(
                bitmap = current.bitmap.asImageBitmap(),
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Fit,
            )

            is ImageResult.Failure -> ImageFailure(reason = current.reason, onRetry = retry)

            null -> CircularProgressIndicator(
                color = Color.White.copy(alpha = 0.7f),
                strokeWidth = 2.dp,
                modifier = Modifier.size(24.dp),
            )
        }
    }
}

@Composable
private fun WebtoonImage(url: String, sourceId: String, backgroundColor: Color = Color.Black) {
    val (result, retry) = rememberImageResult(url, sourceId)
    val success = result as? ImageResult.Success
    val ratio = success?.bitmap?.let { bitmap ->
        if (bitmap.height > 0) (bitmap.width.toFloat() / bitmap.height.toFloat()).coerceIn(0.05f, 4f) else 0.62f
    } ?: 0.62f
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(ratio)
            .background(backgroundColor),
        contentAlignment = Alignment.Center,
    ) {
        when (val current = result) {
            is ImageResult.Success -> Image(
                bitmap = current.bitmap.asImageBitmap(),
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.FillWidth,
            )

            is ImageResult.Failure -> ImageFailure(reason = current.reason, onRetry = retry)

            null -> CircularProgressIndicator(
                color = Color.White.copy(alpha = 0.7f),
                strokeWidth = 2.dp,
                modifier = Modifier.size(24.dp),
            )
        }
    }
}

/** 当前时间（HH:mm），阅读期间每 15 秒刷新一次；只用于页边信息。 */
@Composable
private fun rememberClockText(): String {
    var text by remember { mutableStateOf(formatClock()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(15_000)
            text = formatClock()
        }
    }
    return text
}

private fun formatClock(): String =
    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())

/** 系统电量百分比；注册 ACTION_BATTERY_CHANGED（粘性广播），不申请任何权限。 */
@Composable
private fun rememberBatteryPercent(): Int {
    val context = LocalContext.current
    var percent by remember { mutableIntStateOf(readBatteryPercent(context)) }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(receiverContext: Context?, intent: Intent?) {
                val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
                val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
                if (level >= 0 && scale > 0) percent = (level * 100 / scale).coerceIn(0, 100)
            }
        }
        ContextCompat.registerReceiver(
            context,
            receiver,
            IntentFilter(Intent.ACTION_BATTERY_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }
    return percent
}

private fun readBatteryPercent(context: Context): Int = runCatching {
    val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
    val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
    if (level >= 0 && scale > 0) (level * 100 / scale).coerceIn(0, 100) else 0
}.getOrDefault(0)


/**
 * 章节选择弹层：搜索/按话数定位、当前章高亮、已读与下载状态。
 * 列表用 LazyColumn 只组合可见行，长章节列表也能流畅滚动。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChapterPickerSheet(
    chapters: List<Chapter>,
    currentChapterId: Long,
    downloads: Map<Long, DownloadState>,
    hasPrev: Boolean,
    hasNext: Boolean,
    onSelect: (Chapter) -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var query by remember { mutableStateOf("") }
    val filtered = remember(chapters, query) { filterChapters(chapters, query) }
    val currentIndex = remember(chapters, currentChapterId) {
        chapters.indexOfFirst { it.id == currentChapterId }
    }
    // 打开时直接落在当前章附近：长列表不必先手动寻找。
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = if (query.isBlank()) (currentIndex - 1).coerceAtLeast(0) else 0,
    )
    LaunchedEffect(query) {
        if (query.isNotBlank() && filtered.isNotEmpty()) listState.scrollToItem(0)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.86f)
                // 搜索时键盘会占掉下半屏，先让出 IME 高度，避免结果列表被盖住。
                .imePadding()
                .navigationBarsPadding()
                .padding(bottom = 8.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("章节", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                if (chapters.isNotEmpty()) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        if (currentIndex >= 0) "第 ${currentIndex + 1} / ${chapters.size} 话" else "共 ${chapters.size} 话",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.weight(1f))
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = "关闭")
                }
            }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                placeholder = { Text("搜索章节标题，或输入话数快速定位") },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                trailingIcon = if (query.isNotEmpty()) {
                    {
                        IconButton(onClick = { query = "" }) {
                            Icon(Icons.Rounded.Close, contentDescription = "清除")
                        }
                    }
                } else {
                    null
                },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
            )
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(
                    onClick = onPrev,
                    enabled = hasPrev,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Icon(Icons.Rounded.ChevronLeft, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text("上一话", style = MaterialTheme.typography.labelMedium)
                }
                Spacer(Modifier.weight(1f))
                Text(
                    "${filtered.size} 话",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.weight(1f))
                OutlinedButton(
                    onClick = onNext,
                    enabled = hasNext,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text("下一话", style = MaterialTheme.typography.labelMedium)
                    Icon(Icons.Rounded.ChevronRight, contentDescription = null, modifier = Modifier.size(18.dp))
                }
            }
            Spacer(Modifier.height(8.dp))
            HorizontalDivider()
            if (filtered.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        if (chapters.isEmpty()) "还没有章节" else "没有匹配的章节",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                ) {
                    items(filtered, key = { it.id }, contentType = { "chapter" }) { chapter ->
                        ChapterPickerRow(
                            chapter = chapter,
                            current = chapter.id == currentChapterId,
                            download = downloads[chapter.id],
                            onClick = { onSelect(chapter) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ChapterPickerRow(
    chapter: Chapter,
    current: Boolean,
    download: DownloadState?,
    onClick: () -> Unit,
) {
    val accent = MaterialTheme.colorScheme.primary
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (current) accent.copy(alpha = 0.12f) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(CircleShape)
                .background(if (current) accent.copy(alpha = 0.2f) else MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                WorkRepository.parseChapterNumber(chapter.title)?.let { n ->
                    if (n % 1.0 == 0.0) n.toInt().toString() else n.toString()
                } ?: "·",
                style = MaterialTheme.typography.labelSmall,
                color = if (current) accent else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                chapter.title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal,
                color = when {
                    current -> accent
                    chapter.read -> MaterialTheme.colorScheme.onSurfaceVariant
                    else -> MaterialTheme.colorScheme.onSurface
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(3.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (chapter.read) "已读" else "未读",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (chapter.read) {
                        accent.copy(alpha = 0.8f)
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
                if (!chapter.read && chapter.lastPage > 0) {
                    Text(
                        " · 读到第 ${chapter.lastPage + 1} 页",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                download?.let { d ->
                    val (label, color) = when (d.status) {
                        DownloadStatus.COMPLETED -> "已下载" to accent
                        DownloadStatus.DOWNLOADING -> (if (d.total > 0) {
                            "下载中 ${d.done}/${d.total}"
                        } else {
                            "下载中…"
                        }) to accent
                        DownloadStatus.QUEUED -> "排队中" to MaterialTheme.colorScheme.onSurfaceVariant
                        else -> "下载失败" to MaterialTheme.colorScheme.error
                    }
                    Text(
                        " · $label",
                        style = MaterialTheme.typography.labelSmall,
                        color = color,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
            }
        }
        if (chapter.read) {
            Spacer(Modifier.width(6.dp))
            Icon(
                Icons.Rounded.CheckCircle,
                contentDescription = "已读",
                modifier = Modifier.size(16.dp),
                tint = accent.copy(alpha = 0.7f),
            )
        }
        if (current) {
            Spacer(Modifier.width(8.dp))
            Text("当前", style = MaterialTheme.typography.labelMedium, color = accent)
        }
    }
}

/** 标题模糊匹配；纯数字/带小数的话数同时按 chapter.number 精确命中。 */
private fun filterChapters(chapters: List<Chapter>, raw: String): List<Chapter> {
    val query = raw.trim()
    if (query.isEmpty()) return chapters
    val lower = query.lowercase()
    val numeral = Regex("""\d+(\.\d+)?""").find(query)?.value?.toDoubleOrNull()
    return chapters.filter { chapter ->
        chapter.title.lowercase().contains(lower) || (numeral != null && chapter.number == numeral)
    }
}

/**
 * 细进度条：3dp 轨道、拖动时才出现的 3dp 圆点，静止时不画把手，尽量不抢画面。
 * 视觉很轻，但触摸高度保留 22dp，仍然好点、好拖。
 */
@Composable
private fun ThinSeekBar(
    value: Float,
    total: Int,
    onSeek: (Int) -> Unit,
    onSeekingChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    var widthPx by remember { mutableIntStateOf(1) }
    var dragValue by remember { mutableStateOf<Float?>(null) }
    val shown = dragValue ?: value

    fun emit(x: Float) {
        val fraction = (x / widthPx).coerceIn(0f, 1f)
        val target = (fraction * total).roundToInt().coerceIn(1, total)
        dragValue = target.toFloat()
        onSeek(target)
    }

    Box(
        modifier = modifier
            .height(22.dp)
            .onSizeChanged { widthPx = it.width.coerceAtLeast(1) }
            .pointerInput(total) {
                detectTapGestures { offset ->
                    emit(offset.x)
                    dragValue = null
                }
            }
            .pointerInput(total) {
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        onSeekingChange(true)
                        emit(offset.x)
                    },
                    onDragEnd = {
                        onSeekingChange(false)
                        dragValue = null
                    },
                    onDragCancel = {
                        onSeekingChange(false)
                        dragValue = null
                    },
                    onHorizontalDrag = { change, _ ->
                        emit(change.position.x)
                        change.consume()
                    },
                )
            },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val trackHeight = 3.dp.toPx()
            val centerY = size.height / 2f
            val corner = CornerRadius(trackHeight / 2f)
            drawRoundRect(
                color = Color.White.copy(alpha = 0.16f),
                topLeft = Offset(0f, centerY - trackHeight / 2f),
                size = Size(size.width, trackHeight),
                cornerRadius = corner,
            )
            val fraction = (shown / total).coerceIn(0f, 1f)
            drawRoundRect(
                color = Color.White.copy(alpha = 0.78f),
                topLeft = Offset(0f, centerY - trackHeight / 2f),
                size = Size(size.width * fraction, trackHeight),
                cornerRadius = corner,
            )
            // 只有拖动时才画出把手，平时是一条干净的细线
            if (dragValue != null) {
                drawCircle(
                    color = Color.White,
                    radius = 4.dp.toPx(),
                    center = Offset(size.width * fraction, centerY),
                )
            }
        }
    }
}
