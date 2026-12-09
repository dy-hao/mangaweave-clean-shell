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

/** 阅读页左/中/右点击区域可绑定的动作。 */
enum class ReaderTapAction(val label: String) {
    PREV("上一页"),
    NEXT("下一页"),
    TOGGLE_CHROME("切换工具栏/状态栏"),
    NONE("无操作"),
}

enum class ReaderTapZone(val label: String) {
    LEFT("左侧"),
    CENTER("中间"),
    RIGHT("右侧"),
}

/** 九宫格位置；序号按上排、中排、下排，每排从左到右。 */
enum class ReaderTapCell(val row: Int, val column: Int, val label: String) {
    TOP_LEFT(0, 0, "上左"),
    TOP_CENTER(0, 1, "上中"),
    TOP_RIGHT(0, 2, "上右"),
    MIDDLE_LEFT(1, 0, "中左"),
    MIDDLE_CENTER(1, 1, "正中"),
    MIDDLE_RIGHT(1, 2, "中右"),
    BOTTOM_LEFT(2, 0, "下左"),
    BOTTOM_CENTER(2, 1, "下中"),
    BOTTOM_RIGHT(2, 2, "下右"),
    ;

    fun mirroredHorizontally(): ReaderTapCell =
        entries.first { it.row == row && it.column == 2 - column }

    companion object {
        fun at(x: Float, y: Float, widthPx: Float, heightPx: Float): ReaderTapCell {
            val column = when {
                x < widthPx / 3f -> 0
                x > widthPx * 2f / 3f -> 2
                else -> 1
            }
            val row = when {
                y < heightPx / 3f -> 0
                y > heightPx * 2f / 3f -> 2
                else -> 1
            }
            return entries[row * 3 + column]
        }
    }
}

/** 某个格子的点按与长按动作。 */
data class ReaderCellActions(
    val tap: ReaderTapAction,
    val longPress: ReaderLongPressAction,
)

/** 长按动作；旧版只有正中格长按显示菜单。 */
enum class ReaderLongPressAction {
    NONE,
    SHOW_MENU,
}

internal fun defaultReaderLongPressActions(): Map<ReaderTapCell, ReaderLongPressAction> =
    ReaderTapCell.entries.associateWith { cell ->
        if (cell == ReaderTapCell.MIDDLE_CENTER) ReaderLongPressAction.SHOW_MENU
        else ReaderLongPressAction.NONE
    }

/**
 * 九宫格点击映射。
 *
 * [left]/[center]/[right] 表示中排三列，保留旧三列 API 与四参数构造。
 * [customized] 为 false 时是默认布局，[effective] 在 RTL 下镜像左右各列；
 * 一旦编辑任意格子，会先固化当前实际显示的完整布局，再逐格保存，之后不再自动镜像。
 *
 * [legacyColumns] 只用于兼容旧代码直接构造的「三列自定义」对象：为 true 时三列动作
 * 作用于所有行。从 SharedPreferences 升级时会通过 [migrateLegacy] 展开并落盘为九格，
 * 不依赖这个运行时兼容分支。
 */
