param(
    [string]$Device = ''
)
$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot

if (-not $env:JAVA_HOME -or -not (Test-Path "$env:JAVA_HOME\bin\java.exe")) {
    $jbr = Get-ChildItem 'C:\Program Files\Android' -Directory -ErrorAction SilentlyContinue |
        ForEach-Object { Join-Path $_.FullName 'jbr' } | Where-Object { Test-Path "$_\bin\java.exe" } | Select-Object -First 1
    if ($jbr) { $env:JAVA_HOME = $jbr }
}

.\gradlew.bat testDebugUnitTest assembleRelease --console=plain
if ($LASTEXITCODE -ne 0) { throw 'Gradle build or tests failed' }

$adb = Join-Path $PSScriptRoot '..\platform-tools\adb.exe'
if (-not (Test-Path $adb)) { $adb = 'adb' }

$adbArgs = @()
if ($Device) { $adbArgs += @('-s', $Device) }

$apk = Join-Path $PSScriptRoot 'app\build\outputs\apk\release\app-release.apk'
& $adb @adbArgs install -r $apk
if ($LASTEXITCODE -ne 0) { throw 'ADB install failed' }

& $adb @adbArgs shell pm grant com.gathin.wledaudiosync android.permission.RECORD_AUDIO
& $adb @adbArgs shell am start -W -n com.gathin.wledaudiosync/.MainActivity
