package app.mangaweave.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.mangaweave.data.SourceInfo
import app.mangaweave.rule.ParsedRule
import app.mangaweave.rule.Placeholders
import app.mangaweave.rule.RuleGenerator
import app.mangaweave.rule.RuleProbe
import app.mangaweave.rule.RuleValidator
import app.mangaweave.rule.ShareCode
import app.mangaweave.rule.SiteDef
import app.mangaweave.ui.components.CoverImage
import app.mangaweave.ui.components.ErrorCard
import app.mangaweave.ui.components.Pill
import app.mangaweave.ui.components.rememberApp
import app.mangaweave.ui.scan.QrScanContract
import app.mangaweave.util.QrDecoder
import com.google.gson.GsonBuilder
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

private fun prettyJson(raw: String): String = runCatching {
    GsonBuilder().setPrettyPrinting().create().toJson(JsonParser.parseString(raw))
}.getOrDefault(raw)

@Composable
fun AddSourceScreen(
    onBack: () -> Unit,
    onSaved: (String, String) -> Unit,
    onToast: (String) -> Unit,
) {
    val app = rememberApp()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    var step by remember { mutableIntStateOf(0) }
    var shareInput by remember { mutableStateOf("") }
    var shareError by remember { mutableStateOf<String?>(null) }
    var parsingShare by remember { mutableStateOf(false) }
    var probe by remember { mutableStateOf<RuleProbe.Result?>(null) }
    var ruleText by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var stepError by remember { mutableStateOf<String?>(null) }
    var showRuleEditor by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var savedId by remember { mutableStateOf<String?>(null) }
    var testCount by remember { mutableStateOf<Int?>(null) }
    var testError by remember { mutableStateOf<String?>(null) }
    var issues by remember { mutableStateOf<List<RuleValidator.Issue>>(emptyList()) }

    BackHandler(enabled = step > 0) { step -= 1 }

    /**
     * 导入用户自己提供的内容：
     * - 分享码 / 分享链接 / 原始规则 JSON；
     * - 指向规则 JSON 的 URL；
     * - 普通站点 URL：抓取首页后生成一份启发式规则草稿，供用户预览与编辑。
     */
    fun importShare(text: String) {
        val raw = text.trim()
        if (raw.isEmpty()) {
            shareError = "请先提供规则 JSON、规则 URL、站点 URL 或分享码"
            return
        }
        shareError = null
        scope.launch {
            parsingShare = true
            try {
                val json = withContext(Dispatchers.IO) {
                    val isWebUrl = raw.startsWith("http://", ignoreCase = true) ||
                        raw.startsWith("https://", ignoreCase = true)
                    val hasSharePayload = isWebUrl &&
                        (raw.contains("d=", ignoreCase = true) || raw.contains("rule=", ignoreCase = true))
                    when {
                        isWebUrl && !hasSharePayload -> {
                            val body = app.container.gateway.fetchRaw(raw, mapOf("accept" to "application/json,text/html"))
                            val trimmed = body.trimStart()
                            if (trimmed.startsWith("{") || trimmed.startsWith("MWR1:", ignoreCase = true) ||
                                trimmed.startsWith("mangaweave://", ignoreCase = true)
                            ) {
                                ShareCode.decode(body)
                            } else {
                                RuleGenerator.generate(raw, body).ruleJson
                            }
                        }
                        else -> ShareCode.decode(raw)
                    }
                }
                val parsed = ParsedRule.parse(json)
                val site = parsed.site
                ruleText = prettyJson(json)
                name = site.name.orEmpty()
                probe = null
                issues = RuleValidator.validate(parsed)
                step = 1
                // 预览改为使用规则自身的 indexUrl 抓一次页面；失败不影响导入。
                val target = Placeholders.resolve(site.indexUrl.orEmpty(), page = 1).url
                if (target.isNotBlank()) {
                    runCatching {
                        val page = withContext(Dispatchers.IO) {
                            app.container.gateway.fetchRaw(target, site.headers.orEmpty())
                        }
                        probe = RuleProbe.probe(site, target, page)
                    }
                }
            } catch (t: Throwable) {
                shareError = t.message ?: "无法解析导入内容"
            } finally {
                parsingShare = false
            }
        }
    }

    val ruleFileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                parsingShare = true
                val text = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                    }.getOrNull()
                }
                parsingShare = false
                if (text.isNullOrBlank()) {
                    shareError = "无法读取这个文件，请选择 UTF-8 编码的规则 JSON"
                } else {
                    importShare(text)
                }
            }
        }
    }

    val galleryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            scope.launch {
                parsingShare = true
                val text = withContext(Dispatchers.IO) { QrDecoder.decode(context, uri) }
                parsingShare = false
                if (text.isNullOrBlank()) {
                    shareError = "图片里没有识别到二维码，换一张清晰的正方形二维码图片试试"
                } else {
                    importShare(text)
                }
            }
        }
    }

    val scanLauncher = rememberLauncherForActivityResult(QrScanContract()) { text ->
        if (!text.isNullOrBlank()) importShare(text)
    }

    var pendingScan by remember { mutableStateOf(false) }
    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted && pendingScan) {
            scanLauncher.launch(Unit)
        } else if (!granted) {
            shareError = "相机权限被拒绝，可用「选二维码图片」导入"
        }
        pendingScan = false
    }

    fun startScan() {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) {
            scanLauncher.launch(Unit)
        } else {
            pendingScan = true
            cameraPermission.launch(Manifest.permission.CAMERA)
        }
    }

    fun saveAndTest() {
        scope.launch {
            saving = true
            testError = null
            testCount = null
            try {
                val parsed = ParsedRule.parse(ruleText)
                val site: SiteDef = parsed.site
                val resolvedName = name.ifBlank { site.name.orEmpty().ifBlank { "未命名源" } }
                // 同一份源再次导入时复用既有行（按规范化域名 / 规则指纹 / 名称判定），
                // 只更新规则，不新建第二条。
                val same = savedId?.let { app.container.sourceRepository.get(it) }
                    ?: app.container.sourceRepository.findSameForImport(
                        domain = site.domain.orEmpty(),
                        name = resolvedName,
                        ruleJson = ruleText,
                    )
                val id = same?.id ?: UUID.randomUUID().toString()
                val info = SourceInfo(
                    id = id,
                    name = resolvedName,
                    domain = site.domain.orEmpty(),
                    ruleJson = ruleText,
                    enabled = same?.enabled ?: true,
                    health = same?.health ?: "unknown",
                    createdAt = same?.createdAt ?: System.currentTimeMillis(),
                )
                app.container.sourceRepository.upsert(info)
                app.container.gateway.invalidate(id)
                savedId = id
                val page = app.container.gateway.list(id, 1)
                testCount = page.items.size
                if (page.items.isEmpty()) testError = "规则可用，但列表没有解析到条目，可以到编辑页手动调整选择器。"
            } catch (t: Throwable) {
                testError = t.message ?: "保存或测试失败"
            } finally {
                saving = false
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
            IconButton(onClick = { if (step > 0) step -= 1 else onBack() }) {
                Icon(Icons.Rounded.ArrowBack, contentDescription = "返回")
            }
            Column(modifier = Modifier.weight(1f)) {
                Text("导入源规则", style = MaterialTheme.typography.titleLarge)
                Text(
                    "本地文件 / URL / 分享码 / 二维码",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        StepBar(step = step)

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp),
        ) {
            when (step) {
                0 -> {
                    Spacer(Modifier.height(12.dp))
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(18.dp)) {
                            Text("导入你自己的源规则", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "本应用不内置任何源。把你自己准备的规则 JSON、规则 URL、站点 URL 或分享码粘贴到这里；" +
                                    "也可以从本地 JSON 文件、二维码图片导入。导入前会先展示站点名、域名与能力项，确认后再保存。",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(12.dp))
                            OutlinedTextField(
                                value = shareInput,
                                onValueChange = { shareInput = it },
                                label = { Text("规则 JSON / 规则 URL / 站点 URL / 分享码") },
                                placeholder = { Text("MWR1:…、https://…/rule.json、https://站点/ 或 https://…/import?d=…") },
                                minLines = 2,
                                maxLines = 5,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Spacer(Modifier.height(10.dp))
                            Button(
                                onClick = { importShare(shareInput) },
                                enabled = !parsingShare,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                if (parsingShare) {
                                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                                    Spacer(Modifier.width(8.dp))
                                    Text("正在解析…")
                                } else {
                                    Text("解析并预览", fontWeight = FontWeight.SemiBold)
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(
                                onClick = {
                                    ruleFileLauncher.launch(
                                        arrayOf("application/json", "text/plain", "application/octet-stream"),
                                    )
                                },
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text("从本地文件导入规则 JSON") }
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = { galleryLauncher.launch("image/*") },
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.weight(1f),
                                ) { Text("选二维码图片") }
                                OutlinedButton(
                                    onClick = { startScan() },
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.weight(1f),
                                ) { Text("相机扫码") }
                            }
                            if (shareError != null) {
                                Spacer(Modifier.height(10.dp))
                                Text(
                                    shareError.orEmpty(),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                    }
                }

                1 -> {
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("源名称") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(14.dp))

                    val previewSite = runCatching { ParsedRule.parse(ruleText).site }.getOrNull()
                    if (previewSite != null) {
                        val capabilities = buildList {
                            if (previewSite.indexRule?.item != null) add("列表")
                            if (!previewSite.latestUrl.isNullOrBlank() || previewSite.indexUrl?.contains("{page") == true) add("最新更新")
                            if (!previewSite.searchUrl.isNullOrBlank()) add("站内搜索")
                            if (previewSite.detailRule?.chapterRule?.item != null || previewSite.detailRule?.photoAlbumLink != null) add("章节")
                            if (previewSite.galleryRule?.item != null) add("阅读")
                            if (previewSite.http1Only == true) add("HTTP/1.1")
                            if (!previewSite.ext?.imageHeaders.isNullOrEmpty()) add("图片请求头")
                        }
                        val errors = issues.filter { it.level == "error" }
                        val noItems = probe != null && probe?.itemCount == 0
                        Surface(
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.10f),
                            shape = RoundedCornerShape(18.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                Text("导入预览", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    name.ifBlank { previewSite.name.orEmpty().ifBlank { "未命名源" } },
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.Medium,
                                )
                                Text(
                                    previewSite.domain.orEmpty().ifBlank { "未填写域名" },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    "能力：${capabilities.joinToString(" · ").ifBlank { "无" }}",
                                    style = MaterialTheme.typography.labelMedium,
                                )
                                if (errors.isNotEmpty()) {
                                    Spacer(Modifier.height(8.dp))
                                    Text(
                                        "规则字段不完整（${errors.size} 项）· 仍可保存后实测",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                    Text(
                                        "以下是字段缺失提示，不会阻止保存；保存后会立即抓取一次列表页验证。",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    errors.take(3).forEach {
                                        Text(
                                            "· ${it.message}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.error,
                                        )
                                    }
                                } else if (noItems) {
                                    Spacer(Modifier.height(8.dp))
                                    Text(
                                        "规则已生成，但没有解析到条目",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = Color(0xFFB26A00),
                                    )
                                    Text(
                                        "可展开「编辑规则」调整 indexRule.item 后重新导入。",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                } else {
                                    Spacer(Modifier.height(8.dp))
                                    Text(
                                        "规则字段完整，可继续保存（保存后会实际抓取测试）。",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.tertiary,
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(14.dp))
                    }

                    val currentProbe = probe
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text("字段探测结果", style = MaterialTheme.typography.titleMedium)
                            Spacer(Modifier.height(10.dp))
                            if (currentProbe == null) {
                                Text("暂无探测结果", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            } else {
                                currentProbe.fields.forEach { field ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Icon(
                                            if (field.ok) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                                            contentDescription = null,
                                            tint = if (field.ok) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text(field.label, style = MaterialTheme.typography.labelLarge, modifier = Modifier.width(72.dp))
                                        Text(
                                            field.value.ifBlank { "未解析到" },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                }
                                if (currentProbe.notes.isNotEmpty()) {
                                    Spacer(Modifier.height(8.dp))
                                    currentProbe.notes.forEach {
                                        Text(
                                            "· $it",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (!probe?.samples.isNullOrEmpty()) {
                        Spacer(Modifier.height(16.dp))
                        Text("列表预览", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(8.dp))
                        probe?.samples?.take(3)?.forEach { sample ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                CoverImage(
                                    url = sample.cover,
                                    modifier = Modifier
                                        .width(44.dp)
                                        .height(58.dp),
                                    corner = 8.dp,
                                )
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(sample.title.ifBlank { "（无标题）" }, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        sample.url,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(12.dp))
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("字段检查（不影响保存）", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                                TextButton(onClick = { showRuleEditor = !showRuleEditor }) {
                                    Text(if (showRuleEditor) "收起规则" else "编辑规则")
                                }
                            }
                            if (issues.isEmpty()) {
                                Text("没有发现明显问题", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary)
                            }
                            issues.take(6).forEach { issue ->
                                Row(modifier = Modifier.padding(vertical = 2.dp), verticalAlignment = Alignment.Top) {
                                    val (icon, tint) = when (issue.level) {
                                        "error" -> Icons.Rounded.ErrorOutline to MaterialTheme.colorScheme.error
                                        "warn" -> Icons.Rounded.Warning to Color(0xFFB26A00)
                                        else -> Icons.Rounded.Info to MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                    Icon(
                                        icon,
                                        contentDescription = when (issue.level) {
                                            "error" -> "错误"
                                            "warn" -> "警告"
                                            else -> "提示"
                                        },
                                        tint = tint,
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

                    if (showRuleEditor) {
                        Spacer(Modifier.height(12.dp))
                        OutlinedTextField(
                            value = ruleText,
                            onValueChange = { ruleText = it },
                            label = { Text("规则 JSON") },
                            textStyle = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                            minLines = 10,
                            maxLines = 18,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    if (stepError != null) {
                        Spacer(Modifier.height(10.dp))
                        ErrorCard(message = "规则不可用", detail = stepError)
                    }

                    Spacer(Modifier.height(18.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(
                            onClick = { step = 0 },
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(50.dp),
                        ) { Text("上一步") }
                        Button(
                            onClick = {
                                val parsed = runCatching { ParsedRule.parse(ruleText) }
                                if (parsed.isFailure) {
                                    stepError = "规则内容无法解析：${parsed.exceptionOrNull()?.message}\n请检查规则 JSON 是否完整，修正后再试。"
                                } else {
                                    stepError = null
                                    step = 2
                                }
                            },
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(50.dp),
                        ) { Text(if (issues.any { it.level == "error" }) "仍要继续" else "下一步", fontWeight = FontWeight.SemiBold) }
                    }
                }

                else -> {
                    Spacer(Modifier.height(14.dp))
                    val ok = savedId != null && testCount != null && testCount!! > 0
                    Surface(
                        color = if (ok) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceContainer,
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(18.dp)) {
                            Text(
                                when {
                                    saving -> "正在测试这个源…"
                                    testCount != null && testCount!! > 0 -> "源已保存并可用"
                                    savedId != null -> "源已保存，但列表测试失败"
                                    else -> "确认并保存"
                                },
                                style = MaterialTheme.typography.titleLarge,
                            )
                            Spacer(Modifier.height(8.dp))
                            Text(
                                when {
                                    testCount != null && testCount!! > 0 -> "列表解析到 $testCount 个条目，现在可以浏览、搜索与阅读。"
                                    savedId != null -> "源已写入，但列表抓取失败。可点「重新测试」，或到设置里编辑选择器后重试。"
                                    else -> "保存后会立即抓取一次列表页做冒烟测试。"
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (testError != null) {
                                Spacer(Modifier.height(10.dp))
                                Row(verticalAlignment = Alignment.Top) {
                                    Icon(
                                        Icons.Rounded.ErrorOutline,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        testError.orEmpty(),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                }
                            }
                            Spacer(Modifier.height(10.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Pill(name.ifBlank { "未命名源" })
                            }
                        }
                    }

                    Spacer(Modifier.height(16.dp))
                    if (savedId == null) {
                        Button(
                            onClick = { saveAndTest() },
                            enabled = !saving,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp),
                        ) {
                            if (saving) CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                            else Text("保存并测试", fontWeight = FontWeight.SemiBold)
                        }
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = { step = 1 },
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp),
                        ) { Text("返回修改") }
                    } else {
                        Button(
                            onClick = {
                                val id = savedId ?: return@Button
                                onSaved(id, name.ifBlank { app.container.sourceRepository.get(id)?.name.orEmpty() })
                            },
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp),
                        ) { Text("浏览这个源", fontWeight = FontWeight.SemiBold) }
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedButton(
                                onClick = { saveAndTest() },
                                enabled = !saving,
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(50.dp),
                            ) { Text("重新测试") }
                            OutlinedButton(
                                onClick = onBack,
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(50.dp),
                            ) { Text("返回发现") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StepBar(step: Int) {
    val labels = listOf("探测", "预览", "保存")
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        labels.forEachIndexed { index, label ->
            val active = index <= step
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(
                        if (active) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.surfaceVariant,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    "${index + 1}",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(5.dp))
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                color = if (index == step) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = if (index == step) FontWeight.SemiBold else FontWeight.Normal,
            )
            if (index < labels.lastIndex) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(1.dp)
                        .padding(horizontal = 8.dp)
                        .background(
                            if (index < step) MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
                            else MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                        ),
                )
            }
        }
    }
}
