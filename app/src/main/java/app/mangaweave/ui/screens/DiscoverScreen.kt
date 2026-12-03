package app.mangaweave.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.alpha
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.util.Log
import app.mangaweave.MangaWeaveApp
import app.mangaweave.data.SourceInfo
import app.mangaweave.data.SourceUsage
import app.mangaweave.net.ImageResult
import app.mangaweave.net.SourceRoute
import app.mangaweave.rule.ListItem
import app.mangaweave.ui.components.AppSearchField
import app.mangaweave.ui.components.CoverImage
import app.mangaweave.ui.components.EmptyState
import app.mangaweave.ui.components.LoadingBlock
import app.mangaweave.ui.components.Pill
import app.mangaweave.ui.components.ScreenHeader
import app.mangaweave.ui.components.SubHeader
import app.mangaweave.ui.components.relativeTime
import app.mangaweave.ui.components.rememberApp
import app.mangaweave.util.Perf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

private data class SearchHit(val source: SourceInfo, val item: ListItem)

/** 搜索结果分组方式：按源，或按作品在源内的分类。 */
private enum class SearchGroupMode { SOURCE, CATEGORY }

private data class SearchGroup(val key: String, val title: String, val hits: List<SearchHit>)

/** 本次搜索范围内不具备站内搜索的源；必须显式展示，不能让用户以为漏搜了。 */
private data class SearchSkip(val source: SourceInfo, val reason: String)

internal data class SourceCardInfo(
    val source: SourceInfo,
    val usage: SourceUsage,
    val searchable: Boolean,
)

/**
 * 发现页源卡片的进程级快照：再次切回发现页时先用上一份渲染，
 * 不再先画空列表、等 IO 聚合完再整页替换。
 */
private var cachedSourceCards: List<SourceCardInfo> = emptyList()

/** 供启动后的后台预热使用：提前算好卡片，首次切到发现页只做一次组合。 */
internal suspend fun loadSourceCards(
    app: MangaWeaveApp,
    sources: List<SourceInfo>,
): List<SourceCardInfo> = withContext(Dispatchers.IO) {
    val usages = app.container.workRepository.sourceUsages()
    sources.map { s ->
        SourceCardInfo(
            source = s,
            usage = usages[s.id] ?: SourceUsage(),
            searchable = app.container.gateway.supportsSearch(s.id),
        )
    }.sortedWith(
        compareBy<SourceCardInfo> { usageRank(it.source) }
            .thenByDescending { maxOf(it.source.lastUsedAt, it.usage.lastReadAt) }
            .thenBy { it.source.name },
    )
}

internal fun cacheSourceCards(cards: List<SourceCardInfo>) {
    cachedSourceCards = cards
}

/** 旧版本可能把成功文案写进 last_error，展示前过滤掉，避免「失败原因：详情解析成功」。 */
private fun failureReason(raw: String): String {
    val text = raw.trim()
    return if (text.isBlank() || text.contains("成功")) "站点或规则异常" else text
}

/** 可用性排序：能用的、没验证过的排在异常源前面；停用源沉底。 */
private fun usageRank(source: SourceInfo): Int = when {
    !source.enabled -> 4
    source.health == "ok" -> 0
    source.health == "unknown" -> 1
    source.health == "warn" -> 2
    else -> 3
}

