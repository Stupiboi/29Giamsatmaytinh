@echo off
setlocal EnableExtensions
cd /d "%~dp0"

for /d %%D in ("%ProgramFiles%\Eclipse Adoptium\jdk-21*-hotspot") do set "PATH=%%~fD\bin;%PATH%"
for /d %%D in ("%ProgramFiles%\Eclipse Adoptium\jdk-21*") do set "PATH=%%~fD\bin;%PATH%"
if defined LOCALAPPDATA for /d %%D in ("%LOCALAPPDATA%\Programs\Eclipse Adoptium\jdk-21*") do set "PATH=%%~fD\bin;%PATH%"

where java >nul 2>&1
if errorlevel 1 (
    echo [Lab 29] Java 21 not found. Run setup.cmd first.
    pause
    exit /b 1
)

echo ==================================================
echo   Lab 29 - Teacher Server IP Addresses
echo ==================================================
powershell -NoProfile -ExecutionPolicy Bypass -Command "$ips = Get-NetIPAddress -AddressFamily IPv4 | Where-Object { $_.IPAddress -ne '127.0.0.1' -and $_.IPAddress -notlike '169.254.*' } | Select-Object InterfaceAlias, IPAddress; if ($ips) { foreach ($i in $ips) { Write-Host ('  ' + $i.IPAddress + '  (' + $i.InterfaceAlias + ')') } } else { Write-Host '  127.0.0.1 (No active LAN/VPN adapter found)' }"
echo ==================================================

powershell -NoProfile -ExecutionPolicy Bypass -Command "try { $null=Invoke-RestMethod 'http://localhost:8080/api/health' -TimeoutSec 2; exit 0 } catch { exit 1 }"
if not errorlevel 1 (
    echo [Lab 29] A Teacher Server is already running on port 8080. Opening its dashboard.
    start "" "http://localhost:8080/"
    pause
    exit /b 0
)

if not exist "out\monitor\server\TeacherServer.class" (
    echo [Lab 29] Compiling application...
    if not exist "out" mkdir "out"
    dir /s /b "src\*.java" "test\*.java" > "%TEMP%\lab29_all_sources.txt"
    javac -encoding UTF-8 -d "out" @"%TEMP%\lab29_all_sources.txt"
    set "RC=%ERRORLEVEL%"
    del "%TEMP%\lab29_all_sources.txt" >nul 2>&1
    if not "%RC%"=="0" (
        echo [Lab 29] Compilation failed.
        pause
        exit /b %RC%
    )
)

echo [Lab 29] Starting Teacher Server only. No demo clients will be started.
start "Lab 29 - Teacher Server" cmd /k "cd /d ""%~dp0"" && java -cp out monitor.server.TeacherServer"
timeout /t 2 /nobreak >nul
start "" "http://localhost:8080/"
pause
exit /b 0
