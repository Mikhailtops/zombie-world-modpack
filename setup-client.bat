@echo off
chcp 65001 >nul
setlocal
set "ZW_SELF=%~f0"
powershell -NoProfile -ExecutionPolicy Bypass -Command "$c = [IO.File]::ReadAllText($env:ZW_SELF, [Text.Encoding]::UTF8); $m = '::PS_PAYLOAD' + '_BEGIN::'; $i = $c.IndexOf($m); if ($i -lt 0) { Write-Host '[ОШИБКА] Не найден блок скрипта.'; exit 1 }; Invoke-Expression $c.Substring($i + $m.Length)"
set "ZW_RC=%ERRORLEVEL%"
echo.
pause
exit /b %ZW_RC%
::PS_PAYLOAD_BEGIN::

$ErrorActionPreference = "Stop"
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12

$MC_VERSION      = "1.20.1"
$FORGE_VERSION   = "47.4.10"
$INSTANCE_NAME   = "Zombie World"
$PACK_URL        = "https://raw.githubusercontent.com/Mikhailtops/zombie-world-modpack/main/pack.toml"
$PRE_LAUNCH_CMD  = "`"`$INST_JAVA`" -jar packwiz-installer-bootstrap.jar $PACK_URL"
$BOOTSTRAP_URL   = "https://github.com/packwiz/packwiz-installer-bootstrap/releases/download/v0.0.3/packwiz-installer-bootstrap.jar"
$JAVA_URL        = "https://adoptium.net/temurin/releases/?version=17&os=windows&arch=x64"
$FREESM_RELEASES = "https://github.com/FreesmTeam/FreesmLauncher/releases"
$TAILSCALE_URL   = "https://tailscale.com/download"

$summary = New-Object System.Collections.Generic.List[string]

Write-Host "================================================================" -ForegroundColor Cyan
Write-Host "  Zombie World — Автоматическая настройка клиента (Windows)" -ForegroundColor Cyan
Write-Host "  Minecraft $MC_VERSION / Forge $FORGE_VERSION" -ForegroundColor Cyan
Write-Host "================================================================" -ForegroundColor Cyan
Write-Host ""

# ------------------------------------------------------------------
# Helpers
# ------------------------------------------------------------------
function Test-Java17([string]$javaExe) {
    if (-not $javaExe -or -not (Test-Path -LiteralPath $javaExe)) { return $false }
    try {
        $psi = New-Object System.Diagnostics.ProcessStartInfo
        $psi.FileName = $javaExe
        $psi.Arguments = "-version"
        $psi.RedirectStandardError = $true
        $psi.RedirectStandardOutput = $true
        $psi.UseShellExecute = $false
        $psi.CreateNoWindow = $true
        $proc = [System.Diagnostics.Process]::Start($psi)
        $out = $proc.StandardError.ReadToEnd() + "`n" + $proc.StandardOutput.ReadToEnd()
        $proc.WaitForExit(5000) | Out-Null
        return ($out -match 'version\s+"17(\.|")')
    } catch {
        return $false
    }
}

