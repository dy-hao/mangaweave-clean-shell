package app.mangaweave.notify

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import app.mangaweave.data.PreferencesRepository
import java.util.concurrent.TimeUnit

/**
 * 收藏更新后台任务的唯一调度入口。
 *
 * 周期任务只在「网络可用」时运行，不做精确闹钟；失败按指数退避重试，
 * 最小退避 30 分钟，避免高频请求用户添加的源站。
 */
object UpdateNotifyScheduler {
    private const val PERIODIC_WORK = "favorite_update_notifications"
    private const val MANUAL_WORK = "favorite_update_notifications_manual"
    private const val TAG = "favorite_updates"

    fun schedule(context: Context, hours: Int) {
        val period = hours.coerceIn(6, 24).toLong()
        val request = PeriodicWorkRequestBuilder<UpdateNotifyWorker>(period, TimeUnit.HOURS)
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build(),
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.MINUTES)
            .addTag(TAG)
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            PERIODIC_WORK,
            ExistingPeriodicWorkPolicy.UPDATE,
            request,
        )
    }

    fun cancel(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(PERIODIC_WORK)
        WorkManager.getInstance(context).cancelUniqueWork(MANUAL_WORK)
    }

    /** 设置页「立即运行一次」与 adb 验证用的手动入口，不影响周期调度。 */
    fun runNow(context: Context) {
        val request = OneTimeWorkRequestBuilder<UpdateNotifyWorker>()
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build(),
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.MINUTES)
            .addTag(TAG)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            MANUAL_WORK,
            ExistingWorkPolicy.REPLACE,
            request,
        )
    }

    /** App 启动时对齐调度状态：开启则按当前周期登记，关闭则取消。 */
    fun reconcile(context: Context, preferences: PreferencesRepository) {
        if (preferences.updateNotifyEnabled.value) {
            schedule(context, preferences.updateNotifyIntervalHours.value)
        } else {
            cancel(context)
        }
    }
}
