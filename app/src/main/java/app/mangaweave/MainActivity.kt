package app.mangaweave

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.mangaweave.data.PreferencesRepository
import app.mangaweave.data.ThemeMode
import app.mangaweave.data.ThemePalette
import app.mangaweave.download.ChapterDownloadService
import app.mangaweave.notify.UpdateNotifier
import app.mangaweave.notify.UpdateNotifyNavigation
import app.mangaweave.ui.AppNav
import app.mangaweave.ui.theme.MangaWeaveTheme
import app.mangaweave.ui.theme.ThemeIconSwitcher
import app.mangaweave.ui.theme.splashOverlayStyle
import app.mangaweave.util.Perf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** 阅读器注册的音量键处理器；为空时音量键保持系统音量调节。 */
object VolumeKeyPaging {
    var handler: ((Int) -> Boolean)? = null
}

open class MainActivity : ComponentActivity() {

    private val restartScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        if (code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN) {
            val handler = VolumeKeyPaging.handler ?: return super.dispatchKeyEvent(event)
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                handler(code)
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // 启动页主题按 App 内主题偏好显式选择：系统深浅色与偏好相反时也不会出现
        // 「系统浅色启动页 → 深色首帧」的闪色。显式主题不随 values-night 变化。
        val startupPrefs = getSharedPreferences("mangaweave_preferences", Context.MODE_PRIVATE)
        val splashDark = resolveDark(startupPrefs.getString(PreferencesRepository.KEY_THEME_MODE, null))
        val splashPalette = runCatching {
            ThemePalette.valueOf(
                startupPrefs.getString(PreferencesRepository.KEY_THEME_PALETTE, null).orEmpty(),
            )
        }.getOrDefault(ThemePalette.IRIS)
        setTheme(
            if (splashDark) R.style.Theme_MangaWeave_Splash_Dark
            else R.style.Theme_MangaWeave_Splash_Light,
        )
        // 启动动画的圆底/圆环/猫标点缀跟随当前配色；必须放在 installSplashScreen 之前。
        theme.applyStyle(splashPalette.splashOverlayStyle(splashDark), true)
        // 不设置 keep condition，也不接管退出动画：启动页不等本地数据，
        // 首帧由轻量书架加载壳覆盖，不会露出空白或误显示空书架。
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // enableEdgeToEdge() 默认会给三键导航的导航栏打开系统对比度蒙层：
        // 亮色下蒙一层近白，直接把底栏颜色盖掉。这里显式关闭，
        // 让导航栏区域透出底栏自己铺的颜色（手势导航本来就没有蒙层）。
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
        val preferences = (application as MangaWeaveApp).container.preferences
        setContent {
            val mode by preferences.themeMode.collectAsStateWithLifecycle()
            val palette by preferences.themePalette.collectAsStateWithLifecycle()
            val darkTheme = when (mode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            MangaWeaveTheme(darkTheme = darkTheme, palette = palette) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    AppNav(
                        onStartupReady = { Perf.mark("startup.local_ready") },
                    )
                }
            }
            LaunchedEffect(Unit) {
                withFrameNanos { }
                Perf.mark("startup.first_frame")
            }
        }
        // 杀进程后重开：把中断在 downloading 的任务放回队列，并继续未完成下载。
        restartScope.launch {
            runCatching {
                val downloads = (application as MangaWeaveApp).container.downloads
                downloads.requeueOrphans()
                if (downloads.hasQueued() && !downloads.paused) {
                    ChapterDownloadService.start(this@MainActivity)
                }
            }
        }
        // 冷启动来自通知时，直接定位到书架「有更新」。
        if (savedInstanceState == null) handleNotificationIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleNotificationIntent(intent)
    }

    override fun onStop() {
        super.onStop()
        // 关闭正在启动本 Activity 的别名会把任务切回桌面，所以图标切换必须等到应用退到后台。
        val prefs = (application as MangaWeaveApp).container.preferences
        runCatching { ThemeIconSwitcher.apply(this, prefs.themePalette.value) }
    }

    private fun handleNotificationIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(UpdateNotifier.EXTRA_OPEN_UPDATES, false) == true) {
            UpdateNotifyNavigation.openUpdates.value += 1
            intent.removeExtra(UpdateNotifier.EXTRA_OPEN_UPDATES)
        }
    }

    override fun onDestroy() {
        restartScope.cancel()
        super.onDestroy()
    }

    private fun resolveDark(themeMode: String?): Boolean = when (themeMode) {
        ThemeMode.LIGHT.name -> false
        ThemeMode.DARK.name -> true
        else -> (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
    }
}
