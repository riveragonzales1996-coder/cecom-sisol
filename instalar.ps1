<#
  CECOM SISOL - Instala y enciende el sistema en ESTA computadora (modo de prueba).

  Uso normal: doble clic en  instalar.bat
  Qué hace:
    1. Crea el archivo .env con claves largas, al azar y distintas (si aún no existe).
    2. Comprueba que Docker Desktop esté encendido.
    3. Descarga, compila y enciende la base de datos y el sistema.
    4. Verifica que el sistema responde y que está cerrado para quien no tiene sesión.

  -SoloPreparar : solo crea el archivo .env; no enciende nada.
  No envía nada a internet salvo las descargas que hace Docker.
#>
param([switch]$SoloPreparar)

$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'
Set-StrictMode -Version 2.0
Set-Location -LiteralPath $PSScriptRoot
if ($env:CECOM_SOLO_PREPARAR -eq '1') { $SoloPreparar = $true }

$rutaEnv = Join-Path $PSScriptRoot '.env'
$obligatorias = @('POSTGRES_SUPERUSUARIO_CLAVE', 'CECOM_DB_OWNER_CLAVE', 'CECOM_DB_APP_CLAVE', 'CECOM_DB_BACKUP_CLAVE')

function Decir([string]$texto, [string]$color = 'Gray') { Write-Host $texto -ForegroundColor $color }

function Fallar([string]$texto) {
  Write-Host ''
  Write-Host "NO SE PUDO INSTALAR: $texto" -ForegroundColor Red
  exit 1
}

# Clave al azar con el generador seguro del sistema operativo. Solo letras y números
# (sin 0/O ni 1/l, que se confunden) para que ningún símbolo rompa el archivo .env.
function Nueva-Clave([int]$largo = 40) {
  $alfabeto = 'ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789'
  $tope = 256 - (256 % $alfabeto.Length)
  $rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
  $sb = New-Object System.Text.StringBuilder
  $b = New-Object byte[] 1
  while ($sb.Length -lt $largo) {
    $rng.GetBytes($b)
    if ($b[0] -lt $tope) { [void]$sb.Append($alfabeto[$b[0] % $alfabeto.Length]) }
  }
  $rng.Dispose()
  return $sb.ToString()
}

function Leer-Env {
  $mapa = @{}
  foreach ($linea in [System.IO.File]::ReadAllLines($rutaEnv)) {
    $l = $linea.Trim()
    if ($l -eq '' -or $l.StartsWith('#')) { continue }
    $i = $l.IndexOf('=')
    if ($i -lt 1) { continue }
    $mapa[$l.Substring(0, $i).Trim()] = $l.Substring($i + 1).Trim()
  }
  return $mapa
}

