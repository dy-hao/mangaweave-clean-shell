package app.mangaweave.notify

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import app.mangaweave.AppForeground
import app.mangaweave.MangaWeaveApp
import app.mangaweave.data.UpdatedWork
import kotlinx.coroutines.CancellationException
import java.time.LocalDate

/**
 * 后台收藏更新检测。
 *
 * - 由 WorkManager 周期调度（6/12/24 小时），仅在网络可用时运行；
 * - 复用 UpdateChecker 的本机详情页检测，不另写检测逻辑；
 * - 只对「本次检测确认新增章节」的作品发一条汇总通知；
 * - 同一作品同一天内相同章节指纹不再重复通知；
 * - 前台运行时不发通知（角标已由 UpdateChecker 写库），只标记为已处理。
 */
class UpdateNotifyWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val container = (applicationContext as MangaWeaveApp).container
        val preferences = container.preferences
        // 用户关闭通知后，即使有残留任务也不再执行。
        if (!preferences.updateNotifyEnabled.value) return Result.success()

        val startedAt = System.currentTimeMillis()
        val report = try {
            container.updateChecker.checkIfDue(force = true)
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
            return Result.retry()
        } ?: return Result.success()

        // 服务器不可达且本地回退也全部失败：交给 WorkManager 指数退避，避免连续打源站。
        if (report.total > 0 && report.updated == 0 &&
            report.serverError != null && report.failed == report.total
        ) {
            return Result.retry()
        }

        val updated = container.workUpdateRepository.updatedSince(startedAt)
        if (updated.isEmpty()) return Result.success()

        val day = LocalDate.now().toString()
        val fresh = updated.filter { work ->
            preferences.notificationBaseline(work.workId) != baselineOf(day, work)
        }
        if (fresh.isEmpty()) return Result.success()

        if (AppForeground.isForeground) {
            // 前台只更新角标，不打扰；记录基线，避免退回后台后补发同一条。
            fresh.forEach { preferences.markNotificationBaseline(it.workId, baselineOf(day, it)) }
            return Result.success()
        }

        if (!container.updateNotifier.postSummary(fresh)) {
            // 权限缺失或系统关闭通知：不记基线，等用户授权后的下一轮再提醒。
            return Result.success()
        }
        fresh.forEach { preferences.markNotificationBaseline(it.workId, baselineOf(day, it)) }
        return Result.success()
    }

    private fun baselineOf(day: String, work: UpdatedWork): String {
        val fingerprint = work.signature.ifBlank { "${work.chapterCount}|${work.latestUrl}" }
        return "$day|$fingerprint"
    }
}
