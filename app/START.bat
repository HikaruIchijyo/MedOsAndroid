@echo off
title MedOS Launcher
color 0B
echo.
echo  ==========================================
echo    MedOS - Clinical Intelligence Platform
echo  ==========================================
echo.

REM Kill anything on 3000 or 8002
for /f "tokens=5" %%a in ('netstat -aon ^| findstr ":3000 "') do (
    taskkill /PID %%a /F >nul 2>&1
)
for /f "tokens=5" %%a in ('netstat -aon ^| findstr ":8002 "') do (
    taskkill /PID %%a /F >nul 2>&1
)

echo  [1/2] Starting Backend (FastAPI + NVIDIA NIM)...
start "MedOS Backend" cmd /k "cd /d D:\ML\medos\backend && python main.py"

echo  [2/2] Starting Frontend (Next.js)...
timeout /t 3 /nobreak >nul
start "MedOS Frontend" cmd /k "cd /d D:\ML\medos && npx next start --hostname 0.0.0.0 --port 3000"

echo.
echo  ==========================================
echo   Frontend : http://localhost:3000
echo   Backend  : http://localhost:8002
echo   API Docs : http://localhost:8002/docs
echo  ==========================================
echo.
echo  Press any key to close this launcher window.
pause >nul
