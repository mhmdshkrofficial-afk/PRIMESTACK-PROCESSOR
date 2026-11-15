@echo off
title PRIMESTACK PAYMENT PROCESSOR
color 0A
cd /d "%~dp0"

cls
echo.
echo  ============================================================
echo    PRIMESTACK PAYMENT PROCESSOR
echo  ============================================================
echo.

:: ── 1. Check Node.js ─────────────────────────────────────────────────────────
where node >nul 2>&1
if %errorlevel% neq 0 (
    echo  [ERROR] Node.js not found!
    echo  Install it from: https://nodejs.org/  ^(then re-run this file^)
    echo.
    pause
    exit /b 1
)
for /f "delims=" %%v in ('node -v') do echo  [OK] Node.js %%v

:: ── 2. Ensure .env exists ────────────────────────────────────────────────────
if not exist ".env" (
    if exist ".env.example" (
        copy /y ".env.example" ".env" >nul
        echo  [INFO] Created .env from .env.example
        echo  [WARN] Open .env and fill in your real Stripe / admin values,
        echo         otherwise Stripe runs in mock mode. ^(First run may still work.^)
    ) else (
        echo  [ERROR] .env not found and no .env.example to copy from.
        echo.
        pause
        exit /b 1
    )
) else (
    echo  [OK] .env found
)

:: ── 3. Install dependencies if missing ───────────────────────────────────────
if not exist "node_modules" (
    echo  [INFO] Installing dependencies ^(first run^)...
    call npm install
    if %errorlevel% neq 0 (
        echo  [ERROR] npm install failed!
        pause
        exit /b 1
    )
) else (
    echo  [OK] Dependencies installed
)

:: ── 4. Free port 6001 if a previous instance is still running ────────────────
for /f "tokens=5" %%p in ('netstat -ano ^| findstr /r /c:":6001 .*LISTENING"') do (
    echo  [INFO] Port 6001 busy ^(PID %%p^) - stopping previous instance...
    taskkill /f /pid %%p >nul 2>&1
)

:: ── 5. Print URLs ────────────────────────────────────────────────────────────
echo.
echo  ============================================================
echo   Payment Terminal  :  http://localhost:6001
echo   Admin Panel       :  http://localhost:6001/admin
echo   Merchant Portal   :  http://localhost:6001/portal
echo  ============================================================
echo   Admin login: username "Admin"
echo   Password   : the ADMIN_API_KEY value in your .env file
echo  ============================================================
echo.
echo  Opening browser in a few seconds. Press Ctrl+C to stop the server.
echo.

:: Open the browser ~3s after the server starts (background), without blocking the server
start "" /min powershell -NoProfile -WindowStyle Hidden -Command "Start-Sleep -Seconds 3; Start-Process 'http://localhost:6001'"

:: ── 6. Start the server ──────────────────────────────────────────────────────
node index.js

echo.
echo  Server stopped.
pause
