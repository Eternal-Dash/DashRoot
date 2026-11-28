<#
Measures the current foreground DashRoot app using gfxinfo. The script does not
change display/system settings. It does reset only this app's transient gfxinfo
counters, after first saving their previous values, and sends the supplied taps.
Use only while the app is in the corresponding initial state, with two observed
UI coordinates. Raw results are written under frames/ at the repository root.

Example after verifying coordinates from the current device layout:
  .\measure-ui-frames.ps1 -Serial 'YOUR_SERIAL' -Scenario cross -TapA '130,480' -TapB '130,930'
  .\measure-ui-frames.ps1 -Serial 'YOUR_SERIAL' -Scenario rail -TapA '100,190' -TapB '100,190'

Both A and B tap the sidebar toggle in the rail case; for cross choose two
non-adjacent destinations. Coordinates are device pixels, not dp. Use a
fresh screenshot / layout after changing orientation or window size.
#>
param(
    [Parameter(Mandatory=$true)][string]$Serial,
    [Parameter(Mandatory=$true)][ValidateSet('rail','cross')][string]$Scenario,
    [Parameter(Mandatory=$true)][ValidatePattern('^\d+,\d+$')][string]$TapA,
    [Parameter(Mandatory=$true)][ValidatePattern('^\d+,\d+$')][string]$TapB,
    [ValidateRange(1,20)][int]$Cycles = 8,
    [ValidateRange(500,5000)][int]$PauseMs = 700,
    [string]$Package = 'com.eternal.root',
    [string]$AdbPath = $(if ($env:ANDROID_HOME) { Join-Path $env:ANDROID_HOME 'platform-tools\adb.exe' } else { 'adb' })
)
$ErrorActionPreference = 'Stop'
if ($Package -notmatch '^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z][A-Za-z0-9_]*)+$') { throw 'Invalid package name.' }
$root = [IO.Path]::GetFullPath($PSScriptRoot)
$isolated = Join-Path $root '.frame-isolation'
$env:ANDROID_USER_HOME = Join-Path $isolated 'android'
$env:TEMP = Join-Path $isolated 'tmp'
$env:TMP = $env:TEMP
$env:HOME = Join-Path $isolated 'home'
$env:USERPROFILE = $env:HOME
$env:APPDATA = Join-Path $isolated 'appdata'
$env:LOCALAPPDATA = Join-Path $isolated 'localappdata'
@($env:ANDROID_USER_HOME, $env:TEMP, $env:HOME, $env:APPDATA, $env:LOCALAPPDATA) | ForEach-Object { New-Item -Path $_ -ItemType Directory -Force | Out-Null }
$adb = $AdbPath
if ($adb -ne 'adb' -and -not (Test-Path -LiteralPath $adb)) { throw 'ADB not found at the configured SDK path.' }
$stamp = Get-Date -Format 'yyyyMMdd-HHmmss-fff'
$outDir = Join-Path $root "frames\$stamp-$Scenario"
New-Item -Path $outDir -ItemType Directory -ErrorAction Stop | Out-Null
function Invoke-Adb([string[]]$Arguments) {
    $result = & $adb -s $Serial @Arguments 2>&1
    if ($LASTEXITCODE -ne 0) { throw "adb failed ($LASTEXITCODE): $result" }
    return $result
}
function Send-Tap([string]$Coordinate) {
    $xy = $Coordinate.Split(',')
    Invoke-Adb @('shell','input','tap',$xy[0],$xy[1]) | Out-Null
}
if ((Invoke-Adb @('get-state') | Out-String).Trim() -ne 'device') { throw 'The selected device is not ready.' }
Invoke-Adb @('shell','wm','size') | Set-Content -LiteralPath (Join-Path $outDir 'device-size.txt') -Encoding UTF8
Invoke-Adb @('shell','dumpsys','gfxinfo',$Package) | Set-Content -LiteralPath (Join-Path $outDir 'before-reset-gfxinfo.txt') -Encoding UTF8
Invoke-Adb @('shell','dumpsys','gfxinfo',$Package,'reset') | Set-Content -LiteralPath (Join-Path $outDir 'reset-result.txt') -Encoding UTF8
for ($i = 0; $i -lt $Cycles; $i++) {
    Send-Tap $TapA
    Start-Sleep -Milliseconds $PauseMs
    Send-Tap $TapB
    Start-Sleep -Milliseconds $PauseMs
}
Invoke-Adb @('shell','dumpsys','gfxinfo',$Package) | Set-Content -LiteralPath (Join-Path $outDir 'after-gfxinfo.txt') -Encoding UTF8
Invoke-Adb @('shell','dumpsys','gfxinfo',$Package,'framestats') | Set-Content -LiteralPath (Join-Path $outDir 'after-framestats.csv.txt') -Encoding UTF8
@("Scenario: $Scenario", "Serial: $Serial", "Package: $Package", "Cycles: $Cycles", "TapA: $TapA", "TapB: $TapB", "PauseMs: $PauseMs", 'Captured before-reset counters and post-interaction framestats. Check that taps actually activated the intended controls and that the device refresh rate/animation scale are reported separately.') | Set-Content -LiteralPath (Join-Path $outDir 'metadata.txt') -Encoding UTF8
Write-Output "Frame report saved to $outDir"
