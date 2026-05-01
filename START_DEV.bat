@echo off
REM MedOS DEV Launcher
REM Starts backend + frontend in dev mode (hot reload, no build needed).
REM Use this during development - code changes reflect without rebuilding.
REM Run STOP.bat to shut down, or check app\backend.log / app\frontend.log for logs.
wscript "%~dp0launch_dev.vbs"
