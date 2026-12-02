@echo off
title FamilyGuard - Setup this PC
REM First time on a new PC: downloads the official tools into C:\FamilyGuardTools and installs libraries.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0scripts\setup-tools.ps1"
pause
