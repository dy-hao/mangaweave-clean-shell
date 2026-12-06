package app.mangaweave.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.mangaweave.data.Chapter
import app.mangaweave.data.SourceEntry
import app.mangaweave.data.Work
import app.mangaweave.data.WorkRepository
import app.mangaweave.rule.DetailItem
import app.mangaweave.ui.components.CoverImage
import app.mangaweave.ui.components.ErrorCard
import app.mangaweave.ui.components.LoadingBlock
import app.mangaweave.ui.components.Pill
import app.mangaweave.ui.components.rememberApp
import app.mangaweave.util.Perf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.runtime.rememberCoroutineScope

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DetailScreen(
    entryId: Long,
    onBack: () -> Unit,
    onRead: (entryId: Long, chapterId: Long, page: Int) -> Unit,
    onMigrate: (workId: String) -> Unit,
    onToast: (String) -> Unit,
) {
    val app = rememberApp()
    val works = app.container.workRepository
    val scope = rememberCoroutineScope()

    var activeEntryId by remember(entryId) { mutableStateOf(entryId) }
    var tick by remember { mutableIntStateOf(0) }
    var work by remember { mutableStateOf<Work?>(null) }
    var entries by remember { mutableStateOf<List<SourceEntry>>(emptyList()) }
    var chapters by remember { mutableStateOf<List<Chapter>>(emptyList()) }
    var detail by remember { mutableStateOf<DetailItem?>(null) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var descriptionExpanded by remember { mutableStateOf(false) }
    var forceRefresh by remember { mutableIntStateOf(0) }

    val lifecycleOwner = LocalLifecycleOwner.current
    // navigation-compose 的每个 destination 都是独立 LifecycleOwner：进入详情页时会立刻
    // 收到一次 ON_RESUME。若这里无条件 tick++，会把刚发起的详情请求取消并从头再来
    // （慢源/渲染源表现为「等不到章节，点重试才出来」）。只跳过第一次，返回阅读页后的刷新保留。
    var firstResume by remember { mutableStateOf(true) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                if (firstResume) firstResume = false else tick++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(activeEntryId, tick, forceRefresh) {
        Perf.mark("detail.open", "entry=$activeEntryId")
        val entry = works.entryById(activeEntryId)
        if (entry == null) {
            error = "源记录不存在"
            loading = false
            return@LaunchedEffect
        }
        // 换源后主源已变化：跟随主源重新加载，避免停留在旧的失效源上
        val primary = works.primaryEntry(entry.workId)
        if (primary != null && primary.id != activeEntryId) {
            activeEntryId = primary.id
            return@LaunchedEffect
        }
        work = works.getWork(entry.workId)
        entries = works.entriesForWork(entry.workId)
        chapters = works.chapters(entry.id)
        app.container.sourceRepository.touchUsed(entry.sourceId)
        Perf.mark("detail.chapters.local", "n=${chapters.size}")
        error = null
        // TTL 内且本地已有章节：直接用缓存渲染，不重复打详情接口
        val ttlKey = "detail:${entry.id}"
        if (chapters.isNotEmpty() &&
            !app.container.refreshGuard.shouldRefresh(ttlKey, force = forceRefresh > 0)
        ) {
            loading = false
            Perf.mark("detail.refresh.skip", "entry=${entry.id}")
            return@LaunchedEffect
        }
        loading = true
        val syncStarted = Perf.now()
        try {
            val loaded = app.container.gateway.detail(entry.sourceId, entry.remoteUrl)
            detail = loaded
            // 只写入真实章节；解析不到时保持空列表，由空态提示用户修规则/换源，
            // 不能伪造「开始阅读」这类占位章节。
            works.syncChapters(entry.id, loaded.chapters)
            if (loaded.title.isNotBlank()) {
                // 换源/站点改版后，用最新详情刷新作品封面与元数据
                works.updateWorkMeta(entry.workId, loaded)
                app.container.sourceRepository.recordEvent(entry.sourceId, "ok", "详情解析成功")
            }
            chapters = works.chapters(entry.id)
            work = works.getWork(entry.workId)
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (t: Throwable) {
            // 刷新失败保留已显示的章节与元数据，只提示可重试
            error = t.message ?: "加载失败"
            app.container.refreshGuard.invalidate(ttlKey)
            chapters = works.chapters(entry.id)
        } finally {
            loading = false
            Perf.since("detail.chapters.synced", syncStarted, "n=${chapters.size}")
        }
    }

    // 打开详情并看到本地章节即视为「已阅读更新」：清除书架角标，不改动检测基线。
    LaunchedEffect(activeEntryId, chapters.size, work?.id) {
        val workId = work?.id ?: return@LaunchedEffect
        if (chapters.isEmpty()) return@LaunchedEffect
        withContext(Dispatchers.IO) {
            app.container.workUpdateRepository.acknowledge(workId)
        }
        works.invalidate()
    }

    val progress = work?.let { works.progressOf(it.id) }
    val currentEntry = entries.firstOrNull { it.id == activeEntryId }
    val chapterAscending by app.container.preferences.chapterAscending.collectAsStateWithLifecycle()
    val orderedChapters = remember(chapters, chapterAscending) {
        if (chapterAscending) chapters.sortedBy { it.number } else chapters.sortedByDescending { it.number }
    }
    val nextUnread = remember(chapters, progress) {
        if (chapters.isEmpty()) null
        else chapters.filter { !it.read }.minByOrNull { it.number } ?: chapters.maxByOrNull { it.number }
    }
    val resumeChapter = remember(chapters, progress) {
        progress?.let { p -> chapters.firstOrNull { it.id == p.chapterId } } ?: nextUnread
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // 背景封面 + 渐变
        if (work?.coverUrl?.isNotBlank() == true) {
            CoverImage(
                url = work?.coverUrl,
                sourceId = currentEntry?.sourceId,
                corner = 0.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(300.dp),
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(340.dp)
                .background(
                    Brush.verticalGradient(
                        0f to Color.Transparent,
                        0.45f to MaterialTheme.colorScheme.background.copy(alpha = 0.75f),
                        1f to MaterialTheme.colorScheme.background,
                    ),
                ),
        )

        LazyColumn(modifier = Modifier.fillMaxSize()) {
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Rounded.ArrowBack, contentDescription = "返回")
                    }
                    Spacer(Modifier.weight(1f))
                    IconButton(
                        onClick = {
                            val w = work ?: return@IconButton
                            works.setFavorite(w.id, !w.favorite)
                            work = works.getWork(w.id)
                            onToast(if (!w.favorite) "已加入书架" else "已移出书架")
                        },
                    ) {
                        Icon(
                            if (work?.favorite == true) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
                            contentDescription = "收藏",
                            tint = if (work?.favorite == true) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }

            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                ) {
                    CoverImage(
                        url = work?.coverUrl,
                        sourceId = currentEntry?.sourceId,
                        modifier = Modifier
                            .width(112.dp)
                            .height(152.dp),
                        corner = 16.dp,
                    )
                    Spacer(Modifier.width(16.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            work?.title.orEmpty().ifBlank { "加载中…" },
                            style = MaterialTheme.typography.headlineMedium,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            work?.author?.takeIf { it.isNotBlank() } ?: "作者未知",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(10.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (work?.status?.isNotBlank() == true) Pill(work?.status.orEmpty())
                            work?.categories?.split(',', '，', '/')?.map { it.trim() }?.filter { it.isNotEmpty() }?.take(3)?.forEach {
                                Pill(it, MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "来源：${currentEntry?.sourceName.orEmpty().ifBlank { "未知源" }}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(
                        onClick = {
                            val chapter = resumeChapter
                            if (chapter == null) {
                                onToast("还没有解析到章节")
                            } else {
                                val page = if (progress?.chapterId == chapter.id) progress.page else chapter.lastPage
                                onRead(activeEntryId, chapter.id, page)
                            }
                        },
                        enabled = resumeChapter != null,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(52.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                        ),
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            if (progress != null) "继续阅读 · ${progress.chapterName.take(12)}" else "开始阅读",
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    FilledTonalButton(
                        onClick = { work?.let { onMigrate(it.id) } },
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.height(52.dp),
                    ) {
                        Icon(Icons.Rounded.SwapHoriz, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("换源")
                    }
                }
            }

            if (error != null) {
                item {
                    ErrorCard(
                        message = "当前源加载失败",
                        detail = error,
                        retryLabel = "重试",
                        onRetry = { tick++ },
                        secondaryLabel = "换源",
                        onSecondary = { work?.let { onMigrate(it.id) } },
                    )
                }
            }

            item {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("来源", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                            Text(
                                "${entries.size} 个",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            entries.forEach { entry ->
                                val selected = entry.id == activeEntryId
                                Surface(
                                    color = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
                                    else MaterialTheme.colorScheme.surfaceVariant,
                                    contentColor = if (selected) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                                    shape = RoundedCornerShape(999.dp),
                                    modifier = Modifier.clickable {
                                        if (entry.id != activeEntryId) {
                                            activeEntryId = entry.id
                                            entries.firstOrNull { it.workId == entry.workId }?.let {
                                                works.setPrimary(it.workId, entry.id)
                                            }
                                        }
                                    },
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        if (selected) {
                                            Icon(Icons.Rounded.CheckCircle, contentDescription = null, modifier = Modifier.size(14.dp))
                                            Spacer(Modifier.width(5.dp))
                                        }
                                        Text(entry.sourceName.ifBlank { "源 ${entry.sourceId.take(4)}" }, style = MaterialTheme.typography.labelLarge)
                                    }
                                }
                            }
                            Surface(
                                color = Color.Transparent,
                                contentColor = MaterialTheme.colorScheme.primary,
                                shape = RoundedCornerShape(999.dp),
                                border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                modifier = Modifier.clickable { work?.let { onMigrate(it.id) } },
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(14.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("添加源", style = MaterialTheme.typography.labelLarge)
                                }
                            }
                        }
                    }
                }
            }

            if (!work?.description.isNullOrBlank()) {
                item {
                    Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp)) {
                        Text(
                            work?.description.orEmpty(),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = if (descriptionExpanded) 40 else 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                        TextButton(onClick = { descriptionExpanded = !descriptionExpanded }, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
                            Text(if (descriptionExpanded) "收起" else "展开简介", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }

            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("章节", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    Text(
                        if (loading) "同步中…" else "共 ${chapters.size} 话",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(
                        onClick = {
                            app.container.preferences.setChapterAscending(!chapterAscending)
                            onToast(if (!chapterAscending) "章节已切换为正序" else "章节已切换为倒序")
                        },
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp),
                    ) {
                        Icon(Icons.Rounded.SwapVert, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(2.dp))
                        Text(
                            if (chapterAscending) "正序" else "倒序",
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
            }

            if (error != null && chapters.isNotEmpty()) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "刷新失败：${error}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.weight(1f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        TextButton(onClick = { forceRefresh++ }) { Text("重试") }
                    }
                }
            }

            if (loading && chapters.isEmpty()) {
                item { LoadingBlock("正在解析章节…") }
            } else if (chapters.isEmpty()) {
                item {
                    Text(
                        "没有解析到章节。可能是规则选择器不匹配，试试编辑规则或换源。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                    )
                }
            } else {
                items(orderedChapters, key = { it.id }) { chapter ->
                    ChapterRow(
                        chapter = chapter,
                        onClick = {
                            val page = if (progress?.chapterId == chapter.id) progress.page else chapter.lastPage
                            onRead(activeEntryId, chapter.id, page)
                        },
                    )
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant,
                        modifier = Modifier.padding(horizontal = 20.dp),
                    )
                }
            }

            item { Spacer(Modifier.height(30.dp)) }
        }
    }
}

@Composable
private fun ChapterRow(chapter: Chapter, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(30.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                // 只有标题里真的带章节号才显示数字；「序章」「番外」这类不加臆造编号。
                WorkRepository.parseChapterNumber(chapter.title)?.let { n ->
                    if (n % 1.0 == 0.0) n.toInt().toString() else n.toString()
                } ?: "·",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(12.dp))
        Text(
            chapter.title,
            style = MaterialTheme.typography.bodyLarge,
            color = if (chapter.read) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (chapter.read) {
            Spacer(Modifier.width(6.dp))
            Icon(
                Icons.Rounded.CheckCircle,
                contentDescription = "已读",
                modifier = Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f),
            )
        }
        if (chapter.lastPage > 0 && !chapter.read) {
            Spacer(Modifier.width(8.dp))
            Text(
                "第 ${chapter.lastPage + 1} 页",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
