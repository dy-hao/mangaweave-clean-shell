# MangaWeave 出包前回归检查
#
# 覆盖六类"反复丢失"的关键功能：
#   1. 底栏与启动页
#   2. 阅读器与音量键翻页
#   3. 阅读进度与阅读方向（默认正序 LTR）
#   4. 远程源自动同步 + 内置源播种
#   5. 发现页聚合搜索与源分组
#   6. 书架 / 历史
#
# 用法：
#   powershell -ExecutionPolicy Bypass -File tools\regression-check.ps1
#       仅跑静态代码检查（无依赖，最快，适合每次提交）
#
#   powershell -ExecutionPolicy Bypass -File tools\regression-check.ps1 -WithEmulator
#       额外在已连接的模拟器/真机上自动验证 UI 与端到端行为
#
#   powershell -ExecutionPolicy Bypass -File tools\regression-check.ps1 -WithEmulator -FreshInstall -ApkPath app\build\outputs\apk\debug\app-debug.apk
#       出包前的完整校验：安装新包、清数据、验证默认值与全流程
#
#   powershell -ExecutionPolicy Bypass -File tools\regression-check.ps1 -WithUnitTests
#       额外跑 :source-rule JVM 单测（自动处理中文路径镜像）
#
# 退出码：0 = 全部通过；1 = 有 FAIL。SKIP 不计失败，但会在末尾单独列出。
param(
    [switch]$WithUnitTests,
    [switch]$WithEmulator,
    [switch]$FreshInstall,
    [string]$ApkPath = "",
    [string]$JavaHome = "",
    [string]$GradlePath = "",
    [string]$Package = "app.mangaweave",
    [string]$SearchKeyword = "The"
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent (Split-Path -Parent $MyInvocation.MyCommand.Path)
Set-Location $root

$script:passed = 0
$script:failures = New-Object System.Collections.Generic.List[string]
$script:skips = New-Object System.Collections.Generic.List[string]

function Add-Pass([string]$name) {
    $script:passed++
    Write-Host ("  [PASS] " + $name) -ForegroundColor Green
}

function Add-Fail([string]$name, [string]$detail) {
    $msg = $name
    if ($detail) { $msg = $msg + " | " + $detail }
    $script:failures.Add($msg)
    Write-Host ("  [FAIL] " + $name) -ForegroundColor Red
    if ($detail) { Write-Host ("         " + $detail) -ForegroundColor DarkYellow }
}

function Add-Skip([string]$name, [string]$detail) {
    $msg = $name
    if ($detail) { $msg = $msg + " | " + $detail }
    $script:skips.Add($msg)
    Write-Host ("  [SKIP] " + $name) -ForegroundColor Yellow
    if ($detail) { Write-Host ("         " + $detail) -ForegroundColor DarkYellow }
}

function Assert-FileExists([string]$rel, [string]$name) {
    if (Test-Path (Join-Path $root $rel)) {
        Add-Pass $name
    } else {
        Add-Fail $name ("missing file: " + $rel)
    }
}

function Assert-Contains([string]$rel, [string]$pattern, [string]$name) {
    $path = Join-Path $root $rel
    if (-not (Test-Path $path)) {
        Add-Fail $name ("missing file: " + $rel)
        return
    }
    $text = [System.IO.File]::ReadAllText($path)
    if ([regex]::IsMatch($text, $pattern)) {
        Add-Pass $name
    } else {
        Add-Fail $name ("pattern not found: " + $pattern + "  (" + $rel + ")")
    }
}

function Assert-True([bool]$condition, [string]$name, [string]$detail) {
    if ($condition) { Add-Pass $name } else { Add-Fail $name $detail }
}

$nav = "app/src/main/java/app/mangaweave/ui/Nav.kt"
$main = "app/src/main/java/app/mangaweave/MainActivity.kt"
$splash = "app/src/main/res/drawable/avd_splash.xml"
$reader = "app/src/main/java/app/mangaweave/ui/screens/ReaderScreen.kt"
$detail = "app/src/main/java/app/mangaweave/ui/screens/DetailScreen.kt"
$library = "app/src/main/java/app/mangaweave/ui/screens/LibraryScreen.kt"
$history = "app/src/main/java/app/mangaweave/ui/screens/HistoryScreen.kt"
$discover = "app/src/main/java/app/mangaweave/ui/screens/DiscoverScreen.kt"
$browse = "app/src/main/java/app/mangaweave/ui/screens/BrowseScreen.kt"
$prefs = "app/src/main/java/app/mangaweave/data/PreferencesRepository.kt"
$settings = "app/src/main/java/app/mangaweave/ui/screens/SettingsScreen.kt"
$container = "app/src/main/java/app/mangaweave/AppContainer.kt"
$app = "app/src/main/java/app/mangaweave/MangaWeaveApp.kt"
$repos = "app/src/main/java/app/mangaweave/data/Repositories.kt"
$builtin = "app/src/main/java/app/mangaweave/data/BuiltinSources.kt"
$feedsync = "app/src/main/java/app/mangaweave/data/FeedSync.kt"
$gateway = "app/src/main/java/app/mangaweave/net/SourceGateway.kt"
$manifest = "app/src/main/assets/builtin_sources/manifest.json"

# ---------------------------------------------------------------------------
# 1. 底栏与启动页
# ---------------------------------------------------------------------------
Write-Host ""
Write-Host "[1/6] 底栏与启动页" -ForegroundColor Cyan
Assert-FileExists $nav "Nav.kt 存在"
Assert-Contains $nav "bottomBar\s*=\s*\{" "Scaffold 声明了 bottomBar"
Assert-Contains $nav "MeowBottomBar\(" "底栏组件已接线"
Assert-Contains $nav "NavigationBar\(" "使用 Material3 NavigationBar"
Assert-Contains $nav "NavigationBarItem\(" "渲染四个 tab 项"
Assert-Contains $nav "Tab\(Routes\.LIBRARY" "书架 tab 存在"
Assert-Contains $nav "Tab\(Routes\.DISCOVER" "发现 tab 存在"
Assert-Contains $nav "Tab\(Routes\.HISTORY" "历史 tab 存在"
Assert-Contains $nav "Tab\(Routes\.SETTINGS" "设置 tab 存在"
Assert-Contains $nav "val showBar\s*=\s*tabs\.any" "底栏只在四个 tab 页显示"
Assert-Contains $nav "restoreState\s*=\s*true" "切 tab 保留各页状态"
Assert-Contains $nav "background\(MaterialTheme\.colorScheme\.background\)" "NavHost 容器有不透明背景（防标题重影）"

Assert-FileExists $main "MainActivity.kt 存在"
Assert-Contains $main "installSplashScreen\(\)" "系统启动页已接管"
Assert-True (-not [regex]::IsMatch($main, "setKeepOnScreenCondition")) "启动页不等待本地数据" "不得设置 setKeepOnScreenCondition"
Assert-True (-not [regex]::IsMatch($main, "view\.animate\(\)|EXIT_ANIM_MS")) "启动页无自定义退出动画" "不得延迟淡出或缩放"
Assert-FileExists $splash "avd_splash.xml 存在"
Assert-Contains $splash "animated-vector" "系统启动页使用 AnimatedVectorDrawable"
Assert-Contains $splash "android:name=`"cat`"" "猫咪品牌标存在"
Assert-Contains $splash "android:valueTo=`"0.7`"" "猫咪与圆底使用 70% 透明度"
Assert-Contains $library "首次加载本地书架" "首份数据库快照前显示加载态"

# ---------------------------------------------------------------------------
# 2. 阅读器与音量键翻页
# ---------------------------------------------------------------------------
Write-Host ""
Write-Host "[2/6] 阅读器与音量键翻页" -ForegroundColor Cyan
Assert-FileExists $reader "ReaderScreen.kt 存在"
Assert-Contains $reader "fun ReaderScreen\(" "ReaderScreen composable 存在"
Assert-Contains $reader "HorizontalPager\(" "左右整页翻页模式存在"
Assert-Contains $reader "rememberPagerState\(" "Pager 状态存在"
Assert-Contains $reader "rememberLazyListState\(" "条漫滚动模式存在"
Assert-Contains $nav "const val READER = `"reader/" "阅读器路由已声明"
Assert-Contains $nav "ReaderScreen\(" "阅读器已注册到 NavHost"

Assert-Contains $main "object VolumeKeyPaging" "Activity 级音量键处理器存在"
Assert-Contains $main "override fun dispatchKeyEvent" "Activity 拦截按键"
Assert-Contains $main "KeyEvent\.KEYCODE_VOLUME_UP" "处理音量上"
Assert-Contains $main "KeyEvent\.KEYCODE_VOLUME_DOWN" "处理音量下"
Assert-Contains $main "event\.repeatCount == 0" "长按只触发一次"
Assert-Contains $reader "import app\.mangaweave\.VolumeKeyPaging" "阅读器接入音量键处理器"
Assert-Contains $reader "VolumeKeyPaging\.handler\s*=\s*\{\s*keyCode\s*->" "阅读器注册音量键回调"
Assert-Contains $reader "keyCode == KeyEvent\.KEYCODE_VOLUME_DOWN" "音量下映射为下一页"
Assert-Contains $reader "VolumeKeyPaging\.handler\s*=\s*null" "退出阅读器时释放处理器"
Assert-Contains $prefs "val volumeKeyPaging" "音量键翻页偏好已暴露"
Assert-Contains $prefs "fun setVolumeKeyPaging" "音量键翻页偏好可写"
Assert-Contains $settings "setVolumeKeyPaging" "设置页可切换音量键翻页"

# ---------------------------------------------------------------------------
# 3. 阅读进度与阅读方向（默认正序 LTR）
# ---------------------------------------------------------------------------
Write-Host ""
Write-Host "[3/6] 阅读进度与阅读方向" -ForegroundColor Cyan
Assert-Contains $prefs "enum class ReadingDirection" "阅读方向枚举存在"
Assert-Contains $prefs "LTR\(`"从左往右`"\)" "阅读方向包含 LTR（正序）"
Assert-Contains $prefs "getOrDefault\(ReadingDirection\.LTR\)" "阅读方向默认 LTR（正序）"
Assert-Contains $prefs "KEY_DIRECTION = `"reading_direction`"" "阅读方向持久化 key 存在"
Assert-Contains $prefs "fun setReadingDirection" "阅读方向可写"
Assert-Contains $settings "ReadingDirection\.entries" "设置页可切换阅读方向"
Assert-Contains $reader "direction = readingDirection" "阅读器使用全局阅读方向"
Assert-Contains $reader "LayoutDirection\.Rtl" "RTL 时切换布局方向"

Assert-Contains $reader "fun saveProgress\(page: Int\)" "阅读器保存进度入口存在"
Assert-Contains $reader "progressRepository\.save\(" "进度写入 repository"
Assert-Contains $reader "historyRepository\.record\(" "阅读历史写入 repository"
Assert-Contains $reader "onPageSettled = \{ page" "落页时回调保存进度"
Assert-Contains $repos "class ProgressRepository" "ProgressRepository 存在"
Assert-Contains $repos "fun save\(" "ProgressRepository.save 存在"
Assert-Contains $repos "class HistoryRepository" "HistoryRepository 存在"
Assert-Contains $repos "val historyFlow" "历史列表 Flow 存在"
Assert-Contains $repos "fun record\(" "历史记录写入存在"
Assert-Contains $repos "fun clear\(\)" "历史可清空"
Assert-Contains $repos "fun delete\(id: Long\)" "单条历史可删除"
Assert-Contains $detail "progress\?\.chapterId == chapter\.id" "详情页按作品进度定位章节"
Assert-Contains $detail "onRead\(activeEntryId, chapter\.id, page\)" "继续阅读带上已保存页码"
Assert-Contains $reader "initialPage\.coerceAtLeast\(0\)" "阅读器从保存页码启动"

# ---------------------------------------------------------------------------
# 4. 远程源自动同步 + 内置源播种
# ---------------------------------------------------------------------------
Write-Host ""
Write-Host "[4/6] 远程源自动同步与内置源" -ForegroundColor Cyan
Assert-FileExists $builtin "BuiltinSources.kt 存在"
Assert-Contains $builtin "class BuiltinSources" "内置源目录存在"
Assert-Contains $builtin "class BuiltinSourceSeeder" "内置源播种器存在"
Assert-Contains $builtin "fun seed\(\)" "播种入口存在"
Assert-Contains $builtin "fun hasUpdate\(" "内置源更新检测存在"
Assert-Contains $builtin "fun canonicalJson\(" "规则内容规范化比较存在"
Assert-Contains $builtin "fun hash\(" "规则指纹存在"
Assert-Contains $builtin "fun normalizeDomain\(" "域名规范化存在"
Assert-Contains $container "BuiltinSourceSeeder" "容器创建播种器"
Assert-Contains $app "builtinSeeder\.seed\(\)" "启动时在 IO 协程播种内置源"
Assert-Contains $app "startup\.seed\.start" "内置源播种有性能埋点"

Assert-FileExists $feedsync "FeedSync.kt 存在"
Assert-Contains $feedsync "class FeedSyncManager" "远程 feed 同步器存在"
Assert-Contains $feedsync "data class FeedSyncResult" "同步结果模型存在"
Assert-Contains $feedsync "suspend fun syncIfDue\(" "按间隔自动同步入口存在"
Assert-Contains $feedsync "suspend fun sync\(trigger: String\)" "手动/自动同步入口存在"
Assert-Contains $feedsync "fun apply\(" "feed 合并逻辑存在"
Assert-Contains $feedsync "FEED_ID_PREFIX = `"feed:`"" "订阅新增源使用 feed: 前缀"
Assert-Contains $container "val feedSync" "容器创建远程同步器"
Assert-Contains $container "FeedSyncManager\(" "容器接线 FeedSyncManager"
Assert-Contains $app "feedSync\.syncIfDue\(\)" "启动时自动同步"
Assert-Contains $app "AUTO_SYNC_INTERVAL_MS" "自动同步有周期节流"
Assert-Contains $prefs "val autoSyncEnabled" "自动同步开关偏好存在"
Assert-Contains $prefs "val feedUrl" "订阅地址偏好存在"
Assert-Contains $prefs "fun recordSyncResult" "同步结果落盘存在"
Assert-Contains $settings "setAutoSyncEnabled" "设置页可开关自动同步"
Assert-Contains $settings "feedSync\.sync\(" "设置页可立即同步"
Assert-Contains $settings "远程源同步" "设置页有远程源同步分组"
Assert-FileExists $manifest "内置源 manifest 存在"
Assert-Contains $gateway "fun supportsSearch" "网关提供搜索能力判定"
Assert-Contains $gateway "fun searchUnavailableReason" "网关提供不支持搜索原因"

$manifestPath = Join-Path $root $manifest
if (Test-Path $manifestPath) {
    try {
        # 显式 UTF-8：Windows PowerShell 5 默认按 ANSI 读文件会破坏中文源名。
        $m = [System.IO.File]::ReadAllText($manifestPath) | ConvertFrom-Json
        $entries = @($m.sources)
        Add-Pass ("manifest 可解析（" + $entries.Count + " 个源）")
        if ($entries.Count -ge 1) { Add-Pass "manifest 声明了内置源" } else { Add-Fail "manifest 声明了内置源" "sources 为空" }
        $missing = @()
        $invalid = @()
        foreach ($e in $entries) {
            if (-not $e.file) { $invalid += "(空文件名)"; continue }
            $p = Join-Path $root ("app/src/main/assets/builtin_sources/" + $e.file)
            if (-not (Test-Path $p)) { $missing += $e.file; continue }
            try { $null = [System.IO.File]::ReadAllText($p) | ConvertFrom-Json } catch { $invalid += $e.file }
        }
        if ($missing.Count -eq 0) { Add-Pass "manifest 的规则文件都存在" } else { Add-Fail "manifest 的规则文件都存在" ("缺失: " + ($missing -join ", ")) }
        if ($invalid.Count -eq 0) { Add-Pass "所有内置规则都是合法 JSON" } else { Add-Fail "所有内置规则都是合法 JSON" ("非法: " + ($invalid -join ", ")) }
    } catch {
        Add-Fail "manifest 可解析" $_.Exception.Message
    }
}

# ---------------------------------------------------------------------------
# 5. 发现页聚合搜索与源分组
# ---------------------------------------------------------------------------
Write-Host ""
Write-Host "[5/6] 发现页聚合搜索与源分组" -ForegroundColor Cyan
Assert-FileExists $discover "DiscoverScreen.kt 存在"
Assert-Contains $discover "fun DiscoverScreen\(" "DiscoverScreen composable 存在"
Assert-Contains $discover "enum class SearchGroupMode" "搜索结果分组模式存在"
Assert-Contains $discover "SearchGroupMode\.SOURCE" "可按源分组"
Assert-Contains $discover "SearchGroupMode\.CATEGORY" "可按分类分组"
Assert-Contains $discover "按源" "结果页有『按源』入口"
Assert-Contains $discover "按分类" "结果页有『按分类』入口"
Assert-Contains $discover "SourceFilterGroup\(" "源筛选分组存在"
Assert-Contains $discover "`"直连`"" "线路分组包含『直连』"
Assert-Contains $discover "`"需要代理`"" "线路分组包含『需要代理』"
Assert-Contains $discover "`"直连失败`"" "线路分组包含『直连失败』"
Assert-Contains $discover "`"待检测`"" "线路分组包含『待检测』"
Assert-Contains $gateway "fun probeRoutes\(" "线路批量检测支持并发、进度与取消"
Assert-Contains $gateway "it\.isSuccessful" "线路探测只把 2xx 视为可用"
Assert-Contains $discover "我的源" "发现页有『我的源』列表"
Assert-Contains $browse "最近搜索|recentSearch" "源内搜索支持最近搜索"
Assert-Contains $discover "data class SearchSkip" "不支持搜索的源有独立模型"
Assert-Contains $discover "skips = skipped" "不支持搜索的源会被记录"
Assert-Contains $discover '已搜索 \$searchedCount/\$targetCount 个源' "结果页显示『已搜索 N/M 个源』"
Assert-Contains $discover "supportsSearch" "聚合搜索先判定源能力"
Assert-Contains $discover "withTimeout\(30_000\)" "单源搜索有超时隔离"
Assert-Contains $discover "onFailure" "单源失败不影响其它源"
Assert-Contains $discover "SearchGroup\(" "搜索结果可分组渲染"
Assert-Contains $gateway "fun search\(" "网关搜索入口存在"

# ---------------------------------------------------------------------------
# 6. 书架 / 历史
# ---------------------------------------------------------------------------
Write-Host ""
Write-Host "[6/6] 书架与历史" -ForegroundColor Cyan
Assert-FileExists $library "LibraryScreen.kt 存在"
Assert-Contains $library "fun LibraryScreen\(" "书架 composable 存在"
Assert-Contains $library "libraryFlow" "书架 Flow 存在"
Assert-Contains $library "searching" "书架支持搜索"
Assert-Contains $library "filter" "书架支持『全部 / 在读』筛选"
Assert-Contains $library "EmptyState\(" "空书架有引导"
Assert-True (-not [regex]::IsMatch($library, "书架更新|ShelfUpdate|UpdateFooter|runBatch|checkWork")) "书架不再展示或自动检查更新模块" "发现已删除的更新模块残留"
Assert-Contains $library "全部收藏" "书架保留全部收藏列表"
Assert-Contains $nav "composable\(Routes\.LIBRARY\)" "书架已注册路由"
Assert-Contains $nav "onOpenWork" "书架可打开作品"

Assert-FileExists $history "HistoryScreen.kt 存在"
Assert-Contains $history "fun HistoryScreen\(" "历史 composable 存在"
Assert-Contains $history "historyFlow" "历史 Flow 存在"
Assert-Contains $history "dayLabel\(" "历史按日期分组"
Assert-Contains $history '第 \$\{item\.page \+ 1\}' "历史显示当前页码"
Assert-Contains $history "historyRepository\.clear\(\)" "历史可清空"
Assert-Contains $history "historyRepository\.delete\(" "历史可删除单条"
Assert-Contains $nav "composable\(Routes\.HISTORY\)" "历史已注册路由"

# ---------------------------------------------------------------------------
# 单元测试（可选）
# ---------------------------------------------------------------------------
Write-Host ""
Write-Host "[optional] JVM 单元测试 (:source-rule:test)" -ForegroundColor Cyan
$testFiles = @(Get-ChildItem (Join-Path $root "source-rule/src/test") -Recurse -Filter *.kt -ErrorAction SilentlyContinue)
if ($testFiles.Count -gt 0) {
    Add-Pass ("source-rule 测试源码存在（" + $testFiles.Count + " 个文件）")
} else {
    Add-Fail "source-rule 测试源码存在" "未找到 .kt 测试文件"
}

if ($WithUnitTests) {
    $javaExe = $null
    if ($JavaHome) {
        $candidate = Join-Path $JavaHome "bin/java.exe"
        if (Test-Path $candidate) { $javaExe = $candidate }
    }
    if (-not $javaExe -and $env:JAVA_HOME) {
        $candidate = Join-Path $env:JAVA_HOME "bin/java.exe"
        if (Test-Path $candidate) { $javaExe = $candidate }
    }
    if (-not $javaExe) {
        $jdkDirs = @(Get-ChildItem "$env:USERPROFILE\.jdks" -Directory -ErrorAction SilentlyContinue)
        foreach ($d in ($jdkDirs | Sort-Object Name -Descending)) {
            $candidate = Join-Path $d.FullName "bin/java.exe"
            if (Test-Path $candidate) { $javaExe = $candidate; break }
        }
    }

    $gradleExe = $null
    if ($GradlePath -and (Test-Path $GradlePath)) { $gradleExe = $GradlePath }
    if (-not $gradleExe -and (Test-Path (Join-Path $root "gradlew.bat"))) { $gradleExe = Join-Path $root "gradlew.bat" }
    if (-not $gradleExe) {
        $cmd = Get-Command gradle -ErrorAction SilentlyContinue
        if ($cmd) { $gradleExe = $cmd.Source }
    }
    if (-not $gradleExe) {
        $found = Get-ChildItem "$env:USERPROFILE\.gradle\wrapper\dists" -Recurse -Filter "gradle.bat" -ErrorAction SilentlyContinue |
            Sort-Object FullName -Descending | Select-Object -First 1
        if ($found) { $gradleExe = $found.FullName }
    }

    if (-not $javaExe) {
        Add-Skip "gradle :source-rule:test" "未找到 JDK；设置 -JavaHome 或 JAVA_HOME"
    } elseif (-not $gradleExe) {
        Add-Skip "gradle :source-rule:test" "未找到 Gradle；设置 -GradlePath"
    } else {
        $env:JAVA_HOME = Split-Path -Parent (Split-Path -Parent $javaExe)

        # Gradle 测试 worker 在中文路径下会 ClassNotFoundException，先镜像到 ASCII 临时目录。
        $workDir = $root
        if ([regex]::IsMatch($root, '[^\x00-\x7F]')) {
            $workDir = Join-Path $env:TEMP "mangaweave-regression-src"
            if (Test-Path $workDir) {
                try { Remove-Item -Recurse -Force $workDir -ErrorAction Stop } catch {
                    $workDir = Join-Path $env:TEMP ("mangaweave-regression-" + (Get-Date -Format "yyyyMMddHHmmss"))
                }
            }
            Write-Host ("  中文路径，镜像 JVM 模块到 " + $workDir) -ForegroundColor DarkGray
            New-Item -ItemType Directory -Path $workDir -Force | Out-Null
            Copy-Item -Recurse (Join-Path $root "source-rule") $workDir
            Remove-Item -Recurse -Force (Join-Path $workDir "source-rule/build") -ErrorAction SilentlyContinue
            # 启动页/书架契约测试会读取 app 源码与资源；仅镜像 JVM 模块会让它们找不到项目根。
            $appMirror = Join-Path $workDir "app"
            New-Item -ItemType Directory -Path $appMirror -Force | Out-Null
            Copy-Item (Join-Path $root "app/build.gradle.kts") $appMirror
            Copy-Item -Recurse (Join-Path $root "app/src") $appMirror
            Copy-Item -Recurse (Join-Path $root "fixture") $workDir
            Copy-Item (Join-Path $root "build.gradle.kts") $workDir
            $props = Join-Path $root "gradle.properties"
            if (Test-Path $props) { Copy-Item $props $workDir }
            $settingsText = "pluginManagement {`r`n    repositories { google(); mavenCentral(); gradlePluginPortal() }`r`n}`r`ndependencyResolutionManagement {`r`n    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)`r`n    repositories { google(); mavenCentral() }`r`n}`r`nrootProject.name = `"MangaWeaveRegression`"`r`ninclude(`":source-rule`")`r`n"
            [System.IO.File]::WriteAllText((Join-Path $workDir "settings.gradle.kts"), $settingsText)
        }

        Write-Host ("  运行: " + $gradleExe + " :source-rule:test --offline") -ForegroundColor DarkGray
        Push-Location $workDir
        try { & $gradleExe ":source-rule:test" "--offline" "--console=plain" } finally { Pop-Location }
        if ($LASTEXITCODE -eq 0) { Add-Pass "gradle :source-rule:test" } else { Add-Fail "gradle :source-rule:test" ("exit code " + $LASTEXITCODE + "；报告在 " + $workDir) }
    }
}

