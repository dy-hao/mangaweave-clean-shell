package app.mangaweave.ui.screens

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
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
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.mangaweave.BuildConfig
import app.mangaweave.R
import app.mangaweave.data.DownloadStatus
import app.mangaweave.data.ReaderMode
import app.mangaweave.data.ReadingDirection
import app.mangaweave.data.SourceInfo
import app.mangaweave.net.SourceVerificationState
import app.mangaweave.data.ThemeMode
import app.mangaweave.data.ThemePalette
import app.mangaweave.download.ChapterDownloadService
import app.mangaweave.notify.UpdateNotifyScheduler
import app.mangaweave.ui.components.GroupCard
import app.mangaweave.ui.components.GroupDivider
import app.mangaweave.ui.components.Pill
import app.mangaweave.ui.components.ScreenHeader
import app.mangaweave.ui.components.rememberApp
import app.mangaweave.ui.theme.colorScheme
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
    val verificationVersion by app.container.gateway.verification.version.collectAsStateWithLifecycle()
    val works by app.container.workRepository.libraryFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val history by app.container.historyRepository.historyFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val chapterAscending by app.container.preferences.chapterAscending.collectAsStateWithLifecycle()
    val readingDirection by app.container.preferences.readingDirection.collectAsStateWithLifecycle()
    val defaultReaderMode by app.container.preferences.defaultReaderMode.collectAsStateWithLifecycle()
    val volumeKeyPaging by app.container.preferences.volumeKeyPaging.collectAsStateWithLifecycle()
    val immersiveFullscreen by app.container.preferences.immersiveFullscreen.collectAsStateWithLifecycle()
    val themeMode by app.container.preferences.themeMode.collectAsStateWithLifecycle()
    val themePalette by app.container.preferences.themePalette.collectAsStateWithLifecycle()
    val autoSyncEnabled by app.container.preferences.autoSyncEnabled.collectAsStateWithLifecycle()
    val feedUrl by app.container.preferences.feedUrl.collectAsStateWithLifecycle()
    val lastSyncAt by app.container.preferences.lastSyncAt.collectAsStateWithLifecycle()
    val lastSyncStatus by app.container.preferences.lastSyncStatus.collectAsStateWithLifecycle()
    val updatesEnabled by app.container.preferences.updatesEnabled.collectAsStateWithLifecycle()
    val lastUpdateCheckAt by app.container.preferences.lastUpdateCheckAt.collectAsStateWithLifecycle()
    val lastUpdateCheckStatus by app.container.preferences.lastUpdateCheckStatus.collectAsStateWithLifecycle()
    val updateNotifyEnabled by app.container.preferences.updateNotifyEnabled.collectAsStateWithLifecycle()
    val updateNotifyInterval by app.container.preferences.updateNotifyIntervalHours.collectAsStateWithLifecycle()
    var notifyGranted by remember { mutableStateOf(notificationsAllowed(context)) }
    // 从系统通知设置返回后刷新权限状态，避免开关与实际权限不一致。
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) notifyGranted = notificationsAllowed(context)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        notifyGranted = granted
        if (granted) {
            app.container.preferences.setUpdateNotifyEnabled(true)
            UpdateNotifyScheduler.schedule(context, app.container.preferences.updateNotifyIntervalHours.value)
            onToast("更新通知已开启")
        } else {
            onToast("通知权限被拒绝，可在下方「通知权限」前往系统设置开启")
        }
    }
    var syncing by remember { mutableStateOf(false) }
    var checkingUpdates by remember { mutableStateOf(false) }
    val systemDark = isSystemInDarkTheme()
    val renderedDark = when (themeMode) {
        ThemeMode.SYSTEM -> systemDark
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    var confirmClear by remember { mutableStateOf(false) }
    val downloadStates by app.container.downloads.statesFlow.collectAsStateWithLifecycle(initialValue = emptyMap())
    val downloadPaused by app.container.downloads.pausedFlow.collectAsStateWithLifecycle()
    var usedBytes by remember { mutableStateOf(0L) }
    var confirmClearDownloads by remember { mutableStateOf(false) }
    val offlineChapters = downloadStates.values.count { it.status == DownloadStatus.COMPLETED }
    val pendingDownloads = downloadStates.values.count { it.pending }
    LaunchedEffect(downloadStates.size, offlineChapters) {
        usedBytes = withContext(Dispatchers.IO) { app.container.downloads.usedBytes() }
    }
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
                            "还没有添加源。可点右上角 + 或下面的「添加源」导入规则、分享码，或粘贴网址生成草稿。",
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
                                verificationStatus = app.container.gateway.verificationState(source.id).status,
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
                            "已关闭，仍可使用「立即同步」手动更新"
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
                            "书架可见时约 30 分钟一次；优先由服务器代测，失败后本地回退"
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
                            "优先请求服务器批量检测；失败后在本机逐个检查"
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

            item { SectionLabel("更新提醒", if (updateNotifyEnabled && notifyGranted) "已开启" else "已关闭") }
            item {
                GroupCard {
                    SettingSwitchRow(
                        icon = Icons.Rounded.Notifications,
                        title = "后台更新通知",
                        subtitle = when {
                            !updateNotifyEnabled -> "关闭时不调度后台任务；开启后按周期在后台检查"
                            !notifyGranted -> "已开启，但通知权限未授予，请先在下方允许通知"
                            else -> "每 $updateNotifyInterval 小时检查一次，多部更新合并为一条通知"
                        },
                        checked = updateNotifyEnabled,
                        onCheckedChange = { checked ->
                            if (!checked) {
                                app.container.preferences.setUpdateNotifyEnabled(false)
                                UpdateNotifyScheduler.cancel(context)
                                app.container.updateNotifier.cancelSummary()
                                onToast("已关闭更新通知，后台任务已取消")
                            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !notifyGranted) {
                                val prefs = app.container.preferences
                                if (!prefs.notificationPermissionAsked()) {
                                    // 只在首次开启时弹系统对话框；拒绝后不再反复弹。
                                    prefs.markNotificationPermissionAsked()
                                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                } else {
                                    onToast("通知权限未授予，请点击下方「通知权限」前往系统设置")
                                }
                            } else {
                                app.container.preferences.setUpdateNotifyEnabled(true)
                                UpdateNotifyScheduler.schedule(context, updateNotifyInterval)
                                onToast("已开启更新通知，每 $updateNotifyInterval 小时检查一次")
                            }
                        },
                    )
                    GroupDivider(startIndent = 16.dp)
                    SettingChoiceRow(
                        icon = Icons.Rounded.Schedule,
                        title = "检查周期",
                        subtitle = "仅在网络可用时运行，不做精确闹钟；系统可能因省电策略延后",
                    ) {
                        listOf(6, 12, 24).forEach { hours ->
                            SettingChip(
                                label = "$hours 小时",
                                selected = updateNotifyInterval == hours,
                                onClick = {
                                    app.container.preferences.setUpdateNotifyIntervalHours(hours)
                                    if (updateNotifyEnabled && notifyGranted) {
                                        UpdateNotifyScheduler.schedule(context, hours)
                                    }
                                },
                            )
                        }
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        GroupDivider(startIndent = 16.dp)
                        SettingRow(
                            icon = if (notifyGranted) Icons.Rounded.Notifications else Icons.Rounded.NotificationsOff,
                            title = "通知权限",
                            subtitle = if (notifyGranted) {
                                "已允许，点击查看系统通知设置"
                            } else {
                                "未授予 · 点击前往系统设置开启（不会再自动弹窗）"
                            },
                            trailingChevron = true,
                            onClick = {
                                val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                runCatching { context.startActivity(intent) }
                                    .onFailure { onToast("无法打开系统通知设置") }
                            },
                        )
                    }
                    GroupDivider(startIndent = 16.dp)
                    SettingRow(
                        icon = Icons.Rounded.Sync,
                        title = "立即运行一次后台检测",
                        subtitle = "用于验证 WorkManager 任务与通知，不影响周期计划",
                        trailingChevron = true,
                        onClick = {
                            if (!updateNotifyEnabled) {
                                onToast("请先开启后台更新通知")
                            } else {
                                UpdateNotifyScheduler.runNow(context)
                                onToast("已排入后台检测，稍后查看通知")
                            }
                        },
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
                    GroupDivider(startIndent = 16.dp)
                    PaletteSelector(
                        current = themePalette,
                        dark = renderedDark,
                        onSelect = { item ->
                            app.container.preferences.setThemePalette(item)
                        },
                    )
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
                        icon = Icons.Rounded.Fullscreen,
                        title = "沉浸全屏",
                        subtitle = if (immersiveFullscreen) {
                            "进入阅读隐藏系统状态栏和导航栏，内容避让刘海与手势区"
                        } else {
                            "进入阅读保留系统状态栏和导航栏"
                        },
                        checked = immersiveFullscreen,
                        onCheckedChange = { app.container.preferences.setImmersiveFullscreen(it) },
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

            item {
                SectionLabel(
                    "离线下载",
                    when {
                        downloadPaused && pendingDownloads > 0 -> "已暂停"
                        pendingDownloads > 0 -> "下载中"
                        offlineChapters > 0 -> "已离线 $offlineChapters 章"
                        else -> "未使用"
                    },
                )
            }
            item {
                GroupCard {
                    SettingRow(
                        icon = Icons.Rounded.Download,
                        title = "已用空间",
                        subtitle = "${formatBytes(usedBytes)} · 已离线 $offlineChapters 章",
                        trailingChevron = false,
                        onClick = {
                            scope.launch {
                                usedBytes = withContext(Dispatchers.IO) { app.container.downloads.usedBytes() }
                            }
                        },
                    )
                    GroupDivider(startIndent = 16.dp)
                    SettingRow(
                        icon = if (downloadPaused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                        title = if (downloadPaused) "继续下载" else "暂停下载",
                        subtitle = if (pendingDownloads > 0) {
                            "队列中 $pendingDownloads 章"
                        } else {
                            "当前没有待下载章节"
                        },
                        trailingChevron = false,
                        onClick = {
                            if (downloadPaused) {
                                app.container.downloadController.resume()
                                ChapterDownloadService.start(context)
                                onToast("已继续下载")
                            } else if (pendingDownloads > 0) {
                                app.container.downloadController.pause()
                                ChapterDownloadService.pause(context)
                                onToast("已暂停下载")
                            } else {
                                onToast("当前没有待下载章节")
                            }
                        },
                    )
                    GroupDivider()
                    SettingRow(
                        icon = Icons.Rounded.DeleteSweep,
                        title = "清除全部下载",
                        subtitle = "删除所有离线章节图片，不影响书架与阅读进度",
                        trailingChevron = true,
                        onClick = { confirmClearDownloads = true },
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
                                    Pill(BuildConfig.VERSION_NAME)
                                }
                                Text(
                                    "通用阅读器 · 自定义规则引擎",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    "版本 ${BuildConfig.VERSION_NAME} · versionCode ${BuildConfig.VERSION_CODE}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "内置 11 个站点规则，并支持远程源同步。另有书架与历史、跨源聚合搜索、章节换源、离线下载、更新通知和人工验证等功能。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "请仅使用你有权访问的规则与内容，并自行确保符合所在地法律法规、站点服务条款及版权要求。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "支持本地文件、分享码、二维码与粘贴 JSON 导入规则，也提供规则校验、人工验证、书架历史、聚合搜索和收藏更新检测。规则协议兼容 Yealico SiteRule 数据格式；不兼容 Tachiyomi 扩展 APK。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "数据保存在本机 SQLite，可随时导出；卸载前请先备份。开源许可与第三方依赖声明见仓库 LICENSE 与 NOTICE。",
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

    if (confirmClearDownloads) {
        AlertDialog(
            onDismissRequest = { confirmClearDownloads = false },
            title = { Text("清除全部下载？") },
            text = { Text("将删除 ${formatBytes(usedBytes)} 的离线图片，书架与阅读进度不受影响。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmClearDownloads = false
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            app.container.downloadController.cancelAllAndClear()
                        }
                        usedBytes = withContext(Dispatchers.IO) { app.container.downloads.usedBytes() }
                        onToast("已清除全部下载")
                    }
                }) { Text("清除") }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearDownloads = false }) { Text("取消") }
            },
        )
    }
}

/** 通知权限是否可用：Android 13+ 运行时权限 + 系统通知总开关。 */
private fun notificationsAllowed(context: Context): Boolean {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
        PackageManager.PERMISSION_GRANTED
    ) {
        return false
    }
    return NotificationManagerCompat.from(context).areNotificationsEnabled()
}

/** 空间展示用：B / KB / MB / GB，保留一位小数。 */
private fun formatBytes(bytes: Long): String = when {    bytes >= 1024L * 1024 * 1024 -> String.format(Locale.US, "%.1f GB", bytes / (1024.0 * 1024 * 1024))
    bytes >= 1024L * 1024 -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024))
    bytes >= 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
    else -> "$bytes B"
}

