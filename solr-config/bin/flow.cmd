@echo off
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0flow.ps1" %*
exit /b %ERRORLEVEL%
