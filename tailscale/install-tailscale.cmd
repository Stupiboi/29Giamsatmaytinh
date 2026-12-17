@echo off
setlocal EnableExtensions
cd /d "%~dp0"

echo ==================================================
echo   Lab 29 - Install Tailscale into Working Folder
echo ==================================================
echo Target folder: "%~dp0app"
echo Windows will prompt for Administrator permission (UAC)
echo to register the Tailscale VPN adapter and service.
echo.

if not exist "%~dp0tailscale-setup-1.106.4-amd64.msi" (
    echo Downloading Tailscale 1.106.4 installer...
    curl.exe -fL -o "%~dp0tailscale-setup-1.106.4-amd64.msi" "https://pkgs.tailscale.com/stable/tailscale-setup-1.106.4-amd64.msi"
    if errorlevel 1 (
        echo [Lab 29] Download failed. Check internet connection.
        pause
        exit /b 1
    )
)

msiexec /i "%~dp0tailscale-setup-1.106.4-amd64.msi" INSTALLDIR="%~dp0app"
if errorlevel 1 (
    echo.
    echo [Lab 29] Tailscale installation was canceled or failed.
    pause
    exit /b 1
)

echo.
echo [Lab 29] Tailscale installed in "%~dp0app".
echo Sign in to Tailscale on both Teacher PC and Student PCs,
echo then run CreateTeacher.cmd to see your 100.x.y.z Tailscale IP.
pause
exit /b 0
