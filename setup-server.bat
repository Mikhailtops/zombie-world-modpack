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

$WORK_DIR        = $env:ZW_DIR.TrimEnd('\')
Set-Location -LiteralPath $WORK_DIR

$MC_VERSION      = "1.20.1"
$FORGE_VERSION   = "47.4.10"
$PACK_URL        = "https://raw.githubusercontent.com/Mikhailtops/zombie-world-modpack/main/pack.toml"
$BOOTSTRAP_JAR   = "packwiz-installer-bootstrap.jar"
$BOOTSTRAP_URL   = "https://github.com/packwiz/packwiz-installer-bootstrap/releases/download/v0.0.3/packwiz-installer-bootstrap.jar"
$FORGE_INSTALLER = "forge-$MC_VERSION-$FORGE_VERSION-installer.jar"
$FORGE_URL       = "https://maven.minecraftforge.net/net/minecraftforge/forge/$MC_VERSION-$FORGE_VERSION/$FORGE_INSTALLER"
$JAVA_URL        = "https://adoptium.net/temurin/releases/?version=17&os=windows&arch=x64"

$utf8NoBom = New-Object System.Text.UTF8Encoding($false)
$checklist = New-Object System.Collections.Generic.List[string]

function Add-Check([string]$tag, [string]$msg) {
    $color = switch ($tag) {
        "OK"      { "Green" }
        "UPDATED" { "Cyan" }
        "SKIP"    { "DarkGray" }
        default   { "Yellow" }
    }
    Write-Host "[$tag] $msg" -ForegroundColor $color
    $checklist.Add("[$tag] $msg")
}

function Backup-Once([string]$path) {
    $bak = "$path.bak"
    if ((Test-Path -LiteralPath $path) -and -not (Test-Path -LiteralPath $bak)) {
        Copy-Item -LiteralPath $path -Destination $bak -Force
        Add-Check "OK" "Создан резервный бэкап: $(Split-Path -Leaf $bak)"
    }
}

Write-Host "================================================================" -ForegroundColor Cyan
Write-Host "  Zombie World — Идемпотентная настройка сервера (Windows)" -ForegroundColor Cyan
Write-Host "  Minecraft $MC_VERSION / Forge $FORGE_VERSION (кооп на 3 игрока)" -ForegroundColor Cyan
Write-Host "================================================================" -ForegroundColor Cyan
Write-Host "Папка сервера: $WORK_DIR" -ForegroundColor Gray
Write-Host ""

# ------------------------------------------------------------------
# 1. Проверка Java 17 (через ProcessStartInfo, чтобы stderr от java -version не ломал PS 5.1)
# ------------------------------------------------------------------
$javaCmd = Get-Command "java" -ErrorAction SilentlyContinue
if (-not $javaCmd) {
    Write-Host "[ОШИБКА] Java не найдена в PATH!" -ForegroundColor Red
    Write-Host "Установи Eclipse Temurin Java 17 (64-bit):" -ForegroundColor White
    Write-Host "  $JAVA_URL" -ForegroundColor White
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
    Add-Check "WARN" "Найдена Java $javaVer (для Forge 1.20.1 рекомендуется Java 17: $JAVA_URL)"
}

# ------------------------------------------------------------------
# 2. packwiz-installer-bootstrap.jar
# ------------------------------------------------------------------
if (-not (Test-Path -LiteralPath $BOOTSTRAP_JAR)) {
    Write-Host "Скачиваю $BOOTSTRAP_JAR (v0.0.3)..." -ForegroundColor Gray
    Invoke-WebRequest -Uri $BOOTSTRAP_URL -OutFile $BOOTSTRAP_JAR
    Add-Check "UPDATED" "$BOOTSTRAP_JAR скачан (v0.0.3)"
} else {
    Add-Check "SKIP" "$BOOTSTRAP_JAR уже существует"
}

# ------------------------------------------------------------------
# 3. Серверный Forge 1.20.1-47.4.10
# ------------------------------------------------------------------
$forgeLibDir = Join-Path $WORK_DIR "libraries\net\minecraftforge\forge\$MC_VERSION-$FORGE_VERSION"
if (-not (Test-Path -LiteralPath $forgeLibDir)) {
    if (-not (Test-Path -LiteralPath $FORGE_INSTALLER)) {
        Write-Host "Скачиваю $FORGE_INSTALLER..." -ForegroundColor Gray
        Invoke-WebRequest -Uri $FORGE_URL -OutFile $FORGE_INSTALLER
    }
    Write-Host "Устанавливаю серверный Forge (1–3 мин)..." -ForegroundColor Gray
    & java -jar $FORGE_INSTALLER --installServer
    if ($LASTEXITCODE -ne 0) {
        Write-Host "[ОШИБКА] Установка Forge завершилась с кодом $LASTEXITCODE." -ForegroundColor Red
        exit 1
    }
    Add-Check "UPDATED" "Установлен серверный Forge $MC_VERSION-$FORGE_VERSION"
} else {
    Add-Check "SKIP" "Forge $MC_VERSION-$FORGE_VERSION уже установлен"
}

# ------------------------------------------------------------------
# 4. Синхронизация сборки через packwiz (-s server)
# ------------------------------------------------------------------
Write-Host "Синхронизирую серверную сборку с GitHub..." -ForegroundColor Gray
& java -jar $BOOTSTRAP_JAR -g -s server $PACK_URL
if ($LASTEXITCODE -ne 0) {
    Write-Host "[ОШИБКА] Не удалось синхронизировать сборку через packwiz." -ForegroundColor Red
    Write-Host "Проверь интернет и доступность: $PACK_URL" -ForegroundColor White
    exit 1
}
Add-Check "OK" "Сборка синхронизирована (packwiz -s server)"

# ------------------------------------------------------------------
# 5. Память и JVM (user_jvm_args.txt: -Xms8G -Xmx10G + G1GC)
# ------------------------------------------------------------------
$jvmArgsPath = Join-Path $WORK_DIR "user_jvm_args.txt"
$defaultJvmLines = @(
    "-Xms8G"
    "-Xmx10G"
    "-XX:+UseG1GC"
    "-XX:+ParallelRefProcEnabled"
    "-XX:MaxGCPauseMillis=200"
    "-XX:+UnlockExperimentalVMOptions"
    "-XX:+DisableExplicitGC"
    "-XX:+AlwaysPreTouch"
    "-XX:G1NewSizePercent=30"
    "-XX:G1MaxNewSizePercent=40"
    "-XX:G1HeapRegionSize=8M"
    "-XX:G1ReservePercent=20"
    "-XX:G1HeapWastePercent=5"
    "-XX:G1MixedGCCountTarget=4"
    "-XX:InitiatingHeapOccupancyPercent=15"
    "-XX:G1MixedGCLiveThresholdPercent=90"
    "-XX:G1RSetUpdatingPauseTimePercent=5"
    "-XX:SurvivorRatio=32"
    "-XX:+PerfDisableSharedMem"
    "-XX:MaxTenuringThreshold=1"
)

if (-not (Test-Path -LiteralPath $jvmArgsPath)) {
    [System.IO.File]::WriteAllText($jvmArgsPath, ($defaultJvmLines -join "`n") + "`n", $utf8NoBom)
    Add-Check "UPDATED" "user_jvm_args.txt создан (-Xms8G -Xmx10G, G1GC)"
} else {
    $jvmLines = [System.Collections.Generic.List[string]]([System.IO.File]::ReadAllLines($jvmArgsPath, $utf8NoBom))
    $hasXms = $false; $hasXmx = $false; $jvmChanged = $false
    for ($i = 0; $i -lt $jvmLines.Count; $i++) {
        $trim = $jvmLines[$i].Trim()
        if ($trim -match '^-Xms') {
            $hasXms = $true
            if ($trim -ne '-Xms8G') { $jvmLines[$i] = '-Xms8G'; $jvmChanged = $true }
        } elseif ($trim -match '^-Xmx') {
            $hasXmx = $true
            if ($trim -ne '-Xmx10G') { $jvmLines[$i] = '-Xmx10G'; $jvmChanged = $true }
        }
    }
    if (-not $hasXms) { $jvmLines.Insert(0, '-Xms8G'); $jvmChanged = $true }
    if (-not $hasXmx) { $jvmLines.Insert(1, '-Xmx10G'); $jvmChanged = $true }
    if ($jvmChanged) {
        Backup-Once $jvmArgsPath
        [System.IO.File]::WriteAllText($jvmArgsPath, ($jvmLines -join "`n") + "`n", $utf8NoBom)
        Add-Check "UPDATED" "user_jvm_args.txt обновлён (-Xms8G -Xmx10G)"
    } else {
        Add-Check "SKIP" "user_jvm_args.txt уже настроен (-Xms8G -Xmx10G)"
    }
}

# ------------------------------------------------------------------
# 6. EULA (eula.txt)
# ------------------------------------------------------------------
$eulaPath = Join-Path $WORK_DIR "eula.txt"
if (-not (Test-Path -LiteralPath $eulaPath)) {
    [System.IO.File]::WriteAllText($eulaPath, "# Auto-accepted by setup-server.bat`neula=true`n", $utf8NoBom)
    Add-Check "UPDATED" "eula.txt создан (eula=true принято автоматически)"
} else {
    $eulaLines = [System.Collections.Generic.List[string]]([System.IO.File]::ReadAllLines($eulaPath, $utf8NoBom))
    $foundEula = $false; $eulaChanged = $false
    for ($i = 0; $i -lt $eulaLines.Count; $i++) {
        if ($eulaLines[$i] -match '^\s*eula\s*=') {
            $foundEula = $true
            if ($eulaLines[$i].Trim() -ne 'eula=true') {
                $eulaLines[$i] = 'eula=true'
                $eulaChanged = $true
            }
        }
    }
    if (-not $foundEula) { $eulaLines.Add('eula=true'); $eulaChanged = $true }
    if ($eulaChanged) {
        Backup-Once $eulaPath
        [System.IO.File]::WriteAllText($eulaPath, ($eulaLines -join "`n") + "`n", $utf8NoBom)
        Add-Check "UPDATED" "eula.txt обновлён: eula=true (принято автоматически)"
    } else {
        Add-Check "SKIP" "eula.txt уже содержит eula=true"
    }
}

# ------------------------------------------------------------------
# 7. server.properties (online-mode=false, порт, cmd-блоки, дистанции)
# ------------------------------------------------------------------
$propsPath = Join-Path $WORK_DIR "server.properties"
# Always enforce
$enforceKeys = [ordered]@{
    "online-mode"          = "false"
    "server-port"          = "25565"
    "enable-command-block" = "false"
}
# Set only if missing
$defaultOnlyKeys = [ordered]@{
    "view-distance"       = "8"
    "simulation-distance" = "6"
}

if (-not (Test-Path -LiteralPath $propsPath)) {
    $newProps = New-Object System.Collections.Generic.List[string]
    $newProps.Add("# Generated by Zombie World setup-server.bat")
    foreach ($k in $enforceKeys.Keys)     { $newProps.Add("$k=$($enforceKeys[$k])") }
    foreach ($k in $defaultOnlyKeys.Keys) { $newProps.Add("$k=$($defaultOnlyKeys[$k])") }
    [System.IO.File]::WriteAllText($propsPath, ($newProps -join "`n") + "`n", $utf8NoBom)
    Add-Check "UPDATED" "server.properties создан (online-mode=false, server-port=25565, enable-command-block=false, view-distance=8, simulation-distance=6)"
} else {
    $pLines = [System.Collections.Generic.List[string]]([System.IO.File]::ReadAllLines($propsPath, $utf8NoBom))
    $changedKeys = New-Object System.Collections.Generic.List[string]
    $presentKeys = @{}

    for ($i = 0; $i -lt $pLines.Count; $i++) {
        $line = $pLines[$i]
        if ($line -match '^\s*([^#!\s=]+)\s*=(.*)$') {
            $key = $Matches[1]
            $val = $Matches[2]
            $presentKeys[$key] = $true
            if ($enforceKeys.Contains($key)) {
                $want = $enforceKeys[$key]
                if ($val -ne $want) {
                    $pLines[$i] = "$key=$want"
                    $changedKeys.Add("$key=$want")
                }
            }
        }
    }

    foreach ($k in $enforceKeys.Keys) {
        if (-not $presentKeys.ContainsKey($k)) {
            $pLines.Add("$k=$($enforceKeys[$k])")
            $changedKeys.Add("$k=$($enforceKeys[$k])")
        }
    }
    foreach ($k in $defaultOnlyKeys.Keys) {
        if (-not $presentKeys.ContainsKey($k)) {
            $pLines.Add("$k=$($defaultOnlyKeys[$k])")
            $changedKeys.Add("$k=$($defaultOnlyKeys[$k])")
        }
    }

    if ($changedKeys.Count -gt 0) {
        Backup-Once $propsPath
        [System.IO.File]::WriteAllText($propsPath, ($pLines -join "`n") + "`n", $utf8NoBom)
        Add-Check "UPDATED" ("server.properties обновлён: " + ($changedKeys -join ", "))
    } else {
        Add-Check "SKIP" "server.properties уже содержит нужные ключи (level-name/generator-settings не тронуты)"
    }
}

# ------------------------------------------------------------------
# 8. start-server.bat (с защитой от ловушки serverconfig)
# ------------------------------------------------------------------
$startPath = Join-Path $WORK_DIR "start-server.bat"
$serverCfgMarker = "ZW_SERVERCONFIG_SYNC_V1"
$startBatContent = @"
@echo off
chcp 65001 >nul
setlocal
title Zombie World Server
cd /d "%~dp0"

echo [1/3] Синхронизирую сборку с GitHub (packwiz -s server)...
java -jar packwiz-installer-bootstrap.jar -g -s server $PACK_URL
if errorlevel 1 (
    echo [ВНИМАНИЕ] Не удалось обновить сборку. Продолжаю запуск с текущими файлами...
)

:: $serverCfgMarker
echo [2/3] Проверяю defaultconfigs -^> world\serverconfig (только недостающие)...
if exist "world\serverconfig" (
    if exist "defaultconfigs" (
        powershell -NoProfile -ExecutionPolicy Bypass -Command "`$def = (Resolve-Path 'defaultconfigs').Path; `$srv = (Resolve-Path 'world\serverconfig').Path; Get-ChildItem -LiteralPath `$def -Recurse -File | ForEach-Object { `$rel = `$_.FullName.Substring(`$def.Length + 1); `$dst = Join-Path `$srv `$rel; if (-not (Test-Path -LiteralPath `$dst)) { New-Item -ItemType Directory -Path (Split-Path -Parent `$dst) -Force | Out-Null; Copy-Item -LiteralPath `$_.FullName -Destination `$dst; Write-Host ('  [SYNC] ' + `$rel) } }"
    )
)

echo [3/3] Запускаю Forge сервер...
if exist "run.bat" (
    call run.bat nogui
) else (
    echo [ОШИБКА] run.bat не найден! Сначала запусти setup-server.bat.
)
pause
"@

if (-not (Test-Path -LiteralPath $startPath)) {
    [System.IO.File]::WriteAllText($startPath, $startBatContent, $utf8NoBom)
    Add-Check "UPDATED" "start-server.bat создан (с синхронизацией недостающих serverconfig)"
} elseif ((Get-Content -LiteralPath $startPath -Raw) -notmatch $serverCfgMarker) {
    Backup-Once $startPath
    [System.IO.File]::WriteAllText($startPath, $startBatContent, $utf8NoBom)
    Add-Check "UPDATED" "start-server.bat обновлён (добавлена синхронизация недостающих serverconfig)"
} else {
    Add-Check "SKIP" "start-server.bat уже актуален"
}

# ------------------------------------------------------------------
# Итоговый чеклист
# ------------------------------------------------------------------
Write-Host ""
Write-Host "================================================================" -ForegroundColor Cyan
Write-Host "  ИТОГ НАСТРОЙКИ СЕРВЕРА" -ForegroundColor Cyan
Write-Host "================================================================" -ForegroundColor Cyan
foreach ($line in $checklist) {
    Write-Host "  $line"
}
Write-Host ""
Write-Host "  Напоминания перед стартом:" -ForegroundColor White
Write-Host "  1. Не удалены и не тронуты: world/, ops.json, whitelist.json, banned-*.json."
Write-Host "  2. При первом запуске РАЗРЕШИ доступ для Java в Брандмауэре Windows (порт 25565)."
Write-Host "  3. НЕ включай Lost Cities вручную при создании мира!"
Write-Host "  4. Для запуска сервера используй start-server.bat."
Write-Host "================================================================" -ForegroundColor Cyan
