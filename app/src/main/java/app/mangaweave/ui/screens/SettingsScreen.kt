package app.mangaweave.ui.screens

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoMode
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.mangaweave.R
import app.mangaweave.data.ReaderMode
import app.mangaweave.data.ReadingDirection
import app.mangaweave.data.SourceInfo
import app.mangaweave.data.ThemeMode
import app.mangaweave.ui.components.GroupCard
import app.mangaweave.ui.components.GroupDivider
import app.mangaweave.ui.components.Pill
import app.mangaweave.ui.components.ScreenHeader
import app.mangaweave.ui.components.rememberApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 设置页。
 *
 * 信息层级固定为三层：页面大标题（ScreenHeader）→ 分组标题（SectionLabel）→ 分组卡片内的行。
 * 同类设置全部收进同一张卡片，行与行之间用缩进分隔线，避免「有的设置是卡片、有的是裸行」。
 */
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onOpenSource: (String) -> Unit,
    onAddSource: () -> Unit,
    onToast: (String) -> Unit,
) {
    val app = rememberApp()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sources by app.container.sourceRepository.sourcesFlow.collectAsStateWithLifecycle()
    val works by app.container.workRepository.libraryFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val history by app.container.historyRepository.historyFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val chapterAscending by app.container.preferences.chapterAscending.collectAsStateWithLifecycle()
    val readingDirection by app.container.preferences.readingDirection.collectAsStateWithLifecycle()
    val defaultReaderMode by app.container.preferences.defaultReaderMode.collectAsStateWithLifecycle()
    val volumeKeyPaging by app.container.preferences.volumeKeyPaging.collectAsStateWithLifecycle()
    val themeMode by app.container.preferences.themeMode.collectAsStateWithLifecycle()
    val autoSyncEnabled by app.container.preferences.autoSyncEnabled.collectAsStateWithLifecycle()
    val feedUrl by app.container.preferences.feedUrl.collectAsStateWithLifecycle()
    val lastSyncAt by app.container.preferences.lastSyncAt.collectAsStateWithLifecycle()
    val lastSyncStatus by app.container.preferences.lastSyncStatus.collectAsStateWithLifecycle()
    val updatesEnabled by app.container.preferences.updatesEnabled.collectAsStateWithLifecycle()
    val lastUpdateCheckAt by app.container.preferences.lastUpdateCheckAt.collectAsStateWithLifecycle()
    val lastUpdateCheckStatus by app.container.preferences.lastUpdateCheckStatus.collectAsStateWithLifecycle()
    var syncing by remember { mutableStateOf(false) }
    var checkingUpdates by remember { mutableStateOf(false) }
    val systemDark = isSystemInDarkTheme()
    var confirmClear by remember { mutableStateOf(false) }
    // 源较多时先只展示前几个，避免设置页被源列表占满、把外观/阅读推到很下面。
    var showAllSources by remember { mutableStateOf(false) }
    val visibleSources = if (showAllSources || sources.size <= 5) sources else sources.take(5)

    BackHandler { onBack() }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                val json = app.container.backupRepository.exportJson()
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { it.write(json.toByteArray(Charsets.UTF_8)) }
                        ?: error("无法写入文件")
                }
            }.onSuccess { onToast("备份已导出") }
                .onFailure { onToast("导出失败：${it.message}") }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                val text = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                        ?: error("无法读取文件")
                }
                app.container.backupRepository.importJson(text)
            }.onSuccess { result ->
                app.container.builtinSeeder.seed()
                onToast("已导入 ${result.sources} 个源、${result.works} 部作品")
            }.onFailure { onToast("导入失败：${it.message}") }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding(),
    ) {
        ScreenHeader(
            title = "设置",
            subtitle = "${sources.size} 个源 · ${works.size} 部收藏 · ${history.size} 条历史",
            onBack = onBack,
            actions = {
                IconButton(onClick = onAddSource) {
                    Icon(Icons.Rounded.Add, contentDescription = "添加源", tint = MaterialTheme.colorScheme.primary)
                }
            },
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 28.dp),
        ) {
            item {
                SectionLabel(
                    "源管理",
                    if (sources.isEmpty()) "还没有源" else "${sources.count { it.enabled }} / ${sources.size} 个已启用",
                )
            }
            item {
                GroupCard {
                    if (sources.isEmpty()) {
                        Text(
                            "还没有添加源。点右上角 + 或下面的「添加源」，粘贴网址即可自动生成规则。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                        )
                        GroupDivider(startIndent = 16.dp)
                    } else {
                        visibleSources.forEachIndexed { index, source ->
                            if (index > 0) GroupDivider()
                            SourceRow(
                                source = source,
                                workCount = app.container.workRepository.workCountForSource(source.id),
                                builtinUpdate = app.container.builtinSources.hasUpdate(source),
                                onClick = { onOpenSource(source.id) },
                                onToggle = { enabled ->
                                    app.container.sourceRepository.setEnabled(source.id, enabled)
                                    app.container.gateway.invalidate(source.id)
                                },
                            )
                        }
                        if (sources.size > 5) {
                            GroupDivider()
                            SettingRow(
                                icon = if (showAllSources) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                title = if (showAllSources) "收起源列表" else "展开全部 ${sources.size} 个源",
                                subtitle = if (showAllSources) "只显示前 5 个" else "当前显示前 5 个",
                                trailingChevron = false,
                                onClick = { showAllSources = !showAllSources },
                            )
                        }
                        GroupDivider()
                    }
                    SettingRow(
                        icon = Icons.Rounded.Add,
                        title = "添加源",
                        subtitle = "粘贴网址，自动探测列表 / 详情 / 章节 / 图片",
                        trailingChevron = true,
                        onClick = onAddSource,
                    )
                }
            }

            item { SectionLabel("远程源同步", if (autoSyncEnabled) "已开启" else "已关闭") }
            item {
                GroupCard {
                    SettingSwitchRow(
                        icon = Icons.Rounded.CloudSync,
                        title = "自动同步源规则",
                        subtitle = if (autoSyncEnabled) {
                            "启动时检查一次，之后每 6 小时同步远程 feed"
                        } else {
                            "已关闭，只能用下面的「立即同步」手动更新"
                        },
                        checked = autoSyncEnabled,
                        onCheckedChange = { app.container.preferences.setAutoSyncEnabled(it) },
                    )
                    GroupDivider(startIndent = 16.dp)
                    SettingRow(
                        icon = Icons.Rounded.Sync,
                        title = if (syncing) "正在同步…" else "立即同步",
                        subtitle = if (syncing) {
                            "正在拉取远程 feed 并合并最新规则"
                        } else {
                            syncStatusText(lastSyncAt, lastSyncStatus)
                        },
                        trailingChevron = !syncing,
                        onClick = {
                            if (syncing) return@SettingRow
                            syncing = true
                            scope.launch {
                                val result = withContext(Dispatchers.IO) {
                                    app.container.feedSync.sync("manual")
                                }
                                syncing = false
                                onToast(
                                    if (result.ok) "同步完成：${result.summary()}"
                                    else "同步失败：${result.error}",
                                )
                            }
                        },
                    )
                    GroupDivider(startIndent = 16.dp)
                    SettingRow(
                        icon = Icons.Rounded.Public,
                        title = "远程 feed",
                        subtitle = feedUrl,
                        trailingChevron = false,
                        onClick = { onToast("同步地址：$feedUrl") },
                    )
                }
            }

            item { SectionLabel("收藏更新", if (updatesEnabled) "已开启" else "已关闭") }
            item {
                GroupCard {
                    SettingSwitchRow(
                        icon = Icons.Rounded.CloudSync,
                        title = "自动检测收藏更新",
                        subtitle = if (updatesEnabled) {
                            "书架可见时约 30 分钟一次；代理源由服务器代测，失败静默回退"
                        } else {
                            "已关闭；仍可用下面的「立即检测」手动检查"
                        },
                        checked = updatesEnabled,
                        onCheckedChange = { app.container.preferences.setUpdatesEnabled(it) },
                    )
                    GroupDivider(startIndent = 16.dp)
                    SettingRow(
                        icon = Icons.Rounded.Sync,
                        title = if (checkingUpdates) "正在检测…" else "立即检测收藏更新",
                        subtitle = if (checkingUpdates) {
                            "一条请求交给服务器，失败后才本地回退"
                        } else {
                            updateStatusText(lastUpdateCheckAt, lastUpdateCheckStatus)
                        },
                        trailingChevron = !checkingUpdates,
                        onClick = {
                            if (checkingUpdates) return@SettingRow
                            checkingUpdates = true
                            scope.launch {
                                val report = withContext(Dispatchers.IO) {
                                    app.container.updateChecker.checkIfDue(force = true)
                                }
                                checkingUpdates = false
                                onToast(report?.summary() ?: "更新检测已有任务在运行")
                            }
                        },
                    )
                    GroupDivider(startIndent = 16.dp)
                    SettingRow(
                        icon = Icons.Rounded.Public,
                        title = "更新检测服务",
                        subtitle = app.container.updateChecker.serverUrl(),
                        trailingChevron = false,
                        onClick = { onToast("检测地址：${app.container.updateChecker.serverUrl()}") },
                    )
                }
            }

            item { SectionLabel("外观") }
            item {
                GroupCard {
                    SettingChoiceRow(
                        icon = Icons.Rounded.AutoMode,
                        title = "主题",
                        subtitle = when (themeMode) {
                            ThemeMode.SYSTEM -> "跟随系统（当前${if (systemDark) "深色" else "浅色"}）"
                            ThemeMode.LIGHT -> "始终浅色，不随系统变化"
                            ThemeMode.DARK -> "始终深色，不随系统变化"
                        },
                    ) {
                        ThemeMode.entries.forEach { item ->
                            SettingChip(
                                label = item.label,
                                selected = themeMode == item,
                                onClick = { app.container.preferences.setThemeMode(item) },
                            )
                        }
                    }
                }
            }

            item { SectionLabel("阅读") }
            item {
                GroupCard {
                    SettingChoiceRow(
                        icon = Icons.Rounded.SwapVert,
                        title = "阅读方向",
                        subtitle = "日漫选从右往左；作品内也可单独切换",
                    ) {
                        ReadingDirection.entries.forEach { item ->
                            SettingChip(
                                label = item.label,
                                selected = readingDirection == item,
                                onClick = { app.container.preferences.setReadingDirection(item) },
                            )
                        }
                    }
                    GroupDivider(startIndent = 16.dp)
                    SettingChoiceRow(
                        icon = Icons.Rounded.AutoStories,
                        title = "默认浏览方式",
                        subtitle = "未单独设置过的作品使用这里的默认值",
                    ) {
                        ReaderMode.entries.forEach { item ->
                            SettingChip(
                                label = item.label,
                                selected = defaultReaderMode == item,
                                onClick = { app.container.preferences.setDefaultReaderMode(item) },
                            )
                        }
                    }
                    GroupDivider(startIndent = 16.dp)
                    SettingSwitchRow(
                        icon = Icons.AutoMirrored.Rounded.VolumeUp,
                        title = "音量键翻页",
                        subtitle = if (volumeKeyPaging) {
                            "音量下 下一页，音量上 上一页，不改变系统音量"
                        } else {
                            "关闭后音量键恢复调节系统音量"
                        },
                        checked = volumeKeyPaging,
                        onCheckedChange = { app.container.preferences.setVolumeKeyPaging(it) },
                    )
                    GroupDivider(startIndent = 16.dp)
                    SettingSwitchRow(
                        icon = Icons.AutoMirrored.Rounded.Sort,
                        title = "章节正序排列",
                        subtitle = if (chapterAscending) "从第 1 话开始向后排列" else "最新话在前，向下回溯",
                        checked = chapterAscending,
                        onCheckedChange = { app.container.preferences.setChapterAscending(it) },
                    )
                }
            }

            item { SectionLabel("数据") }
            item {
                GroupCard {
                    SettingRow(
                        icon = Icons.Rounded.FileDownload,
                        title = "导出备份",
                        subtitle = "源规则、书架、进度与历史导出为 JSON",
                        trailingChevron = true,
                        onClick = {
                            val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.getDefault()).format(Date())
                            exportLauncher.launch("mangaweave-backup-$stamp.json")
                        },
                    )
                    GroupDivider()
                    SettingRow(
                        icon = Icons.Rounded.FileUpload,
                        title = "导入备份",
                        subtitle = "从 JSON 恢复，已存在的条目会被覆盖",
                        trailingChevron = true,
                        onClick = {
                            importLauncher.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
                        },
                    )
                    GroupDivider()
                    SettingRow(
                        icon = Icons.Rounded.DeleteSweep,
                        title = "清空阅读历史",
                        subtitle = "只删历史列表，书架与阅读进度不受影响",
                        trailingChevron = true,
                        onClick = { confirmClear = true },
                    )
                }
            }

            item { SectionLabel("关于") }
            item {
                GroupCard {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Image(
                                painter = painterResource(R.drawable.ic_logo),
                                contentDescription = null,
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(RoundedCornerShape(12.dp)),
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("喵漫", style = MaterialTheme.typography.titleMedium)
                                    Spacer(Modifier.width(8.dp))
                                    Pill("1.0.0")
                                }
                                Text(
                                    "自定义源漫画阅读器",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "内置动漫屋、G社漫画、漫画100、腾讯动漫、BiliManga、92漫画、18manga、3Hentai、MangaRead、Kemono 共 10 个源规则，并可订阅远程源（拷贝漫画、WEBTOON 繁中等）。支持书架与历史、跨源聚合搜索、章节换源（7 天内可撤销）和远程源同步。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "阅读器提供整页 / 双页 / 条漫三种模式、左右阅读方向、音量键翻页、渐进加载与前后章无缝衔接，页面和图片缓存在本机。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "规则协议对齐 Yealico SiteRule（JSON + CSS/JSONPath 选择器 + 函数链 + 占位符），需要 JS / 验证的站点交给内置 WebView 渲染；不兼容 Tachiyomi 扩展 APK。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "数据全部保存在本机 SQLite，可随时导出；卸载前请先备份。",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("清空全部历史？") },
            text = { Text("该操作只删除历史列表，不影响书架与阅读进度。") },
            confirmButton = {
                TextButton(onClick = {
                    app.container.historyRepository.clear()
                    confirmClear = false
                    onToast("历史已清空")
                }) { Text("清空") }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("取消") } },
        )
    }
}

