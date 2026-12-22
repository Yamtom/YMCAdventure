@echo off
setlocal
set "PSModulePath=%SystemRoot%\System32\WindowsPowerShell\v1.0\Modules"
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0build.ps1" -Deploy
if errorlevel 1 (
    pause
    exit /b 1
)
