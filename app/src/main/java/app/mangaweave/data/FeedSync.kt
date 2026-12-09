package app.mangaweave.data

import android.content.Context
import app.mangaweave.net.SourceGateway
import app.mangaweave.rule.ParsedRule
import com.google.gson.Gson
import com.google.gson.JsonElement
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * 远程源同步结果。
 *
 * added     feed 中新增、库里没有的源
 * updated   规则有更新并已应用
 * unchanged 内容已是最新（可能只补齐了 feed 标识）
 * skipped   用户改过规则 / 本地版本更新 / 自建源规则不同，保持现状
 * failed    feed 条目本身不可用（规则缺失或无法解析）
 * removed   feed 明确下线的源（removed 列表），客户端同步时一并删除
 */
data class FeedSyncResult(
    val at: Long,
    val added: Int = 0,
    val updated: Int = 0,
    val unchanged: Int = 0,
    val skipped: Int = 0,
    val failed: Int = 0,
    val removed: Int = 0,
    val error: String? = null,
) {
    val ok: Boolean get() = error == null

    /** 设置页与 Toast 共用的一句话结果。 */
    fun summary(): String = if (error != null) {
        "失败：$error"
    } else {
        buildString {
            append("成功：新增 $added / 更新 $updated / 已是最新 $unchanged")
            if (skipped > 0) append(" / 跳过 $skipped")
            if (removed > 0) append(" / 移除 $removed")
        }
    }
}

/**
 * 订阅远程 feed 并同步源规则。
 *
 * feed 结构（服务器 rulepage/build.py 生成）：
 * `{ schemaVersion, generatedAt, pageUrl, sources: [{ key, name, domain, version, enabled, rule }] }`
 *
 * 合并策略：
 * - 按 feed_key → builtin_key → 规范化域名 → 名称 依次匹配，绝不产生重复行；
 * - 用户手动改过的规则（当前指纹与上次写入指纹不一致）不覆盖；
 * - 用户自建源只有内容完全一致时才「认领」为 feed 源，避免覆盖自定义规则；
 * - 只删除 feed 的 removed 列表中明确下线、且未被用户修改的源。
 */
