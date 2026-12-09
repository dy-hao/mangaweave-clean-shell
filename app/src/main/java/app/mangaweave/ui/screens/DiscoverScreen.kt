package app.mangaweave.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Search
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.mangaweave.MangaWeaveApp
import app.mangaweave.data.HistoryItem
import app.mangaweave.data.SourceInfo
import app.mangaweave.data.SourceUsage
import app.mangaweave.rule.ListItem
import app.mangaweave.ui.components.AppSearchField
import app.mangaweave.ui.components.CoverImage
import app.mangaweave.ui.components.EmptyState
import app.mangaweave.ui.components.LoadingBlock
import app.mangaweave.ui.components.Pill
import app.mangaweave.ui.components.ScreenHeader
import app.mangaweave.ui.components.relativeTime
import app.mangaweave.ui.components.rememberApp
import app.mangaweave.util.Perf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

private data class SearchHit(val source: SourceInfo, val item: ListItem)

/** 搜索结果分组方式：按源，或按作品在源内的分类。 */
private enum class SearchGroupMode { SOURCE, CATEGORY }

private data class SearchGroup(val key: String, val title: String, val hits: List<SearchHit>)

/** 来源筛选标签：只收录本次搜索实际有结果的源，数量随结果回填实时更新。 */
private data class SourceFilterOption(val id: String, val name: String, val count: Int)

/** 本次搜索范围内不具备站内搜索的源；必须显式展示，不能让用户以为漏搜了。 */
private data class SearchSkip(val source: SourceInfo)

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
        // 先按最近使用，让常用源天然排在最前；再按可用性，最后按名称稳定排序。
        compareByDescending<SourceCardInfo> { maxOf(it.source.lastUsedAt, it.usage.lastReadAt) }
            .thenBy { usageRank(it.source) }
            .thenBy { it.source.name },
    )
}

internal fun cacheSourceCards(cards: List<SourceCardInfo>) {
    cachedSourceCards = cards
}

/** 可用性排序：能用的、没验证过的排在异常源前面；停用源沉底。 */
private fun usageRank(source: SourceInfo): Int = when {
    !source.enabled -> 4
    source.health == "ok" -> 0
    source.health == "unknown" -> 1
    source.health == "warn" -> 2
    else -> 3
}

private fun sourceHealthLabel(source: SourceInfo): String = when {
    !source.enabled -> "已停用"
    source.health == "ok" -> "可用"
    source.health == "warn" -> "上次没打开"
    source.health == "broken" -> "多次没打开"
    else -> "未验证"
}

