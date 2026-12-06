# 生成 fixture 所需的封面与内页图片（System.Drawing / GDI+）
Add-Type -AssemblyName System.Drawing

$base = Split-Path -Parent $MyInvocation.MyCommand.Path
$out = Join-Path $base "_images"
New-Item -ItemType Directory -Force $out | Out-Null

$works = @(
    @{ title = "星海拾荒者"; author = "星尘工作室"; c1 = "#1C204A"; c2 = "#6058C8"; accent = "#FF9A7B" },
    @{ title = "夜行列车";   author = "白川灯";     c1 = "#10141C"; c2 = "#364A6E"; accent = "#9C8CFF" },
    @{ title = "机械之心";   author = "零号工坊";   c1 = "#221814"; c2 = "#965434"; accent = "#FFC466" },
    @{ title = "雾都侦探";   author = "灰隼";       c1 = "#161C1E"; c2 = "#486060"; accent = "#B2DCD0" },
    @{ title = "白鲸计划";   author = "深蓝档案";   c1 = "#0A1E30"; c2 = "#1E608A"; accent = "#7AD6FF" },
    @{ title = "夏日回声";   author = "南风信箱";   c1 = "#301E2A"; c2 = "#A8546C"; accent = "#FFC4A0" }
)

function New-BrushGradient($w, $h, $c1, $c2) {
    $rect = New-Object System.Drawing.Rectangle 0, 0, $w, $h
    $col1 = [System.Drawing.ColorTranslator]::FromHtml($c1)
    $col2 = [System.Drawing.ColorTranslator]::FromHtml($c2)
    return New-Object System.Drawing.Drawing2D.LinearGradientBrush $rect, $col1, $col2, 90.0
}

function Get-Font($size, $bold) {
    $style = if ($bold) { [System.Drawing.FontStyle]::Bold } else { [System.Drawing.FontStyle]::Regular }
    return New-Object System.Drawing.Font "Microsoft YaHei UI", $size, $style, ([System.Drawing.GraphicsUnit]::Pixel)
}

function Wrap-Chars($text, $count) {
    $list = New-Object System.Collections.ArrayList
    for ($i = 0; $i -lt $text.Length; $i += $count) {
        $len = [Math]::Min($count, $text.Length - $i)
        [void]$list.Add($text.Substring($i, $len))
    }
    return $list
}

function New-Cover($index, $work) {
    $w = 620; $h = 868
    $bmp = New-Object System.Drawing.Bitmap $w, $h
    $g = [System.Drawing.Graphics]::FromImage($bmp)
    $g.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::AntiAlias
    $g.TextRenderingHint = [System.Drawing.Text.TextRenderingHint]::AntiAliasGridFit

    $brush = New-BrushGradient $w $h $work.c1 $work.c2
    $g.FillRectangle($brush, 0, 0, $w, $h)
    $brush.Dispose()

    $accent = [System.Drawing.ColorTranslator]::FromHtml($work.accent)
    $glow = New-Object System.Drawing.SolidBrush ([System.Drawing.Color]::FromArgb(46, $accent))
    $g.FillEllipse($glow, [int]($w * 0.45), [int](-$h * 0.12), [int]($w * 0.9), [int]($h * 0.6))
    $white = New-Object System.Drawing.SolidBrush ([System.Drawing.Color]::FromArgb(18, 255, 255, 255))
    $g.FillEllipse($white, [int](-$w * 0.3), [int]($h * 0.55), [int]($w * 0.85), [int]($h * 0.6))
    $glow.Dispose(); $white.Dispose()

    $gridPen = New-Object System.Drawing.Pen ([System.Drawing.Color]::FromArgb(10, 255, 255, 255)), 1
    for ($y = 0; $y -lt $h; $y += 44) { $g.DrawLine($gridPen, 0, $y, $w, $y) }
    $gridPen.Dispose()

    $labelFont = Get-Font 26 $false
    $labelBrush = New-Object System.Drawing.SolidBrush ([System.Drawing.Color]::FromArgb(200, 255, 255, 255))
    $g.DrawString("星尘漫画 / 云海漫画", $labelFont, $labelBrush, 48, 44)
    $accentPen = New-Object System.Drawing.Pen $accent, 4
    $g.DrawLine($accentPen, 48, 88, 168, 88)

    $titleFont = Get-Font 78 $true
    $titleBrush = New-Object System.Drawing.SolidBrush ([System.Drawing.Color]::FromArgb(245, 255, 255, 255))
    $lines = Wrap-Chars $work.title 4
    $y = [int]($h * 0.46)
    foreach ($line in $lines) {
        $g.DrawString($line, $titleFont, $titleBrush, 44, $y)
        $y += 92
    }

    $authorFont = Get-Font 28 $false
    $authorBrush = New-Object System.Drawing.SolidBrush ([System.Drawing.Color]::FromArgb(185, 255, 255, 255))
    $g.DrawString($work.author, $authorFont, $authorBrush, 48, $y + 18)

    $tinyFont = Get-Font 24 $false
    $tinyBrush = New-Object System.Drawing.SolidBrush ([System.Drawing.Color]::FromArgb(150, 255, 255, 255))
    $g.DrawString("漫画织 · 本地演示站", $tinyFont, $tinyBrush, 48, $h - 78)

    $path = Join-Path $out ("cover{0}.jpg" -f $index)
    $bmp.Save($path, [System.Drawing.Imaging.ImageFormat]::Jpeg)

    $labelFont.Dispose(); $labelBrush.Dispose(); $accentPen.Dispose(); $titleFont.Dispose()
    $titleBrush.Dispose(); $authorFont.Dispose(); $authorBrush.Dispose(); $tinyFont.Dispose(); $tinyBrush.Dispose()
    $g.Dispose(); $bmp.Dispose()
}