function Find-LauncherInfo([string]$name) {
    $dataDirs = New-Object System.Collections.Generic.List[string]
    $exePaths = New-Object System.Collections.Generic.List[string]
    $appDirs  = New-Object System.Collections.Generic.List[string]

    foreach ($p in @(
        (Join-Path $env:APPDATA $name),
        (Join-Path $env:LOCALAPPDATA $name)
    )) {
        if ($p -and (Test-Path -LiteralPath $p)) {
            if (-not $dataDirs.Contains($p)) { $dataDirs.Add($p) }
        }
    }

    $exeBases = @(
        (Join-Path $env:LOCALAPPDATA "Programs"),
        $env:LOCALAPPDATA,
        $env:ProgramFiles,
        ${env:ProgramFiles(x86)}
    ) | Where-Object { $_ -and (Test-Path -LiteralPath $_) }

    $exeName = "$name.exe"
    foreach ($base in $exeBases) {
        $folder = Join-Path $base $name
        $exeInFolder = Join-Path $folder $exeName
        if (Test-Path -LiteralPath $exeInFolder) {
            if (-not $exePaths.Contains($exeInFolder)) { $exePaths.Add($exeInFolder) }
            if (-not $appDirs.Contains($folder))       { $appDirs.Add($folder) }
        }
        $exeDirect = Join-Path $base $exeName
        if (Test-Path -LiteralPath $exeDirect) {
            if (-not $exePaths.Contains($exeDirect)) { $exePaths.Add($exeDirect) }
        }
    }

    # Check if there is an uninstall entry or portable instances folder
    $dataWithInstances = $null
    foreach ($dd in $dataDirs) {
        if (Test-Path -LiteralPath (Join-Path $dd "instances")) {
            $dataWithInstances = $dd
            break
        }
    }
    if (-not $dataWithInstances -and $exePaths.Count -gt 0) {
        $exeParent = Split-Path -Parent $exePaths[0]
        if (Test-Path -LiteralPath (Join-Path $exeParent "instances")) {
            $dataWithInstances = $exeParent
        }
    }

    return [PSCustomObject]@{
        Name              = $name
        HasExe            = ($exePaths.Count -gt 0)
        ExePaths          = $exePaths
        AppDirs           = $appDirs
        DataDirs          = $dataDirs
        DataWithInstances = $dataWithInstances
        ExistsAtAll       = ($exePaths.Count -gt 0 -or $dataDirs.Count -gt 0)
    }
}

# ------------------------------------------------------------------
# 1. Проверка Java 17
# ------------------------------------------------------------------
Write-Host "[1/5] Проверка Java 17..." -ForegroundColor Yellow
$foundJava = $null

$javaCmd = Get-Command "java" -ErrorAction SilentlyContinue
if ($javaCmd -and (Test-Java17 $javaCmd.Source)) {
    $foundJava = $javaCmd.Source
}

if (-not $foundJava) {
    $searchRoots = @(
        (Join-Path $env:ProgramFiles "Eclipse Adoptium"),
        (Join-Path $env:ProgramFiles "Java"),
        (Join-Path $env:ProgramFiles "Zulu"),
        (Join-Path $env:LOCALAPPDATA "Programs")
    ) | Where-Object { $_ -and (Test-Path -LiteralPath $_) }

    foreach ($root in $searchRoots) {
        $candidates = Get-ChildItem -LiteralPath $root -Recurse -Filter "java.exe" -ErrorAction SilentlyContinue |
            Where-Object { $_.Directory.Name -eq "bin" }
        foreach ($cand in $candidates) {
            if (Test-Java17 $cand.FullName) {
                $foundJava = $cand.FullName
                break
            }
        }
        if ($foundJava) { break }
    }
}

if ($foundJava) {
    Write-Host "[OK] Java 17 найдена: $foundJava" -ForegroundColor Green
    $summary.Add("[OK] Java 17 уже установлена: $foundJava")
} else {
    Write-Host "[!] Java 17 не найдена. Пробую установить через winget..." -ForegroundColor Yellow
    $winget = Get-Command "winget" -ErrorAction SilentlyContinue
    if (-not $winget) {
        Write-Host "[ОШИБКА] winget недоступен. Установи Eclipse Temurin 17 (Windows x64) вручную:" -ForegroundColor Red
        Write-Host "         $JAVA_URL" -ForegroundColor White
        Write-Host "         После установки запусти setup-client.bat ещё раз." -ForegroundColor White
        $summary.Add("[ОШИБКА] Java 17 не найдена (winget недоступен)")
        exit 1
    }
    & winget install --id EclipseAdoptium.Temurin.17.JRE -e --silent --accept-package-agreements --accept-source-agreements
    if ($LASTEXITCODE -ne 0) {
        Write-Host "[ОШИБКА] Не удалось автоматически установить Java 17." -ForegroundColor Red
        Write-Host "         Скачай вручную: $JAVA_URL" -ForegroundColor White
        $summary.Add("[ОШИБКА] Автоустановка Java 17 не удалась")
        exit 1
    }
    Write-Host "[УСТАНОВЛЕНО] Eclipse Temurin 17 JRE установлен." -ForegroundColor Green
    $summary.Add("[УСТАНОВЛЕНО] Eclipse Temurin 17 JRE (через winget)")
}

