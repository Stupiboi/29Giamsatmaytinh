@echo off
setlocal EnableExtensions
cd /d "%~dp0"

if not exist "out\monitor\server\TeacherServer.class" (
    echo [Lab 29] Compiling Java sources...
    if not exist "out" mkdir "out"
    dir /s /b "src\*.java" > "%TEMP%\lab29_sources.txt"
    javac -encoding UTF-8 -d "out" @"%TEMP%\lab29_sources.txt"
    set "RC=%ERRORLEVEL%"
    del "%TEMP%\lab29_sources.txt" >nul 2>&1
    if not "%RC%"=="0" (
        echo [Lab 29] Compile failed. Check JDK 21 installation.
        pause
        exit /b %RC%
    )
)

echo [Lab 29] Starting Teacher Server (UDP :9876, TCP :9877, HTTP :8080)...
start "Lab 29 - Teacher Server" cmd /k "cd /d ""%~dp0"" && java -cp out monitor.server.TeacherServer"

timeout /t 2 /nobreak >nul

echo [Lab 29] Starting 5-Client Simulator...
start "Lab 29 - Client Simulator" cmd /k "cd /d ""%~dp0"" && java -cp out monitor.sim.ClientSimulator --cycle-offline"

timeout /t 1 /nobreak >nul

echo [Lab 29] Opening Teacher Dashboard at http://localhost:8080/ ...
start "" "http://localhost:8080/"
exit /b 0
