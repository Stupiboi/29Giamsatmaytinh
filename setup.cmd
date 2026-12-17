@echo off
setlocal EnableExtensions
cd /d "%~dp0"

echo ==================================================
echo   Lab 29 - Automatic Setup
echo ==================================================

where java >nul 2>&1
if errorlevel 1 goto install_java
where javac >nul 2>&1
if errorlevel 1 goto install_java
goto compile

:install_java
where winget >nul 2>&1
if errorlevel 1 (
    echo [Lab 29] Java 21 JDK and winget are required.
    echo Install Eclipse Temurin JDK 21, then run setup.cmd again.
    pause
    exit /b 1
)
echo [Lab 29] Installing Eclipse Temurin JDK 21...
winget install --id EclipseAdoptium.Temurin.21.JDK --exact --accept-package-agreements --accept-source-agreements
if errorlevel 1 (
    echo [Lab 29] JDK installation failed. Check internet access and retry.
    pause
    exit /b 1
)
for /d %%D in ("%ProgramFiles%\Eclipse Adoptium\jdk-21*-hotspot") do set "PATH=%%~fD\bin;%PATH%"
for /d %%D in ("%ProgramFiles%\Eclipse Adoptium\jdk-21*") do set "PATH=%%~fD\bin;%PATH%"
if defined LOCALAPPDATA for /d %%D in ("%LOCALAPPDATA%\Programs\Eclipse Adoptium\jdk-21*") do set "PATH=%%~fD\bin;%PATH%"
where javac >nul 2>&1
if errorlevel 1 (
    echo [Lab 29] JDK installed. Close this window, open a new one, and run setup.cmd again.
    pause
    exit /b 1
)

:compile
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
echo [Lab 29] Setup complete. No server or simulator was started.
echo [Lab 29] Run CreateTeacher.cmd for teacher mode, or start-demo.cmd for the demo.
pause
exit /b 0