# Ejecuta un programa sin mostrar su salida y devuelve su código (0 = bien).
function Correr-Callado([string]$programa, [string[]]$argumentos) {
  $salida = [System.IO.Path]::GetTempFileName()
  $errores = [System.IO.Path]::GetTempFileName()
  try {
    $p = Start-Process -FilePath $programa -ArgumentList $argumentos -NoNewWindow -Wait -PassThru `
      -RedirectStandardOutput $salida -RedirectStandardError $errores
    return $p.ExitCode
  } catch {
    return -1
  } finally {
    Remove-Item -LiteralPath $salida, $errores -Force -ErrorAction SilentlyContinue
  }
}

function Codigo-Http([string]$direccion) {
  try {
    $r = Invoke-WebRequest -Uri $direccion -UseBasicParsing -TimeoutSec 5
    return [int]$r.StatusCode
  } catch {
    $resp = $null
    try { $resp = $_.Exception.Response } catch { $resp = $null }
    if ($null -ne $resp) { return [int]$resp.StatusCode }
    return 0
  }
}

Decir ''
Decir '== CECOM SISOL: instalación en esta computadora (modo de prueba) ==' 'Cyan'

# ---------------------------------------------------------------- 1. Claves
if (-not (Test-Path -LiteralPath $rutaEnv)) {
  Decir '1/4  Creando el archivo .env con claves nuevas, largas y distintas...'
  $lineas = @(
    '# Creado por instalar.ps1. NO lo subas a GitHub ni lo envíes por chat, WhatsApp o correo.',
    '# Guarda una copia en tu gestor de contraseñas: sin estas claves no se puede abrir la base.',
    '',
    '# Superusuario de PostgreSQL (solo para crear los usuarios la primera vez)',
    "POSTGRES_SUPERUSUARIO_CLAVE=$(Nueva-Clave)",
    '',
    '# Usuarios de base de datos del sistema',
    "CECOM_DB_OWNER_CLAVE=$(Nueva-Clave)",
    "CECOM_DB_APP_CLAVE=$(Nueva-Clave)",
    "CECOM_DB_BACKUP_CLAVE=$(Nueva-Clave)",
    '',
    '# Primer administrador. Su clave es temporal: el sistema obliga a cambiarla al entrar.',
    'CECOM_ADMIN_USUARIO=admin.cecom',
    "CECOM_ADMIN_CLAVE_INICIAL=$(Nueva-Clave 16)",
    '',
    '# Clave de Esri. Vacía = mapas desactivados.',
    'CECOM_ESRI_CLAVE=',
    '',
    '# Perfil: dev en tu PC; prod en la nube',
    'SPRING_PROFILES_ACTIVE=dev'
  )
  $texto = ($lineas -join "`n") + "`n"
  [System.IO.File]::WriteAllText($rutaEnv, $texto, (New-Object System.Text.UTF8Encoding($false)))
  # Que solo tu usuario pueda leer el archivo de claves.
  if ($env:OS -eq 'Windows_NT') {
    $quien = $env:USERNAME
    if ($env:USERDOMAIN) { $quien = "$($env:USERDOMAIN)\$($env:USERNAME)" }
    [void](Correr-Callado 'icacls' @("`"$rutaEnv`"", '/inheritance:r', '/grant:r', "`"$($quien):(F)`""))
    # Si el ajuste dejó el archivo ilegible (no debería), se devuelve al permiso heredado.
    $legible = $true
    try { [void][System.IO.File]::ReadAllText($rutaEnv) } catch { $legible = $false }
    if (-not $legible) { [void](Correr-Callado 'icacls' @("`"$rutaEnv`"", '/reset')) }
  } else {
    [void](Correr-Callado 'chmod' @('600', $rutaEnv))
  }
} else {
  Decir '1/4  Ya existe un archivo .env: se conserva tal cual.'
}

$valores = Leer-Env
# Un .env antiguo no trae al primer administrador: se agrega, sin tocar lo demás.
$faltaAdmin = (-not $valores.ContainsKey('CECOM_ADMIN_USUARIO')) -or ($valores['CECOM_ADMIN_USUARIO'] -eq '') -or
  (-not $valores.ContainsKey('CECOM_ADMIN_CLAVE_INICIAL')) -or ($valores['CECOM_ADMIN_CLAVE_INICIAL'] -eq '')
if ($faltaAdmin) {
  $conservar = @([System.IO.File]::ReadAllLines($rutaEnv) | Where-Object { $_ -notmatch '^\s*CECOM_ADMIN_(USUARIO|CLAVE_INICIAL)\s*=' })
  $conservar += 'CECOM_ADMIN_USUARIO=admin.cecom'
  $conservar += "CECOM_ADMIN_CLAVE_INICIAL=$(Nueva-Clave 16)"
  [System.IO.File]::WriteAllText($rutaEnv, (($conservar -join "`n") + "`n"), (New-Object System.Text.UTF8Encoding($false)))
  $valores = Leer-Env
  Decir '     Se agregó el primer administrador al archivo .env.'
}
foreach ($k in $obligatorias) {
  if (-not $valores.ContainsKey($k) -or $valores[$k].Length -lt 12) {
    Fallar "en el archivo .env, la clave $k está vacía o es muy corta (mínimo 12 caracteres). Corrígela, o borra el archivo .env y vuelve a ejecutar para que se cree solo."
  }
}
$distintas = @($obligatorias | ForEach-Object { $valores[$_] } | Sort-Object -Unique)
if ($distintas.Count -ne $obligatorias.Count) {
  Fallar 'en el archivo .env hay claves repetidas. Cada una debe ser distinta.'
}

if ($SoloPreparar) {
  Decir ''
  Decir 'LISTO: el archivo .env está preparado. No se encendió nada (modo solo preparar).' 'Green'
  exit 0
}

# ---------------------------------------------------------------- 2. Docker
Decir '2/4  Comprobando que Docker Desktop esté encendido...'
if ((Correr-Callado 'docker' @('info')) -ne 0) {
  Fallar 'Docker no responde. Abre Docker Desktop, espera a que abajo a la izquierda diga "Engine running" y vuelve a hacer doble clic en instalar.bat.'
}

# ---------------------------------------------------------------- 3. Encender
Decir '3/4  Descargando, compilando y encendiendo. La primera vez tarda de 5 a 15 minutos...'
$ErrorActionPreference = 'Continue'
# --remove-orphans: si el modo de pruebas por Wi-Fi estaba encendido, se apaga (la instalación
# normal responde solo en esta PC).
& docker compose up -d --build --remove-orphans
$codigo = $LASTEXITCODE
$ErrorActionPreference = 'Stop'
if ($codigo -ne 0) {
  Fallar 'Docker no pudo encender el sistema. Copia el texto de arriba (sin el archivo .env) y pégaselo a Claude.'
}

# ---------------------------------------------------------------- 4. Verificar
Decir '4/4  Esperando a que el sistema responda (de 1 a 3 minutos)...'
$salud = 'http://127.0.0.1:8080/actuator/health'
$arriba = $false
for ($i = 0; $i -lt 100; $i++) {
  if ((Codigo-Http $salud) -eq 200) { $arriba = $true; break }
  Start-Sleep -Seconds 3
}
if (-not $arriba) {
  $ErrorActionPreference = 'Continue'
  & docker compose logs --tail 60 app
  $ErrorActionPreference = 'Stop'
  Fallar 'el sistema no respondió a tiempo. Copia el texto de arriba y pégaselo a Claude.'
}
$cerrado = Codigo-Http 'http://127.0.0.1:8080/api/v1/hora'
if ($cerrado -ne 401) {
  Fallar "se esperaba que el sistema rechazara a quien no tiene sesión (código 401) y respondió $cerrado. Avísale a Claude."
}

Decir ''
Decir 'INSTALACIÓN CORRECTA' 'Green'
Decir '  - Abre en tu navegador:  http://localhost:8080'
Decir "  - Usuario:        $($valores['CECOM_ADMIN_USUARIO'])"
Decir "  - Clave temporal: $($valores['CECOM_ADMIN_CLAVE_INICIAL'])"
Decir '    (solo sirve la primera vez: el sistema te pedirá elegir tu propia clave.'
Decir '     Si ya la cambiaste, entra con la tuya.)'
Decir '  - Sin sesión el sistema responde 401: está cerrado por defecto, como debe ser.'
Decir '  - Para apagar: doble clic en apagar.bat. Los datos de prueba se conservan.'
Decir '  - Para probar la app en un celular por el Wi-Fi: doble clic en modo-wifi.bat.'
Decir '  - No pongas datos reales de agentes en esta instalación de prueba.' 'Yellow'
exit 0
