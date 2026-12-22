param(
    [string]$ProjectDir = (Split-Path -Parent $PSScriptRoot),
    [string]$ServerDir = 'E:\MCpaper',
    [switch]$NoStart
)

$ErrorActionPreference = 'Stop'
$src = Join-Path $ProjectDir 'target\TurtleSoup-0.1.0-SNAPSHOT.jar'
$dst = Join-Path $ServerDir 'plugins\TurtleSoup-0.1.0-SNAPSHOT.jar'
$backupDir = Join-Path $ServerDir '_jar-backup'
if (-not (Test-Path -LiteralPath $src)) { throw "找不到构建产物: $src" }
if (-not (Test-Path -LiteralPath (Join-Path $ServerDir 'plugins'))) { throw "找不到主服 plugins 目录: $ServerDir" }

# Paper loads the jar once and keeps the file open on Windows; never hot-swap it.
$listening = Get-NetTCPConnection -State Listen -LocalPort 25565 -ErrorAction SilentlyContinue | Select-Object -First 1
if ($listening) { throw '主服正在运行（25565 正在监听）：请先优雅停服并退出进程，再运行本脚本部署。' }

if (Test-Path -LiteralPath $dst) {
    New-Item -ItemType Directory -Force -Path $backupDir | Out-Null
    $stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
    Copy-Item -LiteralPath $dst -Destination (Join-Path $backupDir "TurtleSoup-0.1.0-SNAPSHOT-$stamp.jar")
}
Copy-Item -LiteralPath $src -Destination $dst -Force
$srcHash = (Get-FileHash -LiteralPath $src -Algorithm SHA256).Hash
$dstHash = (Get-FileHash -LiteralPath $dst -Algorithm SHA256).Hash
if ($srcHash -ne $dstHash) { throw '部署后哈希不一致。' }
Write-Output "DEPLOYED $dst ($dstHash)"

if ($NoStart) { return }
$java = Join-Path $ServerDir '_jdk25\bin\java.exe'
if (-not (Test-Path -LiteralPath $java)) { throw "找不到 Java 25: $java" }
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
if ($text -notmatch '已生成 \d+/\d+ 个 ItemCreator 菜单图标模板') {
    Write-Output 'SERVER_READY_BUT_ICON_TEMPLATE_LOG_MISSING: inspect logs/latest.log'
}
Write-Output 'SERVER_READY'
