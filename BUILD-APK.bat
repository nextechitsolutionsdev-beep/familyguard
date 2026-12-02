@echo off
title FamilyGuard - Build child APK
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0scriptsuild-apk.ps1"
pause