# ------------------------------------------------------------------
# 2. Лаунчер: приоритет FreesmLauncher + очистка хвостов других на 'y'
# ------------------------------------------------------------------
Write-Host ""
Write-Host "[2/5] Проверка лаунчера (приоритет: FreesmLauncher)..." -ForegroundColor Yellow

$freesmInfo = Find-LauncherInfo "FreesmLauncher"
$otherNames = @("ElyPrismLauncher", "PrismLauncher", "PineconeMC")
$othersFound = @($otherNames | ForEach-Object { Find-LauncherInfo $_ } | Where-Object { $_.ExistsAtAll })

if ($othersFound.Count -gt 0) {
    Write-Host "[!] Найдены другие лаунчеры / их хвосты после удаления:" -ForegroundColor Yellow
    foreach ($o in $othersFound) {
        $kind = if ($o.HasExe) { "УСТАНОВЛЕН" } else { "ХВОСТЫ (exe не найден)" }
        Write-Host "    - $($o.Name) [$kind]" -ForegroundColor Yellow
        foreach ($d in $o.AppDirs)  { Write-Host "        папка программы: $d" -ForegroundColor Gray }
        foreach ($d in $o.DataDirs) { Write-Host "        папка данных:    $d" -ForegroundColor Gray }
    }
    Write-Host ""
    $cleanAns = Read-Host "Удалить все найденные хвосты и эти лаунчеры (кроме FreesmLauncher)? [y/N]"
    if ($cleanAns -match '^(y|yes|д|да)$') {
        $winget = Get-Command "winget" -ErrorAction SilentlyContinue
        foreach ($o in $othersFound) {
            # 1) Штатный uninstaller, если есть
            foreach ($appDir in $o.AppDirs) {
                $unins = Get-ChildItem -LiteralPath $appDir -Filter "*unins*.exe" -ErrorAction SilentlyContinue | Select-Object -First 1
                if ($unins) {
                    Write-Host "    Запускаю деинсталлятор $($unins.Name) для $($o.Name)..." -ForegroundColor Gray
                    try {
                        Start-Process -FilePath $unins.FullName -ArgumentList "/VERYSILENT","/NORESTART" -Wait
                    } catch {
                        Write-Host "    [!] Ошибка деинсталлятора: $($_.Exception.Message)" -ForegroundColor Yellow
                    }
                }
            }
            # 2) Остановить процессы, если запущены
            Get-Process -Name $o.Name -ErrorAction SilentlyContinue | Stop-Process -Force -ErrorAction SilentlyContinue
            # 3) Удалить оставшиеся папки программ и данных
            foreach ($p in @($o.AppDirs) + @($o.DataDirs)) {
                if (Test-Path -LiteralPath $p) {
                    try {
                        Remove-Item -LiteralPath $p -Recurse -Force
                        Write-Host "    [УДАЛЕНО] $p" -ForegroundColor Green
                    } catch {
                        Write-Host "    [!] Не удалось удалить $p : $($_.Exception.Message)" -ForegroundColor Red
                    }
                }
            }
            $summary.Add("[УДАЛЕНО] $($o.Name) (лаунчер / хвосты)")
        }
        $othersFound = @()
    } else {
        Write-Host "[ПРОПУЩЕНО] Другие лаунчеры/хвосты не тронуты." -ForegroundColor DarkGray
    }
}

$foundLauncherName = $null
$foundLauncherData = $null