/** 「上次同步：12-03 18:52 · 成功：新增 0 / 更新 2 / 已是最新 10」；从未同步时只显示时间占位。 */
private fun syncStatusText(lastAt: Long, status: String): String {
    val time = if (lastAt > 0) {
        SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(lastAt))
    } else {
        "从未同步"
    }
    return if (status.isBlank()) "上次同步：$time" else "上次同步：$time · $status"
}

private fun updateStatusText(lastAt: Long, status: String): String {
    val time = if (lastAt > 0) {
        SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(lastAt))
    } else {
        "从未检测"
    }
    return if (status.isBlank()) "上次检测：$time" else "上次检测：$time · $status"
}

/** 分组标题：位于每张卡片上方，颜色与主题色一致，和行标题形成两级层级。 */
@Composable
private fun SectionLabel(title: String, trailing: String? = null) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f),
        )
        if (trailing != null) {
            Text(
                trailing,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SourceRow(
    source: SourceInfo,
    workCount: Int,
    builtinUpdate: Boolean,
    onClick: () -> Unit,
    onToggle: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .heightIn(min = 58.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                source.name.take(1).ifBlank { "源" },
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    source.name,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(Modifier.width(6.dp))
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(
                            when (source.health) {
                                "ok" -> Color(0xFF57D9A3)
                                "warn" -> Color(0xFFFFC466)
                                "broken" -> Color(0xFFFF7A7A)
                                else -> Color(0xFF9E9AA8)
                            },
                        ),
                )
            }
            Text(
                buildString {
                    append(source.domain.ifBlank { "本地规则" })
                    append(" · $workCount 部作品")
                    if (source.origin == "builtin") append(" · 内置")
                    if (source.origin == "feed") append(" · 订阅")
                    if (builtinUpdate) append(" · 可更新")
                    if (!source.enabled) append(" · 已停用")
                },
                style = MaterialTheme.typography.labelSmall,
                color = if (builtinUpdate) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        Switch(checked = source.enabled, onCheckedChange = onToggle)
    }
}

@Composable
private fun SettingSwitchRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .heightIn(min = 62.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SettingIcon(icon)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Text(
                subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun SettingChoiceRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SettingIcon(icon)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(
                    subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(start = 46.dp),
        ) { content() }
    }
}

@Composable
private fun SettingRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    trailingChevron: Boolean = false,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .heightIn(min = 62.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SettingIcon(icon)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Text(
                subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (trailingChevron) {
            Spacer(Modifier.width(8.dp))
            Icon(
                Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun SettingIcon(icon: ImageVector) {
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun SettingChip(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label, style = MaterialTheme.typography.labelSmall) },
        shape = RoundedCornerShape(999.dp),
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
            selectedLabelColor = MaterialTheme.colorScheme.primary,
        ),
        border = null,
    )
}
