@echo off
rem CECOM SISOL - Modo de pruebas por Wi-Fi: abre a tu red SOLO las rutas de la app del celular.
rem Doble clic para encenderlo; otro doble clic para apagarlo.
cd /d "%~dp0"
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0modo-wifi.ps1"
set CODIGO=%ERRORLEVEL%
echo.
if not defined CECOM_SIN_PAUSA pause
exit /b %CODIGO%
