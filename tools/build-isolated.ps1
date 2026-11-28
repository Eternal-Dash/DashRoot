param(
    [string]$ProjectDir = (Join-Path $PSScriptRoot '..'),
    [string[]]$Tasks = @('assembleDebug'),
    [string]$JdkPath = $env:JAVA_HOME,
    [string]$SdkPath = $(if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { $env:ANDROID_SDK_ROOT }),
    [string]$GradleBat = (Join-Path $PSScriptRoot '..\gradlew.bat')
)

$ErrorActionPreference = 'Stop'
$root = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..')).TrimEnd('\')
$project = [IO.Path]::GetFullPath($ProjectDir).TrimEnd('\')
if ($project -ne $root -and -not $project.StartsWith($root + '\', [StringComparison]::OrdinalIgnoreCase)) {
    throw 'ProjectDir must be inside the repository root.'
}
$jdk = $JdkPath
$sdk = $SdkPath
$gradle = $GradleBat
if (-not $jdk -or -not $sdk -or -not (Test-Path -LiteralPath $gradle) -or -not (Test-Path -LiteralPath $sdk) -or -not (Test-Path -LiteralPath "$jdk\bin\java.exe")) {
    throw 'JDK (JAVA_HOME / -JdkPath), Android SDK (ANDROID_HOME / -SdkPath), or Gradle wrapper is missing.'
}

$isolated = Join-Path $root '.build-isolation'
$env:JAVA_HOME = $jdk
$env:ANDROID_HOME = $sdk
$env:ANDROID_SDK_ROOT = $sdk
$env:GRADLE_USER_HOME = Join-Path $isolated 'gradle'
$env:KOTLIN_USER_HOME = Join-Path $isolated 'kotlin'
$androidHome = if ($project.Equals($root, [StringComparison]::OrdinalIgnoreCase)) { 'android' } else { 'qa-android' }
$env:ANDROID_USER_HOME = Join-Path $isolated $androidHome
Remove-Item Env:ANDROID_SDK_HOME -ErrorAction SilentlyContinue
$env:ANDROID_EMULATOR_HOME = Join-Path $isolated 'emulator'
$env:ANDROID_AVD_HOME = Join-Path $isolated 'avd'
$env:TEMP = Join-Path $isolated 'tmp'
$env:TMP = $env:TEMP
$env:HOME = Join-Path $isolated 'home'
$env:USERPROFILE = $env:HOME
$env:APPDATA = Join-Path $isolated 'appdata'
$env:LOCALAPPDATA = Join-Path $isolated 'localappdata'
$env:XDG_CACHE_HOME = Join-Path $isolated 'cache'
$env:XDG_CONFIG_HOME = Join-Path $isolated 'config'
@($env:GRADLE_USER_HOME, $env:KOTLIN_USER_HOME, $env:ANDROID_USER_HOME,
  $env:HOME, $env:ANDROID_EMULATOR_HOME, $env:ANDROID_AVD_HOME,
  $env:TEMP, $env:APPDATA, $env:LOCALAPPDATA, $env:XDG_CACHE_HOME,
  $env:XDG_CONFIG_HOME) | ForEach-Object { New-Item -ItemType Directory -Force -Path $_ | Out-Null }
$javaHomeArg = $env:HOME.Replace('\', '/')
$javaTmpArg = $env:TEMP.Replace('\', '/')
$env:JAVA_TOOL_OPTIONS = "-Duser.home=$javaHomeArg -Djava.io.tmpdir=$javaTmpArg"
if ($env:HTTPS_PROXY) {
    $proxyUri = [Uri]$env:HTTPS_PROXY
    if ($proxyUri.Scheme -ne 'http' -or $proxyUri.UserInfo -or $proxyUri.IsDefaultPort -or $proxyUri.Host -notmatch '^[A-Za-z0-9.:-]+$') {
        throw 'HTTPS_PROXY must be an unauthenticated HTTP proxy with an explicit port.'
    }
    $env:JAVA_TOOL_OPTIONS += " -Dhttp.proxyHost=$($proxyUri.Host) -Dhttp.proxyPort=$($proxyUri.Port) -Dhttps.proxyHost=$($proxyUri.Host) -Dhttps.proxyPort=$($proxyUri.Port) -Dhttp.nonProxyHosts=localhost|127.*|[::1]"
}

Push-Location -LiteralPath $project
try {
    & $gradle --no-daemon --no-watch-fs --console=plain '-Pandroid.builder.sdkDownload=false' '-Pkotlin.compiler.execution.strategy=in-process' @Tasks
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
} finally {
    Pop-Location
}
