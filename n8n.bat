@echo off
rem CECOM SISOL - n8n en esta PC, gratis (D204).
rem Doble clic para encenderlo; otro doble clic para apagarlo. Tus flujos se conservan al apagarlo.
rem instalar.bat y apagar.bat NO lo encienden ni lo apagan: es un grupo aparte.
cd /d "%~dp0"
set CODIGO=0
docker info >nul 2>&1
if errorlevel 1 (
  echo NO SE PUDO: Docker Desktop no esta encendido. Abrelo, espera a que diga "running" y vuelve a intentar.
  set CODIGO=1
  goto fin
)
set ENCENDIDO=
for /f "delims=" %%i in ('docker compose -f docker-compose.n8n.yml ps -q --status running n8n 2^>nul') do set ENCENDIDO=1
if defined ENCENDIDO goto preguntar

echo Encendiendo n8n. La primera vez descarga el programa: puede tardar unos minutos...
docker compose -f docker-compose.n8n.yml up -d --wait
if errorlevel 1 (
  echo NO SE PUDO encender n8n. Revisa que Docker Desktop este encendido y vuelve a intentar.
  set CODIGO=1
  goto fin
)
echo.
echo n8n esta encendido en esta PC: http://localhost:5678
echo La primera vez te pide crear tu usuario de n8n. Ese usuario solo existe en esta PC.
start "" http://localhost:5678
goto fin

:preguntar
echo n8n ya esta encendido: http://localhost:5678
choice /c SN /m "Apagarlo ahora? Tus flujos se conservan"
if errorlevel 2 goto fin
docker compose -f docker-compose.n8n.yml down
if errorlevel 1 (
  echo NO SE PUDO apagar n8n.
  set CODIGO=1
  goto fin
)
echo n8n apagado. Para encenderlo de nuevo: doble clic en n8n.bat

:fin
echo.
if not defined CECOM_SIN_PAUSA pause
exit /b %CODIGO%
