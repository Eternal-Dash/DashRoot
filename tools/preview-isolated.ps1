param(
    [string]$ProjectDir = (Join-Path $PSScriptRoot '..')
)
$ErrorActionPreference = 'Stop'
$root = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..')).TrimEnd('\')
$project = [IO.Path]::GetFullPath($ProjectDir).TrimEnd('\')
if ($project -ne $root -and -not $project.StartsWith($root + '\', [StringComparison]::OrdinalIgnoreCase)) { throw 'ProjectDir must be inside the repository root.' }
$isolation = Join-Path $root '.preview-isolation'
$sdk = Join-Path $isolation 'sdk'
$cli = Join-Path $isolation 'bin\android.exe'
if (-not $env:JAVA_HOME) { throw 'JAVA_HOME must be set.' }
$env:ANDROID_HOME = $sdk
$env:ANDROID_SDK_ROOT = $sdk
$env:ANDROID_USER_HOME = Join-Path $isolation 'android'
Remove-Item Env:ANDROID_SDK_HOME -ErrorAction SilentlyContinue
$env:GRADLE_USER_HOME = Join-Path $root '.build-isolation\gradle'
$env:KOTLIN_USER_HOME = Join-Path $isolation 'kotlin'
$env:ANDROID_EMULATOR_HOME = Join-Path $isolation 'emulator'
$env:ANDROID_AVD_HOME = Join-Path $isolation 'avd'
$env:TEMP = Join-Path $isolation 'tmp'
$env:TMP = $env:TEMP
$env:HOME = Join-Path $isolation 'home'
$env:USERPROFILE = $env:HOME
$env:APPDATA = Join-Path $isolation 'appdata'
$env:LOCALAPPDATA = Join-Path $isolation 'localappdata'
$env:XDG_CACHE_HOME = Join-Path $isolation 'cache'
$env:XDG_CONFIG_HOME = Join-Path $isolation 'config'
$output = Join-Path $root 'preview-output'
@($env:GRADLE_USER_HOME, $env:KOTLIN_USER_HOME, $env:ANDROID_USER_HOME, $env:ANDROID_EMULATOR_HOME,
  $env:ANDROID_AVD_HOME, $env:TEMP, $env:HOME, $env:APPDATA, $env:LOCALAPPDATA, $env:XDG_CACHE_HOME,
  $env:XDG_CONFIG_HOME, $output) | ForEach-Object { New-Item -ItemType Directory -Force -Path $_ | Out-Null }
if (-not (Test-Path -LiteralPath $cli) -or -not (Test-Path -LiteralPath "$sdk\platforms\android-36")) { throw 'The isolated CLI or SDK copy is missing.' }
# Do not expose any platform-tools directory or adb executable on PATH.
$env:PATH = "$($env:JAVA_HOME)\bin;$env:SystemRoot\System32;$env:SystemRoot"
Remove-Item Env:_JAVA_OPTIONS -ErrorAction SilentlyContinue
Remove-Item Env:JDK_JAVA_OPTIONS -ErrorAction SilentlyContinue
$javaHomeArg = $env:HOME.Replace('\', '/')
$javaTmpArg = $env:TEMP.Replace('\', '/')
$env:JAVA_TOOL_OPTIONS = "-Duser.home=$javaHomeArg -Djava.io.tmpdir=$javaTmpArg"
if ($env:HTTPS_PROXY) {
    $proxyUri = [Uri]$env:HTTPS_PROXY
    if ($proxyUri.Scheme -ne 'http' -or $proxyUri.UserInfo -or $proxyUri.IsDefaultPort -or $proxyUri.Host -notmatch '^[A-Za-z0-9.:-]+$') { throw 'HTTPS_PROXY must be an unauthenticated HTTP proxy with an explicit port.' }
    $env:JAVA_TOOL_OPTIONS += " -Dhttp.proxyHost=$($proxyUri.Host) -Dhttp.proxyPort=$($proxyUri.Port) -Dhttps.proxyHost=$($proxyUri.Host) -Dhttps.proxyPort=$($proxyUri.Port) -Dhttp.nonProxyHosts=localhost|127.*|[::1]"
}
Push-Location -LiteralPath $project
try {
    # 整页 App 预览（PhoneHomePreview / TabletHomePreview）在 layoutlib 里会因权限探测白屏，
    # 这里改为渲染能出图的内容级预览：主页（浅色/深色）+ 侧栏（展开/折叠深色）。
    & $cli '--no-metrics' "--sdk=$sdk" preview render ':app' '--fqn=com.dashroot.ui.MainActivityKt.HomeContentLightPreview' '--fqn=com.dashroot.ui.MainActivityKt.HomeContentDarkPreview' '--fqn=com.dashroot.ui.NavigationRailKt.ExpandedRailPreview' '--fqn=com.dashroot.ui.NavigationRailKt.CollapsedRailPreview' '--component-tree' "--output=$output" -- '--no-daemon' '--no-watch-fs' '-Pandroid.builder.sdkDownload=false' '-Pkotlin.compiler.execution.strategy=in-process'
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
} finally { Pop-Location }