data class ReaderTapZones(
    val left: ReaderTapAction = ReaderTapAction.PREV,
    val center: ReaderTapAction = ReaderTapAction.TOGGLE_CHROME,
    val right: ReaderTapAction = ReaderTapAction.NEXT,
    val customized: Boolean = false,
    val topLeft: ReaderTapAction = ReaderTapAction.PREV,
    val topCenter: ReaderTapAction = ReaderTapAction.PREV,
    val topRight: ReaderTapAction = ReaderTapAction.NEXT,
    val bottomLeft: ReaderTapAction = ReaderTapAction.PREV,
    val bottomCenter: ReaderTapAction = ReaderTapAction.NEXT,
    val bottomRight: ReaderTapAction = ReaderTapAction.NEXT,
    val longPressActions: Map<ReaderTapCell, ReaderLongPressAction> = defaultReaderLongPressActions(),
    val legacyColumns: Boolean = true,
) {
    fun actionFor(zone: ReaderTapZone): ReaderTapAction = when (zone) {
        ReaderTapZone.LEFT -> tapFor(ReaderTapCell.MIDDLE_LEFT)
        ReaderTapZone.CENTER -> tapFor(ReaderTapCell.MIDDLE_CENTER)
        ReaderTapZone.RIGHT -> tapFor(ReaderTapCell.MIDDLE_RIGHT)
    }

    /** 旧三列编辑器 API；修改后仍按三列作用于所有行。 */
    fun withAction(zone: ReaderTapZone, action: ReaderTapAction): ReaderTapZones = when (zone) {
        ReaderTapZone.LEFT -> copy(left = action, customized = true, legacyColumns = true)
        ReaderTapZone.CENTER -> copy(center = action, customized = true, legacyColumns = true)
        ReaderTapZone.RIGHT -> copy(right = action, customized = true, legacyColumns = true)
    }

    /** 首次编辑前把旧三列展开为九格；已经是九格时原样返回。 */
    private fun expandedColumns(): ReaderTapZones {
        if (!legacyColumns) return this
        return copy(
            topLeft = left,
            topCenter = center,
            topRight = right,
            bottomLeft = left,
            bottomCenter = center,
            bottomRight = right,
            legacyColumns = false,
        )
    }

    fun withCellTap(cell: ReaderTapCell, action: ReaderTapAction): ReaderTapZones {
        val base = if (customized && legacyColumns) expandedColumns() else this
        return base.copy(
            left = if (cell == ReaderTapCell.MIDDLE_LEFT) action else base.left,
            center = if (cell == ReaderTapCell.MIDDLE_CENTER) action else base.center,
            right = if (cell == ReaderTapCell.MIDDLE_RIGHT) action else base.right,
            topLeft = if (cell == ReaderTapCell.TOP_LEFT) action else base.topLeft,
            topCenter = if (cell == ReaderTapCell.TOP_CENTER) action else base.topCenter,
            topRight = if (cell == ReaderTapCell.TOP_RIGHT) action else base.topRight,
            bottomLeft = if (cell == ReaderTapCell.BOTTOM_LEFT) action else base.bottomLeft,
            bottomCenter = if (cell == ReaderTapCell.BOTTOM_CENTER) action else base.bottomCenter,
            bottomRight = if (cell == ReaderTapCell.BOTTOM_RIGHT) action else base.bottomRight,
            customized = true,
            legacyColumns = false,
        )
    }

    fun withCellLongPress(cell: ReaderTapCell, action: ReaderLongPressAction): ReaderTapZones {
        val base = if (customized && legacyColumns) expandedColumns() else this
        return base.copy(
            longPressActions = longPressActions + (cell to action),
            customized = true,
            legacyColumns = false,
        )
    }

    /** 未自定义时右开镜像；自定义（含旧三列迁移）后完全按保存值执行。 */
    fun effective(direction: ReadingDirection): ReaderTapZones =
        if (customized || direction == ReadingDirection.LTR) this
        else copy(
            left = right,
            right = left,
            topLeft = topRight,
            topRight = topLeft,
            bottomLeft = bottomRight,
            bottomRight = bottomLeft,
            longPressActions = longPressActions.mapKeys { (cell, _) -> cell.mirroredHorizontally() },
        )

    fun cellActions(cell: ReaderTapCell): ReaderCellActions =
        ReaderCellActions(
            tap = tapFor(cell),
            longPress = longPressActions[cell]
                ?: if (cell == ReaderTapCell.MIDDLE_CENTER) ReaderLongPressAction.SHOW_MENU
                else ReaderLongPressAction.NONE,
        )

    private fun tapFor(cell: ReaderTapCell): ReaderTapAction {
        if (customized && legacyColumns) {
            return when (cell.column) {
                0 -> left
                2 -> right
                else -> center
            }
        }
        return when (cell) {
            ReaderTapCell.TOP_LEFT -> topLeft
            ReaderTapCell.TOP_CENTER -> topCenter
            ReaderTapCell.TOP_RIGHT -> topRight
            ReaderTapCell.MIDDLE_LEFT -> left
            ReaderTapCell.MIDDLE_CENTER -> center
            ReaderTapCell.MIDDLE_RIGHT -> right
            ReaderTapCell.BOTTOM_LEFT -> bottomLeft
            ReaderTapCell.BOTTOM_CENTER -> bottomCenter
            ReaderTapCell.BOTTOM_RIGHT -> bottomRight
        }
    }

    fun tapAt(x: Float, y: Float, widthPx: Float, heightPx: Float): ReaderTapAction {
        if (widthPx <= 0f || heightPx <= 0f) return ReaderTapAction.NONE
        return cellActions(ReaderTapCell.at(x, y, widthPx, heightPx)).tap
    }

    fun longPressAt(x: Float, y: Float, widthPx: Float, heightPx: Float): ReaderLongPressAction {
        if (widthPx <= 0f || heightPx <= 0f) return ReaderLongPressAction.NONE
        return cellActions(ReaderTapCell.at(x, y, widthPx, heightPx)).longPress
    }

    companion object {
        /** 旧版三列自定义迁移：每列动作复制到该列的上、中、下三格。 */
        fun migrateLegacy(
            left: ReaderTapAction,
            center: ReaderTapAction,
            right: ReaderTapAction,
        ): ReaderTapZones = ReaderTapZones(
            left = left,
            center = center,
            right = right,
            customized = true,
            topLeft = left,
            topCenter = center,
            topRight = right,
            bottomLeft = left,
            bottomCenter = center,
            bottomRight = right,
            legacyColumns = false,
        )
    }
}

