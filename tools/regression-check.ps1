# MangaWeave regression checks for core features:
#   bottom navigation bar / reader / volume-key page turning / builtin rule sync
#
# Usage:
#   powershell -ExecutionPolicy Bypass -File tools\regression-check.ps1
#   powershell -ExecutionPolicy Bypass -File tools\regression-check.ps1 -WithUnitTests
#
# The static checks are dependency-free and always run. -WithUnitTests additionally
# runs the JVM tests in the :source-rule module when a JDK and Gradle are available.
param(
    [switch]$WithUnitTests,
    [string]$JavaHome = "",
    [string]$GradlePath = ""
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent (Split-Path -Parent $MyInvocation.MyCommand.Path)
Set-Location $root

$script:passed = 0
$script:failures = New-Object System.Collections.Generic.List[string]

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

$nav = "app/src/main/java/app/mangaweave/ui/Nav.kt"
$main = "app/src/main/java/app/mangaweave/MainActivity.kt"
$reader = "app/src/main/java/app/mangaweave/ui/screens/ReaderScreen.kt"
$prefs = "app/src/main/java/app/mangaweave/data/PreferencesRepository.kt"
$settings = "app/src/main/java/app/mangaweave/ui/screens/SettingsScreen.kt"
$container = "app/src/main/java/app/mangaweave/AppContainer.kt"
$app = "app/src/main/java/app/mangaweave/MangaWeaveApp.kt"
$builtin = "app/src/main/java/app/mangaweave/data/BuiltinSources.kt"
$feedsync = "app/src/main/java/app/mangaweave/data/FeedSync.kt"
$manifest = "app/src/main/assets/builtin_sources/manifest.json"

Write-Host ""
Write-Host "[1/4] Bottom navigation bar" -ForegroundColor Cyan
Assert-FileExists $nav "Nav.kt exists"
Assert-Contains $nav "bottomBar\s*=\s*\{" "Scaffold declares bottomBar slot"
Assert-Contains $nav "MeowBottomBar\(" "custom bottom bar is wired"
Assert-Contains $nav "NavigationBar\(" "Material3 NavigationBar is used"
Assert-Contains $nav "NavigationBarItem\(" "NavigationBarItem entries are rendered"
Assert-Contains $nav "Tab\(Routes\.LIBRARY" "library tab present"
Assert-Contains $nav "Tab\(Routes\.DISCOVER" "discover tab present"
Assert-Contains $nav "Tab\(Routes\.HISTORY" "history tab present"
Assert-Contains $nav "Tab\(Routes\.SETTINGS" "settings tab present"
Assert-Contains $nav "val showBar\s*=\s*tabs\.any" "bottom bar visibility is derived from tab routes"

Write-Host ""
Write-Host "[2/4] Reader" -ForegroundColor Cyan
Assert-FileExists $reader "ReaderScreen.kt exists"
Assert-Contains $reader "fun ReaderScreen\(" "ReaderScreen composable exists"
Assert-Contains $reader "HorizontalPager\(" "paged (left/right) reader mode exists"
Assert-Contains $reader "rememberPagerState\(" "pager state exists"
Assert-Contains $reader "rememberLazyListState\(" "webtoon (vertical scroll) mode exists"
Assert-Contains $nav "const val READER = `"reader/" "reader route is declared"
Assert-Contains $nav "ReaderScreen\(" "reader screen is registered in NavHost"

Write-Host ""
Write-Host "[3/4] Volume-key page turning (end to end)" -ForegroundColor Cyan
Assert-Contains $main "object VolumeKeyPaging" "activity-level volume handler holder exists"
Assert-Contains $main "var handler:\s*\(\(Int\)\s*->\s*Boolean\)\?" "handler signature is present"
Assert-Contains $main "override fun dispatchKeyEvent" "activity intercepts key events"
Assert-Contains $main "KeyEvent\.KEYCODE_VOLUME_UP" "VOLUME_UP is handled"
Assert-Contains $main "KeyEvent\.KEYCODE_VOLUME_DOWN" "VOLUME_DOWN is handled"
Assert-Contains $main "KeyEvent\.ACTION_DOWN" "key down is debounced/handled"
Assert-Contains $main "VolumeKeyPaging\.handler" "activity consults the registered handler"
Assert-Contains $reader "import app\.mangaweave\.VolumeKeyPaging" "reader imports the volume handler"
Assert-Contains $reader "VolumeKeyPaging\.handler\s*=\s*\{\s*keyCode\s*->" "reader registers a volume handler"
Assert-Contains $reader "KEYCODE_VOLUME_DOWN" "reader maps a volume key to page forward"
Assert-Contains $reader "VolumeKeyPaging\.handler\s*=\s*null" "reader clears the handler on dispose"
Assert-Contains $prefs "KEY_VOLUME_KEY_PAGING" "volume paging preference key exists"
Assert-Contains $prefs "val volumeKeyPaging" "volume paging preference is exposed"
Assert-Contains $prefs "fun setVolumeKeyPaging" "volume paging preference is writable"
Assert-Contains $settings "volumeKeyPaging" "settings screen reads the toggle"
Assert-Contains $settings "setVolumeKeyPaging" "settings screen writes the toggle"

Write-Host ""
Write-Host "[4/4] Rule sync (builtin + remote feed)" -ForegroundColor Cyan
Assert-FileExists $builtin "BuiltinSources.kt exists"
Assert-Contains $builtin "class BuiltinSources" "builtin source catalog exists"
Assert-Contains $builtin "class BuiltinSourceSeeder" "builtin seeder exists"
Assert-Contains $builtin "fun seed\(\)" "seeder entry point exists"
Assert-Contains $builtin "fun hasUpdate\(" "update detection exists"
Assert-Contains $builtin "fun canonicalJson\(" "canonical rule comparison exists"
Assert-Contains $builtin "fun hash\(" "rule fingerprinting exists"
Assert-Contains $builtin "fun normalizeDomain\(" "domain normalization exists"
Assert-Contains $container "BuiltinSourceSeeder" "seeder is created in container"
Assert-Contains $container "builtinSeeder\.seed\(\)" "seeder runs at startup"
Assert-FileExists $manifest "builtin manifest exists"
Assert-FileExists $feedsync "FeedSync.kt exists"
Assert-Contains $feedsync "class FeedSyncManager" "remote feed sync manager exists"
Assert-Contains $feedsync "data class FeedSyncResult" "feed sync result model exists"
Assert-Contains $feedsync "fun syncIfDue\(" "feed sync scheduling entry point exists"
Assert-Contains $container "val feedSync" "feed sync manager is created in container"
Assert-Contains $container "FeedSyncManager\(" "container wires the feed sync manager"
Assert-Contains $app "feedSync\.syncIfDue\(\)" "remote feed sync runs at startup"
Assert-Contains $app "AUTO_SYNC_INTERVAL_MS" "remote feed sync has a periodic schedule"
Assert-Contains $prefs "val autoSyncEnabled" "auto-sync preference exists"
Assert-Contains $prefs "val feedUrl" "feed URL preference exists"
Assert-Contains $prefs "fun recordSyncResult" "sync result recording exists"
Assert-Contains $settings "setAutoSyncEnabled" "settings screen exposes auto-sync toggle"

$manifestPath = Join-Path $root $manifest
if (Test-Path $manifestPath) {
    try {
        # Read as UTF-8 explicitly: Windows PowerShell 5 defaults Get-Content to ANSI,
        # which corrupts Chinese source names and breaks JSON parsing.
        $m = [System.IO.File]::ReadAllText($manifestPath) | ConvertFrom-Json
        $entries = @($m.sources)
        Add-Pass ("manifest parses (" + $entries.Count + " sources)")
        if ($entries.Count -ge 1) {
            Add-Pass "manifest declares builtin sources"
        } else {
            Add-Fail "manifest declares builtin sources" "sources list is empty"
        }
        $missing = @()
        $invalid = @()
        $seen = @{}
        foreach ($e in $entries) {
            if (-not $e.file) { $invalid += "(blank file)"; continue }
            $seen[$e.file] = $true
            $p = Join-Path $root ("app/src/main/assets/builtin_sources/" + $e.file)
            if (-not (Test-Path $p)) {
                $missing += $e.file
                continue
            }
            try {
                $null = [System.IO.File]::ReadAllText($p) | ConvertFrom-Json
            } catch {
                $invalid += $e.file
            }
        }
        if ($missing.Count -eq 0) {
            Add-Pass "every manifest rule file exists"
        } else {
            Add-Fail "every manifest rule file exists" ("missing: " + ($missing -join ", "))
        }
        if ($invalid.Count -eq 0) {
            Add-Pass "every builtin rule is valid JSON"
        } else {
            Add-Fail "every builtin rule is valid JSON" ("invalid: " + ($invalid -join ", "))
        }
    } catch {
        Add-Fail "manifest parses" $_.Exception.Message
    }
}

Write-Host ""
Write-Host "[optional] JVM unit tests (:source-rule:test)" -ForegroundColor Cyan
$testFiles = @(Get-ChildItem (Join-Path $root "source-rule/src/test") -Recurse -Filter *.kt -ErrorAction SilentlyContinue)
if ($testFiles.Count -gt 0) {
    Add-Pass ("source-rule test sources present (" + $testFiles.Count + " files)")
} else {
    Add-Fail "source-rule test sources present" "no .kt test files found"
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
    if ($GradlePath -and (Test-Path $GradlePath)) {
        $gradleExe = $GradlePath
    }
    if (-not $gradleExe -and (Test-Path (Join-Path $root "gradlew.bat"))) {
        $gradleExe = Join-Path $root "gradlew.bat"
    }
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
        Write-Host "  [SKIP] no JDK found; set -JavaHome or JAVA_HOME" -ForegroundColor Yellow
    } elseif (-not $gradleExe) {
        Write-Host "  [SKIP] no Gradle found; set -GradlePath" -ForegroundColor Yellow
    } else {
        $env:JAVA_HOME = Split-Path -Parent (Split-Path -Parent $javaExe)

        # Gradle's test worker on Windows fails to load classes when the project
        # path contains non-ASCII characters (ClassNotFoundException), so mirror
        # the pure-JVM module into an ASCII temp path before running.
        $workDir = $root
        if ([regex]::IsMatch($root, '[^\x00-\x7F]')) {
            $workDir = Join-Path $env:TEMP "mangaweave-regression-src"
            if (Test-Path $workDir) {
                try {
                    Remove-Item -Recurse -Force $workDir -ErrorAction Stop
                } catch {
                    $workDir = Join-Path $env:TEMP ("mangaweave-regression-" + (Get-Date -Format "yyyyMMddHHmmss"))
                }
            }
            Write-Host ("  non-ASCII repo path; mirroring JVM module to " + $workDir) -ForegroundColor DarkGray
            New-Item -ItemType Directory -Path $workDir -Force | Out-Null
            Copy-Item -Recurse (Join-Path $root "source-rule") $workDir
            Remove-Item -Recurse -Force (Join-Path $workDir "source-rule/build") -ErrorAction SilentlyContinue
            Copy-Item -Recurse (Join-Path $root "fixture") $workDir
            Copy-Item (Join-Path $root "build.gradle.kts") $workDir
            $props = Join-Path $root "gradle.properties"
            if (Test-Path $props) { Copy-Item $props $workDir }
            $settingsText = "pluginManagement {`r`n    repositories { google(); mavenCentral(); gradlePluginPortal() }`r`n}`r`ndependencyResolutionManagement {`r`n    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)`r`n    repositories { google(); mavenCentral() }`r`n}`r`nrootProject.name = `"MangaWeaveRegression`"`r`ninclude(`":source-rule`")`r`n"
            [System.IO.File]::WriteAllText((Join-Path $workDir "settings.gradle.kts"), $settingsText)
        }

        Write-Host ("  running: " + $gradleExe + " :source-rule:test --offline") -ForegroundColor DarkGray
        Push-Location $workDir
        try {
            & $gradleExe ":source-rule:test" "--offline" "--console=plain"
            $testExit = $LASTEXITCODE
        } finally {
            Pop-Location
        }
        if ($testExit -eq 0) {
            Add-Pass "gradle :source-rule:test"
        } else {
            Add-Fail "gradle :source-rule:test" ("exit code " + $testExit + "; reports under " + $workDir)
        }
    }
}

Write-Host ""
Write-Host ("Passed: " + $script:passed + "   Failed: " + $script:failures.Count) -ForegroundColor Cyan
if ($script:failures.Count -gt 0) {
    Write-Host "Failures:" -ForegroundColor Red
    foreach ($f in $script:failures) { Write-Host ("  - " + $f) -ForegroundColor Red }
    exit 1
}
Write-Host "Regression checks passed." -ForegroundColor Green
exit 0
