@echo off
title FamilyGuard - Stop
REM Stops the local database. (Close the server window to stop the server.)
powershell -NoProfile -ExecutionPolicy Bypass -Command ". \"%~dp0scripts\common.ps1\"; Stop-LocalPostgres"
pause
