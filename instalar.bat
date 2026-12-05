@echo off
rem CECOM SISOL - Instalacion en esta computadora. Haz doble clic en este archivo.
cd /d "%~dp0"
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0instalar.ps1"
set CODIGO=%ERRORLEVEL%
echo.
if not defined CECOM_SIN_PAUSA pause
exit /b %CODIGO%