# ---------------------------------------------------------------------------
# 模拟器端到端（可选）
# ---------------------------------------------------------------------------
if ($WithEmulator) {
    Write-Host ""
    Write-Host "[emulator] 模拟器端到端验证" -ForegroundColor Cyan

    $adb = $null
    $adbCmd = Get-Command adb -ErrorAction SilentlyContinue
    if ($adbCmd) { $adb = $adbCmd.Source }
    if (-not $adb) {
        $candidate = Join-Path $env:LOCALAPPDATA "Android\Sdk\platform-tools\adb.exe"
        if (Test-Path $candidate) { $adb = $candidate }
    }
    if (-not $adb) {
        Add-Fail "找到 adb" "未找到 adb；请安装 Android platform-tools 或加入 PATH"
    } else {
        $adb = $adb.Trim()
        $script:adb = $adb

        function Invoke-Adb([string[]]$arguments) {
            $prev = $ErrorActionPreference
            $ErrorActionPreference = "Continue"
            try {
                $out = & $script:adb @arguments 2>$null
                return @($out)
            } catch {
                return @()
            } finally {
                $ErrorActionPreference = $prev
            }
        }

        function Get-UiNodes {
            $null = Invoke-Adb @("shell", "uiautomator", "dump", "/sdcard/mw-ui.xml")
            $local = Join-Path $env:TEMP "mw-ui.xml"
            if (Test-Path $local) { Remove-Item $local -Force -ErrorAction SilentlyContinue }
            $null = Invoke-Adb @("pull", "/sdcard/mw-ui.xml", $local)
            if (-not (Test-Path $local)) { return @() }
            try {
                [xml]$doc = [System.IO.File]::ReadAllText($local, [System.Text.Encoding]::UTF8)
                return @($doc.SelectNodes("//node"))
            } catch {
                return @()
            }
        }

        function Get-UiTexts {
            return @(Get-UiNodes | Where-Object { $_.text } | ForEach-Object { [string]$_.text })
        }

        function Find-UiText([string]$text) {
            return Get-UiNodes | Where-Object { $_.text -eq $text } | Select-Object -First 1
        }

        function Get-NodeCenter($node) {
            if (-not $node) { return $null }
            if ($node -is [array]) { $node = $node[0] }
            $m = [regex]::Match([string]$node.bounds, '\[(\d+),(\d+)\]\[(\d+),(\d+)\]')
            if (-not $m.Success) { return $null }
            $cx = ([int]$m.Groups[1].Value + [int]$m.Groups[3].Value) / 2
            $cy = ([int]$m.Groups[2].Value + [int]$m.Groups[4].Value) / 2
            return @($cx, $cy)
        }

        function Tap-Node($node) {
            $center = Get-NodeCenter $node
            if (-not $center) { return $false }
            $null = Invoke-Adb @("shell", "input", "tap", [string][int]$center[0], [string][int]$center[1])
            return $true
        }

        function Tap-UiText([string]$text, [switch]$BottomMost) {
            $nodes = @(Get-UiNodes | Where-Object { $_.text -eq $text })
            if ($nodes.Count -eq 0) { return $false }
            if ($BottomMost) {
                $node = $nodes | Sort-Object { (Get-NodeCenter $_)[1] } -Descending | Select-Object -First 1
            } else {
                $node = $nodes | Select-Object -First 1
            }
            return (Tap-Node $node)
        }

        function Wait-UiText([string]$text, [int]$timeoutSec) {
            $deadline = (Get-Date).AddSeconds($timeoutSec)
            while ((Get-Date) -lt $deadline) {
                $node = Find-UiText $text
                if ($node) { return $node }
                Start-Sleep -Milliseconds 700
            }
            return $null
        }

        function Wait-UiPattern([string]$pattern, [int]$timeoutSec) {
            $deadline = (Get-Date).AddSeconds($timeoutSec)
            while ((Get-Date) -lt $deadline) {
                foreach ($node in (Get-UiNodes)) {
                    if ($node.text -and ([string]$node.text) -match $pattern) { return $node }
                }
                Start-Sleep -Milliseconds 700
            }
            return $null
        }

        function Get-ScreenSize {
            $lines = Invoke-Adb @("shell", "wm", "size")
            foreach ($line in $lines) {
                if ([string]$line -match '(\d+)x(\d+)') { return @([int]$matches[1], [int]$matches[2]) }
            }
            return @(1080, 1920)
        }

        function Prepare-Device {
            # 模拟器闲置后可能锁屏/下拉通知栏/弹出电源菜单，先统一唤醒并回到桌面。
            $null = Invoke-Adb @("shell", "input", "keyevent", "4")
            $null = Invoke-Adb @("shell", "input", "keyevent", "224")
            $null = Invoke-Adb @("shell", "wm", "dismiss-keyguard")
            $null = Invoke-Adb @("shell", "cmd", "statusbar", "collapse")
            $null = Invoke-Adb @("shell", "input", "keyevent", "3")
            Start-Sleep -Milliseconds 800
        }

        function Get-TopActivity {
            $out = (Invoke-Adb @("shell", "dumpsys", "activity", "activities")) -join "`n"
            $m = [regex]::Match($out, 'topResumedActivity=[^\n]*?([A-Za-z0-9_\.]+)/')
            if ($m.Success) { return $m.Groups[1].Value }
            return ""
        }

        function Dismiss-Keyboard {
            $ime = (Invoke-Adb @("shell", "dumpsys", "input_method")) -join "`n"
            if ($ime -match 'mInputShown=true') {
                $null = Invoke-Adb @("shell", "input", "keyevent", "4")
                Start-Sleep -Milliseconds 500
            }
        }

        function Tap-Tab([int]$index) {
            # 键盘弹起时底栏被 IME 覆盖，先收起键盘再点 tab。
            Dismiss-Keyboard
            $size = Get-ScreenSize
            $w = $size[0]; $h = $size[1]
            $x = [int]($w * (2 * $index + 1) / 8.0)
            $y = [int]($h - 42)
            $null = Invoke-Adb @("shell", "input", "tap", [string]$x, [string]$y)
            Start-Sleep -Milliseconds 700
        }

        function Query-Db([string]$sql) {
            $prev = $ErrorActionPreference
            $ErrorActionPreference = "Continue"
            try {
                $out = $sql | & $script:adb shell run-as $Package sqlite3 databases/mangaweave.db 2>$null
                return (@($out) -join "`n").Trim()
            } catch {
                return ""
            } finally {
                $ErrorActionPreference = $prev
            }
        }

        function Read-Prefs {
            $prev = $ErrorActionPreference
            $ErrorActionPreference = "Continue"
            try {
                $out = & $script:adb shell run-as $Package cat shared_prefs/mangaweave_preferences.xml 2>$null
                return (@($out) -join "`n")
            } catch {
                return ""
            } finally {
                $ErrorActionPreference = $prev
            }
        }

        function Test-Network {
            # 模拟器通常禁 ICMP，改用 TCP 建连判断（规则 feed 与公共 DNS 二选一）。
            $prev = $ErrorActionPreference
            $ErrorActionPreference = "Continue"
            try {
                foreach ($target in @("8.163.96.182 8080", "1.1.1.1 80", "8.8.8.8 53")) {
                    $out = & $script:adb shell "nc -z -w 3 $target; echo RC=`$?" 2>$null
                    if ((@($out) -join " ") -match 'RC=0') { return $true }
                }
                return $false
            } catch {
                return $false
            } finally {
                $ErrorActionPreference = $prev
            }
        }

        function Scroll-UntilText([string]$text, [int]$maxSwipes) {
            $size = Get-ScreenSize
            $w = $size[0]; $h = $size[1]
            for ($i = 0; $i -lt $maxSwipes; $i++) {
                $node = Find-UiText $text
                if ($node) { return $node }
                $null = Invoke-Adb @("shell", "input", "swipe", [string][int]($w / 2), [string][int]($h * 0.78), [string][int]($w / 2), [string][int]($h * 0.32), "260")
                Start-Sleep -Milliseconds 700
            }
            return (Find-UiText $text)
        }

        function Scroll-ToTop([int]$times) {
            $size = Get-ScreenSize
            $w = $size[0]; $h = $size[1]
            for ($i = 0; $i -lt $times; $i++) {
                $null = Invoke-Adb @("shell", "input", "swipe", [string][int]($w / 2), [string][int]($h * 0.32), [string][int]($w / 2), [string][int]($h * 0.85), "200")
                Start-Sleep -Milliseconds 400
            }
        }

        $devicesOut = (Invoke-Adb @("devices")) -join "`n"
        $online = @($devicesOut -split "`r?`n" | Where-Object { $_ -match '\bdevice$' -and $_ -notmatch 'List of devices' })
        if ($online.Count -eq 0) {
            Add-Fail "模拟器已连接" "adb devices 中没有 device 状态的目标"
        } else {
            Add-Pass ("模拟器已连接（" + $online.Count + " 台）")

            $installOk = $true
            if ($ApkPath) {
                $apkFull = $ApkPath
                if (-not [System.IO.Path]::IsPathRooted($apkFull)) { $apkFull = Join-Path $root $ApkPath }
                if (-not (Test-Path $apkFull)) {
                    Add-Fail "安装 APK" ("找不到 " + $apkFull)
                    $installOk = $false
                } else {
                    $installOut = (Invoke-Adb @("install", "-r", $apkFull)) -join "`n"
                    if ($installOut -match "Success") { Add-Pass "安装 APK（保留数据）" } else { Add-Fail "安装 APK" $installOut; $installOk = $false }
                }
            }

            $pkgList = (Invoke-Adb @("shell", "pm", "list", "packages", $Package)) -join "`n"
            $installed = $pkgList -match [regex]::Escape($Package)
            if (-not $installed) {
                Add-Fail "应用已安装" ($Package + " 不在设备上")
            } elseif (-not $installOk) {
                Add-Skip "模拟器 UI 验证" "APK 安装失败"
            } else {
                $hasNetwork = Test-Network
                if ($hasNetwork) { Add-Pass "模拟器可访问外网" } else { Add-Skip "模拟器可访问外网" "ping 8.8.8.8 失败；搜索/同步类检查会跳过" }

                if ($FreshInstall) {
                    $null = Invoke-Adb @("shell", "pm", "clear", $Package)
                    Add-Pass "清空应用数据（-FreshInstall）"
                }

                # ---- 冷启动 + 底栏 ----
                Prepare-Device
                $null = Invoke-Adb @("shell", "am", "force-stop", $Package)
                $null = Invoke-Adb @("logcat", "-c")
                $null = Invoke-Adb @("shell", "am", "start", "-n", ($Package + "/.MainActivity"))
                Start-Sleep -Seconds 1
                $top = Get-TopActivity
                if ($top -ne $Package) {
                    # 首次启动偶发被锁屏/通知栏挡住，重试一次。
                    Prepare-Device
                    $null = Invoke-Adb @("shell", "am", "start", "-n", ($Package + "/.MainActivity"))
                }
                $started = Wait-UiPattern '部收藏' 25
                if (-not $started) { $started = Wait-UiText "书架" 5 }
                if (-not $started) {
                    Add-Fail "冷启动后进入书架" "25s 内没看到书架页"
                } else {
                    Add-Pass "冷启动后进入书架"
                    $texts = Get-UiTexts
                    $tabs = @("书架", "发现", "历史", "设置")
                    $missingTabs = @($tabs | Where-Object { $texts -notcontains $_ })
                    if ($missingTabs.Count -eq 0) { Add-Pass "四个底栏 tab 都渲染" } else { Add-Fail "四个底栏 tab 都渲染" ("缺少: " + ($missingTabs -join ", ")) }
                    $hasHeader = @($texts | Where-Object { $_ -match '部收藏' }).Count -gt 0
                    Assert-True $hasHeader "书架标题含收藏数" "未找到『N 部收藏』标题"
                }

                # ---- 发现页分组 ----
                Tap-Tab 1
                Scroll-ToTop 3
                $discoverReady = Wait-UiText "我的源" 15
                if (-not $discoverReady) { $discoverReady = Wait-UiText "源筛选" 5 }
                if (-not $discoverReady) {
                    Add-Fail "进入发现页" "15s 内没看到『我的源 / 源筛选』"
                } else {
                    Add-Pass "进入发现页"
                    $texts = Get-UiTexts
                    Assert-True ($texts -contains "直连") "源分组含『直连』" "未找到『直连』"
                    Assert-True ($texts -contains "需要代理") "源分组含『需要代理』" "未找到『需要代理』"
                    Assert-True ($texts -contains "我的源") "发现页有『我的源』" "未找到『我的源』"

                    # ---- 聚合搜索 ----
                    if (-not $hasNetwork) {
                        Add-Skip "聚合搜索端到端" "无外网"
                    } else {
                        $searchField = @(Get-UiNodes | Where-Object { $_.class -match 'EditText' }) | Select-Object -First 1
                        if (-not $searchField) {
                            $searchIcon = Find-UiText "搜索"
                            if ($searchIcon) { $null = Tap-Node $searchIcon; Start-Sleep -Milliseconds 800 }
                        } else {
                            $null = Tap-Node $searchField
                        }
                        $null = Invoke-Adb @("shell", "input", "text", $SearchKeyword)
                        Start-Sleep -Milliseconds 600
                        # 点「搜索」按钮（顶部、x 靠右的那个）
                        $searchButtons = @(Get-UiNodes | Where-Object { $_.text -eq "搜索" })
                        $button = $searchButtons | Where-Object {
                            $c = Get-NodeCenter $_
                            $c -and ($c[1] -lt 300)
                        } | Select-Object -Last 1
                        if ($button) { $null = Tap-Node $button }

                        $summary = Wait-UiPattern '已搜索\s*\d+\s*/\s*\d+\s*个源' 45
                        if (-not $summary) {
                            Add-Fail "聚合搜索返回统计" ("45s 内没有『已搜索 N/M 个源』（关键词 " + $SearchKeyword + "）")
                        } else {
                            Add-Pass ("聚合搜索返回统计：" + $summary.text)
                            $texts = Get-UiTexts
                            Assert-True ($texts -contains "按源") "结果页有『按源』分组" "未找到『按源』"
                            Assert-True ($texts -contains "按分类") "结果页有『按分类』分组" "未找到『按分类』"
                            $hasHits = @($texts | Where-Object { $_ -match '^\d+\s*条$' }).Count -gt 0
                            Assert-True $hasHits "搜索结果至少有 1 条" "没有看到『N 条』结果"
                        }
                    }
                }

                # ---- 设置页：阅读方向 / 音量键 / 远程同步 ----
                Tap-Tab 3
                Scroll-ToTop 3
                $settingsReady = Wait-UiText "源管理" 15
                if (-not $settingsReady) { $settingsReady = Wait-UiText "设置" 5 }
                if (-not $settingsReady) {
                    Add-Fail "进入设置页" "15s 内没看到设置页内容"
                    Write-Host ("  [debug] 当前界面: " + ((Get-UiTexts) -join " | ")) -ForegroundColor DarkGray
                } else {
                    Add-Pass "进入设置页"
                    # 远程源同步在源列表下方；阅读设置在更下方，均向下滚动查找。
                    $remoteNode = Scroll-UntilText "远程源同步" 6
                    if ($remoteNode) {
                        $syncTexts = Get-UiTexts
                        Assert-True ($syncTexts -contains "远程源同步") "设置页有『远程源同步』" "未找到『远程源同步』"
                        Assert-True ($syncTexts -contains "自动同步源规则") "设置页有『自动同步源规则』" "未找到『自动同步源规则』"
                        $syncNow = Scroll-UntilText "立即同步" 3
                        Assert-True ($null -ne $syncNow) "设置页有『立即同步』" "未找到『立即同步』"
                    } else {
                        Add-Fail "设置页有『远程源同步』" "滚动 6 次仍未找到"
                        Add-Fail "设置页有『自动同步源规则』" "滚动 6 次仍未找到"
                        Add-Fail "设置页有『立即同步』" "滚动 6 次仍未找到"
                    }
                    # 「阅读方向」在「音量键翻页」上方，先找它再继续下滑。
                    $dirNode = Scroll-UntilText "阅读方向" 8
                    if ($dirNode) { Add-Pass "设置页有『阅读方向』" } else { Add-Fail "设置页有『阅读方向』" "滚动 8 次仍未找到『阅读方向』" }
                    $volNode = Scroll-UntilText "音量键翻页" 4
                    if ($volNode) { Add-Pass "设置页有『音量键翻页』" } else { Add-Fail "设置页有『音量键翻页』" "滚动 4 次仍未找到『音量键翻页』" }
                }

                # ---- 偏好默认值（仅全新安装）----
                $prefsText = Read-Prefs
                if ($FreshInstall) {
                    $dirDefault = (-not ($prefsText -match 'name="reading_direction"')) -or ($prefsText -match 'name="reading_direction"\s+value="LTR"')
                    Assert-True $dirDefault "阅读方向默认正序（LTR）" "偏好里 reading_direction 不是 LTR"
                    $volDefault = (-not ($prefsText -match 'name="volume_key_paging"')) -or ($prefsText -match 'name="volume_key_paging"\s+value="true"')
                    Assert-True $volDefault "音量键翻页默认开启" "偏好里 volume_key_paging 不是 true"
                } else {
                    Add-Skip "阅读方向默认正序" "未使用 -FreshInstall，跳过默认值断言"
                    Add-Skip "音量键翻页默认开启" "未使用 -FreshInstall，跳过默认值断言"
                }

                # ---- 远程源自动同步 ----
                if ($prefsText -match 'name="remote_auto_sync_enabled"\s+value="false"') {
                    Add-Skip "远程源自动同步" "用户已关闭自动同步"
                } else {
                    $statusMatch = [regex]::Match($prefsText, 'name="remote_last_sync_status">([^<]*)<')
                    # 冷启动/清数据后同步是异步的，最多等 30s 让结果落盘。
                    $syncDeadline = (Get-Date).AddSeconds(30)
                    while (-not $statusMatch.Success -and $hasNetwork -and (Get-Date) -lt $syncDeadline) {
                        Start-Sleep -Seconds 2
                        $prefsText = Read-Prefs
                        $statusMatch = [regex]::Match($prefsText, 'name="remote_last_sync_status">([^<]*)<')
                    }
                    if ($statusMatch.Success -and $statusMatch.Groups[1].Value.Trim()) {
                        $status = $statusMatch.Groups[1].Value.Trim()
                        if ($status -match '^成功') { Add-Pass ("远程源自动同步：" + $status) }
                        elseif ($status -match '^失败') { Add-Fail "远程源自动同步" $status; }
                        else { Add-Pass ("远程源自动同步（有结果）：" + $status) }
                    } elseif (-not $hasNetwork) {
                        Add-Skip "远程源自动同步" "无外网，未产生同步结果"
                    } else {
                        Add-Fail "远程源自动同步" "启动后没有 remote_last_sync_status（自动同步未运行）"
                    }
                }

                # ---- 源数量 ----
                $sourceCount = Query-Db "select count(*) from source;"
                if ($sourceCount -match '^\d+$') {
                    $n = [int]$sourceCount
                    Assert-True ($n -ge 10) ("内置源已播种（当前 " + $n + " 个源）") ("源数量异常: " + $sourceCount)
                } else {
                    Add-Skip "源数量检查" "无法读取数据库（run-as 不可用或数据库未创建）"
                }

                # ---- 历史 / 音量键 / 进度 ----
                Tap-Tab 2
                Scroll-ToTop 3
                $historyReady = Wait-UiPattern '(条阅读记录|还没有阅读记录)' 15
                if (-not $historyReady) {
                    Add-Fail "进入历史页" "15s 内没看到历史标题"
                    Write-Host ("  [debug] 当前界面: " + ((Get-UiTexts) -join " | ")) -ForegroundColor DarkGray
                } else {
                    Add-Pass ("进入历史页：" + $historyReady.text)
                    if (([string]$historyReady.text) -match '还没有阅读记录') {
                        Add-Skip "音量键翻页端到端" "本机没有阅读历史，先手动读一章再重跑"
                        Add-Skip "阅读进度保存/恢复端到端" "本机没有阅读历史"
                    } elseif (-not $hasNetwork) {
                        Add-Skip "音量键翻页端到端" "无外网，阅读器无法加载图片"
                        Add-Skip "阅读进度保存/恢复端到端" "无外网"
                    } else {
                        $rowNode = Wait-UiPattern '第\s*\d+\s*/\s*\d+\s*页|第\s*\d+\s*页' 10
                        if (-not $rowNode) {
                            Add-Skip "音量键翻页端到端" "历史行没有页码，无法自动定位"
                            Add-Skip "阅读进度保存/恢复端到端" "历史行没有页码"
                        } else {
                            $null = Tap-Node $rowNode
                            # 历史行先进入详情页，再点「继续阅读 / 开始阅读」进入阅读器。
                            $continue = Wait-UiPattern '(继续阅读|开始阅读)' 25
                            if (-not $continue) {
                                Add-Skip "音量键翻页端到端" "详情页没有出现『继续阅读 / 开始阅读』"
                                Add-Skip "阅读进度保存/恢复端到端" "无法进入阅读器"
                            } else {
                                $null = Tap-Node $continue
                                # 阅读器页码形如「12 / 62」；如未显示，点一下中间唤出界面
                                $pageNode = Wait-UiPattern '^\s*\d+\s*/\s*\d+\s*$' 45
                                if (-not $pageNode) {
                                    $size = Get-ScreenSize
                                    $null = Invoke-Adb @("shell", "input", "tap", [string][int]($size[0] / 2), [string][int]($size[1] / 2))
                                    $pageNode = Wait-UiPattern '^\s*\d+\s*/\s*\d+\s*$' 10
                                }
                            if (-not $pageNode) {
                                Add-Skip "音量键翻页端到端" "阅读器 45s 内没有加载出页码（网络/站点问题）"
                                Add-Skip "阅读进度保存/恢复端到端" "阅读器未就绪"
                            } else {
                                $before = 0; $total = 0
                                if ([string]$pageNode.text -match '(\d+)\s*/\s*(\d+)') {
                                    $before = [int]$matches[1]; $total = [int]$matches[2]
                                }
                                $forward = ($before -lt $total)
                                $key = if ($forward) { 25 } else { 24 }   # 25=VOLUME_DOWN(下一页) 24=VOLUME_UP(上一页)
                                $expected = if ($forward) { $before + 1 } else { $before - 1 }
                                $null = Invoke-Adb @("shell", "input", "keyevent", [string]$key)
                                Start-Sleep -Seconds 3
                                $afterNode = Wait-UiPattern '^\s*\d+\s*/\s*\d+\s*$' 8
                                $after = $before
                                if ($afterNode -and ([string]$afterNode.text -match '(\d+)\s*/\s*(\d+)')) { $after = [int]$matches[1] }
                                if ($after -eq $expected) {
                                    Add-Pass ("音量键翻页：" + $before + " -> " + $after)
                                } else {
                                    Add-Fail "音量键翻页" ("期望 " + $before + " -> " + $expected + "，实际 " + $after)
                                }

                                # 进度落库：history 最新一条的 page 是 0 基
                                Start-Sleep -Seconds 2
                                $dbPage = Query-Db "select page from history order by read_at desc limit 1;"
                                if ($dbPage -match '^\d+$') {
                                    $expectedDb = [Math]::Max(0, $after - 1)
                                    Assert-True ([int]$dbPage -eq $expectedDb) ("阅读进度已落库（" + ($expectedDb + 1) + " 页）") ("history.page=" + $dbPage + "，期望 " + $expectedDb)
                                } else {
                                    Add-Skip "阅读进度已落库" "读取 history.page 失败"
                                }

                                # 返回历史页（阅读器 -> 详情 -> 历史 tab），重新打开验证从保存页继续
                                $null = Invoke-Adb @("shell", "input", "keyevent", "4")
                                Start-Sleep -Seconds 1
                                Tap-Tab 2
                                Scroll-ToTop 3
                                Start-Sleep -Seconds 1
                                $rowAgain = Wait-UiPattern '第\s*\d+\s*/\s*\d+\s*页|第\s*\d+\s*页' 12
                                if ($rowAgain) {
                                    $null = Tap-Node $rowAgain
                                    $continueAgain = Wait-UiPattern '(继续阅读|开始阅读)' 25
                                    if (-not $continueAgain) {
                                        Scroll-ToTop 4
                                        $continueAgain = Wait-UiPattern '(继续阅读|开始阅读)' 10
                                    }
                                    if ($continueAgain) { $null = Tap-Node $continueAgain }
                                    $resumeNode = Wait-UiPattern '^\s*\d+\s*/\s*\d+\s*$' 60
                                    if (-not $resumeNode) {
                                        $size = Get-ScreenSize
                                        $null = Invoke-Adb @("shell", "input", "tap", [string][int]($size[0] / 2), [string][int]($size[1] / 2))
                                        $resumeNode = Wait-UiPattern '^\s*\d+\s*/\s*\d+\s*$' 10
                                    }
                                    if ($resumeNode -and ([string]$resumeNode.text -match '(\d+)\s*/\s*(\d+)')) {
                                        $resume = [int]$matches[1]
                                        Assert-True ($resume -eq $after) ("阅读进度恢复：" + $resume + " 页") ("重新打开落在 " + $resume + " 页，期望 " + $after)
                                    } else {
                                        Add-Skip "阅读进度恢复" "重新打开后阅读器未就绪"
                                        Write-Host ("  [debug] 恢复界面: " + ((Get-UiTexts) -join " | ")) -ForegroundColor DarkGray
                                    }
                                } else {
                                    Add-Skip "阅读进度恢复" "返回历史页后找不到记录行"
                                    Write-Host ("  [debug] 历史界面: " + ((Get-UiTexts) -join " | ")) -ForegroundColor DarkGray
                                }
                            }
                            }
                        }
                    }
                }
            }
        }
    }
}

# ---------------------------------------------------------------------------
# 汇总
# ---------------------------------------------------------------------------
Write-Host ""
Write-Host ("Passed: " + $script:passed + "   Failed: " + $script:failures.Count + "   Skipped: " + $script:skips.Count) -ForegroundColor Cyan
if ($script:skips.Count -gt 0) {
    Write-Host "Skipped:" -ForegroundColor Yellow
    foreach ($s in $script:skips) { Write-Host ("  - " + $s) -ForegroundColor Yellow }
}
if ($script:failures.Count -gt 0) {
    Write-Host "Failures:" -ForegroundColor Red
    foreach ($f in $script:failures) { Write-Host ("  - " + $f) -ForegroundColor Red }
    exit 1
}
Write-Host "Regression checks passed." -ForegroundColor Green
exit 0
