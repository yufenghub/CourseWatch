Add-Type -AssemblyName System.Drawing

$resRoot = [System.IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..\android\app\src\main\res'))
$densities = @{ 'mdpi' = 48; 'hdpi' = 72; 'xhdpi' = 96; 'xxhdpi' = 144; 'xxxhdpi' = 192 }

foreach ($density in $densities.Keys) {
    $size = $densities[$density]
    $bitmap = [System.Drawing.Bitmap]::new($size, $size)
    $graphics = [System.Drawing.Graphics]::FromImage($bitmap)
    $background = [System.Drawing.SolidBrush]::new([System.Drawing.ColorTranslator]::FromHtml('#183239'))
    $ring = [System.Drawing.Pen]::new([System.Drawing.ColorTranslator]::FromHtml('#8DE8D8'), 6.4)
    $lines = [System.Drawing.Pen]::new([System.Drawing.Color]::White, 4)
    $path = [System.Drawing.Drawing2D.GraphicsPath]::new()
    try {
        $graphics.Clear([System.Drawing.Color]::Transparent)
        $graphics.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::AntiAlias
        $graphics.ScaleTransform(($size / 72.0), ($size / 72.0))
        $path.AddArc(0, 0, 32, 32, 180, 90)
        $path.AddArc(40, 0, 32, 32, 270, 90)
        $path.AddArc(40, 40, 32, 32, 0, 90)
        $path.AddArc(0, 40, 32, 32, 90, 90)
        $path.CloseFigure()
        $graphics.FillPath($background, $path)
        foreach ($pen in @($ring, $lines)) {
            $pen.StartCap = [System.Drawing.Drawing2D.LineCap]::Round
            $pen.EndCap = [System.Drawing.Drawing2D.LineCap]::Round
        }
        # Same geometry as the adaptive vector, mapped from its 108dp canvas
        # to the visible 72dp launcher area. The original C is scaled by 0.8.
        $graphics.DrawArc($ring, 12.8, 12.8, 46.4, 46.4, -40, -280)
        $graphics.DrawLine($lines, 30.4, 30.4, 50.4, 30.4)
        $graphics.DrawLine($lines, 30.4, 41.6, 44.8, 41.6)
        $target = Join-Path $resRoot "mipmap-$density\ic_launcher.png"
        $bitmap.Save($target, [System.Drawing.Imaging.ImageFormat]::Png)
    } finally {
        $path.Dispose()
        $background.Dispose()
        $ring.Dispose()
        $lines.Dispose()
        $graphics.Dispose()
        $bitmap.Dispose()
    }
}
