package app.mangaweave

import android.app.Application
import android.app.UiModeManager
import android.content.Context
import android.os.Build
import app.mangaweave.data.PreferencesRepository
import app.mangaweave.data.ThemeMode
import app.mangaweave.notify.UpdateNotifyScheduler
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
        // 前台判断与通知渠道只需要轻量注册，放在主线程完成；真正的调度对齐在 IO 线程。
        AppForeground.register(this)
        container.updateNotifier.ensureChannel()
        Perf.mark("app.container.ready")
        // 所有启动期 IO 都放到 IO 线程，主线程只负责把首帧画出来。
        appScope.launch {
            // 通知开关与周期可能在上次进程被升级/清理时没有落地，这里对齐一次 WorkManager 状态。
            runCatching { UpdateNotifyScheduler.reconcile(this@MangaWeaveApp, container.preferences) }
            // 先补齐/升级内置源，再让 feed 按 key、域名与规则指纹合并，避免重复行。
            Perf.mark("startup.seed.start")
            runCatching { container.builtinSeeder.seed() }
            Perf.mark("startup.seed.done")
            // 校正旧版本遗留的「1 页」章节：只查 page_count=1 的记录，后台执行不阻塞启动。
            launch { container.pageCountAudit.runIfNeeded() }
            // 启动与每 6 小时检查远程规则 feed；开关和状态在设置页可见。
            launch { container.feedSync.syncIfDue() }
            while (isActive) {
                delay(PreferencesRepository.AUTO_SYNC_INTERVAL_MS)
                container.feedSync.syncIfDue()
            }
        }
    }
}
