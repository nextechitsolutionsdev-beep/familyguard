@echo off
title FamilyGuard - Package for a teammate
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0scripts\package-for-team.ps1"
pause