class FeedSyncManager(
    context: Context,
    private val sources: SourceRepository,
    private val gateway: SourceGateway,
    private val preferences: PreferencesRepository,
) {
    private val appContext = context.applicationContext
    private val gson = Gson()
    private val mutex = Mutex()

    /** 上次自动同步尝试时间，用于「启动 + 每 6 小时」节流（失败也计入）。 */
    private val attemptPrefs = appContext.getSharedPreferences("mangaweave_feed_sync", Context.MODE_PRIVATE)

    private data class Envelope(
        val schemaVersion: Int = 1,
        val generatedAt: String = "",
        val pageUrl: String = "",
        val sources: List<Entry> = emptyList(),
        /** 已下线的源 key：同步时从本地删除对应 feed 源（用户改过的规则不删）。 */
        val removed: List<String> = emptyList(),
    )

    private data class Entry(
        val key: String = "",
        val name: String = "",
        val domain: String = "",
        val version: Long = 0,
        val enabled: Boolean = true,
        val rule: JsonElement? = null,
    )

    /** 启动 / 定时调用：仅在开启自动同步且距上次尝试超过间隔时才真正请求。 */
    suspend fun syncIfDue() {
        if (!preferences.autoSyncEnabled.value) return
        val last = attemptPrefs.getLong(KEY_LAST_ATTEMPT, 0L)
        if (last > 0 && System.currentTimeMillis() - last < PreferencesRepository.AUTO_SYNC_INTERVAL_MS) return
        sync("auto")
    }

    /** 手动或自动同步；同一时间只跑一次。 */
    suspend fun sync(trigger: String): FeedSyncResult = mutex.withLock {
        val startedAt = System.currentTimeMillis()
        attemptPrefs.edit().putLong(KEY_LAST_ATTEMPT, startedAt).apply()
        val result = runCatching {
            val url = preferences.feedUrl.value
            if (url.isBlank()) error("未配置同步地址")
            val body = withContext(Dispatchers.IO) {
                gateway.fetchRaw(url, mapOf("accept" to "application/json"))
            }
            val envelope = gson.fromJson(body, Envelope::class.java)
                ?: error("feed 内容为空")
            if (envelope.sources.isEmpty()) error("feed 中没有源")
            apply(envelope, startedAt)
        }.getOrElse { t ->
            FeedSyncResult(at = startedAt, error = t.message ?: t.javaClass.simpleName)
        }
        val prefix = if (result.ok) "成功" else "失败"
        preferences.recordSyncResult(result.at, result.summary())
        android.util.Log.i(
            "MW_SYNC",
            "[$trigger] $prefix added=${result.added} updated=${result.updated} " +
                "unchanged=${result.unchanged} skipped=${result.skipped} failed=${result.failed} " +
                "removed=${result.removed} error=${result.error.orEmpty()}",
        )
        result
    }

    private fun apply(envelope: Envelope, at: Long): FeedSyncResult {
        val rows = sources.list().toMutableList()
        var added = 0
        var updated = 0
        var unchanged = 0
        var skipped = 0
        var failed = 0
        var removed = 0
        val changedIds = mutableListOf<String>()

        envelope.sources.forEach { item ->
            val key = item.key.trim()
            if (key.isEmpty() || item.rule == null) {
                failed++
                return@forEach
            }
            val ruleJson = gson.toJson(item.rule)
            val hash = BuiltinSources.hash(ruleJson)
            val site = runCatching { ParsedRule.parse(ruleJson).site }.getOrNull()
            val name = site?.name?.takeIf { it.isNotBlank() } ?: item.name.ifBlank { key }
            val domain = site?.domain?.takeIf { it.isNotBlank() } ?: item.domain
            val existing = pick(rows, key, name, domain)

            if (existing == null) {
                val id = FEED_ID_PREFIX + key
                sources.insertFeedSource(
                    id = id,
                    name = name,
                    domain = domain,
                    ruleJson = ruleJson,
                    key = key,
                    version = item.version,
                    hash = hash,
                    enabled = item.enabled,
                )
                rows.add(
                    SourceInfo(
                        id = id,
                        name = name,
                        domain = domain,
                        ruleJson = ruleJson,
                        enabled = item.enabled,
                        origin = "feed",
                        feedKey = key,
                        feedVersion = item.version,
                        feedHash = hash,
                    ),
                )
                added++
                changedIds += id
                return@forEach
            }

            val currentHash = BuiltinSources.hash(existing.ruleJson)
            val fromFeed = existing.feedKey.isNotBlank()
            val fromBuiltin = existing.builtinKey.isNotBlank()
            val userEdited = when {
                fromFeed -> existing.feedHash.isNotBlank() && currentHash != existing.feedHash
                fromBuiltin -> existing.builtinHash.isNotBlank() && currentHash != existing.builtinHash
                // 用户自建：内容不同就不碰，避免把自定义规则覆盖成 feed 版本。
                else -> currentHash != hash
            }
            if (userEdited) {
                skipped++
                return@forEach
            }
            if (currentHash == hash) {
                if (existing.feedKey != key || existing.feedVersion != item.version ||
                    existing.feedHash != hash || existing.name != name || existing.domain != domain
                ) {
                    sources.adoptFeed(existing.id, key, item.version, hash, name, domain)
                }
                unchanged++
                return@forEach
            }
            // 本地记录的 feed 版本比远程更新（例如 feed 回滚），保留本地。
            if (fromFeed && existing.feedVersion > item.version) {
                skipped++
                return@forEach
            }
            sources.applyFeedRule(existing.id, key, item.version, hash, name, domain, ruleJson)
            updated++
            changedIds += existing.id
        }

        // 下线列表：只删除由 feed 管理、且规则没被用户改过的行。
        // 本地也维护一份已知下线 key，避免旧客户端等到线上 feed 补 removed 才删除。
        // 仍然出现在 sources 里的 key 不删（防止配置同时写了两处时误删）。
        val presentKeys = envelope.sources.map { it.key.trim() }.toSet()
        val retiredKeys = (envelope.removed + LOCAL_RETIRED_KEYS).map { it.trim() }.distinct()
        retiredKeys.forEach { key ->
            if (key.isEmpty() || key in presentKeys) return@forEach
            val target = rows.firstOrNull {
                it.feedKey == key ||
                    it.id == FEED_ID_PREFIX + key ||
                    it.id == LEGACY_FEED_ID_PREFIX + key
            } ?: return@forEach
            val editedByUser = target.feedHash.isNotBlank() &&
                BuiltinSources.hash(target.ruleJson) != target.feedHash
            if (editedByUser) {
                skipped++
                return@forEach
            }
            sources.delete(target.id)
            rows.remove(target)
            changedIds += target.id
            removed++
        }

        changedIds.forEach { gateway.invalidate(it) }
        return FeedSyncResult(
            at = at,
            added = added,
            updated = updated,
            unchanged = unchanged,
            skipped = skipped,
            failed = failed,
            removed = removed,
        )
    }

    private fun pick(rows: List<SourceInfo>, key: String, name: String, domain: String): SourceInfo? {
        rows.firstOrNull { it.feedKey == key }?.let { return it }
        rows.firstOrNull { it.builtinKey == key }?.let { return it }
        val target = BuiltinSources.normalizeDomain(domain)
        if (target.isNotEmpty()) {
            rows.firstOrNull { BuiltinSources.normalizeDomain(it.domain) == target }?.let { return it }
        }
        val byName = rows.filter { it.name.trim() == name.trim() }
        return if (byName.size == 1) byName.first() else null
    }

    private companion object {
        const val FEED_ID_PREFIX = "feed:"
        const val LEGACY_FEED_ID_PREFIX = "remote:"
        const val KEY_LAST_ATTEMPT = "last_attempt_at"

        /** 已在所有渠道下线的源：即使线上 feed 暂时没补 removed，也从本地清掉。 */
        val LOCAL_RETIRED_KEYS = listOf("dongman")
    }
}
