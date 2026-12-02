package app.mangaweave.data

import app.mangaweave.rule.ListItem

/**
 * 一次源内浏览的内存快照。
 *
 * 只用于「从作品详情返回」这种同一进程内的往返：列表、已加载页数、分类选择、
 * 网格滚动位置都原样恢复，不再重新请求首页。离开浏览页（返回发现页）时清除。
 */
data class BrowseSession(
    val items: List<ListItem>,
    val page: Int,
    val currentPage: Int,
    val ended: Boolean,
    val error: String?,
    val categoryUrl: String?,
    val categoryName: String,
    val categories: List<ListItem>,
    /** UI 层分类加载状态的枚举名（避免 data 层依赖 Compose）。 */
    val categoryState: String,
    val scrollIndex: Int,
    val scrollOffset: Int,
    val seenUrls: Set<String>,
)

/** 按源保存浏览快照；进程结束即丢失。 */
class BrowseSessionStore {
    private val sessions = mutableMapOf<String, BrowseSession>()

    fun get(sourceId: String): BrowseSession? = sessions[sourceId]

    fun save(sourceId: String, session: BrowseSession) {
        sessions[sourceId] = session
    }

    fun clear(sourceId: String) {
        sessions.remove(sourceId)
    }
}
