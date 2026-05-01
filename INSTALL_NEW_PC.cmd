@echo off
setlocal
title MedOS New PC Install
cd /d "%~dp0"

echo.
echo MedOS one-click installer
echo Repo: %CD%
echo.

net session >nul 2>&1
if not "%ERRORLEVEL%"=="0" (
  echo Requesting administrator permission...
  powershell.exe -NoProfile -ExecutionPolicy Bypass -Command "Start-Process -FilePath '%~f0' -ArgumentList '%*' -Verb RunAs"
  echo Continue in the administrator window.
  timeout /t 3 /nobreak >nul
  exit /b 0
)

powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0INSTALL_NEW_PC.ps1" -NoElevate %*
set "ERR=%ERRORLEVEL%"

if not "%ERR%"=="0" (
  echo.
  echo MedOS install failed with exit code %ERR%.
  echo Check the messages above, then re-run this file.
  echo.
  pause
  exit /b %ERR%
)

echo.
echo MedOS install completed.
timeout /t 3 /nobreak >nul
exit /b 0
