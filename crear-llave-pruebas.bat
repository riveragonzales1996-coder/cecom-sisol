@echo off
rem CECOM SISOL - Crea una llave nueva para firmar la app de pruebas (D186). Doble clic.
rem La llave queda solo en tu portapapeles, para pegarla en GitHub.
cd /d "%~dp0"
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0crear-llave-pruebas.ps1"
set CODIGO=%ERRORLEVEL%
echo.
if not defined CECOM_SIN_PAUSA pause
exit /b %CODIGO%
