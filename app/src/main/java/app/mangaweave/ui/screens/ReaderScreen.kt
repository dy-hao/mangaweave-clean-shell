package app.mangaweave.ui.screens

import android.app.Activity
import android.graphics.Bitmap
import android.util.Log
import android.view.KeyEvent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.mangaweave.VolumeKeyPaging
import app.mangaweave.data.Chapter
import app.mangaweave.data.ReaderMode
import app.mangaweave.data.ReadingDirection
import app.mangaweave.data.SourceEntry
import app.mangaweave.data.Work
import app.mangaweave.net.ImageResult
import app.mangaweave.ui.components.ErrorCard
import app.mangaweave.ui.components.rememberApp
import app.mangaweave.util.Perf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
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

private enum class NextChapterStatus { IDLE, LOADING, READY, FAILED }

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
    var reloadKey by remember { mutableIntStateOf(0) }
    val readingDirection by app.container.preferences.readingDirection.collectAsStateWithLifecycle()
    var readerMode by remember { mutableStateOf(ReaderMode.PAGED) }
    var showReaderSettings by remember { mutableStateOf(false) }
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

    LaunchedEffect(work?.id) {
        work?.let { readerMode = app.container.preferences.readerModeFor(it.id) }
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
        val ruleVersion = app.container.gateway.ruleVersion(boundEntry.sourceId)
        // 页地址缓存命中：重进同一话直接出图，不重新解析（key 含规则版本，规则变更后旧结果自动失效）
        val cachedPages = app.container.pageCache.get(boundEntry.sourceId, target.remoteUrl, ruleVersion)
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
            val page = app.container.gateway.gallery(
                boundEntry.sourceId,
                target.remoteUrl,
                focusPage = initialPage.coerceAtLeast(0),
                focusProvider = { readingFocus },
            ) { partial, total ->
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
            }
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
                app.container.pageCache.put(boundEntry.sourceId, target.remoteUrl, page.images, ruleVersion)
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
        if (chapterIdState == chapterId) initialPage.coerceAtLeast(0)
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
    LaunchedEffect(chapterIdState, nearEnd, nextChapter?.id, nextRetryKey) {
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
            val cached = app.container.pageCache.get(sourceId, nc.remoteUrl, ruleVersion)
            val pages = cached?.images?.takeIf { it.isNotEmpty() } ?: run {
                val fetched = app.container.gateway.gallery(sourceId, nc.remoteUrl)
                if (fetched.warning == null && fetched.images.isNotEmpty()) {
                    app.container.pageCache.put(sourceId, nc.remoteUrl, fetched.images, ruleVersion)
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
    LaunchedEffect(chapterIdState, nearStart, prevChapter?.id, prevRetryKey) {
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
            val cached = app.container.pageCache.get(sourceId, pc.remoteUrl, ruleVersion)
            val pages = cached?.images?.takeIf { it.isNotEmpty() } ?: run {
                // 反向衔接先要上一章末页，优先抓末页
                val fetched = app.container.gateway.gallery(sourceId, pc.remoteUrl, focusPage = Int.MAX_VALUE)
                if (fetched.warning == null && fetched.images.isNotEmpty()) {
                    app.container.pageCache.put(sourceId, pc.remoteUrl, fetched.images, ruleVersion)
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
                val page = app.container.gateway.gallery(
                    e.sourceId,
                    c.remoteUrl,
                    focusPage = resumePage,
                    focusProvider = { readingFocus },
                ) { _, total ->
                    if (total != null && total > 0) galleryTotal = maxOf(galleryTotal, total)
                }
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
                    app.container.pageCache.put(e.sourceId, c.remoteUrl, images, ruleVersion)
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

    // 阅读器固定纯黑背景：状态栏 / 导航栏图标必须切到浅色，否则浅色主题下会出现黑底深字
    val view = LocalView.current
    DisposableEffect(Unit) {
        val window = (view.context as? Activity)?.window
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

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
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
                    onOpenSettings = { showReaderSettings = true },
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

    if (showReaderSettings) {
        ReaderSettingsDialog(
            direction = readingDirection,
            mode = readerMode,
            onDirectionChange = app.container.preferences::setReadingDirection,
            onModeChange = { chosen ->
                readerMode = chosen
                work?.let { app.container.preferences.setReaderModeFor(it.id, chosen) }
            },
            onDismiss = { showReaderSettings = false },
        )
    }
}

@Composable
private fun ReaderSettingsDialog(
    direction: ReadingDirection,
    mode: ReaderMode,
    onDirectionChange: (ReadingDirection) -> Unit,
    onModeChange: (ReaderMode) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("阅读设置") },
        text = {
            Column {
                Text("阅读方向", style = MaterialTheme.typography.labelLarge)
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
                Spacer(Modifier.height(8.dp))
                Text(
                    "浏览方式按作品记忆；阅读方向为全局设置。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("完成") }
        },
    )
}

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
    mode: ReaderMode,
    direction: ReadingDirection,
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
) {
    val scope = rememberCoroutineScope()
    var chrome by remember { mutableStateOf(true) }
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

    // 音量下 = 下一页，音量上 = 上一页；只在阅读器可见且开关开启时接管，退出后恢复系统音量。
    DisposableEffect(volumeKeyPaging, isWebtoon, scope, listState, pagerState) {
        if (!volumeKeyPaging) {
            VolumeKeyPaging.handler = null
        } else {
            VolumeKeyPaging.handler = { keyCode ->
                val forward = keyCode == KeyEvent.KEYCODE_VOLUME_DOWN
                if (isWebtoon) {
                    scope.launch {
                        val viewport = listState.layoutInfo.viewportSize.height.takeIf { it > 0 } ?: 1
                        val delta = viewport * 0.85f
                        listState.animateScrollBy(if (forward) delta else -delta)
                    }
                } else {
                    scope.launch {
                        val last = (pagerState.pageCount - 1).coerceAtLeast(0)
                        val target = (pagerState.currentPage + if (forward) 1 else -1).coerceIn(0, last)
                        if (target != pagerState.currentPage) pagerState.animateScrollToPage(target)
                    }
                }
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
                    } else if (inNextPreview && !committed && listState.isScrollInProgress) {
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
                    } else if (complete && nextReady && page >= endBoundary && !committed && scrolling) {
                        // 必须由用户手势触发：剩余页刚到达时停在章尾不能自己跳章
                        committed = true
                        Perf.mark("reader.settle.next", "page=$page end=$endBoundary n=${images.size}")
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

    Box(modifier = Modifier.fillMaxSize()) {
        when {
            isWebtoon -> LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) { detectTapGestures { chrome = !chrome } },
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
                            )
                        }
                        index < webtoonStart + webtoonPrev.size -> WebtoonImage(
                            url = webtoonPrev[index - webtoonStart],
                            sourceId = sourceId,
                        )
                        index < chapterStartIndex + images.size -> WebtoonImage(
                            url = images[index - chapterStartIndex],
                            sourceId = sourceId,
                        )
                        index < chapterStartIndex + images.size + webtoonPreview.size -> WebtoonImage(
                            url = webtoonPreview[index - chapterStartIndex - images.size],
                            sourceId = sourceId,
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
                                )
                            } else {
                                ChapterBoundary(
                                    hasNext = hasNext,
                                    isLastChapter = isLastChapter,
                                    status = nextStatus,
                                    error = nextError,
                                    nextTitle = nextTitle,
                                    onRetry = onRetryNext,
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
                        .pointerInput(Unit) { detectTapGestures { chrome = !chrome } },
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
                        Row(modifier = Modifier.fillMaxSize().background(Color.Black)) {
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
                                )
                            }
                        }
                    } else if (spread >= prevSlot + baseSpreads) {
                        // 章尾衔接页（只在整话解析完成后出现）：把下一章 1、2 页放进同一跨页，接续后配对不重复
                        Row(modifier = Modifier.fillMaxSize().background(Color.Black)) {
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
                                        .background(Color.Black),
                                )
                            } else {
                                PagePlaceholder(first, Modifier.weight(1f).fillMaxHeight())
                            }
                            val second = first + 1
                            when {
                                second < images.size -> PageImage(
                                    url = images[second],
                                    sourceId = sourceId,
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                        .background(Color.Black),
                                )
                                second < pageSlots -> PagePlaceholder(second, Modifier.weight(1f).fillMaxHeight())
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
                        .pointerInput(Unit) { detectTapGestures { chrome = !chrome } },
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
                                    .background(Color.Black),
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
                                    .background(Color.Black),
                            )
                        } else {
                            // 页码已确定但图片还没到：占位页保持页索引稳定，加载完成原地换成图片
                            PagePlaceholder(idx)
                        }
                    } else if (nextReady) {
                        // 末页之后的衔接页 = 下一章第 1 页，接续后画面完全一致
                        PageImage(
                            url = nextImages[0],
                            sourceId = sourceId,
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.Black),
                        )
                    } else {
                        ChapterBoundary(
                            hasNext = hasNext,
                            isLastChapter = isLastChapter,
                            status = nextStatus,
                            error = nextError,
                            nextTitle = nextTitle,
                            onRetry = onRetryNext,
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
                        if (totalChapters > 0 && chapterIndex >= 0) {
                            Text(
                                "第 ${chapterIndex + 1} / $totalChapters 话",
                                color = Color.White.copy(alpha = 0.66f),
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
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
                        Text(
                            "点击画面切换沉浸",
                            color = Color.White.copy(alpha = 0.34f),
                            style = MaterialTheme.typography.labelSmall,
                        )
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
) {
    val label = if (previous) "上一话" else "下一话"
    Box(
        modifier = modifier.background(Color.Black),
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
private fun PagePlaceholder(pageIndex: Int, modifier: Modifier = Modifier.fillMaxSize()) {
    Box(modifier.background(Color.Black), contentAlignment = Alignment.Center) {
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
) {
    // 已知总页数时显示「已加载 n/总数」，而不是只有一个转圈
    val progressText = if (total > 0) "已加载 ${loaded.coerceAtMost(total)} / $total" else "已加载 $loaded 页"
    Box(modifier.background(Color.Black), contentAlignment = Alignment.Center) {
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
private fun WebtoonImage(url: String, sourceId: String) {
    val (result, retry) = rememberImageResult(url, sourceId)
    val success = result as? ImageResult.Success
    val ratio = success?.bitmap?.let { bitmap ->
        if (bitmap.height > 0) (bitmap.width.toFloat() / bitmap.height.toFloat()).coerceIn(0.05f, 4f) else 0.62f
    } ?: 0.62f
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(ratio)
            .background(Color.Black),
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
