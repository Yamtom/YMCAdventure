param([switch]$Deploy, [string]$Mirror = 'M:\minecraft-server-a00fe9d0')
$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot
New-Item -ItemType Directory -Force .tools,build | Out-Null
$bin = '.tools\jdk25.0.5_1\bin'
if (!(Test-Path "$bin\javac.exe")) {
    if ($env:JAVA_HOME) { $bin = "$env:JAVA_HOME\bin" }
    else { $bin = Split-Path (Get-Command javac.exe).Source }
}
if (!(Test-Path .tools/api.jar)) {
    Invoke-WebRequest -UseBasicParsing 'https://hub.spigotmc.org/nexus/content/repositories/snapshots/org/spigotmc/spigot-api/1.21.4-R0.1-SNAPSHOT/spigot-api-1.21.4-R0.1-20250325.160956-56-shaded.jar' -OutFile .tools/api.jar
}
if ((Get-FileHash .tools/api.jar).Hash -ne '482755DE06BAFE125373ACBC62DF671CB7D980FBC4EF0DCDDCC4F2436DCC082E') { throw 'Invalid API checksum' }
$classes = New-Item -ItemType Directory "build\$([guid]::NewGuid())"
try {
    $sources = (Get-ChildItem src/main/java -Recurse -Filter *.java).FullName
    & "$bin\javac.exe" --release 21 -encoding UTF-8 -proc:none -cp .tools/api.jar -d $classes.FullName $sources
    if ($LASTEXITCODE) { throw 'Compilation failed' }
    & "$bin\jar.exe" --create --date=2025-01-01T00:00:00Z --file build/YMCAdventure.jar -C $classes.FullName . -C src/main/resources .
    if ($LASTEXITCODE) { throw 'Packaging failed' }
} finally {
    Remove-Item -LiteralPath $classes.FullName -Recurse -Force
}
$target = Join-Path $Mirror 'server\plugins\YMCAdventure.jar'
Copy-Item build/YMCAdventure.jar $target
if ((Get-FileHash $target).Hash -ne (Get-FileHash build/YMCAdventure.jar).Hash) { throw 'Copy failed' }
Write-Host "Installed $target"
if ($Deploy) {
    $env:PYTHONUTF8 = '1'
    $python = Join-Path $Mirror '.venv\Scripts\python.exe'
    & $python "$Mirror\tools\sync.py" push plugins/YMCAdventure.jar
    if ($LASTEXITCODE) { throw 'Upload failed' }
    Push-Location "$Mirror\tools"
    try {
        & $python -c 'import sync,sys,pathlib
with sync.SFTPSession(sync.load_config()) as client:
    with client.open(sys.argv[1], mode=''rb'') as remote:
        sys.exit(int(remote.read() != pathlib.Path(sys.argv[2]).read_bytes()))' plugins/YMCAdventure.jar $target
    } finally { Pop-Location }
    if ($LASTEXITCODE) { throw 'Remote verification failed' }
    Write-Host 'Remote JAR verified'
}


