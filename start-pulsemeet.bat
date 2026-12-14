@echo off
setlocal
chcp 65001 >nul

powershell.exe -NoLogo -NoProfile -ExecutionPolicy Bypass -File "%~dp0start-pulsemeet.ps1"
if errorlevel 1 (
    echo.
    echo PulseMeet startup failed. See the error above.
    pause
)

endlocal
