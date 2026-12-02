@echo off
title FamilyGuard - Run all tests
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0scripts	est-backend.ps1"
pause
