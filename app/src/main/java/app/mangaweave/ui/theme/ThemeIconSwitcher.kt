package app.mangaweave.ui.theme

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import app.mangaweave.data.ThemePalette

/**
 * 桌面图标切换：每套配色对应一个 activity-alias，同一时间只启用当前配色的别名。
 * Android 没有运行时给桌面图标染色的能力，因此图标必须按配色预置多份。
 */
object ThemeIconSwitcher {

    private fun aliasFor(context: Context, palette: ThemePalette): String {
        val simple = when (palette) {
            ThemePalette.IRIS -> "LauncherIris"
            ThemePalette.SUNSET -> "LauncherSunset"
            ThemePalette.TEAL -> "LauncherTeal"
            ThemePalette.ROSE -> "LauncherRose"
        }
        return "${context.packageName}.$simple"
    }

    /** 启用目标别名后再关闭其余别名，避免桌面上短暂同时出现两个图标。 */
    fun apply(context: Context, palette: ThemePalette) {
        val pm = context.packageManager
        val target = ComponentName(context.packageName, aliasFor(context, palette))
        if (pm.getComponentEnabledSetting(target) != PackageManager.COMPONENT_ENABLED_STATE_ENABLED) {
            pm.setComponentEnabledSetting(
                target,
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP,
            )
        }
        ThemePalette.entries.forEach { item ->
            if (item == palette) return@forEach
            val other = ComponentName(context.packageName, aliasFor(context, item))
            if (pm.getComponentEnabledSetting(other) != PackageManager.COMPONENT_ENABLED_STATE_DISABLED) {
                pm.setComponentEnabledSetting(
                    other,
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP,
                )
            }
        }
    }
}
