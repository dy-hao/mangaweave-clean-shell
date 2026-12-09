package app.mangaweave.ui

import android.net.Uri
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.mangaweave.notify.UpdateNotifyNavigation
import app.mangaweave.ui.screens.AddSourceScreen
import app.mangaweave.ui.screens.BrowseScreen
import app.mangaweave.ui.screens.DetailScreen
import app.mangaweave.ui.screens.DiscoverScreen
import app.mangaweave.ui.screens.HistoryScreen
import app.mangaweave.ui.screens.LibraryScreen
import app.mangaweave.ui.screens.MigrationScreen
import app.mangaweave.ui.screens.ReaderScreen
import app.mangaweave.ui.screens.SettingsScreen
import app.mangaweave.ui.screens.SourceEditScreen
import app.mangaweave.ui.screens.SourceVerificationScreen
import app.mangaweave.ui.screens.cacheSourceCards
import app.mangaweave.ui.screens.loadSourceCards
import app.mangaweave.ui.components.rememberApp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

object Routes {
    const val LIBRARY = "library"
    const val DISCOVER = "discover"
    const val HISTORY = "history"
    const val SETTINGS = "settings"
    const val ADD_SOURCE = "addSource"
    const val DETAIL = "detail/{entryId}"
    const val READER = "reader/{entryId}/{chapterId}/{page}"
    const val MIGRATION = "migration/{workId}"
    const val SOURCE_EDIT = "source/{sourceId}"
    const val SOURCE_VERIFY = "verify/{sourceId}?url={url}&host={host}"
    const val BROWSE = "browse/{sourceId}?title={title}"

    fun detail(entryId: Long) = "detail/$entryId"
    fun reader(entryId: Long, chapterId: Long, page: Int) = "reader/$entryId/$chapterId/$page"
    fun migration(workId: String) = "migration/${Uri.encode(workId)}"
    fun sourceEdit(sourceId: String) = "source/${Uri.encode(sourceId)}"
    fun sourceVerify(sourceId: String, url: String = "", host: String = "") =
        "verify/${Uri.encode(sourceId)}?url=${Uri.encode(url)}&host=${Uri.encode(host)}"
    fun browse(sourceId: String, title: String) = "browse/${Uri.encode(sourceId)}?title=${Uri.encode(title)}"
}

private data class Tab(
    val route: String,
    val label: String,
    val icon: ImageVector,
    val selectedIcon: ImageVector,
)

private val TAB_ROUTES = setOf(Routes.LIBRARY, Routes.DISCOVER, Routes.HISTORY, Routes.SETTINGS)

private fun isTabRoute(route: String?): Boolean = route in TAB_ROUTES

private fun isReaderRoute(route: String?): Boolean = route == Routes.READER

