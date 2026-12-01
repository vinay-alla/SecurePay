@echo off
rem Double-click to stop every SecurePay window started by start-securepay.cmd.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0scripts\stop.ps1"
pause
