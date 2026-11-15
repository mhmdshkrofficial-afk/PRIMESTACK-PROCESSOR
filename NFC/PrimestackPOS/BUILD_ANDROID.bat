@echo off
setlocal enabledelayedexpansion
title PRIMESTACK POS - Android APK Builder
color 0B
cd /d "%~dp0"

set BUILD_TYPE=%~1
if "%BUILD_TYPE%"=="" set BUILD_TYPE=release

echo.
echo  ============================================================
echo    PRIMESTACK POS - Android APK Builder
echo    Build type: %BUILD_TYPE%
echo  ============================================================
echo.

:: ── 1. Locate a JDK ──────────────────────────────────────────────────────────
set "JAVA_OK="
if defined JAVA_HOME if exist "%JAVA_HOME%\bin\java.exe" set "JAVA_OK=1"

if not defined JAVA_OK (
    for %%P in (
        "%ProgramFiles%\Android\Android Studio\jbr"
        "%ProgramFiles%\Android\Android Studio\jre"
        "%LOCALAPPDATA%\Programs\Android Studio\jbr"
        "%ProgramFiles%\Java\jdk-17"
        "%ProgramFiles%\Eclipse Adoptium\jdk-17*"
    ) do (
        if not defined JAVA_OK if exist "%%~P\bin\java.exe" set "JAVA_HOME=%%~P" & set "JAVA_OK=1"
    )
)

if not defined JAVA_OK (
    echo  [ERROR] No JDK found.
    echo          Install Android Studio ^(it bundles a JDK^), or install JDK 17.
    echo          Then re-run this script.
    echo.
    pause
    exit /b 1
)
echo  [OK] Java: %JAVA_HOME%

:: ── 2. Locate the Android SDK ────────────────────────────────────────────────
set "SDK_DIR="
if defined ANDROID_HOME    if exist "%ANDROID_HOME%"    set "SDK_DIR=%ANDROID_HOME%"
if not defined SDK_DIR if defined ANDROID_SDK_ROOT if exist "%ANDROID_SDK_ROOT%" set "SDK_DIR=%ANDROID_SDK_ROOT%"
if not defined SDK_DIR if exist "%LOCALAPPDATA%\Android\Sdk" set "SDK_DIR=%LOCALAPPDATA%\Android\Sdk"

if not defined SDK_DIR (
    echo  [ERROR] Android SDK not found.
    echo          Open this project in Android Studio once ^(SDK Manager will install
    echo          platform 34 + build-tools^), or set ANDROID_HOME. Then re-run.
    echo.
    pause
    exit /b 1
)
echo  [OK] Android SDK: %SDK_DIR%

:: ── 3. Write local.properties (machine-specific, git-ignored) ────────────────
set "SDK_FWD=%SDK_DIR:\=/%"
> local.properties echo sdk.dir=%SDK_FWD%
echo  [OK] local.properties written

:: ── 4. Validate the ACS SDK library is present ───────────────────────────────
if not exist "..\acssmc-1.1.7-android12-20240216\ReaderTest\app\libs\acssmc-1.1.7.aar" (
    echo  [ERROR] ACS smart-card SDK not found at:
    echo          ..\acssmc-1.1.7-android12-20240216\ReaderTest\app\libs\acssmc-1.1.7.aar
    echo.
    pause
    exit /b 1
)
echo  [OK] ACS smart-card SDK present

:: ── 5. Release signing check ─────────────────────────────────────────────────
set "GRADLE_TASK=assembleRelease"
if /i "%BUILD_TYPE%"=="debug" set "GRADLE_TASK=assembleDebug"

if /i "%BUILD_TYPE%"=="release" if not exist "keystore.properties" (
    echo.
    echo  [WARN] keystore.properties not found - release APK would be UNSIGNED.
    echo         To sign releases:
    echo           1. copy keystore.properties.example  -^>  keystore.properties
    echo           2. create the keystore:
    echo              "%JAVA_HOME%\bin\keytool" -genkeypair -v -keystore primestack-pos-release.jks -alias primestack -keyalg RSA -keysize 2048 -validity 10000
    echo.
    echo         Building a DEBUG APK instead ^(installable, unsigned-release not^).
    echo.
    set "GRADLE_TASK=assembleDebug"
)

:: ── 6. Build ─────────────────────────────────────────────────────────────────
echo.
echo  Building (%GRADLE_TASK%) - first run downloads Gradle 8.9, please wait...
echo.
call gradlew.bat %GRADLE_TASK%
if errorlevel 1 (
    echo.
    echo  [ERROR] Build failed. Scroll up for details.
    pause
    exit /b 1
)

set "APK_DIR=app\build\outputs\apk"
echo.
echo  ============================================================
echo   BUILD SUCCESSFUL
echo  ============================================================
for /r "%APK_DIR%" %%F in (*.apk) do echo   %%F
echo  ============================================================
echo   Install on a device:   adb install -r ^<path^.apk^>
echo  ============================================================
echo.
pause
endlocal
