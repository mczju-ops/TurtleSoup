param(
    [string]$ProjectDir = (Split-Path -Parent $PSScriptRoot),
    [string]$ServerDir = 'E:\MCpaper',
    [switch]$NoStart
)

$ErrorActionPreference = 'Stop'
$artifact = 'TurtleSoup-1.0.jar'
$src = Join-Path $ProjectDir "target\$artifact"
$pluginsDir = Join-Path $ServerDir 'plugins'
$dst = Join-Path $pluginsDir $artifact
$backupDir = Join-Path $ServerDir '_jar-backup'
if (-not (Test-Path -LiteralPath $src)) { throw "Build artifact not found: $src" }
if (-not (Test-Path -LiteralPath $pluginsDir)) { throw "Server plugins directory not found: $ServerDir" }

# Paper keeps the loaded jar open on Windows; never hot-swap it.
$listening = Get-NetTCPConnection -State Listen -LocalPort 25565 -ErrorAction SilentlyContinue | Select-Object -First 1
if ($listening) { throw 'Server is running (port 25565 is listening). Stop it gracefully first.' }

$stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
function Backup-PluginJar([string]$path) {
    if (-not (Test-Path -LiteralPath $path)) { return }
    New-Item -ItemType Directory -Force -Path $backupDir | Out-Null
    $base = [System.IO.Path]::GetFileNameWithoutExtension($path)
    $name = "$base-$stamp.jar"
    $i = 1
    while (Test-Path -LiteralPath (Join-Path $backupDir $name)) {
        $name = "$base-$stamp-$i.jar"
        $i++
    }
    Move-Item -LiteralPath $path -Destination (Join-Path $backupDir $name)
    Write-Output "BACKED_UP $name"
}

# Move the currently loaded jar and any stale differently-versioned TurtleSoup jar
# out of plugins/ so Paper cannot see two plugins with the same name.
if (Test-Path -LiteralPath $dst) { Backup-PluginJar $dst }
Get-ChildItem -LiteralPath $pluginsDir -Filter 'TurtleSoup-*.jar' -File | ForEach-Object {
    Backup-PluginJar $_.FullName
}

Copy-Item -LiteralPath $src -Destination $dst -Force
$srcHash = (Get-FileHash -LiteralPath $src -Algorithm SHA256).Hash
$dstHash = (Get-FileHash -LiteralPath $dst -Algorithm SHA256).Hash
if ($srcHash -ne $dstHash) { throw 'Deployment hash mismatch.' }
Write-Output "DEPLOYED $dst ($dstHash)"

if ($NoStart) { return }
$java = Join-Path $ServerDir '_jdk25\bin\java.exe'
if (-not (Test-Path -LiteralPath $java)) { throw "Java 25 not found: $java" }
$out = Join-Path $ServerDir '_dsh_console_turtlesoup_deploy.log'
$err = Join-Path $ServerDir '_dsh_stderr_turtlesoup_deploy.log'
$log = Join-Path $ServerDir 'logs\latest.log'
$since = if (Test-Path -LiteralPath $log) { (Get-Item -LiteralPath $log).LastWriteTimeUtc } else { [datetime]::MinValue }
$proc = Start-Process -FilePath $java -ArgumentList '-Xms2G', '-Xmx4G', '-jar', 'paper-26.2-133.jar', 'nogui' `
    -WorkingDirectory $ServerDir -RedirectStandardOutput $out -RedirectStandardError $err -PassThru
Write-Output "STARTED_PID=$($proc.Id)"
$ready = $false
for ($i = 0; $i -lt 120; $i++) {
    Start-Sleep -Seconds 1
    if ($proc.HasExited) { break }
    if (-not (Test-Path -LiteralPath $log)) { continue }
    if ((Get-Item -LiteralPath $log).LastWriteTimeUtc -le $since) { continue }
    $text = Get-Content -LiteralPath $log -Raw -Encoding UTF8 -ErrorAction SilentlyContinue
    if ($text -match 'Done \(') {
        $ready = $true
        break
    }
}
if (-not $ready) {
    Write-Output 'SERVER_NOT_READY: inspect logs/latest.log and _dsh_console_turtlesoup_deploy.log'
    exit 1
}
$text = Get-Content -LiteralPath $log -Raw -Encoding UTF8
if ($text -notmatch 'ItemCreator') {
    Write-Output 'SERVER_READY_BUT_ITEMCREATOR_LOG_MISSING: inspect logs/latest.log'
}
Write-Output 'SERVER_READY'
