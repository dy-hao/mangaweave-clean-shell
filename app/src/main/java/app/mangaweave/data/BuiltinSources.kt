package app.mangaweave.data

import android.content.Context
import com.google.gson.Gson
import com.google.gson.JsonParser
import app.mangaweave.rule.ParsedRule
import java.security.MessageDigest

/**
 * 安装包内置的源规则。
 *
 * 资源目录 `assets/builtin_sources/`：
 * - `manifest.json`：每个内置源的 key / 展示名 / 域名 / 版本 / 规则文件名
 * - `<key>.json`：规则本体（与导入用的 SiteRule 完全一致）
 *
 * 同一份内置源的判定（去重口径）：
 * 1. `source.builtin_key` 相同；
 * 2. 规范化域名相同（去掉协议、`www.`、末尾 `/`，转小写）；
 * 3. 没有域名的旧副本：名称相同且规则规范化 JSON 完全一致。
 * 匹配只做「认领/更新」，从不删除任何既有行。
 */
class BuiltinSources(private val context: Context) {

    data class Entry(
        val key: String,
        val name: String,
        val domain: String,
        val file: String,
        val version: Int,
    )

    private class Manifest(val schemaVersion: Int = 1, val sources: List<Entry> = emptyList())

    val entries: List<Entry> by lazy { loadManifest() }

    private val ruleCache = mutableMapOf<String, String?>()

    fun rule(key: String): String? = ruleCache.getOrPut(key) {
        val entry = entries.firstOrNull { it.key == key } ?: return@getOrPut null
        runCatching {
            context.assets.open("builtin_sources/${entry.file}")
                .bufferedReader(Charsets.UTF_8)
                .use { it.readText() }
        }.getOrNull()
    }

    fun latestVersion(key: String): Int = entries.firstOrNull { it.key == key }?.version ?: 0

    fun hasUpdate(source: SourceInfo): Boolean {
        if (source.origin != "builtin" || source.builtinKey.isBlank()) return false
        // 远程 feed 已经接管这一行（规则通常比安装包新），不再提示「可更新」；
        // 否则每次同步后设置页都会挂着一条永远消不掉的更新提示。
        if (source.feedKey.isNotBlank() && source.feedVersion > 0) return false
        val latest = latestVersion(source.builtinKey)
        if (latest <= 0) return false
        // 版本号只是提示的一部分：同版本号但内容不同（旧包写过、备份恢复、再次导入旧分享码）
        // 也必须提示可更新，否则用户永远停留在旧规则（例如没有分类）。
        if (source.builtinVersion < latest) return true
        val packaged = rule(source.builtinKey) ?: return false
        return hash(source.ruleJson) != hash(packaged)
    }

    /** 内置规则是否被用户改过（当前规则指纹与上次安装包写入的不一致）。 */
    fun isModifiedByUser(source: SourceInfo): Boolean {
        if (source.origin != "builtin" || source.builtinKey.isBlank()) return false
        return hash(source.ruleJson) != source.builtinHash
    }

    private fun loadManifest(): List<Entry> = runCatching {
        val text = context.assets.open("builtin_sources/manifest.json")
            .bufferedReader(Charsets.UTF_8)
            .use { it.readText() }
            .removePrefix("\uFEFF")
        Gson().fromJson(text, Manifest::class.java).sources.filter { it.key.isNotBlank() && it.file.isNotBlank() }
    }.getOrDefault(emptyList())

    companion object {
        private val gson = Gson()

        /** 去掉空白与格式差异后的规则文本，用于「内容是否相同」的比较。 */
        fun canonicalJson(raw: String): String = runCatching {
            gson.toJson(JsonParser.parseString(raw))
        }.getOrDefault(raw.trim())

        /** 规则指纹：规范化 JSON 的 SHA-256。 */
        fun hash(raw: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(canonicalJson(raw).toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }
        }

        fun normalizeDomain(raw: String): String {
            var value = raw.trim().lowercase()
            value = value.substringAfter("://", value)
            value = value.substringBefore('/')
            value = value.substringBefore(':')
            if (value.startsWith("www.")) value = value.removePrefix("www.")
            return value.trim()
        }
    }
}

/**
 * 启动时把安装包内置源补齐到数据库，并在版本升级时安全更新。
 *
 * 规则：
 * - 库里没有 → 插入（id 固定为 `builtin:<key>`，重复执行不会产生第二条）。
 * - 用户主动删除过的 key → 不再自动补回（卸载重装后偏好清空，会重新出现）。
 * - 库里有、且规则与安装包一致 → 认领为内置源并记录版本，不复制。
 * - 库里有、但规则被用户改过 → 不覆盖，保留用户规则，等待用户在编辑页确认更新。
 * - 库里有旧内容（同版本号但内容不同 / 旧安装行 / 备份恢复 / 再次导入旧分享码）→
 *   按「内容」而不是版本号判定是否落后，未被用户改过的行直接升级为安装包规则。
 * - 从不删除任何行（例如 3Hentai 那条无域名的旧副本会原样保留）。
 */
