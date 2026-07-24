@echo off
setlocal
cd /d "%~dp0"
powershell.exe -NoExit -ExecutionPolicy Bypass -Command ". '%~dp0scripts\local-dev-env.ps1'"
