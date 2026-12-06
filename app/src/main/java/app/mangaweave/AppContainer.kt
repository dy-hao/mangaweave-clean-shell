package app.mangaweave

import android.content.Context
import app.mangaweave.data.BackupRepository
import app.mangaweave.data.BuiltinSourceSeeder
import app.mangaweave.data.BuiltinSources
import app.mangaweave.data.BrowseSessionStore
import app.mangaweave.data.ChapterPageCache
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

/** 手写依赖容器：不引入 Hilt/KSP，降低构建风险。 */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext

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
    val gateway = SourceGateway(appContext, sourceRepository, pageCache)
    val updateChecker = UpdateChecker(
        works = workRepository,
        sources = sourceRepository,
        gateway = gateway,
        preferences = preferences,
        updates = workUpdateRepository,
    )
    /** 源内浏览的内存快照：从详情返回时恢复列表与滚动位置。 */
    val browseSessions = BrowseSessionStore()
    val refreshGuard = RefreshGuard()
    val imageDiskCache = ImageDiskCache(appContext.filesDir)
    val imageLoader = ImageLoader(gateway, appContext, imageDiskCache)
    val migrationManager = MigrationManager(
        sources = sourceRepository,
        works = workRepository,
        progress = progressRepository,
        migrations = migrationRepository,
        gateway = gateway,
    )
    val backupRepository = BackupRepository(db, workRepository, sourceRepository, historyRepository)
    /** 远程源同步：订阅 feed，启动与每 6 小时把最新规则合并进本地源。 */
    val feedSync = FeedSyncManager(appContext, sourceRepository, gateway, preferences)
    val pageCountAudit = PageCountAudit(
        db = db,
        works = workRepository,
        sources = sourceRepository,
        history = historyRepository,
        gateway = gateway,
        preferences = preferences,
    )

    // 内置源补齐不再放在容器初始化里：它会打开数据库、读取并解析全部内置规则、计算指纹，
    // 放在这里等于在 Application.onCreate 主线程同步做完整套 IO，是冷启动的主要阻塞点之一。
    // 现在由 MangaWeaveApp 在 IO 线程上按顺序执行（见 MangaWeaveApp.onCreate）。
}