function New-Page($workIndex, $pageNo, $work) {
    $w = 820; $h = 1180
    $bmp = New-Object System.Drawing.Bitmap $w, $h
    $g = [System.Drawing.Graphics]::FromImage($bmp)
    $g.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::AntiAlias
    $g.TextRenderingHint = [System.Drawing.Text.TextRenderingHint]::AntiAliasGridFit

    $brush = New-BrushGradient $w $h "#121218" "#1E1C28"
    $g.FillRectangle($brush, 0, 0, $w, $h)
    $brush.Dispose()

    $half = [int](($w - 112) / 2)
    $rects = New-Object System.Collections.ArrayList
    [void]$rects.Add((New-Object System.Drawing.Rectangle 56, 76, ($w - 112), 354))
    [void]$rects.Add((New-Object System.Drawing.Rectangle 56, 470, ($half - 16), 290))
    [void]$rects.Add((New-Object System.Drawing.Rectangle ($half + 72), 470, ($half - 16), 290))
    [void]$rects.Add((New-Object System.Drawing.Rectangle 56, 800, ($w - 112), ($h - 920)))
    $fill = New-Object System.Drawing.SolidBrush ([System.Drawing.Color]::FromArgb(12, 255, 255, 255))
    $pen = New-Object System.Drawing.Pen ([System.Drawing.Color]::FromArgb(40, 255, 255, 255)), 2
    $accent = [System.Drawing.ColorTranslator]::FromHtml($work.accent)
    $dotBrush = New-Object System.Drawing.SolidBrush ([System.Drawing.Color]::FromArgb(120, $accent))
    $panelFont = Get-Font 22 $false
    $panelBrush = New-Object System.Drawing.SolidBrush ([System.Drawing.Color]::FromArgb(120, 255, 255, 255))

    $i = 0
    foreach ($rect in $rects) {
        $g.FillRectangle($fill, $rect)
        $g.DrawRectangle($pen, $rect)
        $cx = $rect.X + [int]($rect.Width / 2)
        $g.FillEllipse($dotBrush, ($cx - 26), ($rect.Y + 70), 52, 52)
        $g.DrawString(("{0} · PANEL {1}" -f $work.title, ($i + 1)), $panelFont, $panelBrush, ($rect.X + 18), ($rect.Y + 16))
        $i++
    }

    $pageFont = Get-Font 34 $true
    $pageBrush = New-Object System.Drawing.SolidBrush ([System.Drawing.Color]::FromArgb(220, 255, 255, 255))
    $g.DrawString(("第 {0} 页" -f $pageNo), $pageFont, $pageBrush, 56, ($h - 92))
    $g.DrawString("本地演示图片", (Get-Font 22 $false), $panelBrush, ($w - 236), ($h - 86))

    $path = Join-Path $out ("page{0}-{1}.jpg" -f $workIndex, $pageNo)
    $bmp.Save($path, [System.Drawing.Imaging.ImageFormat]::Jpeg)

    $fill.Dispose(); $pen.Dispose(); $dotBrush.Dispose(); $panelFont.Dispose(); $panelBrush.Dispose()
    $pageFont.Dispose(); $pageBrush.Dispose(); $g.Dispose(); $bmp.Dispose()
}

for ($i = 0; $i -lt $works.Count; $i++) {
    New-Cover ($i + 1) $works[$i]
}
for ($w = 0; $w -lt $works.Count; $w++) {
    for ($p = 1; $p -le 3; $p++) {
        New-Page ($w + 1) $p $works[$w]
    }
}
Write-Output "images written to $out"
