package app.mangaweave.download

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.mangaweave.MainActivity
import app.mangaweave.MangaWeaveApp
import app.mangaweave.R
import app.mangaweave.data.DownloadStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

/**
 * 下载前台服务：持有进程不被回收，通知栏展示队列进度。
 * 选择前台服务而不是 WorkManager 的原因：队列需要即时暂停/继续/单章取消，
 * 且要复用应用内已建好的源网络栈；任务本身已持久化在 SQLite，进程被杀后能恢复。
 */
class ChapterDownloadService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var collecting: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val container = (application as MangaWeaveApp).container
        val downloads = container.downloads
        when (intent?.action) {
            ACTION_PAUSE -> {
                container.downloadController.pause()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_RESUME -> downloads.setPaused(false)
        }

        startForegroundCompat(notification("准备下载…", 0, 0, 0))
        container.downloadController.start()

        if (collecting == null) {
            collecting = scope.launch {
                downloads.statesFlow.collect { states ->
                    val active = states.values.filter { it.status == DownloadStatus.DOWNLOADING }
                    val queued = states.values.count { it.status == DownloadStatus.QUEUED }
                    val pending = active.size + queued
                    val running = container.downloadController.isRunning
                    if (downloads.paused || (!running && pending == 0)) {
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                        return@collect
                    }
                    val title = active.firstOrNull()?.chapterTitle.orEmpty()
                    val done = active.sumOf { it.done }
                    val total = active.sumOf { it.total }
                    notify(notification(title, done, total, queued))
                }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        collecting?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    private fun startForegroundCompat(notification: Notification) {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
    }

    private fun notification(title: String, done: Int, total: Int, queued: Int): Notification {
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val pauseIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, ChapterDownloadService::class.java).setAction(ACTION_PAUSE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val text = buildString {
            if (title.isNotBlank()) append(title)
            if (total > 0) {
                if (isNotEmpty()) append(" · ")
                append("$done/$total 页")
            }
            if (queued > 0) {
                if (isNotEmpty()) append(" · ")
                append("排队 $queued 章")
            }
            if (isEmpty()) append("离线下载")
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("离线下载")
            .setContentText(text)
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .apply {
                if (total > 0) setProgress(100, (done.toLong() * 100 / total).toInt(), false)
                else setProgress(0, 0, true)
            }
            .addAction(0, "暂停", pauseIntent)
            .build()
    }

    private fun notify(notification: Notification) {
        // Android 13+ 未授予通知权限时不能发通知；前台服务本身仍可运行。
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, android.Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        runCatching {
            getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, notification)
        }
    }

    private fun createChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "离线下载", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "显示章节离线下载进度"
                    setShowBadge(false)
                },
            )
        }
    }

    companion object {
        private const val CHANNEL_ID = "offline_downloads"
        private const val NOTIFICATION_ID = 4102
        const val ACTION_PAUSE = "app.mangaweave.download.PAUSE"
        const val ACTION_RESUME = "app.mangaweave.download.RESUME"

        fun start(context: Context) {
            runCatching {
                ContextCompat.startForegroundService(
                    context,
                    Intent(context, ChapterDownloadService::class.java),
                )
            }
        }

        fun pause(context: Context) {
            runCatching {
                context.startService(
                    Intent(context, ChapterDownloadService::class.java).setAction(ACTION_PAUSE),
                )
            }
        }
    }
}
