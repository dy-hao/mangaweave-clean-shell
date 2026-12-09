package app.mangaweave

import android.content.Context
import app.mangaweave.data.BackupRepository
import app.mangaweave.data.BuiltinSourceSeeder
import app.mangaweave.data.BuiltinSources
import app.mangaweave.data.BrowseSessionStore
import app.mangaweave.data.ChapterPageCache
import app.mangaweave.data.DownloadRepository
import app.mangaweave.data.FeedSyncManager
import app.mangaweave.data.HistoryRepository
import app.mangaweave.data.RefreshGuard
import app.mangaweave.data.MangaDb
import app.mangaweave.data.MigrationManager
import app.mangaweave.data.MigrationRepository
import app.mangaweave.data.PageCountAudit
import app.mangaweave.data.PreferencesRepository
import app.mangaweave.data.ProgressRepository
import app.mangaweave.data.SourceRepository
import app.mangaweave.data.UpdateChecker
import app.mangaweave.data.WorkRepository
import app.mangaweave.data.WorkUpdateRepository
import app.mangaweave.net.ImageDiskCache
import app.mangaweave.net.ImageLoader
import app.mangaweave.net.SourceGateway
import app.mangaweave.download.DownloadController
import app.mangaweave.notify.UpdateNotifier

/** 手写依赖容器：不引入 Hilt/KSP，降低构建风险。 */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    init {
        // 旧版本的「线路检测」结果只服务于已移除的线路筛选，升级后一次性清掉。
        appContext.getSharedPreferences("source_routes", Context.MODE_PRIVATE).edit().clear().apply()
    }

    val db: MangaDb = MangaDb(appContext)
    val preferences = PreferencesRepository(appContext)
    val sourceRepository = SourceRepository(db)
    val builtinSources = BuiltinSources(appContext)
    val builtinSeeder = BuiltinSourceSeeder(sourceRepository, builtinSources, preferences::builtinDismissedKeys)
    val workRepository = WorkRepository(db, sourceRepository)
    val workUpdateRepository = WorkUpdateRepository(db)
    val progressRepository = ProgressRepository(db, workRepository)
    val historyRepository = HistoryRepository(db)
    val migrationRepository = MigrationRepository(db, workRepository, progressRepository)
    val pageCache = ChapterPageCache(appContext)
    val gateway = SourceGateway(appContext, sourceRepository, pageCache, workRepository)
    val updateChecker = UpdateChecker(
        works = workRepository,
        sources = sourceRepository,
        gateway = gateway,
        preferences = preferences,
        updates = workUpdateRepository,
    )
    /** 收藏更新通知：PostNotification 统一走这里，WorkManager 后台任务与前台共用。 */
    val updateNotifier = UpdateNotifier(appContext)
    /** 源内浏览的内存快照：从详情返回时恢复列表与滚动位置。 */
    val browseSessions = BrowseSessionStore()
    val refreshGuard = RefreshGuard()
    val imageDiskCache = ImageDiskCache(appContext.filesDir)
    val imageLoader = ImageLoader(gateway, appContext, imageDiskCache)
    val downloads = DownloadRepository(appContext, db)
    val downloadController = DownloadController(downloads, workRepository, imageLoader, gateway)
    val migrationManager = MigrationManager(
        sources = sourceRepository,
        works = workRepository,
        progress = progressRepository,
        migrations = migrationRepository,
        gateway = gateway,
    )
    val backupRepository = BackupRepository(db, workRepository, sourceRepository, historyRepository)
    /** 远程源规则订阅：启动与每 6 小时合并 feed；也可在设置页手动同步。 */
    val feedSync = FeedSyncManager(appContext, sourceRepository, gateway, preferences)
    val pageCountAudit = PageCountAudit(
        db = db,
        works = workRepository,
        sources = sourceRepository,
        history = historyRepository,
        gateway = gateway,
        preferences = preferences,
    )
}
