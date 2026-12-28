param(
    [string]$Version = "1.0.0"
)

$ErrorActionPreference = "Stop"
$RepoRoot = Split-Path -Parent $PSScriptRoot
$IconPng = Join-Path $RepoRoot "assets\icon.png"
$IconIco = Join-Path $PSScriptRoot "dotmelo.ico"
$PlayerHtml = Join-Path $RepoRoot "docs\player.html"
$SourceCs = Join-Path $PSScriptRoot "DotMeloDesktop.cs"
$OutDir = Join-Path $RepoRoot "release-apks"
$OutExe = Join-Path $OutDir "DotMelo-v$Version-Windows-x64.exe"
$CscExe = "C:\Windows\Microsoft.NET\Framework64\v4.0.30319\csc.exe"

if (!(Test-Path $CscExe)) {
    throw ".NET Framework csc.exe compiler not found at $CscExe"
}
New-Item -ItemType Directory -Force -Path $OutDir | Out-Null

# 1. Generate multi-resolution PNG-encoded ICO directly from assets\icon.png
Add-Type -AssemblyName System.Drawing
$srcBmp = [System.Drawing.Bitmap]::FromFile($IconPng)
$sizes = @(16, 32, 48, 64, 256)
$ms = New-Object System.IO.MemoryStream
$bw = New-Object System.IO.BinaryWriter($ms)
$bw.Write([UInt16]0) # Reserved
$bw.Write([UInt16]1) # Icon type
$bw.Write([UInt16]$sizes.Count)

$pngBuffers = @()
foreach ($sz in $sizes) {
    $bmp = New-Object System.Drawing.Bitmap($sz, $sz)
    $g = [System.Drawing.Graphics]::FromImage($bmp)
    $g.InterpolationMode = [System.Drawing.Drawing2D.InterpolationMode]::HighQualityBicubic
    $g.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::HighQuality
    $g.DrawImage($srcBmp, 0, 0, $sz, $sz)
    $g.Dispose()
    $pms = New-Object System.IO.MemoryStream
    $bmp.Save($pms, [System.Drawing.Imaging.ImageFormat]::Png)
    $bmp.Dispose()
    $pngBuffers += ,($pms.ToArray())
    $pms.Dispose()
}
$srcBmp.Dispose()

$offset = 6 + (16 * $sizes.Count)
for ($i = 0; $i -lt $sizes.Count; $i++) {
    $sz = $sizes[$i]
    $bytes = $pngBuffers[$i]
    $wByte = if ($sz -ge 256) { [byte]0 } else { [byte]$sz }
    $bw.Write($wByte)
    $bw.Write($wByte)
    $bw.Write([byte]0)
    $bw.Write([byte]0)
    $bw.Write([UInt16]1)
    $bw.Write([UInt16]32)
    $bw.Write([UInt32]$bytes.Length)
    $bw.Write([UInt32]$offset)
    $offset += $bytes.Length
}
foreach ($bytes in $pngBuffers) {
    $bw.Write($bytes)
}
$bw.Flush()
[System.IO.File]::WriteAllBytes($IconIco, $ms.ToArray())
$bw.Dispose()
$ms.Dispose()
Write-Host "Generated multi-res Windows icon: $IconIco"

# 2. Compile standalone DotMelo-v$Version-Windows-x64.exe embedding player.html + icon.png
& $CscExe /nologo /optimize+ /platform:anycpu /target:winexe `
    /win32icon:"$IconIco" `
    /out:"$OutExe" `
    /reference:System.dll `
    /reference:System.Core.dll `
    /reference:System.Drawing.dll `
    /reference:System.Net.Http.dll `
    /reference:System.Web.dll `
    /reference:System.Web.Extensions.dll `
    /reference:System.Windows.Forms.dll `
    /resource:"$PlayerHtml",player.html `
    /resource:"$IconPng",icon.png `
    "$SourceCs"

if ($LASTEXITCODE -ne 0) {
    throw "csc.exe compilation failed with code $LASTEXITCODE"
}

$info = Get-Item $OutExe
Write-Host "Built standalone Windows Laptop app: $($info.FullName) ($($info.Length) bytes)"
