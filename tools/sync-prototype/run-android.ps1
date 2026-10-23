#requires -Version 7.0
param(
    [Parameter(Mandatory = $true)][string]$Serial,
    [Parameter(Mandatory = $true)][string]$JavaHome,
    [string]$AndroidSdk = $env:ANDROID_HOME
)
$ErrorActionPreference = 'Stop'
if ($PSVersionTable.PSVersion.Major -lt 7) { throw 'Run this probe with PowerShell 7 or later (pwsh).' }
$env:ANDROID_SERIAL = $Serial
$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
$evidence = Join-Path $repoRoot 'temp/sync-prototype'
$compiled = Join-Path $evidence 'android-classes'
$adb = Join-Path $AndroidSdk 'platform-tools/adb.exe'
function Invoke-OwnedAdb {
    $claim = & python (Join-Path $repoRoot 'tools/android_device_claim.py') check --serial $Serial | ConvertFrom-Json
    if ($LASTEXITCODE -ne 0) { throw 'Device ownership check failed; leaving the emulator alone.' }
    & $adb -t $claim.transport @args
}
$claim = & python (Join-Path $repoRoot 'tools/android_device_claim.py') check --serial $Serial | ConvertFrom-Json
if ($LASTEXITCODE -ne 0) { throw 'Claim the device using NOTIFLY_DEVICE_SESSION before running this probe.' }
$androidJar = Join-Path $AndroidSdk 'platforms/android-37.1/android.jar'
$javaVersion = & (Join-Path $JavaHome 'bin/java.exe') -version 2>&1 | Out-String
if ($javaVersion -notmatch 'version "17\.') { throw 'Use the project-required JDK 17.' }
if (!(Test-Path (Join-Path $evidence 'vectors.json'))) { throw 'Run npm test first.' }
New-Item -ItemType Directory -Force -Path $compiled | Out-Null
'{"outcome":"incomplete"}' | Set-Content -Encoding utf8 (Join-Path $evidence 'android-summary.json')
& (Join-Path $JavaHome 'bin/javac.exe') --release 17 -cp $androidJar -d $compiled (Join-Path $PSScriptRoot 'AndroidCryptoProbe.java')
if ($LASTEXITCODE -ne 0) { throw 'javac failed' }
$previousJavaHome = $env:JAVA_HOME
try {
    $env:JAVA_HOME = $JavaHome
    & (Join-Path $AndroidSdk 'build-tools/37.0.0/d8.bat') --lib $androidJar --min-api 26 --output (Join-Path $evidence 'android-probe.jar') (Join-Path $compiled 'AndroidCryptoProbe.class')
    if ($LASTEXITCODE -ne 0) { throw 'd8 failed' }
} finally { $env:JAVA_HOME = $previousJavaHome }
$sessionSuffix = [Guid]::NewGuid().ToString('N')
$remoteJar = "/data/local/tmp/notifly-sync-prototype-$sessionSuffix.jar"
$remoteVector = "/data/local/tmp/notifly-sync-prototype-$sessionSuffix.json"
try {
    Invoke-OwnedAdb push (Join-Path $evidence 'android-probe.jar') $remoteJar
    if ($LASTEXITCODE -ne 0) { throw 'probe push failed' }
    Invoke-OwnedAdb push (Join-Path $evidence 'vectors.json') $remoteVector
    if ($LASTEXITCODE -ne 0) { throw 'vector push failed' }
    $output = Invoke-OwnedAdb shell "CLASSPATH=$remoteJar app_process / AndroidCryptoProbe $remoteVector"
    if ($LASTEXITCODE -ne 0) { throw 'Android crypto probe failed' }
    $output | Set-Content -Encoding utf8 (Join-Path $evidence 'android-result.json')
    & node (Join-Path $PSScriptRoot 'verify-android.mjs')
    if ($LASTEXITCODE -ne 0) { throw 'Android reverse verification failed' }
} finally {
    Invoke-OwnedAdb shell rm -f $remoteJar $remoteVector
    if ($LASTEXITCODE -ne 0) { Write-Warning "Could not remove the two synthetic probe files: $remoteJar $remoteVector" }
}
