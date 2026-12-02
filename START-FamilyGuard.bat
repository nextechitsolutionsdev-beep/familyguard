@echo off
title FamilyGuard Server
REM Double-click this file to start FamilyGuard (database + server + dashboard).
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0scripts\start.ps1" %*
echo.
echo FamilyGuard stopped. Press any key to close this window.
pause >nul
