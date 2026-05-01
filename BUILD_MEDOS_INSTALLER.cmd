@echo off
setlocal
cd /d "%~dp0"

echo.
echo Building MedOS_Setup.exe
echo.

powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0installer\BUILD_MEDOS_INSTALLER.ps1" %*
set "ERR=%ERRORLEVEL%"

if not "%ERR%"=="0" (
  echo.
  echo Build failed with exit code %ERR%.
  echo.
  pause
  exit /b %ERR%
)

echo.
echo Build complete. See dist\MedOS_Setup.exe
echo.
pause
exit /b 0
