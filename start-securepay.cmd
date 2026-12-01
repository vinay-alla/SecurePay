@echo off
rem Double-click to start SecurePay (ML service, backend and frontend), then open the app in your browser.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0scripts\start.ps1" %*
pause
