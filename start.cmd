@echo off
rem AgentFlow launcher for Windows cmd / double-click.
rem Runs start.ps1 with execution policy bypassed (no system setting is changed).
chcp 65001 >nul
cd /d "%~dp0"
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0start.ps1" %*
