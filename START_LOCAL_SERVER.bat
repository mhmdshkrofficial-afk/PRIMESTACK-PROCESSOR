@echo off
title PRIMESTACK POS - Local Server
color 0A

:: Must run as Administrator to open firewall
net session >nul 2>&1
if %errorlevel% neq 0 (
    echo Requesting admin rights to open firewall...
    powershell -Command "Start-Process '%~f0' -Verb RunAs"
    exit /b
)

:: Open firewall port 6001 inbound + outbound
netsh advfirewall firewall delete rule name="PRIMESTACK POS Local" >nul 2>&1
netsh advfirewall firewall add rule name="PRIMESTACK POS Local In"  dir=in  action=allow protocol=TCP localport=6001 >nul 2>&1
netsh advfirewall firewall add rule name="PRIMESTACK POS Local Out" dir=out action=allow protocol=TCP localport=6001 >nul 2>&1

:: Get Wi-Fi IP (192.168.x.x)
for /f "tokens=2 delims=:" %%A in ('ipconfig ^| findstr /C:"192.168.101"') do set RAW=%%A
set LOCAL_IP=%RAW: =%

echo.
echo  =========================================
echo   PRIMESTACK PAYMENT PROCESSOR
echo   Local Network Server
echo  =========================================
echo.
echo  [OK] Firewall port 6001 opened
echo.
echo  YOUR URLS (all devices on same Wi-Fi):
echo.
echo  Browser / Web:
echo  http://%LOCAL_IP%:6001
echo.
echo  Checkout Page:
echo  http://%LOCAL_IP%:6001/checkout
echo.
echo  Admin Panel:
echo  http://%LOCAL_IP%:6001/admin
echo.
echo  Android App - enter this in Settings:
echo  http://%LOCAL_IP%:6001
echo.
echo  =========================================
echo.
echo  Starting server... keep this window open
echo.

cd /d "%~dp0"
node index.js

pause
