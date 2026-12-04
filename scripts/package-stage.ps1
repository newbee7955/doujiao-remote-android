param(
    [Parameter(Mandatory=$true)][ValidateRange(1,6)][int]$Stage
)
$ErrorActionPreference = 'Stop'
Push-Location (Join-Path $PSScriptRoot '..')
try {
    $version = "0.$($Stage + 1).0"
    if (!(Select-String -Path 'app/build.gradle.kts' -SimpleMatch ('versionName = "' + $version + '"'))) {
        throw "Check out the stage $Stage commit before packaging version $version."
    }
    & .\gradlew.bat --console=plain '-PrelayTest=false' :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
    if ($LASTEXITCODE) { throw 'Verification failed' }
    $source = 'app/build/outputs/apk/debug/app-debug.apk'
    $metadata = Get-Content 'app/build/outputs/apk/debug/output-metadata.json' -Raw | ConvertFrom-Json
    if ($metadata.applicationId -ne 'com.doujiao.remote' -or $metadata.elements[0].versionName -ne $version) {
        throw 'Wrong variant or version'
    }
    New-Item -ItemType Directory -Force delivery | Out-Null
    $name = "DoujiaoRemote-stage$Stage-v$version-debug.apk"
    $target = Join-Path 'delivery' $name
    Copy-Item -LiteralPath $source -Destination $target
    $hash = (Get-FileHash -LiteralPath $target -Algorithm SHA256).Hash
    "$hash  $name" | Set-Content -Encoding ascii "$target.sha256"
    Get-Item -LiteralPath $target | Select-Object FullName,Length
    $hash
} finally {
    Pop-Location
}