@Composable
fun AppNav(onStartupReady: () -> Unit = {}) {
    val application = rememberApp()
    val navController = rememberNavController()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val toast: (String) -> Unit = { message -> scope.launch { snackbar.showSnackbar(message) } }
    // 系统「移除动画/减少动效」时直接不创建过渡，避免任何位置闪烁。
    val motion = rememberMotionEnabled()

    // 启动后在后台把发现页的源卡片算好。首次切到发现页时第一帧就带完整列表，
    // 不会再出现「空列表先画一帧 → 卡片到达再整页重组」的双重组合掉帧。
    LaunchedEffect(Unit) {
        delay(600)
        runCatching {
            val sources = application.container.sourceRepository.sourcesFlow.first()
            if (sources.isNotEmpty()) cacheSourceCards(loadSourceCards(application, sources))
        }
    }

    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    var verificationPrompt by remember {
        mutableStateOf<app.mangaweave.net.VerificationPrompt?>(null)
    }
    LaunchedEffect(Unit) {
        application.container.gateway.verification.prompts.collect { prompt ->
            // 协调器已保证同 source+host 只有一个活动会话；这里只避免重复对话框，
            // 不再用固定秒数抑制提示，否则取消后的下一次真实挑战会被吞掉。
            if (verificationPrompt?.sessionKey == prompt.sessionKey) return@collect
            if (currentRoute?.startsWith("verify/") == true) {
                application.container.gateway.verification.cancelChallenge(prompt.sourceId, prompt.host)
                return@collect
            }
            verificationPrompt = prompt
        }
    }
    // 点击更新通知：无论当前在哪个页面，都回到书架并切到「有更新」筛选。
    val openUpdates by UpdateNotifyNavigation.openUpdates.collectAsStateWithLifecycle()
    LaunchedEffect(openUpdates) {
        if (openUpdates <= 0) return@LaunchedEffect
        navController.navigate(Routes.LIBRARY) {
            popUpTo(navController.graph.findStartDestination().id) { inclusive = false }
            launchSingleTop = true
        }
    }
    val tabs = listOf(
        Tab(Routes.LIBRARY, "书架", Icons.Outlined.AutoStories, Icons.Rounded.AutoStories),
        Tab(Routes.DISCOVER, "发现", Icons.Outlined.Explore, Icons.Rounded.Explore),
        Tab(Routes.HISTORY, "历史", Icons.Outlined.History, Icons.Rounded.History),
        Tab(Routes.SETTINGS, "设置", Icons.Outlined.Settings, Icons.Rounded.Settings),
    )
    val showBar = tabs.any { it.route == currentRoute }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            if (showBar) {
                MeowBottomBar(
                    tabs = tabs,
                    selectedRoute = currentRoute,
                    onSelect = { tab ->
                        if (currentRoute == tab.route) return@MeowBottomBar
                        app.mangaweave.util.Perf.mark("tab.click", tab.route)
                        navController.navigate(tab.route) {
                            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                            launchSingleTop = true
                            restoreState = true
                        }
                    },
                )
            }
        },
    ) { inner ->
        // 不透明容器：tab 切换的那一帧即使新旧页面同时参与绘制，也不会让旧标题从
        // 新页面的透明背景里透出来（左上角标题短暂重影的根因）。
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .padding(inner)
                .consumeWindowInsets(inner)
                .imePadding(),
        ) {
            NavHost(
                navController = navController,
                startDestination = Routes.LIBRARY,
                modifier = Modifier.fillMaxSize(),
            // 过渡总时长不超过 240ms；内容本身立即组合，动画只做覆盖，不会延后数据加载。
            enterTransition = {
                when {
                    !motion -> EnterTransition.None
                    // 四个 tab 之间只保留底部导航自己的指示器动画，内容直接切换。
                    // 之前这里做 180ms 交叉淡入，首次进入较重的 tab 时两屏同时组合会卡掉动画帧，
                    // 表现为「有的 tab 有过渡、有的直接跳」，和底部导航的节奏对不上。
                    isTabRoute(initialState.destination.route) || isTabRoute(targetState.destination.route) ->
                        EnterTransition.None
                    isReaderRoute(targetState.destination.route) || isReaderRoute(initialState.destination.route) ->
                        fadeIn(tween(200))
                    else -> fadeIn(tween(180)) + slideInHorizontally(tween(240)) { it / 12 }
                }
            },
            exitTransition = {
                when {
                    !motion -> ExitTransition.None
                    isTabRoute(initialState.destination.route) || isTabRoute(targetState.destination.route) ->
                        ExitTransition.None
                    isReaderRoute(initialState.destination.route) -> fadeOut(tween(160))
                    else -> fadeOut(tween(150)) + slideOutHorizontally(tween(240)) { -it / 24 }
                }
            },
            popEnterTransition = {
                when {
                    !motion -> EnterTransition.None
                    isTabRoute(initialState.destination.route) || isTabRoute(targetState.destination.route) ->
                        EnterTransition.None
                    isReaderRoute(initialState.destination.route) -> fadeIn(tween(180))
                    else -> fadeIn(tween(180)) + slideInHorizontally(tween(240)) { -it / 12 }
                }
            },
            popExitTransition = {
                when {
                    !motion -> ExitTransition.None
                    isTabRoute(initialState.destination.route) || isTabRoute(targetState.destination.route) ->
                        ExitTransition.None
                    isReaderRoute(targetState.destination.route) -> fadeOut(tween(160))
                    else -> fadeOut(tween(150)) + slideOutHorizontally(tween(240)) { it / 24 }
                }
            },
        ) {
            composable(Routes.LIBRARY) {
                LibraryScreen(
                    onOpenWork = {
                        app.mangaweave.util.Perf.mark("nav.detail.click", "entry=$it")
                        navController.navigate(Routes.detail(it))
                    },
                    onDiscover = { navController.navigate(Routes.ADD_SOURCE) },
                    onToast = toast,
                    onLocalReady = onStartupReady,
                    openUpdatesRequest = openUpdates,
                )
            }
            composable(Routes.DISCOVER) {
                DiscoverScreen(
                    onOpenEntry = {
                        app.mangaweave.util.Perf.mark("nav.detail.click", "entry=$it")
                        navController.navigate(Routes.detail(it))
                    },
                    onBrowseSource = { id, title -> navController.navigate(Routes.browse(id, title)) },
                    onAddSource = { navController.navigate(Routes.ADD_SOURCE) },
                    onManageSources = {
                        navController.navigate(Routes.SETTINGS) { launchSingleTop = true }
                    },
                    onToast = toast,
                )
            }
            composable(Routes.HISTORY) {
                HistoryScreen(
                    onOpenEntry = {
                        app.mangaweave.util.Perf.mark("nav.detail.click", "entry=$it")
                        navController.navigate(Routes.detail(it))
                    },
                    onToast = toast,
                )
            }
            composable(Routes.SETTINGS) {
                SettingsScreen(
                    onBack = {
                        if (!navController.popBackStack()) {
                            navController.navigate(Routes.LIBRARY) {
                                popUpTo(navController.graph.findStartDestination().id) { inclusive = false }
                                launchSingleTop = true
                            }
                        }
                    },
                    onOpenSource = { navController.navigate(Routes.sourceEdit(it)) },
                    onAddSource = { navController.navigate(Routes.ADD_SOURCE) },
                    onToast = toast,
                )
            }
            composable(Routes.ADD_SOURCE) {
                AddSourceScreen(
                    onBack = { navController.popBackStack() },
                    onSaved = { id, name ->
                        navController.popBackStack()
                        navController.navigate(Routes.browse(id, name))
                    },
                    onToast = toast,
                )
            }
            composable(
                Routes.DETAIL,
                arguments = listOf(navArgument("entryId") { type = NavType.LongType }),
            ) { entry ->
                val entryId = entry.arguments?.getLong("entryId") ?: 0L
                DetailScreen(
                    entryId = entryId,
                    onBack = { navController.popBackStack() },
                    onRead = { eid, cid, page -> navController.navigate(Routes.reader(eid, cid, page)) },
                    onMigrate = { navController.navigate(Routes.migration(it)) },
                    onToast = toast,
                )
            }
            composable(
                Routes.READER,
                arguments = listOf(
                    navArgument("entryId") { type = NavType.LongType },
                    navArgument("chapterId") { type = NavType.LongType },
                    navArgument("page") { type = NavType.IntType },
                ),
            ) { entry ->
                val args = entry.arguments
                ReaderScreen(
                    entryId = args?.getLong("entryId") ?: 0L,
                    chapterId = args?.getLong("chapterId") ?: 0L,
                    initialPage = args?.getInt("page") ?: 0,
                    onBack = { navController.popBackStack() },
                    onToast = toast,
                )
            }
            composable(
                Routes.MIGRATION,
                arguments = listOf(navArgument("workId") { type = NavType.StringType }),
            ) { entry ->
                MigrationScreen(
                    workId = entry.arguments?.getString("workId").orEmpty(),
                    onBack = { navController.popBackStack() },
                    onToast = toast,
                )
            }
            composable(
                Routes.SOURCE_EDIT,
                arguments = listOf(navArgument("sourceId") { type = NavType.StringType }),
            ) { entry ->
                SourceEditScreen(
                    sourceId = entry.arguments?.getString("sourceId").orEmpty(),
                    onBack = { navController.popBackStack() },
                    onToast = toast,
                    onVerify = { id, url -> navController.navigate(Routes.sourceVerify(id, url)) },
                )
            }
            composable(
                Routes.SOURCE_VERIFY,
                arguments = listOf(
                    navArgument("sourceId") { type = NavType.StringType },
                    navArgument("url") {
                        type = NavType.StringType
                        defaultValue = ""
                    },
                    navArgument("host") {
                        type = NavType.StringType
                        defaultValue = ""
                    },
                ),
            ) { entry ->
                SourceVerificationScreen(
                    sourceId = entry.arguments?.getString("sourceId").orEmpty(),
                    initialUrl = entry.arguments?.getString("url").orEmpty(),
                    sessionHost = entry.arguments?.getString("host").orEmpty(),
                    onBack = { cancelled ->
                        if (cancelled) {
                            val id = entry.arguments?.getString("sourceId").orEmpty()
                            val host = entry.arguments?.getString("host").orEmpty()
                            application.container.gateway.verification.cancelChallenge(id, host)
                            if (verificationPrompt?.sourceId == id) verificationPrompt = null
                        }
                        navController.popBackStack()
                    },
                    onToast = toast,
                )
            }
            composable(
                Routes.BROWSE,
                arguments = listOf(
                    navArgument("sourceId") { type = NavType.StringType },
                    navArgument("title") {
                        type = NavType.StringType
                        defaultValue = ""
                    },
                ),
            ) { entry ->
                BrowseScreen(
                    sourceId = entry.arguments?.getString("sourceId").orEmpty(),
                    sourceTitle = entry.arguments?.getString("title").orEmpty(),
                    onBack = { navController.popBackStack() },
                    onOpenEntry = {
                        app.mangaweave.util.Perf.mark("nav.detail.click", "entry=$it")
                        navController.navigate(Routes.detail(it))
                    },
                    onToast = toast,
                    onVerify = { id, url -> navController.navigate(Routes.sourceVerify(id, url)) },
                )
            }
        }
        }
    }

    verificationPrompt?.let { prompt ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = {
                verificationPrompt?.let {
                    application.container.gateway.verification.cancelChallenge(it.sourceId, it.host)
                }
                verificationPrompt = null
            },
            title = { Text("需要重新验证「${prompt.sourceName}」") },
            text = {
                Text(
                    (prompt.reason.ifBlank { "站点要求人机验证。" }) +
                        "\n\n将在 App 内打开站点。请你自行点击验证，看到正常内容后点「完成并保存」；" +
                        "Cookie 与此 WebView 的 UA 会用于该源的列表、详情、章节和图片请求。",
                )
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    verificationPrompt = null
                    navController.navigate(Routes.sourceVerify(prompt.sourceId, prompt.url, prompt.host))
                }) { Text("去验证") }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = {
                    application.container.gateway.verification.cancelChallenge(prompt.sourceId, prompt.host)
                    verificationPrompt = null
                }) {
                    Text("稍后")
                }
            },
        )
    }
}