# Приоритет №1: реально установленный FreesmLauncher (есть exe)
if ($freesmInfo.HasExe) {
    $foundLauncherName = "FreesmLauncher"
    $foundLauncherData = if ($freesmInfo.DataWithInstances) { $freesmInfo.DataWithInstances } else { Join-Path $env:APPDATA "FreesmLauncher" }
    Write-Host "[OK] Основной лаунчер найден: FreesmLauncher" -ForegroundColor Green
    $summary.Add("[OK] Лаунчер найден: FreesmLauncher")
} else {
    # Проверяем, не остался ли какой-нибудь реально установленный (С EXE!) альтернативный лаунчер
    $workingOther = $othersFound | Where-Object { $_.HasExe } | Select-Object -First 1

    Write-Host "[!] Основной лаунчер FreesmLauncher не установлен." -ForegroundColor Yellow
    $promptText = if ($workingOther) {
        "Установить основной FreesmLauncher? (Y — поставить FreesmLauncher, n — использовать $($workingOther.Name))"
    } else {
        "Установить основной FreesmLauncher автоматически? (Y/n)"
    }
    $ans = Read-Host $promptText
    if ($ans -match '^(n|no|н|нет)$') {
        if ($workingOther) {
            $foundLauncherName = $workingOther.Name
            $foundLauncherData = if ($workingOther.DataWithInstances) { $workingOther.DataWithInstances } else { Join-Path $env:APPDATA $workingOther.Name }
            Write-Host "[OK] Используется существующий лаунчер: $foundLauncherName" -ForegroundColor Green
            $summary.Add("[OK] Используется лаунчер: $foundLauncherName")
        } else {
            Write-Host "[ПРОПУЩЕНО] Установи FreesmLauncher вручную: $FREESM_RELEASES" -ForegroundColor Yellow
            $summary.Add("[ПРОПУЩЕНО] FreesmLauncher не установлен (отменено пользователем)")
            exit 0
        }
    } else {
        $installed = $false
        $winget = Get-Command "winget" -ErrorAction SilentlyContinue
        if ($winget) {
            Write-Host "    Пробую установить FreesmTeam.FreesmLauncher через winget..." -ForegroundColor Gray
            & winget install --id FreesmTeam.FreesmLauncher -e --silent --accept-package-agreements --accept-source-agreements
            if ($LASTEXITCODE -eq 0) { $installed = $true }
        }

        if (-not $installed) {
            Write-Host "    Пробую скачать последний Windows-установщик Freesm Launcher с GitHub..." -ForegroundColor Gray
            try {
                $apiHeaders = @{ "User-Agent" = "ZombieWorldSetup/1.0" }
                $release = Invoke-RestMethod -Uri "https://api.github.com/repos/FreesmTeam/FreesmLauncher/releases/latest" -Headers $apiHeaders
                $asset = $release.assets | Where-Object { $_.name -match "Windows.*Setup.*\.exe$" } | Select-Object -First 1
                if ($asset) {
                    $setupPath = Join-Path $env:TEMP $asset.name
                    Invoke-WebRequest -Uri $asset.browser_download_url -OutFile $setupPath
                    Write-Host "    Запускаю установщик $($asset.name)..." -ForegroundColor Gray
                    Start-Process -FilePath $setupPath -Wait
                    $installed = $true
                }
            } catch {
                Write-Host "    [!] Не удалось скачать установщик автоматически: $($_.Exception.Message)" -ForegroundColor Yellow
            }
        }

        if (-not $installed) {
            Write-Host "[!] Открываю страницу релизов Freesm Launcher в браузере..." -ForegroundColor Yellow
            Start-Process $FREESM_RELEASES | Out-Null
            Write-Host "    Скачай и установи FreesmLauncher-Windows-MSVC-Setup-*.exe, 1 раз открой и закрой лаунчер," -ForegroundColor White
            Write-Host "    затем запусти setup-client.bat ещё раз." -ForegroundColor White
            $summary.Add("[ТРЕБУЕТСЯ ДЕЙСТВИЕ] Установи Freesm Launcher вручную и перезапусти скрипт")
            exit 0
        }

        $foundLauncherName = "FreesmLauncher"
        $foundLauncherData = Join-Path $env:APPDATA "FreesmLauncher"
        $summary.Add("[УСТАНОВЛЕНО] Freesm Launcher")
        Write-Host "[УСТАНОВЛЕНО] Freesm Launcher установлен." -ForegroundColor Green
    }
}

$instancesRoot = Join-Path $foundLauncherData "instances"
if (-not (Test-Path -LiteralPath $instancesRoot)) {
    Write-Host ""
    Write-Host "[!] Папка instances ещё не создана: $instancesRoot" -ForegroundColor Yellow
    Write-Host "    Открой $foundLauncherName один раз (пройди первичную настройку), закрой его и запусти setup-client.bat повторно." -ForegroundColor White
    $summary.Add("[ТРЕБУЕТСЯ ДЕЙСТВИЕ] Открой и закрой $foundLauncherName 1 раз для создания instances/")
    exit 0
}

