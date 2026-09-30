Add-Type -AssemblyName System.Drawing

$resRoot = Join-Path $PSScriptRoot '..\android\app\src\main\res'

function Add-Text($graphics, $value, $size, $weight, $color, $x, $y) {
    $style = if ($weight -eq 'bold') { [System.Drawing.FontStyle]::Bold } else { [System.Drawing.FontStyle]::Regular }
    $font = [System.Drawing.Font]::new('Microsoft YaHei', $size, $style, [System.Drawing.GraphicsUnit]::Pixel)
    $brush = [System.Drawing.SolidBrush]::new($color)
    try { $graphics.DrawString($value, $font, $brush, [float]$x, [float]$y) }
    finally { $brush.Dispose(); $font.Dispose() }
}

function Add-Card($graphics, $width, $height, $background) {
    $radius = 40
    $path = [System.Drawing.Drawing2D.GraphicsPath]::new()
    $path.AddArc(0, 0, $radius, $radius, 180, 90)
    $path.AddArc($width - $radius, 0, $radius, $radius, 270, 90)
    $path.AddArc($width - $radius, $height - $radius, $radius, $radius, 0, 90)
    $path.AddArc(0, $height - $radius, $radius, $radius, 90, 90)
    $path.CloseFigure()
    $brush = [System.Drawing.SolidBrush]::new($background)
    try { $graphics.FillPath($brush, $path) }
    finally { $brush.Dispose(); $path.Dispose() }
}

function Draw-Course($graphics, $width, $top, $accent, $titleColor, $detailColor, $title, $detail, $times) {
    $bar = [System.Drawing.SolidBrush]::new($accent)
    try { $graphics.FillRectangle($bar, 33, $top + 1, 6, 91) }
    finally { $bar.Dispose() }
    Add-Text $graphics $title 29 'bold' $titleColor 57 ($top - 2)
    Add-Text $graphics $detail 21 'regular' $detailColor 57 ($top + 43)
    if ($times) {
        Add-Text $graphics $times 21 'regular' $detailColor ($width - 145) ($top + 45)
    }
}

function Build-Preview($width, $height, $name, $night) {
    $folder = Join-Path $resRoot $(if ($night) { 'drawable-night-nodpi' } else { 'drawable-nodpi' })
    New-Item -ItemType Directory -Force -Path $folder | Out-Null
    $image = [System.Drawing.Bitmap]::new($width, $height)
    $graphics = [System.Drawing.Graphics]::FromImage($image)
    $graphics.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::AntiAlias
    $graphics.TextRenderingHint = [System.Drawing.Text.TextRenderingHint]::AntiAliasGridFit
    try {
        $graphics.Clear([System.Drawing.Color]::Transparent)
        $background = if ($night) { [System.Drawing.Color]::FromArgb(30, 31, 36) } else { [System.Drawing.Color]::White }
        $title = if ($night) { [System.Drawing.Color]::FromArgb(245, 245, 248) } else { [System.Drawing.Color]::FromArgb(32, 35, 43) }
        $detail = if ($night) { [System.Drawing.Color]::FromArgb(175, 176, 187) } else { [System.Drawing.Color]::FromArgb(104, 109, 120) }
        $blue = [System.Drawing.Color]::FromArgb(57, 118, 180)
        $pink = [System.Drawing.Color]::FromArgb(173, 89, 121)
        Add-Card $graphics $width $height $background
        Add-Text $graphics '我的课表' 21 'regular' $detail 32 20
        Add-Text $graphics $(if ($width -gt 600) { '9.29  第5周  周二' } else { '9.29  周二' }) 21 'regular' $blue ($width - $(if ($width -gt 600) { 230 } else { 155 })) 20
        if ($height -lt 300) {
            Draw-Course $graphics $width 77 $blue $title $detail '毛概' '13:45–15:20 · 3-413' ''
        } elseif ($width -lt 600) {
            Draw-Course $graphics $width 88 $blue $title $detail '毛概' '3-413 · 13:45–15:20' ''
            Draw-Course $graphics $width 255 $pink $title $detail '电磁场理论' '3-213 · 15:35–17:10' ''
        } else {
            Draw-Course $graphics $width 95 $blue $title $detail '毛概' '3-413' '13:45–15:20'
            Draw-Course $graphics $width 255 $pink $title $detail '电磁场理论' '3-213' '15:35–17:10'
        }
        $image.Save((Join-Path $folder "$name.png"), [System.Drawing.Imaging.ImageFormat]::Png)
    } finally { $graphics.Dispose(); $image.Dispose() }
}

foreach ($night in @($false, $true)) {
    Build-Preview 480 220 'widget_preview_21' $night
    Build-Preview 480 440 'widget_preview_22' $night
    Build-Preview 960 440 'widget_preview_42' $night
}
