@echo off
rem CECOM SISOL - Apaga el sistema. Los datos de prueba se conservan.
cd /d "%~dp0"
rem --remove-orphans: apaga tambien el modo de pruebas por Wi-Fi si estaba encendido.
docker compose down --remove-orphans
echo.
echo Sistema apagado. Para encenderlo de nuevo: doble clic en instalar.bat
if not defined CECOM_SIN_PAUSA pause
