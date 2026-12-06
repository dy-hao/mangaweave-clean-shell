package app.mangaweave.data

import android.content.Context
import app.mangaweave.syncApplicationNightMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ReadingDirection(val label: String) {
    LTR("从左往右"),
    RTL("从右往左"),
}

enum class ReaderMode(val label: String) {
    PAGED("整页翻页"),
    DOUBLE("双页"),
    WEBTOON("条漫滚动"),
}

enum class ThemeMode(val label: String) {
    SYSTEM("跟随系统"),
    LIGHT("始终浅色"),
    DARK("始终深色"),
}

/** 轻量偏好设置：章节排序、阅读方向、默认阅读模式；阅读模式可被单个作品覆盖。 */
class PreferencesRepository(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = context.getSharedPreferences("mangaweave_preferences", Context.MODE_PRIVATE)

    private val _chapterAscending = MutableStateFlow(prefs.getBoolean(KEY_CHAPTER_ASCENDING, true))
    val chapterAscending: StateFlow<Boolean> = _chapterAscending.asStateFlow()

    private val _readingDirection = MutableStateFlow(
        runCatching { ReadingDirection.valueOf(prefs.getString(KEY_DIRECTION, null).orEmpty()) }
            .getOrDefault(ReadingDirection.LTR),
    )
    val readingDirection: StateFlow<ReadingDirection> = _readingDirection.asStateFlow()

    private val _defaultReaderMode = MutableStateFlow(
        runCatching { ReaderMode.valueOf(prefs.getString(KEY_READER_MODE, null).orEmpty()) }
            .getOrDefault(ReaderMode.PAGED),
    )
    val defaultReaderMode: StateFlow<ReaderMode> = _defaultReaderMode.asStateFlow()

    private val _volumeKeyPaging = MutableStateFlow(prefs.getBoolean(KEY_VOLUME_KEY_PAGING, true))
    val volumeKeyPaging: StateFlow<Boolean> = _volumeKeyPaging.asStateFlow()

    private val _themeMode = MutableStateFlow(
        runCatching { ThemeMode.valueOf(prefs.getString(KEY_THEME_MODE, null).orEmpty()) }
            .getOrDefault(ThemeMode.SYSTEM),
    )
    val themeMode: StateFlow<ThemeMode> = _themeMode.asStateFlow()

    /** 收藏更新检测（纯本地）：默认开启；只在书架可见时低频执行，不阻塞启动。 */
    private val _updatesEnabled = MutableStateFlow(prefs.getBoolean(KEY_UPDATES_ENABLED, true))
    val updatesEnabled: StateFlow<Boolean> = _updatesEnabled.asStateFlow()

    private val _lastUpdateCheckAt = MutableStateFlow(prefs.getLong(KEY_LAST_UPDATE_CHECK_AT, 0L))
    val lastUpdateCheckAt: StateFlow<Long> = _lastUpdateCheckAt.asStateFlow()

    private val _lastUpdateCheckStatus =
        MutableStateFlow(prefs.getString(KEY_LAST_UPDATE_CHECK_STATUS, null).orEmpty())
    val lastUpdateCheckStatus: StateFlow<String> = _lastUpdateCheckStatus.asStateFlow()

    fun setChapterAscending(value: Boolean) {
        if (_chapterAscending.value == value) return
        prefs.edit().putBoolean(KEY_CHAPTER_ASCENDING, value).apply()
        _chapterAscending.value = value
    }

    fun setReadingDirection(value: ReadingDirection) {
        if (_readingDirection.value == value) return
        prefs.edit().putString(KEY_DIRECTION, value.name).apply()
        _readingDirection.value = value
    }

    fun setDefaultReaderMode(value: ReaderMode) {
        if (_defaultReaderMode.value == value) return
        prefs.edit().putString(KEY_READER_MODE, value.name).apply()
        _defaultReaderMode.value = value
    }

    fun setVolumeKeyPaging(value: Boolean) {
        if (_volumeKeyPaging.value == value) return
        prefs.edit().putBoolean(KEY_VOLUME_KEY_PAGING, value).apply()
        _volumeKeyPaging.value = value
    }

    fun setThemeMode(value: ThemeMode) {
        if (_themeMode.value == value) return
        prefs.edit().putString(KEY_THEME_MODE, value.name).apply()
        _themeMode.value = value
        // 同步到系统 per-app 夜间模式，下次冷启动的系统启动页与首帧同色。
        syncApplicationNightMode(appContext, value)
    }

    fun setUpdatesEnabled(value: Boolean) {
        if (_updatesEnabled.value == value) return
        prefs.edit().putBoolean(KEY_UPDATES_ENABLED, value).apply()
        _updatesEnabled.value = value
    }

    fun recordUpdateCheck(at: Long, status: String) {
        prefs.edit()
            .putLong(KEY_LAST_UPDATE_CHECK_AT, at)
            .putString(KEY_LAST_UPDATE_CHECK_STATUS, status)
            .apply()
        _lastUpdateCheckAt.value = at
        _lastUpdateCheckStatus.value = status
    }

    /** 单源的最近搜索词，最新在前，最多 8 个。 */
    fun recentSearches(sourceId: String): List<String> =
        prefs.getString(KEY_RECENT_PREFIX + sourceId, null)
            ?.split('\n')
            ?.filter { it.isNotBlank() }
            .orEmpty()

    fun addRecentSearch(sourceId: String, query: String) {
        val q = query.trim()
        if (q.isEmpty()) return
        val next = (listOf(q) + recentSearches(sourceId).filterNot { it.equals(q, ignoreCase = true) })
            .take(MAX_RECENT_SEARCHES)
        prefs.edit().putString(KEY_RECENT_PREFIX + sourceId, next.joinToString("\n")).apply()
    }

    fun clearRecentSearches(sourceId: String) {
        prefs.edit().remove(KEY_RECENT_PREFIX + sourceId).apply()
    }

    /** 历史「1 页」章节的一次性校正是否已完成（失败时不标记，下次启动重试）。 */
    fun pageCountAuditDone(): Boolean = prefs.getBoolean(KEY_PAGE_AUDIT_DONE, false)

    fun markPageCountAuditDone() {
        prefs.edit().putBoolean(KEY_PAGE_AUDIT_DONE, true).apply()
    }

    /** 作品级阅读模式；未单独设置过则回落到全局默认。 */
    fun readerModeFor(workId: String): ReaderMode {
        val saved = prefs.getString("$KEY_WORK_MODE_PREFIX$workId", null) ?: return _defaultReaderMode.value
        return runCatching { ReaderMode.valueOf(saved) }.getOrDefault(_defaultReaderMode.value)
    }

    fun setReaderModeFor(workId: String, value: ReaderMode) {
        prefs.edit().putString("$KEY_WORK_MODE_PREFIX$workId", value.name).apply()
    }

    companion object {
        /** 收藏更新自动检测的最小间隔（30 分钟）。 */
        const val UPDATE_CHECK_INTERVAL_MS = 30L * 60 * 1000

        private const val KEY_UPDATES_ENABLED = "favorite_updates_enabled"
        private const val KEY_LAST_UPDATE_CHECK_AT = "favorite_updates_last_check_at"
        private const val KEY_LAST_UPDATE_CHECK_STATUS = "favorite_updates_last_check_status"

        private const val KEY_CHAPTER_ASCENDING = "chapter_ascending"
        const val KEY_DIRECTION = "reading_direction"
        const val KEY_READER_MODE = "default_reader_mode"
        const val KEY_VOLUME_KEY_PAGING = "volume_key_paging"
        const val KEY_THEME_MODE = "theme_mode"
        const val KEY_WORK_MODE_PREFIX = "reader_mode_work_"
        const val KEY_RECENT_PREFIX = "recent_search_"
        const val KEY_PAGE_AUDIT_DONE = "page_count_audit_v1_done"
        const val MAX_RECENT_SEARCHES = 8
    }
}
