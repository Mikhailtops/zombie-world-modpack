@echo off
chcp 65001 >nul
setlocal
set "ZW_SELF=%~f0"
set "ZW_DIR=%~dp0"
powershell -NoProfile -ExecutionPolicy Bypass -Command "$c = [IO.File]::ReadAllText($env:ZW_SELF, [Text.Encoding]::UTF8); $m = '::PS_PAYLOAD' + '_BEGIN::'; $i = $c.IndexOf($m); if ($i -lt 0) { Write-Host '[ОШИБКА] Не найден блок скрипта.'; exit 1 }; Invoke-Expression $c.Substring($i + $m.Length)"
set "ZW_RC=%ERRORLEVEL%"
echo.
pause
exit /b %ZW_RC%
::PS_PAYLOAD_BEGIN::

$ErrorActionPreference = "Stop"
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12

$WORK_DIR       = $env:ZW_DIR.TrimEnd('\')
Set-Location -LiteralPath $WORK_DIR

$DEFAULT_MC     = "1.20.1"
$DEFAULT_FORGE  = "47.4.10"
$PACK_URL       = "https://raw.githubusercontent.com/Mikhailtops/zombie-world-modpack/main/pack.toml"
$BOOTSTRAP_JAR  = "packwiz-installer-bootstrap.jar"
$BOOTSTRAP_URL  = "https://github.com/packwiz/packwiz-installer-bootstrap/releases/download/v0.0.3/packwiz-installer-bootstrap.jar"
$JAVA_URL       = "https://adoptium.net/temurin/releases/?version=17&os=windows&arch=x64"

$summary = New-Object System.Collections.Generic.List[string]

function Add-Check([string]$tag, [string]$msg) {
    $color = switch ($tag) {
        "OK"      { "Green" }
        "UPDATED" { "Cyan" }
        "SKIP"    { "DarkGray" }
        default   { "Yellow" }
    }
    Write-Host "[$tag] $msg" -ForegroundColor $color
    $summary.Add("[$tag] $msg")
}

Write-Host "================================================================" -ForegroundColor Cyan
Write-Host "  Zombie World — Обновление сервера (Forge + packwiz)" -ForegroundColor Cyan
Write-Host "  Мир, server.properties, ops.json и память JVM НЕ трогаются." -ForegroundColor Gray
Write-Host "================================================================" -ForegroundColor Cyan
Write-Host "Папка: $WORK_DIR" -ForegroundColor Gray
Write-Host ""

# ------------------------------------------------------------------
# 1. Проверка, что скрипт лежит именно в папке сервера
# ------------------------------------------------------------------
$hasServerMarkers = (Test-Path -LiteralPath "run.bat") -or (Test-Path -LiteralPath "start-server.bat") -or (Test-Path -LiteralPath "world") -or (Test-Path -LiteralPath "mods")
if (-not $hasServerMarkers) {
    Write-Host "[ОШИБКА] Похоже, это не папка сервера (не найдены run.bat / start-server.bat / world / mods)." -ForegroundColor Red
    Write-Host "Положи update-server.bat в папку сервера рядом с start-server.bat и запусти снова." -ForegroundColor White
    exit 1
}

# Предупреждение, если сервер сейчас запущен (удобно по блокировке world\session.lock)
$lockPath = Join-Path $WORK_DIR "world\session.lock"
if (Test-Path -LiteralPath $lockPath) {
    try {
        $fs = [System.IO.File]::Open($lockPath, [System.IO.FileMode]::Open, [System.IO.FileAccess]::ReadWrite, [System.IO.FileShare]::None)
        $fs.Close()
    } catch {
        Write-Host "[ОШИБКА] Сервер, похоже, сейчас запущен (world\session.lock занят)." -ForegroundColor Red
        Write-Host "Сначала полностью останови сервер командой stop, потом запусти update-server.bat." -ForegroundColor White
        exit 1
    }
}

# ------------------------------------------------------------------
# 2. Проверка Java 17
# ------------------------------------------------------------------
$javaCmd = Get-Command "java" -ErrorAction SilentlyContinue
if (-not $javaCmd) {
    Write-Host "[ОШИБКА] Java не найдена в PATH!" -ForegroundColor Red
    Write-Host "Установи Java 17 (64-bit): $JAVA_URL" -ForegroundColor White
    exit 1
}

try {
    $psi = New-Object System.Diagnostics.ProcessStartInfo
    $psi.FileName = $javaCmd.Source
    $psi.Arguments = "-version"
    $psi.RedirectStandardError = $true
    $psi.RedirectStandardOutput = $true
    $psi.UseShellExecute = $false
    $psi.CreateNoWindow = $true
    $proc = [System.Diagnostics.Process]::Start($psi)
    $javaVerOut = $proc.StandardError.ReadToEnd() + "`n" + $proc.StandardOutput.ReadToEnd()
    $proc.WaitForExit(5000) | Out-Null
} catch {
    $javaVerOut = ""
}
if ($javaVerOut -match 'version\s+"([^"]+)"') {
    $javaVer = $Matches[1]
} else {
    $javaVer = "неизвестна"
}
if ($javaVer -match '^17(\.|$)') {
    Add-Check "OK" "Java 17 найдена ($javaVer)"
} else {
    Add-Check "WARN" "Найдена Java $javaVer (для Minecraft 1.20.1 рекомендуется Java 17)"
}

# ------------------------------------------------------------------
# 3. Узнаём нужную версию Forge из pack.toml на GitHub (fallback: 47.4.10)
# ------------------------------------------------------------------
$MC_VERSION    = $DEFAULT_MC
$FORGE_VERSION = $DEFAULT_FORGE
try {
    $cacheBust = "?t=" + [DateTimeOffset]::UtcNow.ToUnixTimeSeconds()
    $packToml = Invoke-RestMethod -Uri ($PACK_URL + $cacheBust) -TimeoutSec 15 -ErrorAction Stop
    if ($packToml -match '(?m)^\s*minecraft\s*=\s*"([^"]+)"') {
        $MC_VERSION = $Matches[1]
    }
    if ($packToml -match '(?m)^\s*forge\s*=\s*"([^"]+)"') {
        $FORGE_VERSION = $Matches[1]
    }
    Add-Check "OK" "Актуальная версия из pack.toml: Minecraft $MC_VERSION / Forge $FORGE_VERSION"
} catch {
    Add-Check "WARN" "Не удалось прочитать pack.toml онлайн, использую $MC_VERSION / Forge $FORGE_VERSION"
}

# ------------------------------------------------------------------
# 4. Установка / обновление серверного Forge (если нужно)
# ------------------------------------------------------------------
$FORGE_INSTALLER = "forge-$MC_VERSION-$FORGE_VERSION-installer.jar"
$FORGE_URL       = "https://maven.minecraftforge.net/net/minecraftforge/forge/$MC_VERSION-$FORGE_VERSION/$FORGE_INSTALLER"
$forgeLibDir     = Join-Path $WORK_DIR "libraries\net\minecraftforge\forge\$MC_VERSION-$FORGE_VERSION"
$runBatPath      = Join-Path $WORK_DIR "run.bat"
$jvmArgsPath     = Join-Path $WORK_DIR "user_jvm_args.txt"

$runBatOk = $false
if (Test-Path -LiteralPath $runBatPath) {
    $runBatText = [System.IO.File]::ReadAllText($runBatPath, [System.Text.Encoding]::UTF8)
    if ($runBatText -match [regex]::Escape("$MC_VERSION-$FORGE_VERSION")) {
        $runBatOk = $true
    }
}

if (-not (Test-Path -LiteralPath $forgeLibDir) -or -not $runBatOk) {
    # Страховка user_jvm_args.txt и бэкап run.bat
    $savedJvmBytes = $null
    if (Test-Path -LiteralPath $jvmArgsPath) {
        $savedJvmBytes = [System.IO.File]::ReadAllBytes($jvmArgsPath)
        if (-not (Test-Path -LiteralPath "$jvmArgsPath.bak")) {
            Copy-Item -LiteralPath $jvmArgsPath -Destination "$jvmArgsPath.bak" -Force
        }
    }
    if ((Test-Path -LiteralPath $runBatPath) -and -not (Test-Path -LiteralPath "$runBatPath.bak")) {
        Copy-Item -LiteralPath $runBatPath -Destination "$runBatPath.bak" -Force
    }

    if (-not (Test-Path -LiteralPath $FORGE_INSTALLER)) {
        Write-Host "Скачиваю $FORGE_INSTALLER..." -ForegroundColor Gray
        Invoke-WebRequest -Uri $FORGE_URL -OutFile $FORGE_INSTALLER
    }
    Write-Host "Устанавливаю серверный Forge $MC_VERSION-$FORGE_VERSION (1–2 мин, мир не затрагивается)..." -ForegroundColor Gray
    & java -jar $FORGE_INSTALLER --installServer
    if ($LASTEXITCODE -ne 0) {
        Write-Host "[ОШИБКА] Установка Forge завершилась с кодом $LASTEXITCODE." -ForegroundColor Red
        exit 1
    }

    # На случай если инсталлятор перезаписал user_jvm_args.txt
    if ($null -ne $savedJvmBytes) {
        $currentJvmBytes = if (Test-Path -LiteralPath $jvmArgsPath) { [System.IO.File]::ReadAllBytes($jvmArgsPath) } else { $null }
        $same = ($null -ne $currentJvmBytes) -and ($savedJvmBytes.Length -eq $currentJvmBytes.Length)
        if ($same) {
            for ($k = 0; $k -lt $savedJvmBytes.Length; $k++) {
                if ($savedJvmBytes[$k] -ne $currentJvmBytes[$k]) { $same = $false; break }
            }
        }
        if (-not $same) {
            [System.IO.File]::WriteAllBytes($jvmArgsPath, $savedJvmBytes)
            Add-Check "OK" "Восстановлен твой прежний user_jvm_args.txt"
        }
    }

    # Убираем временный инсталлятор и его лог
    Remove-Item -LiteralPath $FORGE_INSTALLER -Force -ErrorAction SilentlyContinue
    Remove-Item -LiteralPath "$FORGE_INSTALLER.log" -Force -ErrorAction SilentlyContinue

    Add-Check "UPDATED" "Серверный Forge обновлён до $MC_VERSION-$FORGE_VERSION"
} else {
    Add-Check "SKIP" "Forge $MC_VERSION-$FORGE_VERSION уже установлен и прописан в run.bat"
}

# ------------------------------------------------------------------
# 5. Обновление модов и конфигов через packwiz (-s server)
# ------------------------------------------------------------------
if (-not (Test-Path -LiteralPath $BOOTSTRAP_JAR)) {
    Write-Host "Скачиваю $BOOTSTRAP_JAR (v0.0.3)..." -ForegroundColor Gray
    Invoke-WebRequest -Uri $BOOTSTRAP_URL -OutFile $BOOTSTRAP_JAR
    Add-Check "UPDATED" "$BOOTSTRAP_JAR скачан"
}

Write-Host "Синхронизирую моды и конфиги с GitHub (packwiz -s server)..." -ForegroundColor Gray
& java -jar $BOOTSTRAP_JAR -g -s server $PACK_URL
if ($LASTEXITCODE -ne 0) {
    Write-Host "[ОШИБКА] Не удалось синхронизировать сборку через packwiz." -ForegroundColor Red
    Write-Host "Проверь интернет и доступность: $PACK_URL" -ForegroundColor White
    exit 1
}
Add-Check "OK" "Моды и конфиги синхронизированы через packwiz"

# ------------------------------------------------------------------
# 6. Итог
# ------------------------------------------------------------------
Write-Host ""
Write-Host "================================================================" -ForegroundColor Green
Write-Host "  ГОТОВО!" -ForegroundColor Green
Write-Host "================================================================" -ForegroundColor Green
foreach ($line in $summary) {
    Write-Host "  $line"
}
Write-Host ""
Write-Host "Теперь запускай сервер как обычно через start-server.bat." -ForegroundColor Cyan
Write-Host "(Если при запуске Windows покажет SmartScreen — Подробнее -> Выполнить в любом случае.)" -ForegroundColor DarkGray
