package app.mangaweave.notify

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import app.mangaweave.MainActivity
import app.mangaweave.R
import app.mangaweave.data.UpdatedWork

/** 通知点击后要执行的导航事件；由 MainActivity 接收通知 Intent 后自增。 */
object UpdateNotifyNavigation {
    val openUpdates = kotlinx.coroutines.flow.MutableStateFlow(0L)
}

/**
 * 收藏更新通知：所有更新合并为一条汇总通知。
 * 同一 ID 重复发布即可覆盖上一条，不会堆出多条通知。
 */
class UpdateNotifier(private val context: Context) {

    fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "收藏更新", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "收藏的漫画有新章节时提醒，多条更新合并为一条"
                setShowBadge(true)
            },
        )
    }

    /** Android 13+ 需要 POST_NOTIFICATIONS，另外系统级通知总开关关闭时也不发。 */
    fun canPost(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    /** @return 是否真的发出；权限缺失或系统拒绝时返回 false，由调用方保留基线待下次重试。 */
    fun postSummary(updates: List<UpdatedWork>): Boolean {
        if (updates.isEmpty() || !canPost()) return false
        ensureChannel()

        val title = if (updates.size == 1) {
            "《${updates.first().title}》有更新"
        } else {
            "${updates.size} 部漫画有更新"
        }
        val content = if (updates.size == 1) {
            updates.first().latestTitle.ifBlank { "新增 ${updates.first().newCount} 话" }
        } else {
            updates.take(3).joinToString("、") { it.title }
        }

        val intent = Intent(context, MainActivity::class.java).apply {
            action = ACTION_OPEN_UPDATES
            putExtra(EXTRA_OPEN_UPDATES, true)
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val pending = PendingIntent.getActivity(
            context,
            REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val style = NotificationCompat.InboxStyle()
            .setBigContentTitle(title)
        updates.take(6).forEach { work ->
            val latest = work.latestTitle.ifBlank { "新增 ${work.newCount} 话" }
            style.addLine("${work.title} · $latest")
        }
        if (updates.size > 6) style.setSummaryText("另有 ${updates.size - 6} 部")

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(content)
            .setStyle(style)
            .setNumber(updates.size)
            .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(pending)
            .build()

        return try {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
            true
        } catch (_: SecurityException) {
            false
        }
    }

    fun cancelSummary() {
        NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
    }

    companion object {
        const val CHANNEL_ID = "favorite_updates"
        const val NOTIFICATION_ID = 1001
        const val ACTION_OPEN_UPDATES = "app.mangaweave.action.OPEN_UPDATES"
        const val EXTRA_OPEN_UPDATES = "app.mangaweave.extra.OPEN_UPDATES"
        private const val REQUEST_CODE = 1001
    }
}
