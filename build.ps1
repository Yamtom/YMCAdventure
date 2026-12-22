param(
    [switch]$Deploy,
    [switch]$SkipTests,
    [string]$Mirror = 'M:\minecraft-server-a00fe9d0'
)
$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot

# Пошук JDK 25
$jdkCandidates = @(
    (Join-Path $PSScriptRoot '.tools\jdk25.0.5_1'),
    (Join-Path $Mirror '.tools\jdk-25')
)
$jdkHome = $null
foreach ($cand in $jdkCandidates) {
    if (Test-Path (Join-Path $cand 'bin\javac.exe')) {
        $jdkHome = $cand
        break
    }
}
if (-not $jdkHome -and $env:JAVA_HOME -and (Test-Path (Join-Path $env:JAVA_HOME 'bin\javac.exe'))) {
    $jdkHome = $env:JAVA_HOME
}
if (-not $jdkHome) {
    $javacCmd = Get-Command javac.exe -ErrorAction SilentlyContinue
    if ($javacCmd) {
        $jdkHome = Split-Path (Split-Path $javacCmd.Source -Parent) -Parent
    }
}
if (-not $jdkHome) {
    throw 'JDK 25 не знайдено (.tools\jdk25.0.5_1, $Mirror\.tools\jdk-25, JAVA_HOME або PATH).'
}
$env:JAVA_HOME = $jdkHome
$env:Path = "$jdkHome\bin;$env:Path"

# Пошук Gradle
$gradleCandidates = @(
    (Join-Path $PSScriptRoot '.tools\gradle-9.9.4\bin\gradle.bat'),
    (Join-Path $Mirror '.tools\gradle-9.9.4\bin\gradle.bat')
)
$gradleExe = $null
foreach ($cand in $gradleCandidates) {
    if (Test-Path $cand) {
        $gradleExe = $cand
        break
    }
}
if (-not $gradleExe) {
    $gCmd = Get-Command gradle -ErrorAction SilentlyContinue
    if ($gCmd) { $gradleExe = $gCmd.Source }
}
if (-not $gradleExe) {
    throw 'Gradle не знайдено (.tools\gradle-9.9.4\bin\gradle.bat або PATH).'
}

$tasks = if ($SkipTests) { @('clean', 'jar', '--no-daemon') } else { @('clean', 'test', 'jar', '--no-daemon') }
Write-Host "JDK: $jdkHome"
Write-Host "Gradle: $gradleExe $($tasks -join ' ')"
& $gradleExe @tasks
if ($LASTEXITCODE) { throw "Gradle build failed (exit $LASTEXITCODE)" }

$builtJar = Join-Path $PSScriptRoot 'build\libs\YMCAdventure.jar'
if (-not (Test-Path $builtJar)) { throw "Не знайдено зібраний JAR: $builtJar" }

$localJar = Join-Path $PSScriptRoot 'build\YMCAdventure.jar'
Copy-Item -LiteralPath $builtJar -Destination $localJar -Force

$target = Join-Path $Mirror 'server\plugins\YMCAdventure.jar'
Copy-Item -LiteralPath $localJar -Destination $target -Force
$srcHash = (Get-FileHash -LiteralPath $localJar).Hash
$dstHash = (Get-FileHash -LiteralPath $target).Hash
if ($srcHash -ne $dstHash) { throw 'SHA-256 copy verification failed' }
Write-Host "Installed $target (SHA-256: $dstHash)"

if ($Deploy) {
    $env:PYTHONUTF8 = '1'
    $python = Join-Path $Mirror '.venv\Scripts\python.exe'
    & $python "$Mirror\tools\sync.py" push plugins/YMCAdventure.jar
    if ($LASTEXITCODE) { throw 'Upload failed' }

    $verifyScript = Join-Path $env:TEMP 'verify_ymcadventure_jar.py'
    $pyCode = @'
import sys, pathlib
sys.path.insert(0, sys.argv[1])
import sync
with sync.SFTPSession(sync.load_config()) as client:
    with client.open(sys.argv[2], mode='rb') as remote:
        remote_bytes = remote.read()
local_bytes = pathlib.Path(sys.argv[3]).read_bytes()
sys.exit(0 if remote_bytes == local_bytes else 1)
'@
    Set-Content -LiteralPath $verifyScript -Value $pyCode -Encoding UTF8
    try {
        & $python $verifyScript "$Mirror\tools" 'plugins/YMCAdventure.jar' $target
        if ($LASTEXITCODE) { throw 'Remote JAR byte verification failed' }
    } finally {
        Remove-Item -LiteralPath $verifyScript -Force -ErrorAction SilentlyContinue
    }
    Write-Host 'Remote JAR verified'
}
