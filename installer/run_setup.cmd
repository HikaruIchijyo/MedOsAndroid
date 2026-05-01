@echo off
setlocal
cd /d "%~dp0"

powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0MedOS_Setup_Wizard.ps1" -PayloadZip "%~dp0MedOS_payload.zip"
set "ERR=%ERRORLEVEL%"

if not "%ERR%"=="0" (
  echo.
  echo MedOS Setup ended with exit code %ERR%.
  echo.
  pause
)

exit /b %ERR%
