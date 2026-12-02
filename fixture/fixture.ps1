# 启动 / 停止本地双站点 fixture（8080=星尘漫画，8081=云海漫画）
param(
    [ValidateSet("start", "stop", "status")]
    [string]$Action = "start"
)

$base = Split-Path -Parent $MyInvocation.MyCommand.Path
$script = Join-Path $base "serve.py"

function Stop-Fixture {
    Get-CimInstance Win32_Process -Filter "Name='python.exe'" |
        Where-Object { $_.CommandLine -like "*serve.py*" } |
        ForEach-Object { Stop-Process -Id $_.ProcessId -Force -ErrorAction SilentlyContinue }
}

function Start-Fixture {
    Stop-Fixture
    Start-Sleep -Milliseconds 400
    Start-Process -WindowStyle Hidden -FilePath "python" -ArgumentList @($script, "8080", "A") `
        -RedirectStandardOutput (Join-Path $base "siteA.log") -RedirectStandardError (Join-Path $base "siteA.err.log")
    Start-Process -WindowStyle Hidden -FilePath "python" -ArgumentList @($script, "8081", "B") `
        -RedirectStandardOutput (Join-Path $base "siteB.log") -RedirectStandardError (Join-Path $base "siteB.err.log")
    Start-Sleep -Seconds 2
    foreach ($port in 8080, 8081) {
        try {
            $code = (Invoke-WebRequest -UseBasicParsing "http://127.0.0.1:$port/" -TimeoutSec 5).StatusCode
            Write-Output "site on $port -> HTTP $code"
        } catch {
            Write-Output "site on $port -> FAILED: $($_.Exception.Message)"
        }
    }
}

switch ($Action) {
    "start" { Start-Fixture }
    "stop" { Stop-Fixture; Write-Output "fixture stopped" }
    "status" {
        foreach ($port in 8080, 8081) {
            try {
                $code = (Invoke-WebRequest -UseBasicParsing "http://127.0.0.1:$port/" -TimeoutSec 3).StatusCode
                Write-Output "site on $port -> HTTP $code"
            } catch {
                Write-Output "site on $port -> DOWN"
            }
        }
    }
}