/**
 * 底部导航：直接使用 Material3 [NavigationBar]，也就是 Kotatsu 底栏
 * （Material `NavigationBarView`）的同一套动效：
 *
 * - 选中项图标 0.8 → 1 的小幅缩放；
 * - 选中指示块在当前 tab 原位淡入/缩放，不做跨 tab 滑动；
 * - 颜色与未选中态直接切换，没有弹簧、拉伸或压扁回弹。
 *
 * 系统的「移除动画」由 Compose 的 MotionDurationScale 统一处理，
 * 关掉后这些过渡会自动退化为瞬切。
 */
@Composable
private fun MeowBottomBar(
    tabs: List<Tab>,
    selectedRoute: String?,
    onSelect: (Tab) -> Unit,
) {
    val accent = MaterialTheme.colorScheme.primary
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val barColor = MaterialTheme.colorScheme.surfaceContainer
    NavigationBar(
        // 保持原有紧凑高度；窗口 inset 自己处理，避免内部默认 80dp 把内容顶高。
        // 背景必须画在 navigationBarsPadding 之外：系统导航栏区域透明时，
        // 底栏颜色要一直铺到屏幕最底部，否则会露出页面背景（深色下就是一条黑边）。
        modifier = Modifier
            .background(barColor)
            .navigationBarsPadding()
            .height(64.dp),
        windowInsets = WindowInsets(0, 0, 0, 0),
        containerColor = barColor,
        tonalElevation = 0.dp,
    ) {
        tabs.forEach { tab ->
            val selected = tab.route == selectedRoute
            NavigationBarItem(
                selected = selected,
                onClick = { onSelect(tab) },
                icon = {
                    Icon(
                        imageVector = if (selected) tab.selectedIcon else tab.icon,
                        contentDescription = null,
                    )
                },
                label = { Text(tab.label, maxLines = 1) },
                alwaysShowLabel = true,
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = accent,
                    selectedTextColor = accent,
                    indicatorColor = accent.copy(alpha = 0.16f),
                    unselectedIconColor = muted,
                    unselectedTextColor = muted,
                ),
            )
        }
    }
}
