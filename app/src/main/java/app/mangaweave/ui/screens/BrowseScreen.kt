package app.mangaweave.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.AssistChip
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.mangaweave.data.BrowseSession
import app.mangaweave.net.SourceVerificationState
import app.mangaweave.rule.ListItem
import app.mangaweave.ui.components.AppSearchField
import app.mangaweave.ui.components.CoverImage
import app.mangaweave.ui.components.EmptyState
import app.mangaweave.ui.components.ErrorCard
import app.mangaweave.ui.components.LoadingBlock
import app.mangaweave.ui.components.rememberApp
import app.mangaweave.util.Perf
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class CategoryState { LOADING, READY, EMPTY, FAILED }

/**
 * 源内浏览页。
 *
 * 信息层级参考 Yealico 与 Mihon：顶栏只承载「返回 + 源名」，搜索是顶栏上的一个动作，
 * 而不是常驻输入框；点开后进入独立的搜索层级（最近搜索 / 清除 / 结果计数 / 空态），
 * 退出搜索即回到原列表，原来的条目与滚动位置都保留。
 *
 * 源内分类：顶栏下方的分类条承载「最新 + 站点分类」，选中某个分类后同一套无限下滑
 * 逻辑改为请求分类列表；规则没有分类配置时显示「无分类」，仍可正常浏览最新更新。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowseScreen(
    sourceId: String,
    sourceTitle: String,
    onBack: () -> Unit,
    onOpenEntry: (Long) -> Unit,
    onToast: (String) -> Unit,
    onVerify: (String, String) -> Unit = { _, _ -> },
) {
    val app = rememberApp()
    val scope = rememberCoroutineScope()
    // 从详情返回时复用上次的浏览快照（列表 / 页数 / 分类 / 滚动位置），不再重拉首页。
    val saved = remember(sourceId) { app.container.browseSessions.get(sourceId) }
    val gridState = rememberLazyGridState(saved?.scrollIndex ?: 0, saved?.scrollOffset ?: 0)
    val scrollBehavior = TopAppBarDefaults.enterAlwaysScrollBehavior()

    var source by remember(sourceId) { mutableStateOf(app.container.sourceRepository.get(sourceId)) }
    var items by remember(sourceId) { mutableStateOf(saved?.items ?: emptyList()) }
    var page by remember(sourceId) { mutableIntStateOf(saved?.page ?: 1) }
    var loading by remember(sourceId) { mutableStateOf(saved == null) }
    var loadingMore by remember { mutableStateOf(false) }
    var error by remember(sourceId) { mutableStateOf(saved?.error) }
    var reloadKey by remember { mutableIntStateOf(0) }
    var openingUrl by remember { mutableStateOf<String?>(null) }
    var ended by remember(sourceId) { mutableStateOf(saved?.ended ?: false) }
    var searchOpen by remember { mutableStateOf(false) }
    val seenUrls = remember(sourceId) { (saved?.seenUrls ?: emptySet()).toMutableSet() }
    var currentPage by remember(sourceId) { mutableIntStateOf(saved?.currentPage ?: 1) }
    var categories by remember(sourceId) { mutableStateOf(saved?.categories ?: emptyList()) }
    var categoryState by remember(sourceId) {
        mutableStateOf(
            saved?.categoryState?.let { name -> CategoryState.values().firstOrNull { it.name == name } }
                ?: if (saved != null) CategoryState.EMPTY else CategoryState.LOADING,
        )
    }
    var categoryUrl by remember(sourceId) { mutableStateOf(saved?.categoryUrl) }
    var categoryName by remember(sourceId) { mutableStateOf(saved?.categoryName.orEmpty()) }
    var filterOpen by remember { mutableStateOf(false) }
    var skipInitialLoad by remember(sourceId) { mutableStateOf(saved != null) }
    var leaving by remember { mutableStateOf(false) }
    val hasCategories = remember(sourceId) { app.container.gateway.supportsCategories(sourceId) }
    val verificationVersion by app.container.gateway.verification.version.collectAsStateWithLifecycle()
    val verificationState = app.container.gateway.verificationState(sourceId)
    val showVerifyAction = app.container.gateway.supportsManualVerification(sourceId) ||
        verificationState.status != SourceVerificationState.STATUS_UNVERIFIED ||
        error?.contains("verification", ignoreCase = true) == true ||
        error?.contains("人工验证") == true

    val topInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 56.dp
    val title = sourceTitle.ifBlank { source?.name.orEmpty().ifBlank { "浏览源" } }
    val feedLabel = if (categoryUrl == null) "最新更新" else categoryName.ifBlank { "分类" }
    // 不再用「已加载 N 部 / 共 N 部」这类计数当状态；改为用户能据此操作的状态。
    val statusLine = buildString {
        append(feedLabel)
        append(" · ")
        append(
            when {
                loading && items.isEmpty() -> "正在加载"
                error != null -> "加载失败"
                ended -> "已到最后一页"
                else -> "向下滑动加载更多"
            },
        )
        if (currentPage > 1) append(" · 第 $currentPage 页")
    }

    fun loadCategories() {
        if (!app.container.gateway.supportsCategories(sourceId)) {
            categories = emptyList()
            categoryState = CategoryState.EMPTY
            return
        }
        categoryState = CategoryState.LOADING
        scope.launch {
            runCatching { app.container.gateway.categories(sourceId) }
                .onSuccess { result ->
                    val unique = LinkedHashMap<String, ListItem>()
                    result.items.forEach { item ->
                        val title = item.title.trim()
                        if (title.isNotBlank() && item.url.isNotBlank() && !unique.containsKey(item.url)) {
                            unique[item.url] = item.copy(title = title)
                        }
                    }
                    categories = unique.values.toList()
                    categoryState = if (categories.isEmpty()) CategoryState.EMPTY else CategoryState.READY
                }
                .onFailure {
                    categories = emptyList()
                    categoryState = CategoryState.FAILED
                }
        }
    }

    LaunchedEffect(sourceId) {
        // 有快照且分类已拿到时不再重复请求分类接口。
        if (saved == null || categories.isEmpty()) loadCategories()
    }

    // 从验证页返回且状态更新后，清掉旧失败并重新请求当前列表；首次组合不重复加载。
    var lastVerificationVersion by remember(sourceId) { mutableLongStateOf(verificationVersion) }
    LaunchedEffect(verificationVersion) {
        if (verificationVersion != lastVerificationVersion) {
            lastVerificationVersion = verificationVersion
            error = null
            if (page > 1) page = 1 else reloadKey++
        }
    }

    /** 切换「最新更新 / 某个分类」：立刻清空旧列表，回到第 1 页，避免旧内容挂在新标题下。 */
    fun selectFeed(url: String?, name: String) {
        if (categoryUrl == url) return
        categoryUrl = url
        categoryName = name
        items = emptyList()
        seenUrls.clear()
        ended = false
        error = null
        page = 1
        currentPage = 1
        loading = true
        reloadKey++
        scope.launch { gridState.scrollToItem(0) }
    }

    fun requestNext() {
        if (loading || loadingMore || ended || error != null) return
        page += 1
    }

    LaunchedEffect(sourceId, page, reloadKey, categoryUrl) {
        // 快照恢复时不发请求，直接沿用上次的列表与页数。
        if (skipInitialLoad) {
            skipInitialLoad = false
            loading = false
            return@LaunchedEffect
        }
        val feed = categoryUrl
        val more = page > 1
        if (more) loadingMore = true else loading = true
        error = null
        val started = Perf.now()
        try {
            val result = if (feed == null) {
                app.container.gateway.latest(sourceId, page)
            } else {
                app.container.gateway.categoryList(sourceId, feed, page)
            }
            val fresh = result.items.filter { item ->
                val key = item.url.ifBlank { item.title }.lowercase()
                key.isNotBlank() && seenUrls.add(key)
            }
            items = if (more) items + fresh else fresh
            currentPage = page
            source = app.container.sourceRepository.get(sourceId)
            if (!more) app.container.sourceRepository.touchUsed(sourceId)
            if (result.items.isEmpty() || fresh.isEmpty()) ended = true
            // 规则没有声明可翻页时直接结束，避免反复请求同一页。
            if (feed == null) {
                if (!app.container.gateway.supportsPaging(sourceId)) ended = true
            } else if (page == 1 && !app.container.gateway.supportsCategoryPaging(sourceId, feed)) {
                ended = true
            }
            Perf.mark(
                "browse.page",
                "feed=${feed ?: "latest"} p=$page got=${result.items.size} fresh=${fresh.size} ended=$ended url=${result.url}",
            )
        } catch (t: Throwable) {
            error = t.message ?: "加载失败"
        } finally {
            loading = false
            loadingMore = false
            if (!more) Perf.since("browse.items", started, "n=${items.size}")
        }
    }

    val shouldLoadMore by remember {
        derivedStateOf {
            val info = gridState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            info.totalItemsCount > 0 && last >= info.totalItemsCount - 4
        }
    }
    LaunchedEffect(shouldLoadMore, items.size, ended, error, loadingMore, categoryUrl) {
        if (shouldLoadMore && !loading && !loadingMore && !ended && error == null) requestNext()
    }

    // 进详情时 BrowseScreen 会离开组合，这里把当前进度存进内存快照；返回时直接恢复。
    DisposableEffect(sourceId) {
        onDispose {
            if (!leaving) {
                app.container.browseSessions.save(
                    sourceId,
                    BrowseSession(
                        items = items,
                        page = page,
                        currentPage = currentPage,
                        ended = ended,
                        error = error,
                        categoryUrl = categoryUrl,
                        categoryName = categoryName,
                        categories = categories,
                        categoryState = categoryState.name,
                        scrollIndex = gridState.firstVisibleItemIndex,
                        scrollOffset = gridState.firstVisibleItemScrollOffset,
                        seenUrls = seenUrls.toSet(),
                    ),
                )
            }
        }
    }

    fun openRemote(item: ListItem) {
        val src = source ?: return
        // 立即用列表已有数据建条目并进入详情；详情页再按 TTL 后台刷新
        val ref = app.container.workRepository.ensureWorkQuick(
            src, item.url, item.title, item.cover.orEmpty(),
        )
        onOpenEntry(ref.entryId)
    }

    /** 真正离开源内浏览：清掉快照，下次进入重新拉最新更新。 */
    fun leaveBrowse() {
        leaving = true
        app.container.browseSessions.clear(sourceId)
        onBack()
    }

    BackHandler(enabled = true) { if (searchOpen) searchOpen = false else leaveBrowse() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .nestedScroll(scrollBehavior.nestedScrollConnection),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // 顶栏是覆盖式（可随滚动收起）：内容从屏幕顶部开始排布，首屏用 contentPadding
            // 让出顶栏高度；滚动时这段 padding 会一起滚走，收起后不会留下空白遮挡。
            Box(modifier = Modifier.weight(1f)) {
                when {
                    loading && items.isEmpty() -> Box(
                        modifier = Modifier.fillMaxSize().padding(top = topInset),
                    ) {
                        LoadingBlock(if (categoryUrl == null) "正在读取最新更新…" else "正在读取「$categoryName」…")
                    }

                    error != null && items.isEmpty() -> Box(
                        modifier = Modifier.fillMaxSize().padding(top = topInset),
                    ) {
                        ErrorCard(
                            message = if (categoryUrl == null) "最新更新加载失败" else "分类加载失败",
                            detail = error,
                            onRetry = { reloadKey++ },
                        )
                    }

                    items.isEmpty() -> Box(
                        modifier = Modifier.fillMaxSize().padding(top = topInset),
                    ) {
                        EmptyState(
                            icon = Icons.Rounded.Search,
                            title = "这个源没有返回内容",
                            body = if (categoryUrl == null) {
                                "可能是选择器不匹配，试试在设置里检查规则。"
                            } else {
                                "这个分类下没有取到作品，换个分类或检查规则。"
                            },
                        )
                    }

                    else -> LazyVerticalGrid(
                        state = gridState,
                        columns = GridCells.Fixed(3),
                        contentPadding = PaddingValues(
                            start = 16.dp,
                            end = 16.dp,
                            top = topInset + 6.dp,
                            bottom = 28.dp,
                        ),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        items(items, key = { it.url.ifBlank { it.title } }) { item ->
                            BrowseCard(
                                item = item,
                                sourceId = sourceId,
                                loading = openingUrl == item.url,
                                onClick = { openRemote(item) },
                            )
                        }
                        item(span = { GridItemSpan(3) }) {
                            GridFooter(
                                error = error,
                                loadingMore = loadingMore,
                                ended = ended,
                                total = items.size,
                                onRetry = { error = null; reloadKey++ },
                                onLoadMore = { requestNext() },
                            )
                        }
                    }
                }
            }
        }

        // 顶栏收起后，列表会滚到状态栏下面；加一层与背景同色的遮罩，避免封面压在系统图标上。
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(WindowInsets.statusBars.asPaddingValues().calculateTopPadding())
                .background(MaterialTheme.colorScheme.surface),
        )

        TopAppBar(
            title = {
                Column {
                    Text(
                        title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        statusLine,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            },
            navigationIcon = {
                IconButton(onClick = { leaveBrowse() }) {
                    Icon(Icons.Rounded.ArrowBack, contentDescription = "返回")
                }
            },
            actions = {
                if (showVerifyAction) {
                    IconButton(onClick = {
                        val target = categoryUrl
                            ?: app.container.gateway.siteOf(sourceId)?.indexUrl
                        onVerify(sourceId, verificationStartUrl(target))
                    }) {
                        Icon(
                            Icons.Rounded.VerifiedUser,
                            contentDescription = "验证这个源",
                            tint = if (verificationState.status == SourceVerificationState.STATUS_INVALID) {
                                MaterialTheme.colorScheme.error
                            } else {
                                LocalContentColor.current
                            },
                        )
                    }
                }
                if (hasCategories) {
                    IconButton(onClick = { filterOpen = true }) {
                        Icon(
                            Icons.Rounded.Tune,
                            contentDescription = if (categoryUrl == null) "浏览分类" else "浏览分类（当前：$categoryName）",
                            tint = if (categoryUrl == null) {
                                LocalContentColor.current
                            } else {
                                MaterialTheme.colorScheme.primary
                            },
                        )
                    }
                }
                IconButton(onClick = { searchOpen = true }) {
                    Icon(Icons.Rounded.Search, contentDescription = "在这个源内搜索")
                }
            },
            scrollBehavior = scrollBehavior,
            modifier = Modifier.align(Alignment.TopCenter),
        )

        if (searchOpen) {
            SourceSearchPane(
                sourceId = sourceId,
                sourceName = title,
                onClose = { searchOpen = false },
                onOpenEntry = onOpenEntry,
                onToast = onToast,
            )
        }

        if (filterOpen) {
            CategorySheet(
                sourceName = title,
                categories = categories,
                state = categoryState,
                selectedUrl = categoryUrl,
                onSelect = { item ->
                    selectFeed(item?.url, item?.title.orEmpty())
                    filterOpen = false
                },
                onRetry = { loadCategories() },
                onDismiss = { filterOpen = false },
            )
        }
    }
}

