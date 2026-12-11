# Copies the newest app builds into the server update folder and writes latest.json.
# Called by Build.bat.   -Mode all | win | android
#
# Update folder layout (served by the Update-Server as /mc-app/):
#   latest.json
#   index.html, icon.png                  download page
#   windows\MC_Operation_Dashboard-Setup-<ver>.exe
#   android\MC_Operation_Dashboard-<ver>.apk
param([string]$Mode = 'all')

$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12

$Root    = Split-Path -Parent $PSScriptRoot
$Repo    = 'SotheaSeok/MC_Operation_Dashboard'
$Default = 'D:\Master Server\Update-Server\public\mc-app'
$DirFile = Join-Path $Root 'publish-dir.txt'

$Dest = $Default
if (Test-Path $DirFile) {
    $line = (Get-Content $DirFile | Where-Object { $_.Trim() -and -not $_.Trim().StartsWith('#') } | Select-Object -First 1)
    if ($line) { $Dest = $line.Trim() }
}
Write-Host "  Update folder: $Dest"
New-Item -ItemType Directory -Force -Path (Join-Path $Dest 'windows') | Out-Null
New-Item -ItemType Directory -Force -Path (Join-Path $Dest 'android') | Out-Null

# ---------------------------------------------------------------- latest.json
$JsonPath = Join-Path $Dest 'latest.json'
$latest = [ordered]@{ android = $null; windows = $null }
if (Test-Path $JsonPath) {
    try {
        $old = Get-Content $JsonPath -Raw | ConvertFrom-Json
        $latest.android = $old.android
        $latest.windows = $old.windows
    } catch { Write-Warning "latest.json could not be read, it will be recreated." }
}

function Get-Sha256($f) { (Get-FileHash -Algorithm SHA256 -LiteralPath $f).Hash.ToLower() }
# keep the current file and one older one
function Remove-OldBuilds($dir, $current) {
    Get-ChildItem -LiteralPath $dir -File | Where-Object { $_.Name -ne $current } |
        Sort-Object LastWriteTime -Descending | Select-Object -Skip 1 | Remove-Item -Force
}

$failed = $false

# ---------------------------------------------------------------- Windows installer
if ($Mode -eq 'all' -or $Mode -eq 'win') {
    $pkg  = Get-Content (Join-Path $Root 'windows\package.json') -Raw | ConvertFrom-Json
    $ver  = $pkg.version
    $name = "MC_Operation_Dashboard-Setup-$ver.exe"
    $src  = Join-Path $Root "windows\dist\$name"
    if (-not (Test-Path $src)) { throw "Installer not found: $src" }
    $dst  = Join-Path $Dest "windows\$name"
    Copy-Item -LiteralPath $src -Destination $dst -Force
    $latest.windows = [ordered]@{
        version = $ver
        file    = "windows/$name"
        size    = (Get-Item $dst).Length
        sha256  = Get-Sha256 $dst
        date    = (Get-Date -Format 'yyyy-MM-ddTHH:mm:ss')
        notes   = ''
    }
    Remove-OldBuilds (Join-Path $Dest 'windows') $name
    Write-Host "  Windows $ver published." -ForegroundColor Green
}

# ---------------------------------------------------------------- Android APK (signed, from GitHub Releases)
if ($Mode -eq 'all' -or $Mode -eq 'android') {
    try {
        $hdr = @{ 'User-Agent' = 'mc-dashboard-build'; 'Accept' = 'application/vnd.github+json' }
        $rel = Invoke-RestMethod -Uri "https://api.github.com/repos/$Repo/releases/latest" -Headers $hdr -TimeoutSec 30
        $asset = $rel.assets | Where-Object { $_.name -like '*.apk' -and $_.name -notlike '*debug*' } | Select-Object -First 1
        if (-not $asset) { throw "The latest GitHub release has no signed APK." }
        $verName = $rel.tag_name.TrimStart('v')
        $code = [int]($verName.Split('.')[-1])         # tag v1.0.<N>, N = versionCode
        $have = 0
        if ($latest.android -and $latest.android.versionCode) { $have = [int]$latest.android.versionCode }
        $dst = Join-Path $Dest "android\$($asset.name)"
        if ($have -ge $code -and (Test-Path $dst)) {
            Write-Host "  Android $verName is already published."
        } else {
            Write-Host "  Downloading Android $verName ..."
            $tmp = "$dst.part"
            Invoke-WebRequest -Uri $asset.browser_download_url -OutFile $tmp -UseBasicParsing -Headers @{ 'User-Agent' = 'mc-dashboard-build' } -TimeoutSec 300
            Move-Item -LiteralPath $tmp -Destination $dst -Force
            $latest.android = [ordered]@{
                version     = $verName
                versionCode = $code
                file        = "android/$($asset.name)"
                size        = (Get-Item $dst).Length
                sha256      = Get-Sha256 $dst
                date        = (Get-Date -Format 'yyyy-MM-ddTHH:mm:ss')
                notes       = ''
            }
            Remove-OldBuilds (Join-Path $Dest 'android') $asset.name
            Write-Host "  Android $verName published." -ForegroundColor Green
        }
    } catch {
        Write-Warning "Android APK was not updated: $($_.Exception.Message)"
        if ($Mode -eq 'android') { $failed = $true }
    }
}

# ---------------------------------------------------------------- write latest.json (UTF-8 without BOM) + download page
$json = $latest | ConvertTo-Json -Depth 5
[IO.File]::WriteAllText($JsonPath, $json, (New-Object Text.UTF8Encoding $false))
Copy-Item -Path (Join-Path $Root 'update-site\*') -Destination $Dest -Force
Write-Host "  latest.json written."
Write-Host ""
Write-Host "  If the live server (192.168.1.39:3000) is another PC, deploy the mc-app folder there as usual."

if ($failed) { exit 1 }
exit 0