class BuiltinSourceSeeder(
    private val sources: SourceRepository,
    private val builtins: BuiltinSources,
    /** 用户主动删除过的内置源 key；这些 key 不再自动补回（卸载重装会清空）。 */
    private val dismissedKeys: () -> Set<String> = { emptySet() },
) {
    data class Report(
        var inserted: Int = 0,
        var adopted: Int = 0,
        var updated: Int = 0,
        var pending: Int = 0,
        var failed: Int = 0,
    )

    fun seed(): Report {
        val report = Report()
        val rows = runCatching { sources.list() }.getOrDefault(emptyList())
        val dismissed = runCatching { dismissedKeys() }.getOrDefault(emptySet())
        builtins.entries.forEach { entry ->
            try {
                seedOne(entry, rows, report, dismissed)
            } catch (t: Throwable) {
                report.failed++
            }
        }
        return report
    }

    private fun seedOne(
        entry: BuiltinSources.Entry,
        rows: List<SourceInfo>,
        report: Report,
        dismissed: Set<String>,
    ) {
        val rule = builtins.rule(entry.key) ?: run {
            report.failed++
            return
        }
        val packagedHash = BuiltinSources.hash(rule)
        val site = runCatching { ParsedRule.parse(rule).site }.getOrNull()
        val name = site?.name?.takeIf { it.isNotBlank() } ?: entry.name
        val domain = site?.domain?.takeIf { it.isNotBlank() } ?: entry.domain
        val match = pick(rows, entry, name, domain, packagedHash)

        if (match == null) {
            if (entry.key in dismissed) return
            sources.insertBuiltin(
                id = BUILTIN_ID_PREFIX + entry.key,
                name = name,
                domain = domain,
                ruleJson = rule,
                key = entry.key,
                version = entry.version,
                hash = packagedHash,
            )
            report.inserted++
            return
        }

        val storedHash = BuiltinSources.hash(match.ruleJson)
        val claimed = match.origin == "builtin" && match.builtinKey == entry.key
        // 只有「已认领 + 指纹记录过 + 当前内容不同于指纹」才算用户改过。
        // 旧安装行 / 被 adopt 成 version=0、hash 为空的行不算，必须允许自愈。
        val editedByUser = claimed && match.builtinHash.isNotBlank() && storedHash != match.builtinHash

        // 1) 内容已经一致：只把版本/指纹补齐（认领），不重写规则
        if (storedHash == packagedHash) {
            if (!claimed || match.builtinVersion != entry.version || match.builtinHash != packagedHash) {
                sources.adoptBuiltin(match.id, entry.key, entry.version, packagedHash)
                report.adopted++
            }
            return
        }

        // 2) 用户改过：不覆盖，交给编辑页的「更新 / 保留」提示
        if (editedByUser) {
            report.pending++
            return
        }

        // 3) 内容落后于安装包：按内容升级。不再用 version 判断，
        //    否则「同版本号但旧内容」（覆盖安装 / 旧包写过 / 备份恢复 / 旧分享码覆盖）永远升不上来。
        sources.applyBuiltinRule(match.id, entry.key, rule, entry.version, packagedHash)
        report.updated++
    }

    private fun pick(
        rows: List<SourceInfo>,
        entry: BuiltinSources.Entry,
        name: String,
        domain: String,
        hash: String,
    ): SourceInfo? {
        rows.firstOrNull { it.builtinKey == entry.key }?.let { return it }
        val target = BuiltinSources.normalizeDomain(domain)
        if (target.isNotEmpty()) {
            val candidates = rows.filter { BuiltinSources.normalizeDomain(it.domain) == target }
            if (candidates.isNotEmpty()) {
                candidates.firstOrNull { BuiltinSources.hash(it.ruleJson) == hash }?.let { return it }
                return candidates.minWithOrNull(compareBy({ it.createdAt }, { it.id }))
            }
        }
        val byName = rows.filter { it.name.trim() == name.trim() && it.builtinKey.isBlank() }
        if (byName.size == 1) return byName.first()
        return byName.firstOrNull { BuiltinSources.hash(it.ruleJson) == hash }
    }

    companion object {
        const val BUILTIN_ID_PREFIX = "builtin:"
    }
}
