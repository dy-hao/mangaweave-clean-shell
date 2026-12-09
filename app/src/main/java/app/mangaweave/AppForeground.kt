package app.mangaweave

import android.app.Activity
import android.app.Application
import android.os.Bundle

/**
 * 进程级前台判断：只用于「前台不打扰」。
 *
 * 不引入 lifecycle-process 依赖；WorkManager 与本应用同进程，
 * Activity 启动计数足以判断是否有界面正在前台。
 */
object AppForeground {
    @Volatile
    var isForeground: Boolean = false
        private set

    private var startedActivities = 0

    fun register(app: Application) {
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                startedActivities++
                isForeground = true
            }

            override fun onActivityStopped(activity: Activity) {
                startedActivities = (startedActivities - 1).coerceAtLeast(0)
                if (startedActivities == 0) isForeground = false
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }
}
