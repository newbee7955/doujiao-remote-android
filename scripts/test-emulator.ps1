param(
    [Parameter(Mandatory=$true)][ValidatePattern('^emulator-\d+$')][string]$Serial,
    [string]$Sdk = "$env:LOCALAPPDATA/Android/Sdk"
)
$ErrorActionPreference = 'Stop'
$adb = Join-Path $Sdk 'platform-tools/adb.exe'
function Run-Adb {
    & $adb -s $Serial @args
    if ($LASTEXITCODE) { throw "ADB failed on $Serial" }
}
Push-Location (Join-Path $PSScriptRoot '..')
try {
    if ((Run-Adb shell getprop ro.kernel.qemu).Trim() -ne '1') { throw 'Select a running Android emulator.' }
    & .\gradlew.bat --console=plain :app:assembleDebug :app:assembleDebugAndroidTest
    if ($LASTEXITCODE) { throw 'Test build failed' }
    Run-Adb install -r app/build/outputs/apk/debug/app-debug.apk
    Run-Adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
    $result = Run-Adb shell am instrument -w com.doujiao.remote.test/androidx.test.runner.AndroidJUnitRunner
    $result
    if (($result -join "`n") -notmatch 'OK \(\d+ tests?\)') { throw 'Instrumentation tests did not pass.' }
} finally {
    Pop-Location
}
