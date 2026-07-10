@echo off
setlocal

REM ============================================================================
REM  VibeOn DLNA Bridge launcher
REM
REM  1. Edit MEDIA_DIR below to point at your videos folder.
REM  2. Double-click this file (or drag a folder onto it to override MEDIA_DIR).
REM  3. In the app: Browse -> Local Network -> Scan.
REM
REM  Optional: set NAME / PORT / HOST_IP here to override the defaults.
REM ============================================================================

set "MEDIA_DIR=D:\Media"

REM A folder dragged onto this .bat takes priority over MEDIA_DIR above.
if not "%~1"=="" set "MEDIA_DIR=%~1"

REM Friendly name shown in the app (optional).
set "NAME=VibeOn Bridge (%COMPUTERNAME%)"

REM HTTP port for description/control/streaming (optional).
set "PORT=8200"

cd /d "%~dp0"

where node >nul 2>nul
if errorlevel 1 (
  echo [ERROR] Node.js was not found on PATH. Install it from https://nodejs.org
  echo.
  pause
  exit /b 1
)

if not exist "%MEDIA_DIR%\" (
  echo [ERROR] Media folder does not exist:
  echo         %MEDIA_DIR%
  echo.
  echo Edit MEDIA_DIR at the top of this file, or drag a folder onto it.
  echo.
  pause
  exit /b 1
)

echo Starting VibeOn DLNA Bridge...
echo   Folder: %MEDIA_DIR%
echo   Name  : %NAME%
echo   Port  : %PORT%
echo.
echo Leave this window open while you use the app. Press Ctrl+C to stop.
echo.

node "%~dp0dlna-bridge.js" "%MEDIA_DIR%"

echo.
echo Bridge stopped.
pause