fun normalizeAutoTurnIntervalMs(raw: Int): Int {
    val rounded = ((raw + 50) / 100) * 100
    return rounded.coerceIn(
        PreferencesRepository.AUTO_TURN_MIN_MS,
        PreferencesRepository.AUTO_TURN_MAX_MS,
    )
}

fun readerAutoTurnIntervalTenths(ms: Int): Int = ms / 100

fun readerAutoTurnIntervalMs(tenths: Int): Int = tenths * 100

/** raw == null 表示旧版本从未写过该键，此时直接使用新默认值 5000ms。 */
fun decodeAutoTurnIntervalMs(raw: Int?, schema: Int): Int {
    if (raw == null) return PreferencesRepository.DEFAULT_AUTO_TURN_INTERVAL_MS
    val ms = if (schema < 2 && raw in 3..30) raw * 1_000 else raw
    return normalizeAutoTurnIntervalMs(ms)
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

/** 内置配色方案；[IRIS] 为原有默认配色，升级后不会改变老用户的视觉。 */
enum class ThemePalette(val label: String) {
    IRIS("紫罗兰"),
    SUNSET("暖橙"),
    TEAL("青碧"),
    ROSE("樱粉"),
}

/** 阅读页底色；均为深色，保证白色文字/图标在整页图片留白处仍然可读。 */
enum class ReaderBackground(val label: String, val color: Int) {
    BLACK("纯黑", 0xFF000000.toInt()),
    GRAY("深灰", 0xFF141414.toInt()),
    GREEN("墨绿", 0xFF16211A.toInt()),
    BROWN("深棕", 0xFF211A16.toInt()),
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

    /** 沉浸全屏：进入阅读隐藏状态栏/导航栏，默认开启。 */
    private val _immersiveFullscreen = MutableStateFlow(prefs.getBoolean(KEY_IMMERSIVE_FULLSCREEN, true))
    val immersiveFullscreen: StateFlow<Boolean> = _immersiveFullscreen.asStateFlow()

    /** 工具栏显示后连续 5 秒无指定操作则自动收起；默认关闭。 */
    private val _autoHideChrome = MutableStateFlow(prefs.getBoolean(KEY_AUTO_HIDE_CHROME, false))
    val autoHideChrome: StateFlow<Boolean> = _autoHideChrome.asStateFlow()

    private val _tapZones = MutableStateFlow(loadTapZones())
    val tapZones: StateFlow<ReaderTapZones> = _tapZones.asStateFlow()

    private val _themeMode = MutableStateFlow(
        runCatching { ThemeMode.valueOf(prefs.getString(KEY_THEME_MODE, null).orEmpty()) }
            .getOrDefault(ThemeMode.SYSTEM),
    )
    val themeMode: StateFlow<ThemeMode> = _themeMode.asStateFlow()

    private val _themePalette = MutableStateFlow(
        runCatching { ThemePalette.valueOf(prefs.getString(KEY_THEME_PALETTE, null).orEmpty()) }
            .getOrDefault(ThemePalette.IRIS),
    )
    val themePalette: StateFlow<ThemePalette> = _themePalette.asStateFlow()

    private val _readerBackground = MutableStateFlow(
        runCatching { ReaderBackground.valueOf(prefs.getString(KEY_READER_BACKGROUND, null).orEmpty()) }
            .getOrDefault(ReaderBackground.BLACK),
    )
    val readerBackground: StateFlow<ReaderBackground> = _readerBackground.asStateFlow()

    /** 阅读页窗口亮度（0.05..1.0）；-1 表示跟随系统。 */
    private val _readerBrightness = MutableStateFlow(
        prefs.getFloat(KEY_READER_BRIGHTNESS, -1f).coerceIn(-1f, 1f),
    )
    val readerBrightness: StateFlow<Float> = _readerBrightness.asStateFlow()

    private val _autoTurnEnabled = MutableStateFlow(prefs.getBoolean(KEY_AUTO_TURN_ENABLED, false))
    val autoTurnEnabled: StateFlow<Boolean> = _autoTurnEnabled.asStateFlow()

    private val _autoTurnIntervalSeconds = MutableStateFlow(loadAutoTurnIntervalMs())
    /** 自动翻页间隔（毫秒），滑杆支持 3–30 秒、0.1 秒步进。 */
    val autoTurnIntervalMs: StateFlow<Int> = _autoTurnIntervalSeconds.asStateFlow()

    /** 远程源同步：启动时与每 6 小时检查一次 feed，默认开启。 */
    private val _autoSyncEnabled = MutableStateFlow(prefs.getBoolean(KEY_AUTO_SYNC_ENABLED, true))
    val autoSyncEnabled: StateFlow<Boolean> = _autoSyncEnabled.asStateFlow()

    private val _feedUrl = MutableStateFlow(
        prefs.getString(KEY_FEED_URL, null)?.takeIf { it.isNotBlank() } ?: DEFAULT_FEED_URL,
    )
    val feedUrl: StateFlow<String> = _feedUrl.asStateFlow()

    private val _lastSyncAt = MutableStateFlow(prefs.getLong(KEY_LAST_SYNC_AT, 0L))
    val lastSyncAt: StateFlow<Long> = _lastSyncAt.asStateFlow()

    private val _lastSyncStatus = MutableStateFlow(prefs.getString(KEY_LAST_SYNC_STATUS, null).orEmpty())
    val lastSyncStatus: StateFlow<String> = _lastSyncStatus.asStateFlow()

    /** 收藏更新检测：默认开启；只在书架可见时低频执行，不阻塞启动。 */
    private val _updatesEnabled = MutableStateFlow(prefs.getBoolean(KEY_UPDATES_ENABLED, true))
    val updatesEnabled: StateFlow<Boolean> = _updatesEnabled.asStateFlow()

    private val _lastUpdateCheckAt = MutableStateFlow(prefs.getLong(KEY_LAST_UPDATE_CHECK_AT, 0L))
    val lastUpdateCheckAt: StateFlow<Long> = _lastUpdateCheckAt.asStateFlow()

    private val _lastUpdateCheckStatus =
        MutableStateFlow(prefs.getString(KEY_LAST_UPDATE_CHECK_STATUS, null).orEmpty())
    val lastUpdateCheckStatus: StateFlow<String> = _lastUpdateCheckStatus.asStateFlow()

    /** 收藏更新后台通知：默认关闭，首次开启时再申请系统通知权限。 */
    private val _updateNotifyEnabled = MutableStateFlow(prefs.getBoolean(KEY_UPDATE_NOTIFY_ENABLED, false))
    val updateNotifyEnabled: StateFlow<Boolean> = _updateNotifyEnabled.asStateFlow()

    /** 后台检测周期（小时）：只允许 6 / 12 / 24，默认 12。 */
    private val _updateNotifyIntervalHours = MutableStateFlow(
        prefs.getInt(KEY_UPDATE_NOTIFY_INTERVAL, DEFAULT_NOTIFY_INTERVAL_HOURS)
            .takeIf { it in NOTIFY_INTERVAL_CHOICES } ?: DEFAULT_NOTIFY_INTERVAL_HOURS,
    )
    val updateNotifyIntervalHours: StateFlow<Int> = _updateNotifyIntervalHours.asStateFlow()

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

    fun setImmersiveFullscreen(value: Boolean) {
        if (_immersiveFullscreen.value == value) return
        prefs.edit().putBoolean(KEY_IMMERSIVE_FULLSCREEN, value).apply()
        _immersiveFullscreen.value = value
    }

    fun setAutoHideChrome(value: Boolean) {
        if (_autoHideChrome.value == value) return
        prefs.edit().putBoolean(KEY_AUTO_HIDE_CHROME, value).apply()
        _autoHideChrome.value = value
    }

    /** 保存九格独立动作；传入前通常已按当前方向固化，保存后不再自动镜像。 */
    fun setTapZones(zones: ReaderTapZones) {
        val next = zones.copy(customized = true, legacyColumns = false)
        persistTapZones(next)
        _tapZones.value = next
    }

    /** 恢复默认九宫格，并重新启用未自定义状态下的 RTL 左右镜像。 */
    fun resetTapZones() {
        val next = ReaderTapZones()
        prefs.edit()
            .remove(KEY_TAP_ZONES_CUSTOMIZED)
            .remove(KEY_TAP_ZONE_MIGRATION)
            .apply {
                ReaderTapCell.entries.forEach { cell ->
                    remove(tapKey(cell))
                    remove(longPressKey(cell))
                }
            }
            .apply()
        _tapZones.value = next
    }

    private fun persistTapZones(zones: ReaderTapZones) {
        prefs.edit().apply {
            putInt(KEY_TAP_ZONE_MIGRATION, TAP_ZONE_SCHEMA_VERSION)
            putBoolean(KEY_TAP_ZONES_CUSTOMIZED, zones.customized)
            // 旧三列键保留为升级前备份，不再作为九格编辑后的读取来源。
            putString(KEY_TAP_ZONE_LEFT, zones.left.name)
            putString(KEY_TAP_ZONE_CENTER, zones.center.name)
            putString(KEY_TAP_ZONE_RIGHT, zones.right.name)
            ReaderTapCell.entries.forEach { cell ->
                val actions = zones.cellActions(cell)
                putString(tapKey(cell), actions.tap.name)
                putString(longPressKey(cell), actions.longPress.name)
            }
        }.apply()
    }

    private fun loadTapZones(): ReaderTapZones {
        val defaults = ReaderTapZones()
        val migrated = prefs.getInt(KEY_TAP_ZONE_MIGRATION, 0) >= TAP_ZONE_SCHEMA_VERSION
        val legacyCustomized = prefs.getBoolean(KEY_TAP_ZONES_CUSTOMIZED, false)
        if (!migrated && legacyCustomized) {
            val restored = ReaderTapZones.migrateLegacy(
                left = readTapAction(KEY_TAP_ZONE_LEFT, ReaderTapAction.PREV),
                center = readTapAction(KEY_TAP_ZONE_CENTER, ReaderTapAction.TOGGLE_CHROME),
                right = readTapAction(KEY_TAP_ZONE_RIGHT, ReaderTapAction.NEXT),
            )
            persistTapZones(restored)
            return restored
        }

        val customized = if (migrated) {
            prefs.getBoolean(KEY_TAP_ZONES_CUSTOMIZED, legacyCustomized)
        } else {
            // 未自定义的旧版本来就是默认九宫格，直接迁移版本号即可。
            false
        }
        val base = defaults
        val taps = ReaderTapCell.entries.associateWith { cell ->
            val fallback = base.cellActions(cell).tap
            readTapAction(tapKey(cell), fallback)
        }
        val longPress = ReaderTapCell.entries.associateWith { cell ->
            val fallback = base.cellActions(cell).longPress
            runCatching {
                ReaderLongPressAction.valueOf(prefs.getString(longPressKey(cell), null).orEmpty())
            }.getOrDefault(fallback)
        }
        return base.copy(
            left = taps.getValue(ReaderTapCell.MIDDLE_LEFT),
            center = taps.getValue(ReaderTapCell.MIDDLE_CENTER),
            right = taps.getValue(ReaderTapCell.MIDDLE_RIGHT),
            topLeft = taps.getValue(ReaderTapCell.TOP_LEFT),
            topCenter = taps.getValue(ReaderTapCell.TOP_CENTER),
            topRight = taps.getValue(ReaderTapCell.TOP_RIGHT),
            bottomLeft = taps.getValue(ReaderTapCell.BOTTOM_LEFT),
            bottomCenter = taps.getValue(ReaderTapCell.BOTTOM_CENTER),
            bottomRight = taps.getValue(ReaderTapCell.BOTTOM_RIGHT),
            longPressActions = longPress,
            customized = customized,
            legacyColumns = false,
        ).also {
            if (!migrated) persistTapZones(it)
        }
    }

    fun setThemeMode(value: ThemeMode) {
        if (_themeMode.value == value) return
        prefs.edit().putString(KEY_THEME_MODE, value.name).apply()
        _themeMode.value = value
        // 同步到系统 per-app 夜间模式，下次冷启动的系统启动页与首帧同色。
        syncApplicationNightMode(appContext, value)
    }

    fun setThemePalette(value: ThemePalette) {
        if (_themePalette.value == value) return
        prefs.edit().putString(KEY_THEME_PALETTE, value.name).apply()
        _themePalette.value = value
    }

    fun setReaderBackground(value: ReaderBackground) {
        if (_readerBackground.value == value) return
        prefs.edit().putString(KEY_READER_BACKGROUND, value.name).apply()
        _readerBackground.value = value
    }

    /** [value] 为 -1 时恢复跟随系统亮度；其余限制在 5%..100%，避免调到全黑找不到界面。 */
    fun setReaderBrightness(value: Float) {
        val clean = if (value < 0f) -1f else value.coerceIn(0.05f, 1f)
        if (_readerBrightness.value == clean) return
        prefs.edit().putFloat(KEY_READER_BRIGHTNESS, clean).apply()
        _readerBrightness.value = clean
    }

    fun setAutoTurnEnabled(value: Boolean) {
        if (_autoTurnEnabled.value == value) return
        prefs.edit().putBoolean(KEY_AUTO_TURN_ENABLED, value).apply()
        _autoTurnEnabled.value = value
    }

    fun setAutoTurnIntervalSeconds(value: Int) {
        val clean = normalizeAutoTurnIntervalMs(value)
        if (_autoTurnIntervalSeconds.value == clean) return
        prefs.edit()
            .putInt(KEY_AUTO_TURN_INTERVAL, clean)
            .putInt(KEY_AUTO_TURN_INTERVAL_SCHEMA, AUTO_TURN_INTERVAL_SCHEMA_MS)
            .apply()
        _autoTurnIntervalSeconds.value = clean
    }

    private fun loadAutoTurnIntervalMs(): Int {
        val raw = if (prefs.contains(KEY_AUTO_TURN_INTERVAL)) {
            prefs.getInt(KEY_AUTO_TURN_INTERVAL, DEFAULT_AUTO_TURN_INTERVAL_MS)
        } else {
            null
        }
        val schema = prefs.getInt(KEY_AUTO_TURN_INTERVAL_SCHEMA, 1)
        return decodeAutoTurnIntervalMs(raw, schema)
    }

    fun setAutoSyncEnabled(value: Boolean) {
        if (_autoSyncEnabled.value == value) return
        prefs.edit().putBoolean(KEY_AUTO_SYNC_ENABLED, value).apply()
        _autoSyncEnabled.value = value
    }

    fun setFeedUrl(url: String) {
        val clean = url.trim().ifBlank { DEFAULT_FEED_URL }
        if (_feedUrl.value == clean) return
        prefs.edit().putString(KEY_FEED_URL, clean).apply()
        _feedUrl.value = clean
    }

    fun recordSyncResult(at: Long, status: String) {
        prefs.edit()
            .putLong(KEY_LAST_SYNC_AT, at)
            .putString(KEY_LAST_SYNC_STATUS, status)
            .apply()
        _lastSyncAt.value = at
        _lastSyncStatus.value = status
    }

    fun setUpdatesEnabled(value: Boolean) {
        if (_updatesEnabled.value == value) return
        prefs.edit().putBoolean(KEY_UPDATES_ENABLED, value).apply()
        _updatesEnabled.value = value
    }

    fun setUpdateNotifyEnabled(value: Boolean) {
        if (_updateNotifyEnabled.value == value) return
        prefs.edit().putBoolean(KEY_UPDATE_NOTIFY_ENABLED, value).apply()
        _updateNotifyEnabled.value = value
    }

    fun setUpdateNotifyIntervalHours(value: Int) {
        val clean = if (value in NOTIFY_INTERVAL_CHOICES) value else DEFAULT_NOTIFY_INTERVAL_HOURS
        if (_updateNotifyIntervalHours.value == clean) return
        prefs.edit().putInt(KEY_UPDATE_NOTIFY_INTERVAL, clean).apply()
        _updateNotifyIntervalHours.value = clean
    }

    /** 是否已经弹过一次系统通知权限对话框；弹过之后不再自动弹，只提供「去系统设置」入口。 */
    fun notificationPermissionAsked(): Boolean = prefs.getBoolean(KEY_NOTIFY_PERMISSION_ASKED, false)

    fun markNotificationPermissionAsked() {
        prefs.edit().putBoolean(KEY_NOTIFY_PERMISSION_ASKED, true).apply()
    }

    /** 同一作品最近一次已通知的「日期|章节指纹」，用于同一天内去重。 */
    fun notificationBaseline(workId: String): String =
        prefs.getString(KEY_NOTIFIED_PREFIX + workId, null).orEmpty()

    fun markNotificationBaseline(workId: String, baseline: String) {
        prefs.edit().putString(KEY_NOTIFIED_PREFIX + workId, baseline).apply()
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

    /** 由 feed 地址推导更新检测地址：同目录下的 updates。 */
    fun updatesUrl(): String = updatesUrlFor(_feedUrl.value)

    /** 用户主动删除的内置源 key：覆盖安装后不再自动补回；卸载重装随偏好清空。 */
    fun builtinDismissedKeys(): Set<String> =
        prefs.getStringSet(KEY_BUILTIN_DISMISSED, emptySet())?.toSet().orEmpty()

    fun dismissBuiltin(key: String) {
        if (key.isBlank()) return
        prefs.edit().putStringSet(KEY_BUILTIN_DISMISSED, builtinDismissedKeys() + key).apply()
    }

    /** 作品级阅读模式；未单独设置过则回落到全局默认。 */
    fun readerModeFor(workId: String): ReaderMode {
        val saved = prefs.getString("$KEY_WORK_MODE_PREFIX$workId", null) ?: return _defaultReaderMode.value
        return runCatching { ReaderMode.valueOf(saved) }.getOrDefault(_defaultReaderMode.value)
    }

    fun setReaderModeFor(workId: String, value: ReaderMode) {
        prefs.edit().putString("$KEY_WORK_MODE_PREFIX$workId", value.name).apply()
    }

    private fun readTapAction(key: String, fallback: ReaderTapAction): ReaderTapAction =
        runCatching { ReaderTapAction.valueOf(prefs.getString(key, null).orEmpty()) }
            .getOrDefault(fallback)

    private fun tapKey(cell: ReaderTapCell): String = "reader_tap_${cell.name.lowercase()}"

    private fun longPressKey(cell: ReaderTapCell): String =
        "reader_long_press_${cell.name.lowercase()}"

    companion object {
        /** 线上远程源 feed；同步成功后由服务器 rebuild 更新。 */
        const val DEFAULT_FEED_URL =
            "http://8.163.96.182:8080/r/f48529f657e2028878dd24ed042a7aaf/feed.json"

        /** 自动同步的最小间隔（6 小时）。 */
        const val AUTO_SYNC_INTERVAL_MS = 6L * 60 * 60 * 1000

        /** 收藏更新自动检测的最小间隔（30 分钟）。 */
        const val UPDATE_CHECK_INTERVAL_MS = 30L * 60 * 1000

        /** 后台通知检测可选的周期（小时）。 */
        val NOTIFY_INTERVAL_CHOICES = listOf(6, 12, 24)
        const val DEFAULT_NOTIFY_INTERVAL_HOURS = 12

        /** 自动翻页间隔滑杆：3–30 秒，内部以 100ms 为最小步进。 */
        const val AUTO_TURN_MIN_MS = 3_000
        const val AUTO_TURN_MAX_MS = 30_000
        const val AUTO_TURN_STEP_MS = 100
        const val DEFAULT_AUTO_TURN_INTERVAL_MS = 5_000
        private const val KEY_AUTO_TURN_INTERVAL_SCHEMA = "reader_auto_turn_interval_schema"
        private const val AUTO_TURN_INTERVAL_SCHEMA_MS = 2

        fun updatesUrlFor(feedUrl: String): String {
            val clean = feedUrl.trim()
            if (clean.isEmpty()) return ""
            val slash = clean.lastIndexOf('/')
            return if (slash > 0) clean.substring(0, slash) + "/updates" else clean
        }

        private const val KEY_AUTO_SYNC_ENABLED = "remote_auto_sync_enabled"
        private const val KEY_FEED_URL = "remote_feed_url"
        private const val KEY_LAST_SYNC_AT = "remote_last_sync_at"
        private const val KEY_LAST_SYNC_STATUS = "remote_last_sync_status"
        private const val KEY_UPDATES_ENABLED = "favorite_updates_enabled"
        private const val KEY_LAST_UPDATE_CHECK_AT = "favorite_updates_last_check_at"
        private const val KEY_LAST_UPDATE_CHECK_STATUS = "favorite_updates_last_check_status"
        private const val KEY_UPDATE_NOTIFY_ENABLED = "favorite_updates_notify_enabled"
        private const val KEY_UPDATE_NOTIFY_INTERVAL = "favorite_updates_notify_interval_hours"
        private const val KEY_NOTIFY_PERMISSION_ASKED = "favorite_updates_notify_permission_asked"
        private const val KEY_NOTIFIED_PREFIX = "favorite_updates_notified_"

        private const val KEY_CHAPTER_ASCENDING = "chapter_ascending"
        const val KEY_DIRECTION = "reading_direction"
        const val KEY_READER_MODE = "default_reader_mode"
        const val KEY_VOLUME_KEY_PAGING = "volume_key_paging"
        const val KEY_IMMERSIVE_FULLSCREEN = "reader_immersive_fullscreen"
        const val KEY_AUTO_HIDE_CHROME = "reader_auto_hide_chrome"
        const val KEY_TAP_ZONE_LEFT = "reader_tap_zone_left"
        const val KEY_TAP_ZONE_CENTER = "reader_tap_zone_center"
        const val KEY_TAP_ZONE_RIGHT = "reader_tap_zone_right"
        const val KEY_TAP_ZONES_CUSTOMIZED = "reader_tap_zones_customized"
        private const val KEY_TAP_ZONE_MIGRATION = "reader_tap_zone_schema"
        private const val TAP_ZONE_SCHEMA_VERSION = 2
        const val KEY_THEME_MODE = "theme_mode"
        const val KEY_THEME_PALETTE = "theme_palette"
        const val KEY_READER_BACKGROUND = "reader_background"
        const val KEY_READER_BRIGHTNESS = "reader_brightness"
        const val KEY_AUTO_TURN_ENABLED = "reader_auto_turn_enabled"
        const val KEY_AUTO_TURN_INTERVAL = "reader_auto_turn_interval_seconds"
        const val KEY_WORK_MODE_PREFIX = "reader_mode_work_"
        const val KEY_RECENT_PREFIX = "recent_search_"
        const val KEY_PAGE_AUDIT_DONE = "page_count_audit_v1_done"
        const val KEY_BUILTIN_DISMISSED = "builtin_dismissed_keys"
        const val MAX_RECENT_SEARCHES = 8
    }
}