/**
 * 源内分类选择（Mihon 式）。
 *
 * 分类入口收在顶栏的筛选按钮里，点开才用底部弹层选择；列表区域不再有常驻横条，
 * 下滑时不会遮挡内容。弹层内「最新」与站点分类按站点顺序平铺，选中即切换列表并关闭。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun CategorySheet(
    sourceName: String,
    categories: List<ListItem>,
    state: CategoryState,
    selectedUrl: String?,
    onSelect: (ListItem?) -> Unit,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        dragHandle = { BottomSheetDefaults.DragHandle() },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
        ) {
            Text(
                "浏览分类",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                sourceName,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(14.dp))
            when (state) {
                CategoryState.LOADING -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "正在读取分类…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                CategoryState.FAILED -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "分类读取失败",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(onClick = onRetry) { Text("重试") }
                }

                CategoryState.EMPTY -> Text(
                    "该源没有提供分类，仍可按最新更新浏览。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                CategoryState.READY -> Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        CategoryChip(
                            label = "最新",
                            selected = selectedUrl == null,
                            onClick = { onSelect(null) },
                        )
                        categories.forEach { category ->
                            CategoryChip(
                                label = category.title,
                                selected = selectedUrl == category.url,
                                onClick = { onSelect(category) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CategoryChip(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        shape = RoundedCornerShape(999.dp),
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
            selectedLabelColor = MaterialTheme.colorScheme.primary,
        ),
        border = null,
    )
}

/**
 * 源内搜索层级。
 *
 * 独立覆盖在浏览列表之上，所以关闭搜索时原列表的条目与滚动位置天然保留。
 * 内容是「最近搜索 → 结果计数 → 结果/空态」三段，参考 Mihon 的源内搜索与 Kotatsu 的搜索历史。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun SourceSearchPane(
    sourceId: String,
    sourceName: String,
    onClose: () -> Unit,
    onOpenEntry: (Long) -> Unit,
    onToast: (String) -> Unit,
) {
    val app = rememberApp()
    val prefs = app.container.preferences
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = remember { FocusRequester() }
    val gridState = rememberLazyGridState()

    var keyword by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var items by remember { mutableStateOf<List<ListItem>>(emptyList()) }
    var page by remember { mutableIntStateOf(0) }
    var currentPage by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(false) }
    var loadingMore by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var ended by remember { mutableStateOf(false) }
    var openingUrl by remember { mutableStateOf<String?>(null) }
    var reloadKey by remember { mutableIntStateOf(0) }
    var recents by remember { mutableStateOf(prefs.recentSearches(sourceId)) }
    val seenUrls = remember { mutableSetOf<String>() }

    fun submit(text: String = keyword) {
        val q = text.trim()
        if (q.isEmpty()) return
        keyboard?.hide()
        keyword = q
        query = q
        page = 1
        currentPage = 0
        items = emptyList()
        seenUrls.clear()
        ended = false
        error = null
        prefs.addRecentSearch(sourceId, q)
        recents = prefs.recentSearches(sourceId)
        reloadKey++
    }

    fun requestNext() {
        if (query.isBlank() || loading || loadingMore || ended || error != null) return
        page += 1
    }

    LaunchedEffect(query, page, reloadKey) {
        if (query.isBlank() || page < 1) return@LaunchedEffect
        val more = page > 1
        if (more) loadingMore = true else loading = true
        error = null
        try {
            val result = app.container.gateway.search(sourceId, query, page)
            val fresh = result.items.filter { item ->
                val key = item.url.ifBlank { item.title }.lowercase()
                key.isNotBlank() && seenUrls.add(key)
            }
            items = if (more) items + fresh else fresh
            currentPage = page
            if (result.items.isEmpty() || fresh.isEmpty()) ended = true
        } catch (t: Throwable) {
            error = t.message ?: "搜索失败"
        } finally {
            loading = false
            loadingMore = false
        }
    }

    val shouldLoadMore by remember {
        derivedStateOf {
            val info = gridState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            info.totalItemsCount > 0 && last >= info.totalItemsCount - 4
        }
    }
    LaunchedEffect(shouldLoadMore, items.size, ended, error, loadingMore, query) {
        if (query.isNotBlank() && shouldLoadMore && !loading && !loadingMore && !ended && error == null) {
            requestNext()
        }
    }

    LaunchedEffect(Unit) {
        Perf.mark("browse.open", "source=$sourceId")
    }

    LaunchedEffect(Unit) {
        focus.requestFocus()
        delay(120)
        keyboard?.show()
    }

    fun openRemote(item: ListItem) {
        val src = app.container.sourceRepository.get(sourceId) ?: return
        val ref = app.container.workRepository.ensureWorkQuick(
            src, item.url, item.title, item.cover.orEmpty(),
        )
        onOpenEntry(ref.entryId)
    }

    val countText = if (ended && items.isNotEmpty()) "共 ${items.size} 部" else "已加载 ${items.size} 部"

    Surface(
        modifier = Modifier
            .fillMaxSize()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {},
            ),
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 4.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onClose) {
                    Icon(Icons.Rounded.ArrowBack, contentDescription = "退出搜索")
                }
                AppSearchField(
                    value = keyword,
                    onValueChange = { keyword = it },
                    placeholder = "在「${sourceName.take(10)}」内搜索",
                    onSearch = { submit() },
                    focusRequester = focus,
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp),
                )
            }

            if (query.isBlank()) {
                if (recents.isEmpty()) {
                    Text(
                        "输入关键词，搜索「$sourceName」内的作品",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 40.dp),
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 4.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "最近搜索",
                                style = MaterialTheme.typography.titleSmall,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = {
                                prefs.clearRecentSearches(sourceId)
                                recents = emptyList()
                            }) {
                                Text("清除")
                            }
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(0.dp),
                        ) {
                            recents.forEach { word ->
                                AssistChip(
                                    onClick = { submit(word) },
                                    label = { Text(word) },
                                )
                            }
                        }
                    }
                }
            } else {
                Text(
                    "“$query” · $countText",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 2.dp, bottom = 6.dp),
                )
                when {
                    loading -> LoadingBlock("正在搜索…")
                    error != null && items.isEmpty() -> ErrorCard(
                        message = "搜索失败",
                        detail = error,
                        onRetry = { reloadKey++ },
                    )
                    items.isEmpty() -> EmptyState(
                        icon = Icons.Rounded.Search,
                        title = "没有找到“$query”",
                        body = "换个关键词试试；部分源本身不支持站内搜索。",
                    )
                    else -> LazyVerticalGrid(
                        state = gridState,
                        columns = GridCells.Fixed(3),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 28.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        items(items, key = { it.url.ifBlank { it.title } }) { item ->
                            BrowseCard(
                                item = item,
                                sourceId = sourceId,
                                loading = openingUrl == item.url,
                                onClick = { openRemote(item) },
                            )
                        }
                        item(span = { GridItemSpan(3) }) {
                            GridFooter(
                                error = error,
                                loadingMore = loadingMore,
                                ended = ended,
                                total = items.size,
                                onRetry = { error = null; reloadKey++ },
                                onLoadMore = { requestNext() },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GridFooter(
    error: String?,
    loadingMore: Boolean,
    ended: Boolean,
    total: Int,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        when {
            error != null -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    "本页加载失败",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                )
                TextButton(onClick = onRetry) { Text("重试") }
            }
            loadingMore -> Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text("正在加载更多…", style = MaterialTheme.typography.labelSmall)
            }
            ended -> Text(
                "— 已经到底了 · 共 $total 部 —",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            else -> TextButton(onClick = onLoadMore) { Text("继续加载") }
        }
    }
}

@Composable
private fun BrowseCard(item: ListItem, sourceId: String, loading: Boolean, onClick: () -> Unit) {
    Column(
        // 圆角只作用于封面图（CoverImage 内部裁剪），外层不能再 clip，
        // 否则卡片底部圆角会把标题文字的左下角一起裁掉。
        modifier = Modifier.clickable(enabled = !loading, onClick = onClick),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(0.73f),
        ) {
            CoverImage(
                url = item.cover,
                sourceId = sourceId,
                modifier = Modifier.fillMaxSize(),
            )
            if (loading) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color.Black.copy(alpha = 0.42f)),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = Color.White)
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            item.title,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (item.author.isNotBlank()) {
            Text(
                item.author,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