# ------------------------------------------------------------------
# 3. Проверка / создание инстанса "Zombie World"
# ------------------------------------------------------------------
Write-Host ""
Write-Host "[3/5] Проверка инстанса '$INSTANCE_NAME'..." -ForegroundColor Yellow

$instanceDir = Join-Path $instancesRoot $INSTANCE_NAME
$mcDir       = Join-Path $instanceDir ".minecraft"
if ((Test-Path -LiteralPath (Join-Path $instanceDir "minecraft")) -and -not (Test-Path -LiteralPath $mcDir)) {
    $mcDir = Join-Path $instanceDir "minecraft"
}
$instanceCfgPath = Join-Path $instanceDir "instance.cfg"
$mmcPackPath     = Join-Path $instanceDir "mmc-pack.json"

$utf8NoBom = New-Object System.Text.UTF8Encoding($false)

if (-not (Test-Path -LiteralPath $instanceDir)) {
    New-Item -ItemType Directory -Path $mcDir -Force | Out-Null

    $mmcPackObj = @{
        formatVersion = 1
        components = @(
            @{
                uid       = "net.minecraft"
                version   = $MC_VERSION
                important = $true
            },
            @{
                uid     = "net.minecraftforge"
                version = $FORGE_VERSION
            }
        )
    }
    $mmcJson = ($mmcPackObj | ConvertTo-Json -Depth 5) + "`n"
    [System.IO.File]::WriteAllText($mmcPackPath, $mmcJson, $utf8NoBom)

    $cfgContent = @(
        "[General]"
        "ConfigVersion=1.2"
        "InstanceType=OneSix"
        "name=$INSTANCE_NAME"
        "OverrideCommands=true"
        "PreLaunchCommand=$PRE_LAUNCH_CMD"
    ) -join "`n"
    [System.IO.File]::WriteAllText($instanceCfgPath, $cfgContent + "`n", $utf8NoBom)

    Write-Host "[СОЗДАНО] Инстанс '$INSTANCE_NAME' создан в: $instanceDir" -ForegroundColor Green
    $summary.Add("[СОЗДАНО] Инстанс '$INSTANCE_NAME' (MC $MC_VERSION, Forge $FORGE_VERSION)")
} else {
    if (-not (Test-Path -LiteralPath $mcDir)) {
        New-Item -ItemType Directory -Path $mcDir -Force | Out-Null
    }
    Write-Host "[OK] Инстанс '$INSTANCE_NAME' уже существует — saves/, options.txt, mods/ не тронуты." -ForegroundColor Green

    if (Test-Path -LiteralPath $instanceCfgPath) {
        $lines = [System.Collections.Generic.List[string]]([System.IO.File]::ReadAllLines($instanceCfgPath, $utf8NoBom))
        $changed = $false

        $hasOverride = $false
        $hasPreLaunch = $false
        for ($idx = 0; $idx -lt $lines.Count; $idx++) {
            if ($lines[$idx] -match '^OverrideCommands=') {
                $hasOverride = $true
                if ($lines[$idx] -ne "OverrideCommands=true") {
                    $lines[$idx] = "OverrideCommands=true"
                    $changed = $true
                }
            } elseif ($lines[$idx] -match '^PreLaunchCommand=') {
                $hasPreLaunch = $true
                if ($lines[$idx] -ne "PreLaunchCommand=$PRE_LAUNCH_CMD") {
                    $lines[$idx] = "PreLaunchCommand=$PRE_LAUNCH_CMD"
                    $changed = $true
                }
            }
        }
        if (-not $hasOverride)  { $lines.Add("OverrideCommands=true"); $changed = $true }
        if (-not $hasPreLaunch) { $lines.Add("PreLaunchCommand=$PRE_LAUNCH_CMD"); $changed = $true }

        if ($changed) {
            [System.IO.File]::WriteAllText($instanceCfgPath, ($lines -join "`n") + "`n", $utf8NoBom)
            Write-Host "[ОБНОВЛЕНО] В instance.cfg обновлены OverrideCommands и PreLaunchCommand." -ForegroundColor Cyan
            $summary.Add("[ОБНОВЛЕНО] instance.cfg (OverrideCommands + PreLaunchCommand)")
        } else {
            Write-Host "[OK] instance.cfg уже содержит актуальные PreLaunchCommand и OverrideCommands." -ForegroundColor Green
            $summary.Add("[OK] instance.cfg актуален")
        }
    } else {
        $cfgContent = @(
            "[General]"
            "ConfigVersion=1.2"
            "InstanceType=OneSix"
            "name=$INSTANCE_NAME"
            "OverrideCommands=true"
            "PreLaunchCommand=$PRE_LAUNCH_CMD"
        ) -join "`n"
        [System.IO.File]::WriteAllText($instanceCfgPath, $cfgContent + "`n", $utf8NoBom)
        Write-Host "[СОЗДАНО] Восстановлен instance.cfg." -ForegroundColor Cyan
        $summary.Add("[СОЗДАНО] instance.cfg")
    }
}

