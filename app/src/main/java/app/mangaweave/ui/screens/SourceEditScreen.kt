package app.mangaweave.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.mangaweave.data.BuiltinSources
import app.mangaweave.data.HealthEvent
import app.mangaweave.data.SourceInfo
import app.mangaweave.net.SourceVerificationState
import app.mangaweave.rule.ParsedRule
import app.mangaweave.rule.RuleValidator
import app.mangaweave.ui.components.ErrorCard
import app.mangaweave.ui.components.Pill
import app.mangaweave.ui.components.relativeTime
import app.mangaweave.ui.components.formatTime
import app.mangaweave.ui.components.rememberApp
import com.google.gson.GsonBuilder
import com.google.gson.JsonParser
import kotlinx.coroutines.launch

private fun pretty(raw: String): String = runCatching {
    GsonBuilder().setPrettyPrinting().create().toJson(JsonParser.parseString(raw))
}.getOrDefault(raw)

@Composable
fun SourceEditScreen(
    sourceId: String,
    onBack: () -> Unit,
    onToast: (String) -> Unit,
    onVerify: (String, String) -> Unit = { _, _ -> },
) {
    val app = rememberApp()
    val scope = rememberCoroutineScope()
    val verificationVersion by app.container.gateway.verification.version
        .collectAsStateWithLifecycle()

    var source by remember(sourceId) { mutableStateOf(app.container.sourceRepository.get(sourceId)) }
    var name by remember { mutableStateOf(source?.name.orEmpty()) }
    var enabled by remember { mutableStateOf(source?.enabled ?: true) }
    var ruleText by remember { mutableStateOf(source?.ruleJson?.let { pretty(it) } ?: "") }
    var testing by remember { mutableStateOf(false) }
    var testMessage by remember { mutableStateOf<String?>(null) }
    var testOk by remember { mutableStateOf(false) }
    var events by remember { mutableStateOf(if (source != null) app.container.sourceRepository.recentEvents(sourceId) else emptyList()) }
    var confirmDelete by remember { mutableStateOf(false) }

    val builtinLatest = source?.builtinKey?.takeIf { it.isNotBlank() }
        ?.let { app.container.builtinSources.latestVersion(it) } ?: 0
    val hasBuiltinUpdate = source?.let { app.container.builtinSources.hasUpdate(it) } == true
    val builtinModified = source?.let { app.container.builtinSources.isModifiedByUser(it) } == true

    fun applyBuiltinUpdate() {
        val current = source ?: return
        val rule = app.container.builtinSources.rule(current.builtinKey) ?: return
        app.container.sourceRepository.applyBuiltinRule(
            current.id,
            current.builtinKey,
            rule,
            builtinLatest,
            BuiltinSources.hash(rule),
        )
        app.container.gateway.invalidate(sourceId)
        source = app.container.sourceRepository.get(sourceId)
        ruleText = source?.ruleJson?.let { pretty(it) } ?: ruleText
        onToast("已更新到内置规则 v$builtinLatest")
    }

    fun keepMyRule() {
        val current = source ?: return
        app.container.sourceRepository.markBuiltinVersion(current.id, builtinLatest)
        source = app.container.sourceRepository.get(sourceId)
        onToast("已保留当前规则，不再提示这一版更新")
    }

    val parsed = remember(ruleText) { runCatching { ParsedRule.parse(ruleText) } }
    val issues = parsed.getOrNull()?.let { RuleValidator.validate(it) }.orEmpty()

    fun save(showToast: Boolean = true): Boolean {
        val current = source ?: return false
        if (parsed.isFailure) {
            onToast("规则 JSON 解析失败：${parsed.exceptionOrNull()?.message}")
            return false
        }
        val updated = current.copy(
            name = name.ifBlank { current.name },
            enabled = enabled,
            ruleJson = ruleText,
        )
        app.container.sourceRepository.upsert(updated)
        app.container.gateway.invalidate(sourceId)
        source = app.container.sourceRepository.get(sourceId)
        if (showToast) onToast("已保存")
        return true
    }

    fun test() {
        if (!save(showToast = false)) return
        scope.launch {
            testing = true
            testOk = false
            testMessage = null
            val result = runCatching { app.container.gateway.list(sourceId, 1) }
            testMessage = result.fold(
                onSuccess = { page ->
                    testOk = page.items.isNotEmpty()
                    if (page.items.isNotEmpty()) "列表解析成功：${page.items.size} 项，例如「${page.items.first().title}」"
                    else "规则可执行，但没有解析到条目，请检查选择器"
                },
                onFailure = { "测试失败：${it.message}" },
            )
            events = app.container.sourceRepository.recentEvents(sourceId)
            source = app.container.sourceRepository.get(sourceId)
            testing = false
        }
    }

    if (source == null) {
        Column(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 4.dp, top = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) { Icon(Icons.Rounded.ArrowBack, contentDescription = "返回") }
                Text("源不存在", style = MaterialTheme.typography.titleLarge)
            }
            ErrorCard(message = "该源已被删除", detail = "返回设置页添加新的源。", retryLabel = "返回", onRetry = onBack)
        }
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 4.dp, end = 12.dp, top = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) { Icon(Icons.Rounded.ArrowBack, contentDescription = "返回") }
            Column(modifier = Modifier.weight(1f)) {
                Text("编辑源", style = MaterialTheme.typography.titleLarge)
                Text(
                    "${source?.domain.orEmpty()} · ${source?.health.orEmpty()}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = { confirmDelete = true }) {
                Icon(Icons.Rounded.DeleteOutline, contentDescription = "删除源", tint = MaterialTheme.colorScheme.error)
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp),
        ) {
            Spacer(Modifier.height(8.dp))
            if (hasBuiltinUpdate) {
                Surface(
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text(
                            "内置规则有更新（v$builtinLatest）",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            if (builtinModified) {
                                "你修改过这份规则，更新会覆盖你的改动；也可以继续保留当前规则。"
                            } else {
                                "更新只替换规则内容，不影响书架、章节与阅读进度。"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { keepMyRule() }, shape = RoundedCornerShape(12.dp)) {
                                Text("保留我的规则")
                            }
                            Button(onClick = { applyBuiltinUpdate() }, shape = RoundedCornerShape(12.dp)) {
                                Text("更新到 v$builtinLatest")
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
            }
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("源名称") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("启用该源", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "关闭后不参与聚合搜索与换源候选",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = enabled, onCheckedChange = { enabled = it; save(showToast = false) })
            }

            Spacer(Modifier.height(14.dp))
            // 读取 version 仅用于在验证页返回后触发重组；状态本身按源从持久化存储读取。
            @Suppress("UNUSED_EXPRESSION") verificationVersion
            val verification = app.container.gateway.verificationState(sourceId)
            val verificationColor = when (verification.status) {
                SourceVerificationState.STATUS_VERIFIED -> MaterialTheme.colorScheme.tertiary
                SourceVerificationState.STATUS_INVALID -> MaterialTheme.colorScheme.error
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            }
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("人工验证", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                        Pill(
                            when (verification.status) {
                                SourceVerificationState.STATUS_VERIFIED -> "已验证"
                                SourceVerificationState.STATUS_INVALID -> "已失效"
                                else -> "未验证"
                            },
                            verificationColor.copy(alpha = 0.14f),
                            verificationColor,
                        )
                    }
                    Spacer(Modifier.height(5.dp))
                    Text(
                        buildString {
                            if (verification.verifiedAt > 0) {
                                append("最近验证：${formatTime(verification.verifiedAt)}。")
                            }
                            append(
                                if (verification.status == SourceVerificationState.STATUS_INVALID) {
                                    verification.message.ifBlank { "Cookie 可能已失效，请重新验证。" }
                                } else {
                                    "验证后 Cookie 与 WebView UA 会复用于列表、搜索、筛选、详情、章节和图片。"
                                },
                            )
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(9.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                val site = app.container.gateway.siteOf(sourceId)
                                val url = verificationStartUrl(site?.indexUrl)
                                    .ifBlank { site?.domain?.let { "https://$it/" }.orEmpty() }
                                onVerify(sourceId, url.orEmpty())
                            },
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Text(if (verification.status == SourceVerificationState.STATUS_UNVERIFIED) "验证这个源" else "重新验证")
                        }
                        if (verification.verifiedAt > 0) {
                            TextButton(onClick = {
                                app.container.gateway.verification.clear(sourceId)
                                onToast("已清除该源的验证状态与 UA（Cookie 保留到过期）")
                            }) { Text("清除状态") }
                        }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("规则 JSON", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                if (issues.isNotEmpty()) {
                    Pill(
                        "${issues.count { it.level == "error" }} 错误 / ${issues.size} 提示",
                        MaterialTheme.colorScheme.error.copy(alpha = 0.14f),
                        MaterialTheme.colorScheme.error,
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = ruleText,
                onValueChange = { ruleText = it },
                textStyle = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                minLines = 12,
                maxLines = 24,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            )

            if (issues.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        issues.take(8).forEach { issue ->
                            Row(modifier = Modifier.padding(vertical = 2.dp), verticalAlignment = Alignment.Top) {
                                Icon(
                                    if (issue.level == "error") Icons.Rounded.ErrorOutline else Icons.Rounded.CheckCircle,
                                    contentDescription = null,
                                    tint = if (issue.level == "error") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(14.dp),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    issue.message,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (issue.level == "error") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = { test() },
                    enabled = !testing,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1f).height(48.dp),
                ) {
                    if (testing) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Text("保存并测试")
                    }
                }
                Button(
                    onClick = { save() },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1f).height(48.dp),
                ) { Text("保存", fontWeight = FontWeight.SemiBold) }
            }

            if (testMessage != null) {
                Spacer(Modifier.height(10.dp))
                Surface(
                    color = if (testOk) MaterialTheme.colorScheme.tertiary.copy(alpha = 0.14f)
                    else MaterialTheme.colorScheme.errorContainer,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        testMessage.orEmpty(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (testOk) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }

            Spacer(Modifier.height(18.dp))
            Text("健康事件", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(6.dp))
            if (events.isEmpty()) {
                Text(
                    "还没有事件记录。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                events.take(8).forEach { event: HealthEvent ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 3.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Text(
                            when (event.kind) {
                                "fail" -> "失败"
                                "ok" -> "正常"
                                else -> event.kind
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (event.kind == "fail") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.width(40.dp),
                        )
                        Text(
                            event.detail.ifBlank { "-" },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            relativeTime(event.createdAt),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("删除这个源？") },
            text = { Text("源规则会被移除，已收藏作品的其他源不受影响；仅剩该源的条目将无法打开。") },
            confirmButton = {
                TextButton(onClick = {
                    source?.takeIf { it.origin == "builtin" }?.builtinKey
                        ?.takeIf { it.isNotBlank() }
                        ?.let { app.container.preferences.dismissBuiltin(it) }
                    app.container.sourceRepository.delete(sourceId)
                    app.container.gateway.invalidate(sourceId)
                    confirmDelete = false
                    onToast("源已删除")
                    onBack()
                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("取消") } },
        )
    }
}