/** 面向普通用户的来源说明，不展示异常堆栈或 HTTP 细节。 */
private fun sourceMeta(card: SourceCardInfo): String {
    val lastUsed = maxOf(card.source.lastUsedAt, card.usage.lastReadAt)
    return buildString {
        append(sourceHealthLabel(card.source))
        append(" · ")
        append(if (lastUsed > 0) "上次使用 ${relativeTime(lastUsed)}" else "还没用过")
        if (!card.searchable) append(" · 仅浏览")
    }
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
    val history by app.container.historyRepository.historyFlow.collectAsStateWithLifecycle(initialValue = emptyList())

    var readyMarked by remember { mutableStateOf(false) }
    LaunchedEffect(sources) {
        if (!readyMarked && sources.isNotEmpty()) {
            readyMarked = true
            Perf.mark("discover.ready", "sources=${sources.size}")
        }
    }

    var keyword by remember { mutableStateOf("") }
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
    var groupMode by remember { mutableStateOf(SearchGroupMode.SOURCE) }
    var selectedSourceId by remember { mutableStateOf<String?>(null) }

    // 内容区与结果区各自记住滚动位置：共用同一个 LazyListState 会让搜索结果的
    // 滚动偏移在清空关键词后套到首页上，首屏直接从中段开始。
    val homeListState = rememberLazyListState()
    val resultListState = rememberLazyListState()
    LaunchedEffect(searched) {
        if (!searched) homeListState.scrollToItem(0)
    }

    // 最近阅读：同一作品只保留最近一条，避免继续阅读区被同一部作品占满。
    val recent = remember(history) {
        history.filter { it.readAt > 0 }.distinctBy { it.workId }.take(8)
    }
    val visibleHits = remember(hits, selectedSourceId) {
        if (selectedSourceId == null) hits else hits.filter { it.source.id == selectedSourceId }
    }
    // 来源标签只来自本次搜索实际有结果的源；失败/不支持搜索的源没有结果，自然不出现。
    // 按首次出现顺序排列，搜索过程中新标签只会追加，不会让已点击目标跳位。
    val sourceFilters = remember(hits) {
        hits.groupBy { it.source.id }
            .map { (id, groupHits) ->
                SourceFilterOption(id, groupHits.first().source.name, groupHits.size)
            }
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

    // 卡片信息（使用时间/同步时间/可搜索）统一在 IO 聚合；切回本页时沿用上一份快照，
    // 只有源变化（含使用记录刷新）才重新计算。
    LaunchedEffect(sources) {
        if (sources.isEmpty()) {
            sourceCards = emptyList()
            cachedSourceCards = emptyList()
            return@LaunchedEffect
        }
        val cards = loadSourceCards(app, sources)
        sourceCards = cards
        cachedSourceCards = cards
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
            selectedSourceId = null
            // 源胶囊只做结果本地筛选，不限制本次请求范围：否则先点某个源再搜，
            // 其他源的结果永远不会返回，「全部源」也就无法恢复。
            val targets = sources.filter { it.enabled }
            // 先按规则能力分组：没有 searchUrl 的源不参与请求，但在结果页单独列出，
            // 避免和「源坏了」混在一起，也避免用户以为聚合搜索漏掉了它。
            val searchable = targets.filter { app.container.gateway.supportsSearch(it.id) }
            val skipped = targets.filterNot { app.container.gateway.supportsSearch(it.id) }.map { SearchSkip(it) }
            skips = skipped
            targetCount = targets.size
            searchedCount = 0
            val token = ++searchToken
            if (searchable.isEmpty()) {
                searching = false
                onToast(if (skipped.size == 1) "${skipped.first().source.name} 不支持关键词搜索" else "这些源暂时不支持关键词搜索")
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
                                failures = failures + if (it is TimeoutCancellationException) {
                                    "${source.name} 响应超时"
                                } else {
                                    "${source.name} 这次没有返回结果"
                                }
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
                    failures = failures + "部分源响应较慢，已保留当前结果"
                }
            }
        }
    }

    fun openSource(card: SourceCardInfo) {
        app.container.sourceRepository.touchUsed(card.source.id)
        onBrowseSource(card.source.id, card.source.name)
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
            subtitle = if (sources.isEmpty()) {
                "添加一个源，开始浏览"
            } else {
                "搜索 ${sources.count { it.enabled }} 个已添加的源，或从我的源继续"
            },
        )

        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AppSearchField(
                value = keyword,
                onValueChange = { value ->
                    keyword = value
                    // 清空关键词即回到发现内容，不用退出页面重进。
                    if (value.isBlank() && !searching) {
                        searched = false
                        hits = emptyList()
                        failures = emptyList()
                        skips = emptyList()
                        selectedSourceId = null
                        searchedCount = 0
                        targetCount = 0
                        searchToken++
                    }
                },
                placeholder = "搜索作品名 / 作者",
                onSearch = { runSearch() },
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(4.dp))
            TextButton(onClick = { runSearch() }, enabled = !searching) {
                Text("搜索", fontWeight = FontWeight.SemiBold)
            }
        }

        when {
            sources.isEmpty() -> EmptyState(
                icon = Icons.Rounded.Explore,
                title = "还没有添加源",
                body = "应用不附带任何站点规则或内容。请自行导入规则，或粘贴你有权使用的网址生成草稿。",
                actionLabel = "添加源",
                onAction = onAddSource,
            )

            !searched -> DiscoveryHome(
                state = homeListState,
                recent = recent,
                allSources = sourceCards,
                sourcesLoading = sourceCards.isEmpty(),
                onOpenRecent = onOpenEntry,
                onOpenSource = { card -> openSource(card) },
                onManageSources = onManageSources,
                sourceIdForEntry = { entryId ->
                    app.container.workRepository.entryById(entryId)?.sourceId
                },
            )

            else -> SearchResults(
                state = resultListState,
                keyword = keyword,
                searching = searching,
                hits = hits,
                visibleHits = visibleHits,
                failures = failures,
                skips = skips,
                searchedCount = searchedCount,
                targetCount = targetCount,
                sourceFilters = sourceFilters,
                selectedSourceId = selectedSourceId,
                onSelectSource = { selectedSourceId = it },
                groupMode = groupMode,
                onGroupMode = { groupMode = it },
                searchGroups = searchGroups,
                openingKey = openingKey,
                onOpenHit = ::openRemote,
            )
        }
    }
}

