package app.mangaweave.rule

import com.google.gson.GsonBuilder
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser

/** 解析后的规则：保留原始 JSON 以便合并 pages 覆盖，同时提供强类型视图。 */
class ParsedRule internal constructor(
    val siteJson: JsonObject,
    val site: SiteDef,
) {
    private val gson = GsonBuilder().setLenient().create()

    val pages: List<JsonObject> = (site.pages ?: emptyList()).mapNotNull { element ->
        runCatching { element.asJsonObject }.getOrNull()
    }

    /** 按 pages 覆盖得到当前页配置（对应 Yealico 的 site.pages）。 */
    fun resolve(pageIndex: Int = 0): SiteDef {
        if (pages.isEmpty()) return site
        val page = pages[pageIndex.coerceIn(0, pages.size - 1)]
        val merged = siteJson.deepCopy()
        for ((key, value) in page.entrySet()) {
            when {
                key == "pages" -> Unit
                key == "flags" -> merged.add("flags", mergeFlags(merged.get("flags"), value))
                key == "listRule" || key == "seriesRule" -> merged.add("indexRule", value)
                key == "relListRuleIndex" || key == "relSeriesRuleIndex" -> {
                    val index = runCatching { value.asInt }.getOrDefault(-1)
                    val pool = site.listRules ?: site.seriesRules
                    val picked = pool?.getOrNull(index)
                    if (picked != null) merged.add("indexRule", gson.toJsonTree(picked))
                }
                key == "relDetailRuleIndex" -> Unit
                else -> merged.add(key, value)
            }
        }
        return try {
            gson.fromJson(merged, SiteDef::class.java)
        } catch (t: Throwable) {
            throw RuleException("parse", null, "规则 page 覆盖解析失败：${t.message}", t)
        }
    }

    private fun mergeFlags(base: JsonElement?, extra: JsonElement): JsonElement {
        val out = JsonObject()
        fun merge(element: JsonElement?) {
            when {
                element == null || element.isJsonNull -> Unit
                element.isJsonArray -> element.asJsonArray.forEach { out.addProperty(it.asString, true) }
                element.isJsonObject -> element.asJsonObject.entrySet().forEach { (k, v) ->
                    out.addProperty(k, runCatching { v.asBoolean }.getOrDefault(false))
                }
                element.isJsonPrimitive -> out.addProperty(element.asString, true)
            }
        }
        merge(base)
        merge(extra)
        return out
    }

    companion object {
        private val gson = GsonBuilder().setLenient().create()

        fun parse(json: String): ParsedRule {
            val cleaned = json.trim().removePrefix("\uFEFF")
            if (cleaned.isEmpty()) throw RuleException("parse", null, "规则为空")
            val root = try {
                JsonParser.parseString(cleaned).asJsonObject
            } catch (t: Throwable) {
                throw RuleException("parse", null, "不是合法的 JSON：${t.message}", t)
            }
            val siteJson = if (root.has("site") && root.get("site").isJsonObject) {
                root.getAsJsonObject("site")
            } else {
                root
            }
            val site = try {
                gson.fromJson(siteJson, SiteDef::class.java)
            } catch (t: Throwable) {
                throw RuleException("parse", null, "规则字段类型不匹配：${t.message}", t)
            }
            return ParsedRule(siteJson, site)
        }

        fun toJson(rule: SiteRuleFile): String = gson.toJson(rule)

        fun siteToJson(site: SiteDef, schemaVersion: Int = 1): String {
            val root = JsonObject()
            root.addProperty("schemaVersion", schemaVersion)
            root.add("site", gson.toJsonTree(site))
            return gson.toJson(root)
        }
    }
}

object RuleParser {
    fun parse(json: String): ParsedRule = ParsedRule.parse(json)

    fun toJson(rule: SiteRuleFile): String = ParsedRule.toJson(rule)

    fun siteToJson(site: SiteDef, schemaVersion: Int = 1): String = ParsedRule.siteToJson(site, schemaVersion)
}

object RuleValidator {
    data class Issue(val level: String, val message: String)

    fun validate(parsed: ParsedRule): List<Issue> {
        val issues = mutableListOf<Issue>()
        val site = parsed.site
        if (site.name.isNullOrBlank()) issues.add(Issue("error", "缺少站点名称 name"))
        if (site.domain.isNullOrBlank()) issues.add(Issue("warn", "缺少 domain，相对地址可能无法补全"))
        if (site.indexUrl.isNullOrBlank()) issues.add(Issue("error", "缺少 indexUrl，无法浏览列表"))
        if (site.indexRule?.item == null && site.listRules?.firstOrNull()?.item == null) {
            issues.add(Issue("error", "indexRule.item 为空，无法定位列表项"))
        }
        if (site.indexRule?.title == null) issues.add(Issue("warn", "indexRule.title 为空，列表将没有标题"))
        if (site.indexRule?.cover == null && site.indexRule?.url == null) {
            issues.add(Issue("warn", "列表既没有封面也没有详情链接"))
        }
        if (site.detailRule == null) issues.add(Issue("error", "缺少 detailRule，无法进入详情"))
        val api = site.ext?.chapterApi
        if (site.detailRule?.chapterRule?.item == null && api?.url == null) {
            issues.add(Issue("warn", "detailRule.chapterRule 为空，详情页将没有章节"))
        }
        site.category?.let { category ->
            val staticItems = category.items.orEmpty().filter { it.title.isNotBlank() && it.url.isNotBlank() }
            if (staticItems.isEmpty()) {
                if (category.url.isNullOrBlank()) {
                    issues.add(Issue("warn", "category.url 为空，无法获取源内分类"))
                }
                if (category.rule?.item == null) {
                    issues.add(Issue("warn", "category.rule.item 为空，无法解析分类项"))
                }
            }
            if (category.listUrl != null && !category.listUrl.contains("{page", ignoreCase = true)) {
                issues.add(Issue("warn", "category.listUrl 不含 {page:1}，分类下只能取到第 1 页"))
            }
        }
        if (api?.pageApi == null) {
            val gallery = site.galleryRule
            // item 可选：单图/页规则只用 image + chapterPageUrl（如 3hentai），
            // 只有 item 与 image 同时为空才无法取图。
            if (gallery?.item == null && gallery?.image == null) {
                issues.add(Issue("error", "galleryRule.item 与 image 均为空，无法读取章节图片"))
            } else if (gallery?.image == null && gallery?.item != null) {
                issues.add(Issue("error", "galleryRule.image 为空"))
            }
        }
        val searchUrl = site.searchUrl
        if (searchUrl.isNullOrBlank()) {
            val declared = site.ext?.searchUnavailable?.takeIf { it.isNotBlank() }
            if (declared == null) {
                issues.add(
                    Issue(
                        "warn",
                        "搜索能力：不支持（未配置 searchUrl）；若站点确实没有站内搜索，请用 ext.searchUnavailable 写明原因",
                    ),
                )
            } else {
                issues.add(Issue("info", "搜索能力：不支持（$declared）"))
            }
        } else {
            if (!searchUrl.contains("{keyword", ignoreCase = true)) {
                issues.add(Issue("warn", "searchUrl 缺少 {keyword:} 占位符，搜索结果不会随关键词变化"))
            }
            if (site.searchRule?.item == null) {
                issues.add(Issue("info", "searchRule.item 为空，将回退 indexRule 解析搜索结果"))
            }
        }
        return issues
    }
}
