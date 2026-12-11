@echo off
REM ==================================================================
REM  Build.bat - MC Operation Dashboard
REM
REM   Build.bat            build the Windows app (version +1) and publish
REM                        it + the newest signed Android APK to the
REM                        server update folder (see publish-dir.txt)
REM   Build.bat win        Windows only (build + publish)
REM   Build.bat android    only fetch the newest APK from GitHub Releases
REM                        and publish it to the update folder
REM   Build.bat ci         build only: no version bump, no publish, no pause
REM
REM  Output installer : windows\dist\MC_Operation_Dashboard-Setup-<ver>.exe
REM  Update folder    : D:\Master Server\Update-Server\public\mc-app
REM                     (served as http://<server>/mc-app/ ; change it by
REM                      writing another path into publish-dir.txt)
REM ==================================================================
setlocal EnableExtensions
cd /d "%~dp0"
title MC Operation Dashboard - Build

set "MODE=%~1"
if "%MODE%"=="" set "MODE=all"
if /i "%MODE%"=="all" goto modeok
if /i "%MODE%"=="win" goto modeok
if /i "%MODE%"=="android" goto modeok
if /i "%MODE%"=="ci" goto modeok
echo Usage: Build.bat [all ^| win ^| android ^| ci]
exit /b 1
:modeok

if /i "%MODE%"=="android" goto publish

where node >nul 2>nul
if errorlevel 1 (
  echo [ERROR] Node.js was not found. Install it from https://nodejs.org and run again.
  goto fail
)

set "CSC_IDENTITY_AUTO_DISCOVERY=false"
pushd "%~dp0windows"

echo.
echo [1/3] Installing packages...
call npm install --no-audit --no-fund
if errorlevel 1 goto fail_pop

for /f "usebackq delims=" %%v in (`node -p "require('./package.json').version"`) do set "OLDVER=%%v"
if /i "%MODE%"=="ci" goto versioned
echo.
echo [2/3] Increasing version (was %OLDVER%)...
call npm version patch --no-git-tag-version >nul
if errorlevel 1 goto fail_pop
:versioned
for /f "usebackq delims=" %%v in (`node -p "require('./package.json').version"`) do set "VER=%%v"
echo        Version %VER%

echo.
echo [3/3] Building Windows installer...
if exist dist rmdir /s /q dist
call npx electron-builder --win nsis --x64 --publish never
if errorlevel 1 goto build_failed
popd

if not exist "windows\dist\MC_Operation_Dashboard-Setup-%VER%.exe" (
  echo [ERROR] Installer windows\dist\MC_Operation_Dashboard-Setup-%VER%.exe was not created.
  goto fail
)
echo.
echo Built windows\dist\MC_Operation_Dashboard-Setup-%VER%.exe
if /i "%MODE%"=="ci" goto done

:publish
echo.
echo Publishing to the server update folder...
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0scripts\publish.ps1" -Mode %MODE%
if errorlevel 1 goto fail

:done
echo.
echo Done.
if /i not "%MODE%"=="ci" pause
exit /b 0

:build_failed
REM give the version number back so a failed build does not skip one
if /i not "%MODE%"=="ci" call npm version %OLDVER% --no-git-tag-version --allow-same-version >nul
:fail_pop
popd
:fail
echo.
echo BUILD FAILED.
if /i not "%MODE%"=="ci" pause
exit /b 1
