param([string[]]$Files, [switch]$All)
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Drawing
$diagramRoot = Join-Path (Split-Path $PSScriptRoot -Parent) 'docs/diagrams'
if ($All) {
    $Files = @(Get-ChildItem -LiteralPath $diagramRoot -Recurse -Filter '*.svg' | ForEach-Object { $_.FullName.Substring($diagramRoot.Length + 1) })
}
if (!$Files) {
    $Files = @(
        '01-bieu-do-hoat-dong-tong-quat/00-toan-he-thong--01.svg',
        '02-bieu-do-hoat-dong-chi-tiet/01-xac-thuc--01.svg',
        '02-bieu-do-hoat-dong-chi-tiet/08-tro-ly-ai--02.svg',
        '03-bieu-do-mien/06-hoa-don-thanh-toan--01.svg',
        '04-thiet-ke-co-so-du-lieu/00-toan-he-thong--01.svg',
        '04-thiet-ke-co-so-du-lieu/06-hoa-don-thanh-toan--01.svg',
        '05-bieu-do-lop/06-hoa-don-thanh-toan--01.svg'
    )
}
function Read-Number($node, [string]$key, [double]$fallback = 0) {
    $v = $node.GetAttribute($key)
    if (!$v) { return $fallback }
    return [double]::Parse($v, [Globalization.CultureInfo]::InvariantCulture)
}
function New-ColorBrush([string]$value) {
    if (!$value -or $value -eq 'none') { return $null }
    return [Drawing.SolidBrush]::new([Drawing.ColorTranslator]::FromHtml($value))
}
foreach ($file in $Files) {
    $sourcePath = Join-Path $diagramRoot $file
    [xml]$document = [IO.File]::ReadAllText($sourcePath)
    $svg = $document.DocumentElement
    $width = Read-Number $svg 'width'
    $height = Read-Number $svg 'height'
    $scale = [Math]::Min(1.0, 1700.0 / [Math]::Max($width, $height))
    $bitmap = [Drawing.Bitmap]::new([int][Math]::Ceiling($width*$scale), [int][Math]::Ceiling($height*$scale))
    $graphics = [Drawing.Graphics]::FromImage($bitmap)
    $graphics.SmoothingMode = [Drawing.Drawing2D.SmoothingMode]::AntiAlias
    $graphics.TextRenderingHint = [Drawing.Text.TextRenderingHint]::AntiAliasGridFit
    $graphics.Clear([Drawing.Color]::White)
    $graphics.ScaleTransform($scale, $scale)
    foreach ($node in $svg.ChildNodes) {
        if ($node.NodeType -ne [Xml.XmlNodeType]::Element -or $node.LocalName -eq 'defs') { continue }
        $brush = New-ColorBrush $node.GetAttribute('fill')
        $stroke = $node.GetAttribute('stroke')
        $pen = if ($stroke -and $stroke -ne 'none') { [Drawing.Pen]::new([Drawing.ColorTranslator]::FromHtml($stroke), (Read-Number $node 'stroke-width' 1)) } else { $null }
        if ($pen -and $node.GetAttribute('stroke-dasharray')) { $pen.DashStyle = [Drawing.Drawing2D.DashStyle]::Dash }
        try {
            switch ($node.LocalName) {
                'rect' {
                    $x=Read-Number $node 'x';$y=Read-Number $node 'y'
                    $w=if($node.GetAttribute('width') -eq '100%'){$width}else{Read-Number $node 'width'}
                    $h=if($node.GetAttribute('height') -eq '100%'){$height}else{Read-Number $node 'height'}
                    $radius=Read-Number $node 'rx'
                    $shape=[Drawing.Drawing2D.GraphicsPath]::new()
                    if ($radius -gt 0) {
                        $diameter=2*$radius
                        $shape.AddArc($x,$y,$diameter,$diameter,180,90)
                        $shape.AddArc($x+$w-$diameter,$y,$diameter,$diameter,270,90)
                        $shape.AddArc($x+$w-$diameter,$y+$h-$diameter,$diameter,$diameter,0,90)
                        $shape.AddArc($x,$y+$h-$diameter,$diameter,$diameter,90,90)
                        $shape.CloseFigure()
                    } else { $shape.AddRectangle([Drawing.RectangleF]::new($x,$y,$w,$h)) }
                    if ($brush) {$graphics.FillPath($brush,$shape)}
                    if ($pen) {$graphics.DrawPath($pen,$shape)}
                    $shape.Dispose()
                }
                'circle' {
                    $cx=Read-Number $node 'cx';$cy=Read-Number $node 'cy';$r=Read-Number $node 'r'
                    if($brush){$graphics.FillEllipse($brush,[single]($cx-$r),[single]($cy-$r),[single](2*$r),[single](2*$r))}
                    if($pen){$graphics.DrawEllipse($pen,[single]($cx-$r),[single]($cy-$r),[single](2*$r),[single](2*$r))}
                }
                'polygon' {
                    $numbers=[regex]::Matches($node.GetAttribute('points'),'-?\d+(?:\.\d+)?')
                    $points=[Collections.Generic.List[Drawing.PointF]]::new()
                    for($i=0;$i -lt $numbers.Count;$i+=2){$points.Add([Drawing.PointF]::new([single]$numbers[$i].Value,[single]$numbers[$i+1].Value))}
                    if($brush){$graphics.FillPolygon($brush,$points.ToArray())};if($pen){$graphics.DrawPolygon($pen,$points.ToArray())}
                }
                'path' {
                    $tokens=[regex]::Matches($node.GetAttribute('d'),'[MLHVZ]|-?\d+(?:\.\d+)?')
                    $shape=[Drawing.Drawing2D.GraphicsPath]::new();$x=0.0;$y=0.0;$command='';$previous=$null;$lastA=$null;$lastB=$null
                    for($i=0;$i -lt $tokens.Count;){
                        $token=$tokens[$i].Value
                        if($token -cmatch '^[MLHVZ]$'){
                            $command=$token;$i++
                            if($command -eq 'Z'){$shape.CloseFigure();$previous=$null}
                            if($command -eq 'M'){$shape.StartFigure();$previous=$null}
                            continue
                        }
                        switch($command){
                            {$_ -in 'M','L'}{$x=[single]$tokens[$i].Value;$y=[single]$tokens[$i+1].Value;$i+=2}
                            'H'{$x=[single]$tokens[$i].Value;$i++}
                            'V'{$y=[single]$tokens[$i].Value;$i++}
                        }
                        $point=[Drawing.PointF]::new($x,$y)
                        if($null -ne $previous){$shape.AddLine([Drawing.PointF]$previous,$point);$lastA=$previous;$lastB=$point}
                        $previous=$point
                        if($command -eq 'M'){$command='L'}
                    }
                    if($brush){$graphics.FillPath($brush,$shape)};if($pen){$graphics.DrawPath($pen,$shape)}
                    if($node.GetAttribute('marker-end') -and $null -ne $lastA){
                        $dx=$lastB.X-$lastA.X;$dy=$lastB.Y-$lastA.Y;$len=[Math]::Sqrt($dx*$dx+$dy*$dy)
                        if($len -gt 0){
                            $ux=$dx/$len;$uy=$dy/$len
                            $arrowPen=[Drawing.Pen]::new([Drawing.ColorTranslator]::FromHtml('#64748b'),1.3)
                            $graphics.DrawLine($arrowPen,$lastB,[Drawing.PointF]::new($lastB.X-9*$ux+4*$uy,$lastB.Y-9*$uy-4*$ux))
                            $graphics.DrawLine($arrowPen,$lastB,[Drawing.PointF]::new($lastB.X-9*$ux-4*$uy,$lastB.Y-9*$uy+4*$ux))
                            $arrowPen.Dispose()
                        }
                    }
                    $shape.Dispose()
                }
                'text' {
                    $size=Read-Number $node 'font-size' 13
                    $style=if($node.GetAttribute('font-weight') -eq 'bold'){[Drawing.FontStyle]::Bold}else{[Drawing.FontStyle]::Regular}
                    $font=[Drawing.Font]::new('Arial',[single]$size,$style,[Drawing.GraphicsUnit]::Pixel)
                    $format=[Drawing.StringFormat]::new()
                    $format.Alignment=if($node.GetAttribute('text-anchor') -eq 'middle'){[Drawing.StringAlignment]::Center}else{[Drawing.StringAlignment]::Near}
                    $textBrush=if($brush){$brush}else{[Drawing.Brushes]::Black}
                    $y=Read-Number $node 'y'
                    foreach($span in $node.ChildNodes){
                        if($span.LocalName -ne 'tspan'){continue}
                        $y+=Read-Number $span 'dy';$x=Read-Number $span 'x'
                        if($format.Alignment -eq [Drawing.StringAlignment]::Near){$x-=0}
                        $graphics.DrawString($span.InnerText,$font,$textBrush,[Drawing.PointF]::new($x,($y-$size)), $format)
                    }
                    $font.Dispose();$format.Dispose()
                }
            }
        } finally {if($brush){$brush.Dispose()};if($pen){$pen.Dispose()}}
    }
    $target=[IO.Path]::ChangeExtension($sourcePath,'.png')
    $bitmap.Save($target,[Drawing.Imaging.ImageFormat]::Png)
    $graphics.Dispose();$bitmap.Dispose()
    Write-Output $target
}