/** 「上次同步：12-03 18:52 · 成功：新增 0 / 更新 2 / 已是最新 10」。 */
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
    verificationStatus: String,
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
                    if (verificationStatus == SourceVerificationState.STATUS_VERIFIED) {
                        append(" · 已验证")
                    } else if (verificationStatus == SourceVerificationState.STATUS_INVALID) {
                        append(" · 验证已失效")
                    }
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

/** 配色选择：名称 + 双色色卡预览；点选后立即重组全局主题。 */
@Composable
private fun PaletteSelector(
    current: ThemePalette,
    dark: Boolean,
    onSelect: (ThemePalette) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Text("配色", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
        Text(
            "按钮、选中态、导航高亮、启动动画与桌面图标会一起切换",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(10.dp))
        ThemePalette.entries.forEachIndexed { index, palette ->
            if (index > 0) Spacer(Modifier.height(6.dp))
            PaletteRow(
                palette = palette,
                selected = current == palette,
                dark = dark,
                onClick = { onSelect(palette) },
            )
        }
    }
}

@Composable
private fun PaletteRow(
    palette: ThemePalette,
    selected: Boolean,
    dark: Boolean,
    onClick: () -> Unit,
) {
    val scheme = palette.colorScheme(dark)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(
                if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.10f)
                else Color.Transparent,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(Brush.linearGradient(listOf(scheme.primary, scheme.secondary))),
        )
        Spacer(Modifier.width(12.dp))
        Text(
            palette.label,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f),
        )
        if (selected) {
            Text(
                "当前",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Spacer(Modifier.width(4.dp))
        RadioButton(selected = selected, onClick = null)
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