/** 未搜索时的发现内容：全部源网格 + 继续阅读。 */
@Composable
private fun DiscoveryHome(
    state: androidx.compose.foundation.lazy.LazyListState,
    recent: List<HistoryItem>,
    allSources: List<SourceCardInfo>,
    sourcesLoading: Boolean,
    onOpenRecent: (Long) -> Unit,
    onOpenSource: (SourceCardInfo) -> Unit,
    onManageSources: () -> Unit,
    sourceIdForEntry: (Long) -> String?,
) {
    var sourceQuery by remember { mutableStateOf("") }
    var sourceSort by remember { mutableStateOf(SourceSort.RECENT) }
    var sourceSearchOpen by remember { mutableStateOf(false) }
    // 源多时只过滤/排序展示，不截断：所有已安装源都在首页网格里。
    val visibleSources = remember(allSources, sourceQuery, sourceSort) {
        val q = sourceQuery.trim()
        val filtered = if (q.isBlank()) {
            allSources
        } else {
            allSources.filter {
                it.source.name.contains(q, ignoreCase = true) ||
                    it.source.domain.contains(q, ignoreCase = true)
            }
        }
        when (sourceSort) {
            SourceSort.RECENT -> filtered
            SourceSort.NAME -> filtered.sortedBy { it.source.name.lowercase() }
        }
    }
    LazyColumn(
        state = state,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 28.dp),
    ) {
        item(key = "sources-title") {
            SectionTitle(
                title = "我的源",
                trailing = if (sourceQuery.isBlank()) "${allSources.size} 个" else "${visibleSources.size}/${allSources.size} 个",
            )
        }
        item(key = "sources-controls") {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 2.dp),
            ) {
                SourceSort.entries.forEach { mode ->
                    FilterChip(
                        selected = sourceSort == mode,
                        onClick = { sourceSort = mode },
                        label = { Text(mode.label, style = MaterialTheme.typography.labelSmall) },
                        shape = RoundedCornerShape(999.dp),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
                            selectedLabelColor = MaterialTheme.colorScheme.primary,
                        ),
                        border = null,
                        modifier = Modifier.padding(end = 6.dp),
                    )
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onManageSources) {
                    Text("管理", style = MaterialTheme.typography.labelMedium)
                }
                IconButton(onClick = { sourceSearchOpen = !sourceSearchOpen }) {
                    Icon(
                        if (sourceSearchOpen) Icons.Rounded.Close else Icons.Rounded.Search,
                        contentDescription = if (sourceSearchOpen) "收起源搜索" else "搜索源",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(19.dp),
                    )
                }
            }
        }
        if (sourceSearchOpen) {
            item(key = "sources-search") {
                AppSearchField(
                    value = sourceQuery,
                    onValueChange = { sourceQuery = it },
                    placeholder = "筛选源名称或域名",
                    onSearch = {},
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
        }
        if (sourcesLoading) {
            item(key = "sources-loading") {
                LoadingBlock("正在加载源…")
            }
        } else if (visibleSources.isEmpty()) {
            item(key = "sources-empty") {
                Text(
                    "没有匹配「$sourceQuery」的源",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 24.dp),
                )
            }
        } else {
            visibleSources.chunked(2).forEachIndexed { rowIndex, row ->
                item(key = "sources-row-$rowIndex") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        row.forEach { card ->
                            SourceTile(
                                card = card,
                                onClick = { onOpenSource(card) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
        if (recent.isNotEmpty()) {
            item(key = "recent-title") {
                SectionTitle("继续阅读")
            }
            item(key = "recent-row") {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(recent, key = { "recent-${it.id}" }) { item ->
                        RecentCard(
                            item = item,
                            sourceId = sourceIdForEntry(item.entryId),
                            onClick = { onOpenRecent(item.entryId) },
                        )
                    }
                }
            }
        }
        item(key = "hint") {
            Text(
                "点开源可浏览最新更新与站点分类；搜索会同时查找所有已启用源。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 18.dp),
            )
        }
    }
}

/** 搜索结果：沿用逐源回填与来源筛选，但不再按线路切分。 */
@Composable
private fun SearchResults(
    state: androidx.compose.foundation.lazy.LazyListState,
    keyword: String,
    searching: Boolean,
    hits: List<SearchHit>,
    visibleHits: List<SearchHit>,
    failures: List<String>,
    skips: List<SearchSkip>,
    searchedCount: Int,
    targetCount: Int,
    sourceFilters: List<SourceFilterOption>,
    selectedSourceId: String?,
    onSelectSource: (String?) -> Unit,
    groupMode: SearchGroupMode,
    onGroupMode: (SearchGroupMode) -> Unit,
    searchGroups: List<SearchGroup>,
    openingKey: String?,
    onOpenHit: (SourceInfo, ListItem) -> Unit,
) {
    LazyColumn(
        state = state,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        item(key = "results-title") {
            val stats = buildString {
                append("已搜索 $searchedCount/$targetCount 个源")
                append(" · ${visibleHits.size} 条")
                if (skips.isNotEmpty()) append(" · ${skips.size} 个不支持")
            }
            SectionTitle("搜索结果", stats)
        }
        if (sourceFilters.isNotEmpty()) {
            item(key = "source-filter") {
                Column(Modifier.fillMaxWidth()) {
                    Text(
                        "来源筛选",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 2.dp),
                    )
                    SourceFilterRow(
                        options = sourceFilters,
                        total = hits.size,
                        selectedId = selectedSourceId,
                        onSelect = onSelectSource,
                    )
                }
            }
        }
        if (visibleHits.isNotEmpty()) {
            item(key = "group-mode") {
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
                            onClick = { onGroupMode(mode) },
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
            item(key = "searching") {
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
            item(key = "results-empty") {
                EmptyState(
                    icon = Icons.Rounded.Search,
                    title = "没有找到「$keyword」",
                    body = when {
                        skips.isNotEmpty() && skips.size == targetCount ->
                            "当前源都不支持关键词搜索，可以换个源或直接进入源内浏览。"
                        skips.isNotEmpty() && failures.isEmpty() ->
                            "${skips.size} 个源不支持关键词搜索，其余源没有匹配结果。"
                        failures.isNotEmpty() -> "部分源这次没有响应，可以稍后重试或换个关键词。"
                        else -> "换一个关键词，或在设置里确认源已启用。"
                    },
                )
            }
        } else if (visibleHits.isEmpty() && !searching && selectedSourceId != null) {
            item(key = "results-empty-source") {
                EmptyState(
                    icon = Icons.Rounded.Search,
                    title = "这个源没有匹配结果",
                    body = "点上方「全部」查看其他源的结果。",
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
                    onClick = { onOpenHit(hit.source, hit.item) },
                )
            }
        }
        if (skips.isNotEmpty()) {
            item(key = "skips") {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text("${skips.size} 个源不支持关键词搜索", style = MaterialTheme.typography.labelLarge)
                        Spacer(Modifier.height(4.dp))
                        skips.forEach {
                            Text(
                                it.source.name,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "这些源仍可进入源内浏览。",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        if (failures.isNotEmpty()) {
            item(key = "failures") {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text("部分源没有返回结果", style = MaterialTheme.typography.labelLarge)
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
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "已返回的结果不受影响，可以稍后重试。",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

/** 区块标题：只用字号与间距分层，没有盒子或装饰线。 */
@Composable
private fun SectionTitle(
    title: String,
    trailing: String? = null,
    onTrailing: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 12.dp, top = 18.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
        )
        if (trailing != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .clickable(enabled = onTrailing != null) { onTrailing?.invoke() }
                    .padding(horizontal = 6.dp, vertical = 4.dp),
            ) {
                Text(
                    trailing,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (onTrailing != null) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
                if (onTrailing != null) {
                    Icon(
                        Icons.Rounded.ChevronRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun RecentCard(item: HistoryItem, sourceId: String?, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .width(104.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
    ) {
        CoverImage(
            url = item.coverUrl,
            sourceId = sourceId,
            modifier = Modifier
                .fillMaxWidth()
                .height(136.dp),
            corner = 12.dp,
        )
        Spacer(Modifier.height(7.dp))
        Text(
            item.workTitle,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            item.chapterTitle.ifBlank { "继续上次阅读" },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 常用源网格单元：头像 + 源名 + 一行状态，点按直接进入源内浏览。 */
@Composable
private fun SourceTile(
    card: SourceCardInfo,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = healthColor(card.source.health)
    Row(
        modifier = modifier
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.55f))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp)
            .then(if (card.source.enabled) Modifier else Modifier.alpha(0.55f)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(accent.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                card.source.name.take(1).ifBlank { "源" },
                style = MaterialTheme.typography.titleSmall,
                color = accent,
            )
        }
        Spacer(Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                card.source.name,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                sourceMeta(card),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private enum class SourceSort(val label: String) {
    RECENT("常用"),
    NAME("名称"),
}

private fun healthColor(health: String): Color = when (health) {
    "ok" -> Color(0xFF57D9A3)
    "warn" -> Color(0xFFFFC466)
    "broken" -> Color(0xFFFF7A7A)
    else -> Color(0xFF9E9AA8)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SourceFilterRow(
    options: List<SourceFilterOption>,
    total: Int,
    selectedId: String?,
    onSelect: (String?) -> Unit,
) {
    // 换行布局而不是横向滚动：源再多也一屏看全，不用左右翻找。
    FlowRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        FilterChip(
            selected = selectedId == null,
            onClick = { onSelect(null) },
            label = {
                Text("全部 $total", style = MaterialTheme.typography.labelMedium, maxLines = 1)
            },
            shape = RoundedCornerShape(999.dp),
            colors = FilterChipDefaults.filterChipColors(
                selectedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
                selectedLabelColor = MaterialTheme.colorScheme.primary,
            ),
            border = null,
        )
        options.forEach { option ->
            FilterChip(
                selected = selectedId == option.id,
                onClick = { onSelect(option.id) },
                label = {
                    Text(
                        "${option.name} ${option.count}",
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                    )
                },
                shape = RoundedCornerShape(999.dp),
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.secondary.copy(alpha = 0.18f),
                    selectedLabelColor = MaterialTheme.colorScheme.secondary,
                ),
                border = null,
            )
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
