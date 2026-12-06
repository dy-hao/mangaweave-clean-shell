package app.mangaweave.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import app.mangaweave.rule.RuleParser
import app.mangaweave.rule.SitePresets

class MangaDb(context: Context) : SQLiteOpenHelper(context, "mangaweave.db", null, 11) {

    override fun onConfigure(db: SQLiteDatabase) {
        db.setForeignKeyConstraintsEnabled(true)
        db.enableWriteAheadLogging()
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE work(
                id TEXT PRIMARY KEY,
                title TEXT NOT NULL,
                author TEXT NOT NULL DEFAULT '',
                description TEXT NOT NULL DEFAULT '',
                cover_url TEXT NOT NULL DEFAULT '',
                status TEXT NOT NULL DEFAULT '',
                categories TEXT NOT NULL DEFAULT '',
                favorite INTEGER NOT NULL DEFAULT 0,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL,
                last_read_at INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE source_entry(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                work_id TEXT NOT NULL,
                source_id TEXT NOT NULL,
                remote_url TEXT NOT NULL,
                remote_title TEXT NOT NULL DEFAULT '',
                remote_cover TEXT NOT NULL DEFAULT '',
                is_primary INTEGER NOT NULL DEFAULT 0,
                deleted INTEGER NOT NULL DEFAULT 0,
                created_at INTEGER NOT NULL,
                UNIQUE(source_id, remote_url)
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE chapter(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                entry_id INTEGER NOT NULL,
                remote_url TEXT NOT NULL,
                title TEXT NOT NULL,
                number REAL NOT NULL DEFAULT 0,
                chapter_id TEXT NOT NULL DEFAULT '',
                is_read INTEGER NOT NULL DEFAULT 0,
                last_page INTEGER NOT NULL DEFAULT 0,
                page_count INTEGER NOT NULL DEFAULT 0,
                updated_at INTEGER NOT NULL,
                UNIQUE(entry_id, remote_url)
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE work_progress(
                work_id TEXT PRIMARY KEY,
                entry_id INTEGER NOT NULL,
                chapter_id INTEGER NOT NULL,
                chapter_name TEXT NOT NULL DEFAULT '',
                chapter_number REAL NOT NULL DEFAULT 0,
                page INTEGER NOT NULL DEFAULT 0,
                page_count INTEGER NOT NULL DEFAULT 0,
                percent REAL NOT NULL DEFAULT 0,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE history(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                work_id TEXT NOT NULL,
                work_title TEXT NOT NULL,
                entry_id INTEGER NOT NULL,
                chapter_id INTEGER NOT NULL,
                chapter_title TEXT NOT NULL,
                chapter_number REAL NOT NULL DEFAULT 0,
                page INTEGER NOT NULL DEFAULT 0,
                page_count INTEGER NOT NULL DEFAULT 0,
                read_at INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE source(
                id TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                domain TEXT NOT NULL DEFAULT '',
                rule_json TEXT NOT NULL,
                enabled INTEGER NOT NULL DEFAULT 1,
                health TEXT NOT NULL DEFAULT 'unknown',
                last_check_at INTEGER NOT NULL DEFAULT 0,
                last_error TEXT NOT NULL DEFAULT '',
                last_used_at INTEGER NOT NULL DEFAULT 0,
                last_ok_at INTEGER NOT NULL DEFAULT 0,
                created_at INTEGER NOT NULL,
                builtin_key TEXT NOT NULL DEFAULT '',
                origin TEXT NOT NULL DEFAULT 'user',
                builtin_version INTEGER NOT NULL DEFAULT 0,
                builtin_hash TEXT NOT NULL DEFAULT '',
                feed_key TEXT NOT NULL DEFAULT '',
                feed_version INTEGER NOT NULL DEFAULT 0,
                feed_hash TEXT NOT NULL DEFAULT ''
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE source_health_event(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                source_id TEXT NOT NULL,
                kind TEXT NOT NULL,
                detail TEXT NOT NULL DEFAULT '',
                created_at INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE category(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL UNIQUE,
                sort INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE work_category(
                work_id TEXT NOT NULL,
                category_id INTEGER NOT NULL,
                PRIMARY KEY(work_id, category_id)
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE migration_log(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                work_id TEXT NOT NULL,
                from_entry_id INTEGER NOT NULL,
                to_entry_id INTEGER NOT NULL,
                chapter_map TEXT NOT NULL DEFAULT '',
                previous_progress TEXT NOT NULL DEFAULT '',
                created_at INTEGER NOT NULL,
                rolled_back INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE work_update(
                work_id TEXT PRIMARY KEY,
                entry_id INTEGER NOT NULL DEFAULT 0,
                source_key TEXT NOT NULL DEFAULT '',
                remote_url TEXT NOT NULL DEFAULT '',
                chapter_count INTEGER NOT NULL DEFAULT 0,
                latest_title TEXT NOT NULL DEFAULT '',
                latest_url TEXT NOT NULL DEFAULT '',
                published_at INTEGER NOT NULL DEFAULT 0,
                signature TEXT NOT NULL DEFAULT '',
                rule_version INTEGER NOT NULL DEFAULT 0,
                new_count INTEGER NOT NULL DEFAULT 0,
                checked_at INTEGER NOT NULL DEFAULT 0,
                update_at INTEGER NOT NULL DEFAULT 0,
                via TEXT NOT NULL DEFAULT '',
                error TEXT NOT NULL DEFAULT ''
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX idx_entry_work ON source_entry(work_id)")
        db.execSQL("CREATE INDEX idx_chapter_entry ON chapter(entry_id)")
        db.execSQL("CREATE INDEX idx_history_time ON history(read_at DESC)")
        db.execSQL("CREATE INDEX idx_history_work ON history(work_id, read_at DESC)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            // 历史改为「每作品一行」：清理早期按章节累计的重复行，保留每部作品最近读取的一条。
            db.execSQL(
                """
                DELETE FROM history WHERE EXISTS (
                    SELECT 1 FROM history newer
                    WHERE newer.work_id = history.work_id
                      AND (newer.read_at > history.read_at
                           OR (newer.read_at = history.read_at AND newer.id > history.id))
                )
                """.trimIndent(),
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_history_work ON history(work_id, read_at DESC)")
        }
        if (oldVersion < 3) {
            // 旧版本把「开始阅读」入口当成章节落库，这里一次性清掉；
            // 同步流程已不再生成伪章节，之后不会重新出现。
            db.execSQL("DELETE FROM chapter WHERE title='开始阅读'")
            db.execSQL("DELETE FROM history WHERE chapter_title='开始阅读'")
            db.execSQL("DELETE FROM work_progress WHERE chapter_name='开始阅读'")
        }
        if (oldVersion < 4) {
            // 内置 G 社规则升级为站点自己的分页「热门更新」feed（/dayup/page/N，100 页）。
            val json = RuleParser.siteToJson(SitePresets.gmh())
            db.execSQL(
                "UPDATE source SET rule_json=? WHERE name=? AND (domain LIKE ? OR domain LIKE ?)",
                arrayOf(json, "G社漫画", "%g-mh.org%", "%baozimh%"),
            )
        }
        if (oldVersion < 5) {
            // 1) 存量伪章节再兜一遍：繁体/简体入口文案都不能当章节。
            db.execSQL(
                "DELETE FROM chapter WHERE TRIM(title) IN ('开始阅读','開始閱讀','开始观看','開始觀看','继续阅读','繼續閱讀','从头开始','從頭開始','立即阅读','立即閱讀')",
            )
            db.execSQL(
                "DELETE FROM history WHERE TRIM(chapter_title) IN ('开始阅读','開始閱讀','开始观看','開始觀看','继续阅读','繼續閱讀')",
            )
            db.execSQL(
                "DELETE FROM work_progress WHERE TRIM(chapter_name) IN ('开始阅读','開始閱讀','开始观看','開始觀看','继续阅读','繼續閱讀')",
            )
            // 2) G 社 feed 换到主站域名：g-mh.org 镜像经常 30s+ 不返回，分页会一直转圈。
            val json = RuleParser.siteToJson(SitePresets.gmh())
            db.execSQL(
                "UPDATE source SET rule_json=? WHERE name=? AND (domain LIKE ? OR domain LIKE ?)",
                arrayOf(json, "G社漫画", "%g-mh.org%", "%baozimh%"),
            )
        }
        if (oldVersion < 6) {
            // 主域个别分页会被 Cloudflare 挑战(403)；规则里声明镜像域名，引擎自动换域名重试。
            val json = RuleParser.siteToJson(SitePresets.gmh())
            db.execSQL(
                "UPDATE source SET rule_json=? WHERE name=? AND (domain LIKE ? OR domain LIKE ?)",
                arrayOf(json, "G社漫画", "%g-mh.org%", "%baozimh%"),
            )
        }
        if (oldVersion < 7) {
            // 发现页源卡片需要「上次使用 / 最近解析成功」两个时间点；
            // 只加列不重写数据，旧库升级后默认 0（显示为未使用/未验证）。
            db.execSQL("ALTER TABLE source ADD COLUMN last_used_at INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE source ADD COLUMN last_ok_at INTEGER NOT NULL DEFAULT 0")
        }
        if (oldVersion < 8) {
            // 内置源：builtin_key 为稳定标识，origin 区分内置/用户自建，
            // builtin_hash 记录「上一次由安装包写入的规则指纹」，用来判断用户是否改过。
            // 只加列，不删除、不覆盖任何既有行；匹配与回填在 BuiltinSourceSeeder 里做。
            db.execSQL("ALTER TABLE source ADD COLUMN builtin_key TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE source ADD COLUMN origin TEXT NOT NULL DEFAULT 'user'")
            db.execSQL("ALTER TABLE source ADD COLUMN builtin_version INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE source ADD COLUMN builtin_hash TEXT NOT NULL DEFAULT ''")
        }
        if (oldVersion < 9) {
            // 远程源同步：feed_key 对应远程 feed 的稳定 key，feed_version 为已应用版本，
            // feed_hash 记录上次由 feed 写入的规则指纹（规则被用户改过后不再自动覆盖）。
            db.execSQL("ALTER TABLE source ADD COLUMN feed_key TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE source ADD COLUMN feed_version INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE source ADD COLUMN feed_hash TEXT NOT NULL DEFAULT ''")
        }
        if (oldVersion < 10) {
            // v9 的全新安装建表语句漏了 feed_* 三列（老库升级路径有），会导致启动读源时崩溃。
            // 这里按列存在性补齐，既修复「v9 新装库」，也不影响已经升级过的 v9 老库。
            val columns = mutableSetOf<String>()
            db.rawQuery("PRAGMA table_info(source)", null).use { cursor ->
                while (cursor.moveToNext()) columns.add(cursor.getString(1))
            }
            if ("feed_key" !in columns) {
                db.execSQL("ALTER TABLE source ADD COLUMN feed_key TEXT NOT NULL DEFAULT ''")
            }
            if ("feed_version" !in columns) {
                db.execSQL("ALTER TABLE source ADD COLUMN feed_version INTEGER NOT NULL DEFAULT 0")
            }
            if ("feed_hash" !in columns) {
                db.execSQL("ALTER TABLE source ADD COLUMN feed_hash TEXT NOT NULL DEFAULT ''")
            }
        }
        if (oldVersion < 11) {
            // 收藏更新检测：每个作品一行，记录服务器/本地最近一次看到的章节签名。
            // 打开详情即视为「已读」，new_count 清零；旧库升级不预置数据。
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS work_update(
                    work_id TEXT PRIMARY KEY,
                    entry_id INTEGER NOT NULL DEFAULT 0,
                    source_key TEXT NOT NULL DEFAULT '',
                    remote_url TEXT NOT NULL DEFAULT '',
                    chapter_count INTEGER NOT NULL DEFAULT 0,
                    latest_title TEXT NOT NULL DEFAULT '',
                    latest_url TEXT NOT NULL DEFAULT '',
                    published_at INTEGER NOT NULL DEFAULT 0,
                    signature TEXT NOT NULL DEFAULT '',
                    rule_version INTEGER NOT NULL DEFAULT 0,
                    new_count INTEGER NOT NULL DEFAULT 0,
                    checked_at INTEGER NOT NULL DEFAULT 0,
                    update_at INTEGER NOT NULL DEFAULT 0,
                    via TEXT NOT NULL DEFAULT '',
                    error TEXT NOT NULL DEFAULT ''
                )
                """.trimIndent(),
            )
        }
    }
}
