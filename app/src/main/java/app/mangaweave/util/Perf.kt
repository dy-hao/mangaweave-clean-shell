package app.mangaweave.util

import android.os.SystemClock
import android.util.Log

/**
 * 轻量计时打点：统一 TAG 便于 `adb logcat -s MangaWeave/Perf` 过滤。
 * 时间基准取 Application.onCreate，冷启动前的进程创建时间由 `am start -W` 补充。
 */
object Perf {
    private val base = SystemClock.elapsedRealtime()

    fun mark(event: String, detail: String = "") {
        Log.i(TAG, "[$event] +${SystemClock.elapsedRealtime() - base}ms${if (detail.isBlank()) "" else " $detail"}")
    }

    fun since(event: String, startedAt: Long, detail: String = "") {
        Log.i(TAG, "[$event] ${SystemClock.elapsedRealtime() - startedAt}ms${if (detail.isBlank()) "" else " $detail"}")
    }

    fun now(): Long = SystemClock.elapsedRealtime()

    const val TAG = "MangaWeave/Perf"
}
