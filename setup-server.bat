@echo off
setlocal enabledelayedexpansion

title Zombie World — Server Setup (1.20.1 Forge 47.4.0)

set "MC_VERSION=1.20.1"
set "FORGE_VERSION=47.4.0"
set "PACK_URL=https://raw.githubusercontent.com/Mikhailtops/zombie-world-modpack/main/pack.toml"
set "BOOTSTRAP_JAR=packwiz-installer-bootstrap.jar"
set "BOOTSTRAP_URL=https://github.com/packwiz/packwiz-installer-bootstrap/releases/latest/download/packwiz-installer-bootstrap.jar"
set "FORGE_INSTALLER=forge-%MC_VERSION%-%FORGE_VERSION%-installer.jar"
set "FORGE_URL=https://maven.minecraftforge.net/net/minecraftforge/forge/%MC_VERSION%-%FORGE_VERSION%/%FORGE_INSTALLER%"

echo ================================================================
echo   Zombie World — Avtomatichnaya ustanovka servera (Windows)
echo   Minecraft %MC_VERSION% / Forge %FORGE_VERSION%
echo ================================================================
echo.

:: 1. Proverka Java 17
where java >nul 2>&1
if errorlevel 1 (
    echo [OSHIBKA] Java ne naydena v PATH!
    echo Ustanovi Eclipse Temurin Java 17 (64-bit):
    echo   https://adoptium.net/temurin/releases/?version=17
    echo Posle ustanovki perezapusti etot skript.
    pause
    exit /b 1
)

for /f "tokens=3" %%g in ('java -version 2^>^&1 ^| findstr /i "version"') do (
    set "JAVA_VER=%%~g"
)
echo [OK] Naydena Java: !JAVA_VER!
echo !JAVA_VER! | findstr /b "17." >nul
if errorlevel 1 (
    echo [VNIMANIE] Dlya Minecraft 1.20.1 Forge rekomenduetsya imenno Java 17!
    echo Esli server ne zapustitsya, ustanovi Temurin 17:
    echo   https://adoptium.net/temurin/releases/?version=17
    echo.
)

:: 2. Skachivanie packwiz-installer-bootstrap.jar
if not exist "%BOOTSTRAP_JAR%" (
    echo [1/4] Skachivayu %BOOTSTRAP_JAR%...
    powershell -NoProfile -Command "[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12; Invoke-WebRequest -Uri '%BOOTSTRAP_URL%' -OutFile '%BOOTSTRAP_JAR%'"
    if errorlevel 1 (
        echo [OSHIBKA] Ne udalos skachat %BOOTSTRAP_JAR%.
        pause
        exit /b 1
    )
    echo [OK] %BOOTSTRAP_JAR% skachan.
) else (
    echo [OK] %BOOTSTRAP_JAR% uzhe est.
)

:: 3. Ustanovka servernogo Forge 1.20.1-47.4.0
if not exist "libraries\net\minecraftforge\forge\%MC_VERSION%-%FORGE_VERSION%" (
    echo [2/4] Skachivayu Forge installer %MC_VERSION%-%FORGE_VERSION%...
    if not exist "%FORGE_INSTALLER%" (
        powershell -NoProfile -Command "[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12; Invoke-WebRequest -Uri '%FORGE_URL%' -OutFile '%FORGE_INSTALLER%'"
        if errorlevel 1 (
            echo [OSHIBKA] Ne udalos skachat Forge installer.
            echo Skachay vruchnuyu: %FORGE_URL%
            pause
            exit /b 1
        )
    )
    echo [2/4] Ustanavlivayu servernyy Forge (eto mozhet zanyat 1-3 min)...
    java -jar "%FORGE_INSTALLER%" --installServer
    if errorlevel 1 (
        echo [OSHIBKA] Ustanovka Forge zavershilas s oshibkoy.
        pause
        exit /b 1
    )
    echo [OK] Forge ustanovlen.
) else (
    echo [OK] Forge %MC_VERSION%-%FORGE_VERSION% uzhe ustanovlen.
)

:: 4. Sinkhronizaciya sborki cherez packwiz
echo [3/4] Zagruzhayu aktualnuyu sborku (tolko servernye i obshchie mody)...
java -jar "%BOOTSTRAP_JAR%" -g -s server "%PACK_URL%"
if errorlevel 1 (
    echo [OSHIBKA] Ne udalos obnovit sborku cherez packwiz.
    echo Prover internet i chto repozitoriy opublikovan na GitHub.
    pause
    exit /b 1
)
echo [OK] Sborka sinhronizirovana.

:: 5. Sozdanie user_jvm_args.txt (8-10 GB RAM, G1GC)
if not exist "user_jvm_args.txt" (
    echo [4/4] Sozdayu user_jvm_args.txt (-Xms8G -Xmx10G)...
    > "user_jvm_args.txt" (
        echo -Xms8G
        echo -Xmx10G
        echo -XX:+UseG1GC
        echo -XX:+ParallelRefProcEnabled
        echo -XX:MaxGCPauseMillis=200
        echo -XX:+UnlockExperimentalVMOptions
        echo -XX:+DisableExplicitGC
        echo -XX:+AlwaysPreTouch
        echo -XX:G1NewSizePercent=30
        echo -XX:G1MaxNewSizePercent=40
        echo -XX:G1HeapRegionSize=8M
        echo -XX:G1ReservePercent=20
        echo -XX:G1HeapWastePercent=5
        echo -XX:G1MixedGCCountTarget=4
        echo -XX:InitiatingHeapOccupancyPercent=15
        echo -XX:G1MixedGCLiveThresholdPercent=90
        echo -XX:G1RSetUpdatingPauseTimePercent=5
        echo -XX:SurvivorRatio=32
        echo -XX:+PerfDisableSharedMem
        echo -XX:MaxTenuringThreshold=1
    )
) else (
    echo [OK] user_jvm_args.txt uzhe sushchestvuet (ne perezapisyvayu).
)

:: 6. Sozdanie start-server.bat
if not exist "start-server.bat" (
    > "start-server.bat" (
        echo @echo off
        echo setlocal
        echo title Zombie World Server
        echo echo [SYNC] Obnovlyayu sborku s GitHub...
        echo java -jar packwiz-installer-bootstrap.jar -g -s server %PACK_URL%
        echo if errorlevel 1 ^(
        echo     echo [VNIMANIE] Ne udalos obnovit sborku. Prodolzhayu zapusk s tekushchimi faylami...
        echo ^)
        echo echo [START] Zapuskayu Forge server...
        echo call run.bat nogui
        echo pause
    )
    echo [OK] start-server.bat sozdan.
) else (
    echo [OK] start-server.bat uzhe sushchestvuet (ne perezapisyvayu).
)

echo.
echo ================================================================
echo   GOTOVO!
echo   1. Otkroy eula.txt (posle pervogo zapuska) i postav eula=true
echo   2. V budushchem zapuskay server cherez start-server.bat
echo   3. VAZHNO: NE vklyuchay Lost Cities vruchnuyu pri sozdanii mira!
echo ================================================================
pause
