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
import app.mangaweave.data.WorkRepository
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
    val progressRepository = ProgressRepository(db, workRepository)
    val historyRepository = HistoryRepository(db)
    val migrationRepository = MigrationRepository(db, workRepository, progressRepository)
    val pageCache = ChapterPageCache(appContext)
    val gateway = SourceGateway(appContext, sourceRepository, pageCache)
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

    init {
        // 首次启动 / 覆盖安装后先把内置源补齐：同步执行，保证首帧就能看到，
        // 且重复执行只做「认领 / 补缺 / 版本更新」，不会复制出第二条。
        builtinSeeder.seed()
    }
}