@Composable
fun DiscoverScreen(
    onOpenEntry: (Long) -> Unit,
    onBrowseSource: (String, String) -> Unit,
    onAddSource: () -> Unit,
    onManageSources: () -> Unit,
    onToast: (String) -> Unit,
) {
    val app = rememberApp()
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    // StateFlow：首帧直接拿到共享快照，不再经历「空列表 → 有源」两次整页重组。
    val sources by app.container.sourceRepository.sourcesFlow.collectAsStateWithLifecycle()

    var readyMarked by remember { mutableStateOf(false) }
    LaunchedEffect(sources) {
        if (!readyMarked && sources.isNotEmpty()) {
            readyMarked = true
            Perf.mark("discover.ready", "sources=${sources.size}")
        }
    }

    var keyword by remember { mutableStateOf("") }
    var selectedSource by remember { mutableStateOf<String?>(null) }
    var searching by remember { mutableStateOf(false) }
    var searched by remember { mutableStateOf(false) }
    var hits by remember { mutableStateOf<List<SearchHit>>(emptyList()) }
    var failures by remember { mutableStateOf<List<String>>(emptyList()) }
    var skips by remember { mutableStateOf<List<SearchSkip>>(emptyList()) }
    var searchedCount by remember { mutableIntStateOf(0) }
    var targetCount by remember { mutableIntStateOf(0) }
    var searchToken by remember { mutableIntStateOf(0) }
    var openingKey by remember { mutableStateOf<String?>(null) }
    var sourceCards by remember { mutableStateOf(cachedSourceCards) }
    var sourceTick by remember { mutableIntStateOf(0) }
    var checkingSources by remember { mutableStateOf<Set<String>>(emptySet()) }
    var probingAll by remember { mutableStateOf(false) }
    var probeDone by remember { mutableIntStateOf(0) }
    var probeTotal by remember { mutableIntStateOf(0) }
    var groupMode by remember { mutableStateOf(SearchGroupMode.SOURCE) }

    // 源分组不是常驻顶栏：内容往下滑（看到更后面的条目）时收起，往上滑时展开。
    var filterExpanded by remember { mutableStateOf(true) }
    val listState = rememberLazyListState()
    val filterTogglePx = with(LocalDensity.current) { 24.dp.roundToPx() }
    LaunchedEffect(listState, filterTogglePx) {
        var lastKey = 0
        var accumulated = 0
        snapshotFlow {
            listState.firstVisibleItemIndex * 100_000 + listState.firstVisibleItemScrollOffset
        }.collect { key ->
            if (listState.firstVisibleItemScrollOffset == 0 && listState.firstVisibleItemIndex == 0) {
                // 回到顶部自动展开，避免在顶部还找不到源分组。
                filterExpanded = true
                accumulated = 0
            } else {
                accumulated += key - lastKey
                if (accumulated > filterTogglePx) {
                    filterExpanded = false
                    accumulated = 0
                } else if (accumulated < -filterTogglePx) {
                    filterExpanded = true
                    accumulated = 0
                }
            }
            lastKey = key
        }
    }

    // 结果分组与各源条数都由已返回的 hits 本地推导：切换「按源 / 按分类」
    // 或按源筛选时不再发请求，也不会丢关键词。
    val hitCounts = remember(hits) {
        hits.groupingBy { it.source.id }.eachCount()
    }
    val visibleHits = remember(hits, selectedSource) {
        if (selectedSource == null) hits else hits.filter { it.source.id == selectedSource }
    }
    // 线路分组只保留两档：直连可用 → 直连；直连不通（含代理实测可用、代理/直连都不通）
    // → 需要代理。两条路都不通的源归入「需要代理」，因为本机未配代理时它们本来就走不了直连。
    // 只有从没测过的源才回退到规则里的 requiresProxy。
    val routes by app.container.gateway.routes.collectAsStateWithLifecycle()
    val proxyAccent = MaterialTheme.colorScheme.tertiary
    val directAccent = MaterialTheme.colorScheme.onSurfaceVariant
    val routeGroups = remember(sources, routes, proxyAccent, directAccent) {
        val grouped = sources.groupBy { app.container.gateway.routeOf(it.id) }
        listOf(
            SourceFilterGroup(
                "直连",
                grouped[SourceRoute.DIRECT].orEmpty(),
                directAccent,
            ),
            SourceFilterGroup(
                "需要代理",
                grouped[SourceRoute.PROXY].orEmpty() + grouped[SourceRoute.UNREACHABLE].orEmpty(),
                proxyAccent,
            ),
        )
    }
    // 进入发现页后台补测线路：结果进 StateFlow，分组随实测自动纠正。
    LaunchedEffect(sources) {
        if (sources.isNotEmpty()) app.container.gateway.probeStaleRoutes(sources.map { it.id })
    }
    // 搜索前源胶囊同样要生效：直接筛选下方「我的源」列表，而不是只改高亮。
    val visibleSourceCards = remember(sourceCards, selectedSource) {
        if (selectedSource == null) sourceCards else sourceCards.filter { it.source.id == selectedSource }
    }
    val searchGroups = remember(visibleHits, groupMode) {
        when (groupMode) {
            SearchGroupMode.SOURCE -> visibleHits
                .groupBy { it.source.id }
                .map { (id, groupHits) ->
                    SearchGroup(id, groupHits.first().source.name, groupHits)
                }
                .sortedByDescending { it.hits.size }

            SearchGroupMode.CATEGORY -> visibleHits
                .groupBy { it.item.category.trim().ifBlank { "未分类" } }
                .map { (category, groupHits) ->
                    SearchGroup("cat:$category", category, groupHits)
                }
                .sortedByDescending { it.hits.size }
        }
    }

    // 卡片信息（使用时间/同步时间/可搜索）统一在 IO 聚合；用量一次查全表，
    // 切回本页时沿用上一份快照，只有源/检测状态变化才重新计算。
    LaunchedEffect(sources, sourceTick) {
        if (sources.isEmpty()) {
            sourceCards = emptyList()
            cachedSourceCards = emptyList()
            return@LaunchedEffect
        }
        val cards = loadSourceCards(app, sources)
        sourceCards = cards
        cachedSourceCards = cards
    }

    /** 搜索 → 详情出章节 → 阅读页出图，并用真实图片加载器验证首图能解码。 */
    suspend fun probeOne(source: SourceInfo): String {
        // dm5 这类一话几十页、每页都要 WebView 的源，完整链路可能需要 1 分钟以上。
        val report = withTimeout(150_000) { app.container.gateway.probeSource(source.id) }
        val imageText = if (report.imageUrl == null) {
            "无图"
        } else {
            when (val result = withTimeoutOrNull(30_000) {
                app.container.imageLoader.loadResult(report.imageUrl, source.id)
            }) {
                null -> "首图超时"
                is ImageResult.Success -> "首图 ${result.bitmap.width}×${result.bitmap.height}"
                is ImageResult.Failure -> "首图失败：${result.reason}"
            }
        }
        val message = "${report.searchNote} · ${report.summary} · $imageText"
        Log.i(
            "MW_E2E",
            "source=${source.id} name=${source.name} OK $message url=${report.imageUrl}",
        )
        return message
    }

    fun checkSource(source: SourceInfo) {
        if (source.id in checkingSources || probingAll) return
        checkingSources = checkingSources + source.id
        scope.launch {
            runCatching { probeOne(source) }
                .onSuccess { onToast("${source.name}：$it") }
                .onFailure {
                    Log.w("MW_E2E", "source=${source.id} name=${source.name} FAIL ${it.message}")
                    onToast("${source.name} 检测失败：${it.message ?: "未知错误"}")
                }
            checkingSources = checkingSources - source.id
            sourceTick++
        }
    }

    /** 一键跑完整链路；逐源串行，避免同时打满多个站点。 */
    fun checkAllSources() {
        if (probingAll || checkingSources.isNotEmpty()) return
        val targets = sources.filter { it.enabled }
        if (targets.isEmpty()) {
            onToast("没有可检测的源")
            return
        }
        scope.launch {
            probingAll = true
            probeTotal = targets.size
            probeDone = 0
            var ok = 0
            var fail = 0
            targets.forEach { source ->
                runCatching { probeOne(source) }
                    .onSuccess { ok++ }
                    .onFailure {
                        fail++
                        Log.w("MW_E2E", "source=${source.id} name=${source.name} FAIL ${it.message}")
                    }
                probeDone++
                sourceTick++
            }
            probingAll = false
            onToast("全部检测完成：通过 $ok / 失败 $fail")
        }
    }

    fun runSearch() {
        val query = keyword.trim()
        if (query.isEmpty()) {
            onToast("先输入要搜索的关键词")
            return
        }
        if (sources.isEmpty()) {
            onAddSource()
            return
        }
        keyboard?.hide()
        scope.launch {
            searching = true
            searched = true
            hits = emptyList()
            failures = emptyList()
            // 源胶囊只做结果本地筛选，不限制本次请求范围：否则先点某个源再搜，
            // 其他源的结果永远不会返回，「全部源」也就无法恢复。
            val targets = sources.filter { it.enabled }
            // 先按规则能力分组：没有 searchUrl 的源不参与请求，但在结果页单独列出原因，
            // 避免和「源坏了」混在一起，也避免用户以为聚合搜索漏掉了它。
            val searchable = targets.filter { app.container.gateway.supportsSearch(it.id) }
            val skipped = targets.filterNot { app.container.gateway.supportsSearch(it.id) }.map {
                SearchSkip(it, app.container.gateway.searchUnavailableReason(it.id))
            }
            skips = skipped
            targetCount = targets.size
            searchedCount = 0
            val token = ++searchToken
            if (searchable.isEmpty()) {
                searching = false
                onToast(if (skipped.size == 1) "${skipped.first().source.name}：${skipped.first().reason}" else "所选源均不支持站内搜索")
                return@launch
            }
            // 逐源回填：谁先返回谁先出现在结果里，不让最快的源等着最慢的源。
            // 单源异常/超时只影响它自己，其它源结果照常展示。
            searchable.forEach { source ->
                scope.launch {
                    runCatching { withTimeout(30_000) { app.container.gateway.search(source.id, query) } }
                        .onSuccess { page ->
                            if (token == searchToken) hits = hits + page.items.map { SearchHit(source, it) }
                        }
                        .onFailure {
                            if (token == searchToken) {
                                val reason = if (it is TimeoutCancellationException) "搜索超时（30s）" else (it.message ?: "搜索失败")
                                failures = failures + "${source.name}：$reason"
                            }
                        }
                    if (token == searchToken) {
                        searchedCount += 1
                        if (searchedCount >= searchable.size) {
                            searching = false
                            if (hits.isEmpty() && failures.isEmpty() && skipped.isEmpty()) onToast("没有找到结果")
                        }
                    }
                }
            }
            // 卡死的阻塞请求可能无法被协程取消：40s 后停止转圈，已到的结果保留。
            scope.launch {
                delay(40_000)
                if (token == searchToken && searching) {
                    searching = false
                    failures = failures + "部分源在 40s 内未返回，可稍后重试"
                }
            }
        }
    }

    fun openRemote(source: SourceInfo, item: ListItem) {
        val key = "${source.id}|${item.url}"
        if (openingKey != null) return
        openingKey = key
        scope.launch {
            try {
                val detail = app.container.gateway.detail(source.id, item.url)
                val works = app.container.workRepository
                val ref = works.ensureWork(source, item.url, detail)
                if (detail.chapters.isNotEmpty()) works.syncChapters(ref.entryId, detail.chapters)
                onOpenEntry(ref.entryId)
            } catch (t: Throwable) {
                onToast(t.message ?: "打开作品失败")
            } finally {
                openingKey = null
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding(),
    ) {
        ScreenHeader(
            title = "发现",
            subtitle = "聚合搜索 · 点开源浏览",
            actions = {
                IconButton(onClick = onManageSources) {
                    Icon(Icons.Rounded.Tune, contentDescription = "管理源", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick = onAddSource) {
                    Icon(Icons.Rounded.Add, contentDescription = "添加源", tint = MaterialTheme.colorScheme.primary)
                }
            },
        )

        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AppSearchField(
                value = keyword,
                onValueChange = { keyword = it },
                placeholder = "搜索作品名 / 作者",
                onSearch = { runSearch() },
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(4.dp))
            TextButton(onClick = { runSearch() }, enabled = !searching) {
                Text("搜索", fontWeight = FontWeight.SemiBold)
            }
        }

        if (sources.isNotEmpty()) {
            AnimatedVisibility(
                visible = filterExpanded,
                enter = expandVertically(),
                exit = shrinkVertically(),
            ) {
                Column(Modifier.fillMaxWidth()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 20.dp, end = 12.dp, top = 2.dp),
                ) {
                    Text(
                        "源筛选",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (probingAll) {
                        Spacer(Modifier.width(8.dp))
                        CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "检测 $probeDone/$probeTotal",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    // 「全部源」只是清除筛选，不属于线路分组，避免出现第三种标签。
                    FilterChip(
                        selected = selectedSource == null,
                        onClick = { selectedSource = null },
                        label = {
                            Text(
                                if (searched) "全部源 · ${hits.size}" else "全部源",
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                            )
                        },
                        shape = RoundedCornerShape(999.dp),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
                            selectedLabelColor = MaterialTheme.colorScheme.primary,
                        ),
                        border = null,
                    )
                    TextButton(
                        onClick = { checkAllSources() },
                        enabled = !probingAll && checkingSources.isEmpty(),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    ) {
                        Text("检测全部", style = MaterialTheme.typography.labelMedium)
                    }
                }
                // 两个独立区块：直连 / 需要代理。各自有标题和一行横向滚动的源胶囊，不混在一条里。
                routeGroups.forEach { group ->
                    SourceGroupRow(
                        group = group,
                        selectedSource = selectedSource,
                        searched = searched,
                        hitCounts = hitCounts,
                        searchable = { app.container.gateway.supportsSearch(it) },
                        onSelect = { selectedSource = it },
                    )
                }
                }
            }
        }

        when {
            sources.isEmpty() -> EmptyState(
                icon = Icons.Rounded.Explore,
                title = "还没有添加源",
                body = "粘贴一个漫画站点的网址，喵漫会自动探测页面结构并生成规则。",
                actionLabel = "添加源",
                onAction = onAddSource,
            )

            !searched -> LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 24.dp),
            ) {
                item {
                    val stats = if (selectedSource == null) {
                        "按可用性排序"
                    } else {
                        "已筛选 · ${visibleSourceCards.size} 个"
                    }
                    SubHeader("我的源", stats)
                }
                items(visibleSourceCards, key = { "mine-${it.source.id}" }) { card ->
                    SourceCardRow(
                        card = card,
                        checking = card.source.id in checkingSources,
                        onClick = {
                            app.container.sourceRepository.touchUsed(card.source.id)
                            onBrowseSource(card.source.id, card.source.name)
                        },
                        onCheck = { checkSource(card.source) },
                    )
                }
                item {
                    Text(
                        "点开源浏览最新更新；异常源可点「检测」复查条目与章节解析。书架更新请在「书架」页查看。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                    )
                }
                item {
                    TextButton(
                        onClick = onManageSources,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                    ) {
                        Text("管理源与备份", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }

            else -> LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 24.dp),
            ) {
                item {
                    val stats = buildString {
                        append("已搜索 $searchedCount/$targetCount 个源")
                        append(" · ${visibleHits.size} 条")
                        if (skips.isNotEmpty()) append(" · ${skips.size} 个不支持")
                    }
                    SubHeader("搜索结果", stats)
                }
                if (visibleHits.isNotEmpty()) {
                    item {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp),
                        ) {
                            Text(
                                "分组",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.width(8.dp))
                            listOf(
                                SearchGroupMode.SOURCE to "按源",
                                SearchGroupMode.CATEGORY to "按分类",
                            ).forEach { (mode, label) ->
                                FilterChip(
                                    selected = groupMode == mode,
                                    onClick = { groupMode = mode },
                                    label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                                    shape = RoundedCornerShape(999.dp),
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
                                        selectedLabelColor = MaterialTheme.colorScheme.primary,
                                    ),
                                    border = null,
                                    modifier = Modifier.padding(end = 6.dp),
                                )
                            }
                        }
                    }
                }
                if (searching) {
                    item {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                "正在搜索剩余源… 已完成 $searchedCount/$targetCount",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                if (hits.isEmpty() && !searching) {
                    item {
                        EmptyState(
                            icon = Icons.Rounded.Search,
                            title = "没有找到「$keyword」",
                            body = when {
                                skips.isNotEmpty() && skips.size == targetCount ->
                                    "所选源不支持站内搜索，请换一个源或查看下方原因。"
                                skips.isNotEmpty() && failures.isEmpty() ->
                                    "${skips.size} 个源不支持站内搜索，其余源没有匹配结果。"
                                failures.isNotEmpty() -> "部分源搜索失败，可在设置里检查规则。"
                                else -> "换一个关键词，或确认源已启用。"
                            },
                        )
                    }
                }
                searchGroups.forEach { group ->
                    item(key = "group-${groupMode.name}-${group.key}") {
                        SearchGroupHeader(
                            title = group.title,
                            count = group.hits.size,
                            isCategory = groupMode == SearchGroupMode.CATEGORY,
                        )
                    }
                    items(
                        count = group.hits.size,
                        key = { index ->
                            "hit-${groupMode.name}-${group.key}-${group.hits[index].source.id}-${group.hits[index].item.url}-$index"
                        },
                    ) { index ->
                        val hit = group.hits[index]
                        val loading = openingKey == "${hit.source.id}|${hit.item.url}"
                        ResultRow(
                            hit = hit,
                            loading = loading,
                            onClick = { openRemote(hit.source, hit.item) },
                        )
                    }
                }
                if (skips.isNotEmpty()) {
                    item {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Text("${skips.size} 个源不支持站内搜索", style = MaterialTheme.typography.labelLarge)
                                Spacer(Modifier.height(4.dp))
                                skips.forEach {
                                    Text(
                                        "${it.source.name}：${it.reason}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
                if (failures.isNotEmpty()) {
                    item {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Text("部分源未返回结果", style = MaterialTheme.typography.labelLarge)
                                Spacer(Modifier.height(4.dp))
                                failures.forEach {
                                    Text(
                                        it,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SourceCardRow(
    card: SourceCardInfo,
    checking: Boolean,
    onClick: () -> Unit,
    onCheck: () -> Unit,
) {
    val source = card.source
    val accent = healthColor(source.health)
    val statusText = when {
        !source.enabled -> "已停用，启用后可浏览"
        source.health == "ok" -> buildString {
            append("条目与章节解析正常")
            if (source.lastOkAt > 0) append(" · 最近成功 ${relativeTime(source.lastOkAt)}")
        }
        source.health == "warn" -> "上次失败：${failureReason(source.lastError)}"
        source.health == "broken" -> "连续失败：${failureReason(source.lastError)}"
        else -> "尚未验证，点「检测」确认条目与章节能否解析"
    }
    val statusColor = if (!source.enabled || source.health == "ok") {
        MaterialTheme.colorScheme.onSurfaceVariant
    } else {
        accent
    }
    // 升级前的阅读记录也要计入「上次使用」，避免老用户看到「还没用过」。
    val lastUsed = maxOf(source.lastUsedAt, card.usage.lastReadAt)
    val meta = buildList {
        add(if (lastUsed > 0) "上次使用 ${relativeTime(lastUsed)}" else "还没用过")
        add(if (card.searchable) "可搜索" else "不可搜索")
        if (card.usage.updateAt > 0) add("有新章节 · ${relativeTime(card.usage.updateAt)}")
        else if (card.usage.latestChapterAt > 0) add("最近同步 ${relativeTime(card.usage.latestChapterAt)}")
    }.joinToString(" · ")

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 3.dp)
            // 启用中的源不挂 alpha 图层：Modifier.alpha(1f) 也会让每张卡片单独离屏合成。
            .then(if (source.enabled) Modifier else Modifier.alpha(0.6f))
            .clickable(onClick = onClick),
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(accent.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        source.name.take(1).ifBlank { "源" },
                        style = MaterialTheme.typography.titleMedium,
                        color = accent,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            source.name,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Spacer(Modifier.width(8.dp))
                        Pill(
                            text = when {
                                !source.enabled -> "已停用"
                                source.health == "ok" -> "可用"
                                source.health == "warn" -> "不稳定"
                                source.health == "broken" -> "失效"
                                else -> "未检测"
                            },
                            color = accent.copy(alpha = 0.16f),
                            contentColor = accent,
                        )
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        source.domain.ifBlank { "本地规则" },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Icon(
                    Icons.Rounded.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                meta,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    statusText,
                    style = MaterialTheme.typography.labelSmall,
                    color = statusColor,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (source.enabled) {
                    Spacer(Modifier.width(8.dp))
                    TextButton(
                        onClick = onCheck,
                        enabled = !checking,
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                    ) {
                        if (checking) {
                            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                        } else {
                            Text("检测", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }
    }
}

private fun healthColor(health: String): Color = when (health) {
    "ok" -> Color(0xFF57D9A3)
    "warn" -> Color(0xFFFFC466)
    "broken" -> Color(0xFFFF7A7A)
    else -> Color(0xFF9E9AA8)
}

private data class SourceFilterGroup(
    val label: String,
    val sources: List<SourceInfo>,
    val accent: Color,
)

/**
 * 单个线路分组区块：上方独立标题（圆点 + 名称 + 数量），下方一行横向滚动的源胶囊。
 * 直连 / 需要代理各自独立成块，不再共用一条筛选条。
 */
@Composable
private fun SourceGroupRow(
    group: SourceFilterGroup,
    selectedSource: String?,
    searched: Boolean,
    hitCounts: Map<String, Int>,
    searchable: (String) -> Boolean,
    onSelect: (String?) -> Unit,
) {
    if (group.sources.isEmpty()) return
    Column(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 20.dp),
        ) {
            Box(
                Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(group.accent),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                group.label,
                style = MaterialTheme.typography.labelMedium,
                color = group.accent,
                maxLines = 1,
            )
            Spacer(Modifier.width(6.dp))
            Text(
                "${group.sources.size} 个",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items(group.sources, key = { "src-${it.id}" }) { source ->
                val count = hitCounts[source.id] ?: 0
                val canSearch = searchable(source.id)
                val chipLabel = if (!searched) {
                    source.name
                } else {
                    "${source.name} · " + if (canSearch) "$count" else "不支持"
                }
                FilterChip(
                    selected = selectedSource == source.id,
                    onClick = { onSelect(if (selectedSource == source.id) null else source.id) },
                    label = { Text(chipLabel, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    shape = RoundedCornerShape(999.dp),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = group.accent.copy(alpha = 0.18f),
                        selectedLabelColor = group.accent,
                    ),
                    border = null,
                )
            }
        }
    }
}

@Composable
private fun SearchGroupHeader(title: String, count: Int, isCategory: Boolean) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 2.dp),
    ) {
        Text(
            text = if (isCategory) "分类：$title" else title,
            style = MaterialTheme.typography.titleSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Pill(
            text = "$count 条",
            color = MaterialTheme.colorScheme.surfaceVariant,
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ResultRow(hit: SearchHit, loading: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = !loading, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box {
            CoverImage(
                url = hit.item.cover,
                sourceId = hit.source.id,
                modifier = Modifier
                    .width(52.dp)
                    .height(70.dp),
                corner = 10.dp,
            )
            if (loading) {
                Box(
                    modifier = Modifier
                        .width(52.dp)
                        .height(70.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.Black.copy(alpha = 0.45f)),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
                }
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(hit.item.title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Pill(hit.source.name, MaterialTheme.colorScheme.secondary.copy(alpha = 0.16f), MaterialTheme.colorScheme.secondary)
                if (hit.item.category.isNotBlank()) {
                    Spacer(Modifier.width(6.dp))
                    Pill(
                        text = hit.item.category,
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (hit.item.author.isNotBlank()) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        hit.item.author,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
