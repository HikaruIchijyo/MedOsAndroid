@echo off
REM MedOS PRODUCTION Launcher
REM Serves the pre-built app (fast startup, ~3-5 s to browser).
REM Run "npm run build" inside the app\ folder first if you changed code.
REM For active development use START_DEV.bat instead (hot reload, no build needed).
REM Run STOP.bat to shut down, or check app\backend.log / app\frontend.log for logs.
wscript "%~dp0launch.vbs"
