package app.mangaweave.ui.screens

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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Undo
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.mangaweave.data.MigrationLog
import app.mangaweave.data.SourceEntry
import app.mangaweave.data.Work
import app.mangaweave.data.MigrationManager
import app.mangaweave.ui.components.CoverImage
import app.mangaweave.ui.components.EmptyState
import app.mangaweave.ui.components.ErrorCard
import app.mangaweave.ui.components.LoadingBlock
import app.mangaweave.ui.components.Pill
import app.mangaweave.ui.components.rememberApp
import kotlinx.coroutines.launch

@Composable
fun MigrationScreen(
    workId: String,
    onBack: () -> Unit,
    onToast: (String) -> Unit,
) {
    val app = rememberApp()
    val scope = rememberCoroutineScope()

    var work by remember { mutableStateOf<Work?>(null) }
    var currentEntry by remember { mutableStateOf<SourceEntry?>(null) }
    var candidates by remember { mutableStateOf<List<MigrationManager.Candidate>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var target by remember { mutableStateOf<MigrationManager.Candidate?>(null) }
    var migrating by remember { mutableStateOf(false) }
    var outcome by remember { mutableStateOf<MigrationManager.Outcome?>(null) }
    var log by remember { mutableStateOf<MigrationLog?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var confirmUndo by remember { mutableStateOf(false) }

    LaunchedEffect(workId, reload) {
        loading = true
        error = null
        val loaded = app.container.workRepository.getWork(workId)
        if (loaded == null) {
            error = "作品不存在"
            loading = false
            return@LaunchedEffect
        }
        work = loaded
        val entry = app.container.workRepository.primaryEntry(workId)
        currentEntry = entry
        log = app.container.migrationRepository.latestActive(workId)
        try {
            candidates = app.container.migrationManager.findCandidates(loaded, entry?.sourceId)
            if (candidates.isEmpty()) error = "其他已启用的源都没有找到相似作品"
        } catch (t: Throwable) {
            error = t.message ?: "候选搜索失败"
        }
        loading = false
    }

    fun migrate(candidate: MigrationManager.Candidate) {
        val w = work ?: return
        scope.launch {
            migrating = true
            try {
                outcome = app.container.migrationManager.migrate(w, candidate.source, candidate.item.url)
                log = app.container.migrationRepository.latestActive(workId)
                onToast("已换源到 ${candidate.source.name}")
                reload++
            } catch (t: Throwable) {
                onToast(t.message ?: "换源失败")
            } finally {
                migrating = false
                target = null
            }
        }
    }

    fun rollback() {
        val active = log ?: return
        scope.launch {
            val ok = runCatching { app.container.migrationRepository.rollback(active) }.getOrDefault(false)
            onToast(if (ok) "已撤销换源，恢复原源" else "撤销失败，可能已超过 7 天")
            if (ok) {
                outcome = null
                reload++
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 4.dp, end = 16.dp, top = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.Rounded.ArrowBack, contentDescription = "返回")
            }
            Column(modifier = Modifier.weight(1f)) {
                Text("换源", style = MaterialTheme.typography.titleLarge)
                Text(
                    work?.title.orEmpty(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 28.dp),
        ) {
            item {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        CoverImage(
                            url = work?.coverUrl,
                            sourceId = currentEntry?.sourceId,
                            modifier = Modifier
                                .width(52.dp)
                                .height(70.dp),
                            corner = 10.dp,
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("当前源", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.height(2.dp))
                            Text(
                                currentEntry?.sourceName.orEmpty().ifBlank { "未知源" },
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                currentEntry?.remoteTitle.orEmpty(),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (log != null) {
                            Box(modifier = Modifier.clickable { confirmUndo = true }) {
                                Pill("换源可撤销", MaterialTheme.colorScheme.tertiary.copy(alpha = 0.16f), MaterialTheme.colorScheme.tertiary)
                            }
                        }
                    }
                }
            }

            if (outcome != null) {
                item {
                    Surface(
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("换源完成", style = MaterialTheme.typography.titleMedium)
                            }
                            Spacer(Modifier.height(8.dp))
                            Text(
                                "已映射章节：${outcome?.chapterTitle.orEmpty()}，继承页码：第 ${(outcome?.inheritedPage ?: 0) + 1} 页",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(10.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(onClick = { rollback() }) {
                                    Icon(Icons.Rounded.Undo, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("撤销换源")
                                }
                                TextButton(onClick = onBack) { Text("回到详情") }
                            }
                        }
                    }
                }
            }

            if (outcome != null) {
                // 换源完成后不再展示候选区，避免旧的空态/候选与新主源矛盾
            } else if (loading) {
                item { LoadingBlock("正在其他源搜索同名作品…") }
            } else if (candidates.isEmpty()) {
                item {
                    if (error != null && error != "其他已启用的源都没有找到相似作品") {
                        ErrorCard(message = "候选搜索失败", detail = error, onRetry = { reload++ })
                    } else {
                        EmptyState(
                            icon = Icons.Rounded.SwapHoriz,
                            title = "没有找到可迁移的源",
                            body = "先添加第二个源，并确保它能搜索或列出同名作品，再来这里换源。",
                        )
                    }
                }
            } else {
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("候选作品", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        Text("${candidates.size} 个", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                items(candidates, key = { "${it.source.id}-${it.item.url}" }) { candidate ->
                    CandidateRow(candidate = candidate, onClick = { target = candidate })
                }
            }
        }
    }

    val pending = target
    if (pending != null) {
        AlertDialog(
            onDismissRequest = { if (!migrating) target = null },
            title = { Text("换源到「${pending.source.name}」？") },
            text = {
                Text("会把主源切换到该源，按章节号与标题继承阅读进度，旧源记录保留为可撤销状态（7 天内）。")
            },
            confirmButton = {
                TextButton(onClick = { migrate(pending) }, enabled = !migrating) {
                    if (migrating) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Text("确认换源")
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { target = null }, enabled = !migrating) { Text("取消") }
            },
        )
    }

    if (confirmUndo) {
        AlertDialog(
            onDismissRequest = { confirmUndo = false },
            title = { Text("撤销这次换源？") },
            text = { Text("将恢复换源前的来源与阅读进度，7 天内有效。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmUndo = false
                    rollback()
                }) { Text("撤销") }
            },
            dismissButton = {
                TextButton(onClick = { confirmUndo = false }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun CandidateRow(candidate: MigrationManager.Candidate, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CoverImage(
            url = candidate.item.cover,
            sourceId = candidate.source.id,
            modifier = Modifier
                .width(56.dp)
                .height(76.dp),
            corner = 12.dp,
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                candidate.item.title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Pill(candidate.source.name, MaterialTheme.colorScheme.secondary.copy(alpha = 0.16f), MaterialTheme.colorScheme.secondary)
                Spacer(Modifier.width(6.dp))
                Text(
                    candidate.reason,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(6.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.7f)
                    .height(4.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(candidate.score.coerceIn(0.05, 1.0).toFloat())
                        .height(4.dp)
                        .background(
                            Brush.horizontalGradient(
                                listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.secondary),
                            ),
                        ),
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Text(
            "${(candidate.score * 100).toInt()}%",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}
