package app.mangaweave

import android.app.Application
import android.app.UiModeManager
import android.content.Context
import android.os.Build
import app.mangaweave.data.PreferencesRepository
import app.mangaweave.data.ThemeMode
import app.mangaweave.util.Perf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 把 App 内主题偏好同步到系统级的 per-app 夜间模式（Android 12+）。
 *
 * 桌面点图标时，系统启动窗口在进程启动前就按该 App 的夜间模式解析资源；
 * 只有同步到系统，`values-night` 才会在「系统浅色 + App 强制深色」时也选到深色，
 * 避免系统浅色启动页过渡到深色首帧的闪色。
 */
internal fun syncApplicationNightMode(context: Context, mode: ThemeMode) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
    val desired = when (mode) {
        ThemeMode.LIGHT -> UiModeManager.MODE_NIGHT_NO
        ThemeMode.DARK -> UiModeManager.MODE_NIGHT_YES
        ThemeMode.SYSTEM -> UiModeManager.MODE_NIGHT_AUTO
    }
    val marker = context.getSharedPreferences("mangaweave_internal", Context.MODE_PRIVATE)
    if (marker.getInt(KEY_APP_NIGHT_MODE, Int.MIN_VALUE) == desired) return
    context.getSystemService(UiModeManager::class.java)?.setApplicationNightMode(desired)
    marker.edit().putInt(KEY_APP_NIGHT_MODE, desired).apply()
}

private const val KEY_APP_NIGHT_MODE = "app_night_mode"

class MangaWeaveApp : Application() {
    lateinit var container: AppContainer
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        Perf.mark("app.onCreate.start")
        container = AppContainer(this)
        // 先修正系统级夜间模式，后续启动窗口与首帧资源都按同一模式解析。
        syncApplicationNightMode(this, container.preferences.themeMode.value)
        Perf.mark("app.container.ready")
        // 校正旧版本遗留的「1 页」章节：只查 page_count=1 的记录，后台执行不阻塞启动
        appScope.launch { container.pageCountAudit.runIfNeeded() }
        // 远程源自动同步：启动先检查一次（距上次超过 6 小时才会真正请求），
        // 之后进程存活期间每 6 小时再检查；开关与状态在设置页「远程源同步」里可见。
        appScope.launch { container.feedSync.syncIfDue() }
        appScope.launch {
            while (isActive) {
                delay(PreferencesRepository.AUTO_SYNC_INTERVAL_MS)
                container.feedSync.syncIfDue()
            }
        }
    }
}
