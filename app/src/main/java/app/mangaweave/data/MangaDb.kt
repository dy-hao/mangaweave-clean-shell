package app.mangaweave.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

class MangaDb(context: Context) : SQLiteOpenHelper(context, "mangaweave.db", null, 15) {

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
                feed_hash TEXT NOT NULL DEFAULT '',
                verify_state TEXT NOT NULL DEFAULT 'none',
                verify_at INTEGER NOT NULL DEFAULT 0,
                verify_ua TEXT NOT NULL DEFAULT '',
                verify_cookie TEXT NOT NULL DEFAULT ''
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
        db.execSQL(
            """
            CREATE TABLE download(
                chapter_id INTEGER PRIMARY KEY,
                entry_id INTEGER NOT NULL,
                work_id TEXT NOT NULL,
                source_id TEXT NOT NULL,
                chapter_url TEXT NOT NULL,
                chapter_title TEXT NOT NULL DEFAULT '',
                dir TEXT NOT NULL DEFAULT '',
                status TEXT NOT NULL DEFAULT 'queued',
                total INTEGER NOT NULL DEFAULT 0,
                done INTEGER NOT NULL DEFAULT 0,
                error TEXT NOT NULL DEFAULT '',
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX idx_entry_work ON source_entry(work_id)")
        db.execSQL("CREATE INDEX idx_download_work ON download(work_id)")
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
        }
        if (oldVersion < 7) {
            // 发现页源卡片需要「上次使用 / 最近解析成功」两个时间点；
            // 只加列不重写数据，旧库升级后默认 0（显示为未使用/未验证）。
            db.execSQL("ALTER TABLE source ADD COLUMN last_used_at INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE source ADD COLUMN last_ok_at INTEGER NOT NULL DEFAULT 0")
        }
        if (oldVersion < 11) {
            // 收藏更新检测：每个作品一行，记录本机最近一次看到的章节签名。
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
        if (oldVersion < 12) {
            // 章节离线下载：每章一行元数据，图片本身按页存放在 files/downloads/<work>/<chapter>/。
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS download(
                    chapter_id INTEGER PRIMARY KEY,
                    entry_id INTEGER NOT NULL,
                    work_id TEXT NOT NULL,
                    source_id TEXT NOT NULL,
                    chapter_url TEXT NOT NULL,
                    chapter_title TEXT NOT NULL DEFAULT '',
                    dir TEXT NOT NULL DEFAULT '',
                    status TEXT NOT NULL DEFAULT 'queued',
                    total INTEGER NOT NULL DEFAULT 0,
                    done INTEGER NOT NULL DEFAULT 0,
                    error TEXT NOT NULL DEFAULT '',
                    created_at INTEGER NOT NULL,
                    updated_at INTEGER NOT NULL
                )
                """.trimIndent(),
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_download_work ON download(work_id)")
        }
        if (oldVersion < 13) {
            // 人工过盾会话：状态、时间、真实 WebView UA 与 Cookie 一起持久化。
            // 编辑规则只改 rule_json 等列，不会清掉这里的验证材料。
            val columns = mutableSetOf<String>()
            db.rawQuery("PRAGMA table_info(source)", null).use { cursor ->
                while (cursor.moveToNext()) columns.add(cursor.getString(1))
            }
            if ("verify_state" !in columns) {
                db.execSQL("ALTER TABLE source ADD COLUMN verify_state TEXT NOT NULL DEFAULT 'none'")
            }
            if ("verify_at" !in columns) {
                db.execSQL("ALTER TABLE source ADD COLUMN verify_at INTEGER NOT NULL DEFAULT 0")
            }
            if ("verify_ua" !in columns) {
                db.execSQL("ALTER TABLE source ADD COLUMN verify_ua TEXT NOT NULL DEFAULT ''")
            }
            if ("verify_cookie" !in columns) {
                db.execSQL("ALTER TABLE source ADD COLUMN verify_cookie TEXT NOT NULL DEFAULT ''")
            }
        }
        if (oldVersion < 15) {
            // 恢复内置源与远程 feed 元数据。v14 纯净壳可能没有这些列；
            // 按列存在性幂等补齐，不删除用户已有源、书库、验证或下载数据。
            val columns = mutableSetOf<String>()
            db.rawQuery("PRAGMA table_info(source)", null).use { cursor ->
                while (cursor.moveToNext()) columns.add(cursor.getString(1))
            }
            fun addSourceColumn(name: String, definition: String) {
                if (name !in columns) db.execSQL("ALTER TABLE source ADD COLUMN $name $definition")
            }
            addSourceColumn("builtin_key", "TEXT NOT NULL DEFAULT ''")
            addSourceColumn("origin", "TEXT NOT NULL DEFAULT 'user'")
            addSourceColumn("builtin_version", "INTEGER NOT NULL DEFAULT 0")
            addSourceColumn("builtin_hash", "TEXT NOT NULL DEFAULT ''")
            addSourceColumn("feed_key", "TEXT NOT NULL DEFAULT ''")
            addSourceColumn("feed_version", "INTEGER NOT NULL DEFAULT 0")
            addSourceColumn("feed_hash", "TEXT NOT NULL DEFAULT ''")
        }
    }
}
