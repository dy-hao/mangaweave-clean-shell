package app.mangaweave.data

/** 作品（收藏单位）。同一作品可以绑定多个源上的副本。 */
data class Work(
    val id: String,
    val title: String,
    val author: String = "",
    val description: String = "",
    val coverUrl: String = "",
    val status: String = "",
    val categories: String = "",
    val favorite: Boolean = false,
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
    val lastReadAt: Long = 0,
    val entryCount: Int = 0,
    val progress: Progress? = null,
    /** 未确认的新章节数（收藏更新角标）。 */
    val newChapters: Int = 0,
    /** 最近一次检测到更新的时间；0 表示还没检测到过。 */
    val updateAt: Long = 0,
    /** 最近一次检测到的新章节标题。 */
    val updateLatestTitle: String = "",
    /** 最近一次更新检测时间（无论成功失败）。 */
    val updateCheckedAt: Long = 0,
)

/** 某作品在某个源上的一份副本。 */
data class SourceEntry(
    val id: Long,
    val workId: String,
    val sourceId: String,
    val sourceName: String = "",
    val remoteUrl: String,
    val remoteTitle: String = "",
    val remoteCover: String = "",
    val isPrimary: Boolean = false,
    val deleted: Boolean = false,
    val createdAt: Long = 0,
)

data class Chapter(
    val id: Long,
    val entryId: Long,
    val remoteUrl: String,
    val title: String,
    val number: Double = 0.0,
    val chapterId: String = "",
    val read: Boolean = false,
    val lastPage: Int = 0,
    val pageCount: Int = 0,
    val updatedAt: Long = 0,
)

data class Progress(
    val workId: String,
    val entryId: Long,
    val chapterId: Long,
    val chapterName: String = "",
    val chapterNumber: Double = 0.0,
    val page: Int = 0,
    val pageCount: Int = 0,
    val percent: Float = 0f,
    val updatedAt: Long = 0,
)

data class HistoryItem(
    val id: Long,
    val workId: String,
    val workTitle: String,
    val entryId: Long,
    val chapterId: Long,
    val chapterTitle: String,
    val chapterNumber: Double = 0.0,
    val page: Int = 0,
    val pageCount: Int = 0,
    val readAt: Long = 0,
    val coverUrl: String = "",
)

data class SourceInfo(
    val id: String,
    val name: String,
    val domain: String = "",
    val ruleJson: String,
    val enabled: Boolean = true,
    val health: String = "unknown",
    val lastCheckAt: Long = 0,
    val lastError: String = "",
    val lastUsedAt: Long = 0,
    val lastOkAt: Long = 0,
    val createdAt: Long = 0,
    val workCount: Int = 0,
    /** 内置源稳定标识（与安装包 assets/builtin_sources/manifest.json 的 key 一致）；用户自建为空。 */
    val builtinKey: String = "",
    /** builtin / user */
    val origin: String = "user",
    /** 已应用的内置规则版本；小于安装包版本表示有更新。 */
    val builtinVersion: Int = 0,
    /** 上一次由安装包写入的规则指纹；与当前规则不一致说明用户改过。 */
    val builtinHash: String = "",
    /** 远程 feed 的稳定 key；非空表示这一行由远程源同步维护。 */
    val feedKey: String = "",
    /** 已应用的远程 feed 版本（feed 内单调递增）；小于远程版本表示有更新。 */
    val feedVersion: Long = 0,
    /** 上一次由远程 feed 写入的规则指纹；与当前规则不一致说明用户改过。 */
    val feedHash: String = "",
)

data class MigrationLog(
    val id: Long,
    val workId: String,
    val fromEntryId: Long,
    val toEntryId: Long,
    val chapterMapJson: String,
    val previousProgressJson: String,
    val createdAt: Long,
    val rolledBack: Boolean = false,
)

data class HealthEvent(
    val id: Long,
    val sourceId: String,
    val kind: String,
    val detail: String,
    val createdAt: Long,
)