# ------------------------------------------------------------------
# 4. Проверка packwiz-installer-bootstrap.jar
# ------------------------------------------------------------------
Write-Host ""
Write-Host "[4/5] Проверка packwiz-installer-bootstrap.jar..." -ForegroundColor Yellow
$bootstrapPath = Join-Path $mcDir "packwiz-installer-bootstrap.jar"

if (Test-Path -LiteralPath $bootstrapPath) {
    Write-Host "[OK] packwiz-installer-bootstrap.jar уже на месте." -ForegroundColor Green
    $summary.Add("[OK] packwiz-installer-bootstrap.jar уже на месте")
} else {
    Write-Host "    Скачиваю packwiz-installer-bootstrap.jar (v0.0.3)..." -ForegroundColor Gray
    try {
        Invoke-WebRequest -Uri $BOOTSTRAP_URL -OutFile $bootstrapPath
        Write-Host "[УСТАНОВЛЕНО] packwiz-installer-bootstrap.jar сохранён в: $bootstrapPath" -ForegroundColor Green
        $summary.Add("[УСТАНОВЛЕНО] packwiz-installer-bootstrap.jar (v0.0.3)")
    } catch {
        Write-Host "[ОШИБКА] Не удалось скачать packwiz-installer-bootstrap.jar: $($_.Exception.Message)" -ForegroundColor Red
        Write-Host "         Скачай вручную: $BOOTSTRAP_URL" -ForegroundColor White
        $summary.Add("[ОШИБКА] Не удалось скачать packwiz-installer-bootstrap.jar")
        exit 1
    }
}

# ------------------------------------------------------------------
# 5. Проверка Tailscale (только подсказка)
# ------------------------------------------------------------------
Write-Host ""
Write-Host "[5/5] Проверка Tailscale..." -ForegroundColor Yellow
$tsCmd = Get-Command "tailscale" -ErrorAction SilentlyContinue
$tsExe = Join-Path $env:ProgramFiles "Tailscale\tailscale.exe"
if ($tsCmd -or (Test-Path -LiteralPath $tsExe)) {
    Write-Host "[OK] Tailscale найден." -ForegroundColor Green
    $summary.Add("[OK] Tailscale найден")
} else {
    Write-Host "[!] Tailscale не найден, скачай с $TAILSCALE_URL для подключения к серверу." -ForegroundColor Yellow
    $summary.Add("[!] Tailscale не найден (скачай: $TAILSCALE_URL)")
}

# ------------------------------------------------------------------
# Итог
# ------------------------------------------------------------------
Write-Host ""
Write-Host "================================================================" -ForegroundColor Cyan
Write-Host "  ИТОГ НАСТРОЙКИ КЛИЕНТА" -ForegroundColor Cyan
Write-Host "================================================================" -ForegroundColor Cyan
foreach ($line in $summary) {
    Write-Host "  $line"
}
Write-Host ""
Write-Host "  Важно:" -ForegroundColor White
Write-Host "  1. Перезапусти $foundLauncherName, чтобы увидеть инстанс '$INSTANCE_NAME'."
Write-Host "  2. В настройках инстанса (Java) выдели ОЗУ: на ПК 8 ГБ — не более 4500-5120 МБ."
Write-Host "  3. При первом запуске игры packwiz сам скачает все моды и конфиги."
Write-Host "================================================================" -ForegroundColor Cyan
