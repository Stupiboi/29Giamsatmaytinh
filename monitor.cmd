@echo off
setlocal EnableExtensions
cd /d "%~dp0"

:menu
cls
echo ==================================================
echo   Lab 29 - Remote Computer Monitoring Launcher
echo ==================================================
echo   1. Start Demo (Server + 5 Sim Clients + Browser)
echo   2. Create Teacher Server Only (+ Browser)
echo   3. Start Real Student Agent (Connect to Server)
echo   4. Compile and Run Self-Tests
echo   5. Recompile Only
echo   0. Exit
echo ==================================================
set /p "CHOICE=Select option [0-5]: "

if "%CHOICE%"=="1" goto demo
if "%CHOICE%"=="2" goto server
if "%CHOICE%"=="3" goto agent
if "%CHOICE%"=="4" goto test
if "%CHOICE%"=="5" goto compile_only
if "%CHOICE%"=="0" exit /b 0
goto menu

:ensure_compiled
if not exist "out\monitor\server\TeacherServer.class" goto compile_now
exit /b 0

:compile_now
echo [Lab 29] Compiling src and test...
if not exist "out" mkdir "out"
dir /s /b "src\*.java" "test\*.java" > "%TEMP%\lab29_all_sources.txt"
javac -encoding UTF-8 -d "out" @"%TEMP%\lab29_all_sources.txt"
set "RC=%ERRORLEVEL%"
del "%TEMP%\lab29_all_sources.txt" >nul 2>&1
if not "%RC%"=="0" (
    echo [Lab 29] Compilation failed!
    pause
    exit /b %RC%
)
echo [Lab 29] Compilation succeeded.
exit /b 0

:demo
call :ensure_compiled
if errorlevel 1 goto menu
call "%~dp0start-demo.cmd"
goto menu

:server
call "%~dp0CreateTeacher.cmd"
goto menu

:agent
call :ensure_compiled
if errorlevel 1 goto menu
set "SERVER_IP=127.0.0.1"
set /p "SERVER_IP=Teacher Server IP [127.0.0.1]: "
set "CLIENT_ID=%COMPUTERNAME%"
set /p "CLIENT_ID=Workstation ID [%COMPUTERNAME%]: "
start "Lab 29 - Student Agent (%CLIENT_ID%)" cmd /k "cd /d ""%~dp0"" && java -cp out monitor.client.StudentAgent ""%SERVER_IP%"" ""%CLIENT_ID%"""
goto menu

:test
call :compile_now
if errorlevel 1 goto menu
echo [Lab 29] Running MonitorSelfTest...
java -cp out monitor.MonitorSelfTest
pause
goto menu

:compile_only
call :compile_now
pause
goto menu
