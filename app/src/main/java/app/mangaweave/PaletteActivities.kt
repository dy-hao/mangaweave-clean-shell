package app.mangaweave

/**
 * 配色桌面入口：Android 12+ 的系统启动页使用 Activity 在 manifest 里的主题，
 * 无法在 onCreate 里更换。因此每套配色提供一个入口 Activity，各自绑定对应配色的启动页主题，
 * 再由 activity-alias 切换启用项与桌面图标。
 */
class PaletteSunsetActivity : MainActivity()

class PaletteTealActivity : MainActivity()

class PaletteRoseActivity : MainActivity()
