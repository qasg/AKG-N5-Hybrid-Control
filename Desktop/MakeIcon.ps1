Add-Type -AssemblyName System.Drawing
$bmp=New-Object Drawing.Bitmap 256,256
$g=[Drawing.Graphics]::FromImage($bmp)
$g.SmoothingMode='AntiAlias'
$shape=New-Object Drawing.Drawing2D.GraphicsPath
$shape.AddArc(4,4,116,116,180,90)
$shape.AddArc(136,4,116,116,270,90)
$shape.AddArc(136,136,116,116,0,90)
$shape.AddArc(4,136,116,116,90,90)
$shape.CloseFigure()
$bg=[Drawing.Drawing2D.LinearGradientBrush]::new([Drawing.Point]::new(24,0),[Drawing.Point]::new(230,240),[Drawing.Color]::FromArgb(119,153,255),[Drawing.Color]::FromArgb(49,52,201))
$g.FillPath($bg,$shape)
$pen=[Drawing.Pen]::new([Drawing.Color]::White,20)
$pen.StartCap='Round'
$pen.EndCap='Round'
$heights=18,46,72,46,18
for($i=0;$i -lt 5;$i++){
 $x=56+$i*36
 $g.DrawLine($pen,$x,(128-$heights[$i]),$x,(128+$heights[$i]))
}
$m=New-Object IO.MemoryStream
$bmp.Save($m,[Drawing.Imaging.ImageFormat]::Png)
$w=[IO.BinaryWriter]::new([IO.File]::Create("$PSScriptRoot/N5.ico"))
$w.Write([byte[]](0,0,1,0,1,0,0,0,0,0,1,0,32,0))
$w.Write([int]$m.Length)
$w.Write([int]22)
$w.Write($m.ToArray())
$w.Dispose()
$m.Dispose()
$g.Dispose()
$bmp.Dispose()
$shape.Dispose()
$pen.Dispose()
$bg.Dispose()
