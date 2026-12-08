<#
  CECOM SISOL - Modo de pruebas por Wi-Fi (D165).

  Uso normal: doble clic en  modo-wifi.bat
    - Si está apagado, lo enciende: abre a tu red local (Wi-Fi) SOLO las rutas de la app del
      celular, por el puerto 8081. La consola sigue respondiendo solo en esta PC.
    - Si está encendido, muestra la dirección y pregunta si lo apagas.
  Se apaga solo al reiniciar la PC, y también con instalar.bat o apagar.bat.

  CECOM_WIFI_ACCION=encender | apagar : sin preguntas (lo usan los filtros de GitHub).
  No envía nada a internet. Solo datos ficticios mientras esté encendido.
#>
$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'
Set-StrictMode -Version 2.0
Set-Location -LiteralPath $PSScriptRoot

# En Windows PowerShell 5.1 no existe $IsWindows: el -or se detiene antes de leerla.
$enWindows = ($PSVersionTable.PSVersion.Major -lt 6) -or $IsWindows
$compose = @('compose', '-f', 'docker-compose.yml', '-f', 'docker-compose.wifi.yml')
$puerto = 8081
$carpeta = Join-Path $PSScriptRoot 'app-pruebas'
$archivoApp = 'cecom-agente-pruebas.apk'

function Decir([string]$texto, [string]$color = 'Gray') { Write-Host $texto -ForegroundColor $color }

function Fallar([string]$texto) {
  Write-Host ''
  Write-Host "NO SE PUDO: $texto" -ForegroundColor Red
  exit 1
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

# Código HTTP de una dirección; 0 si nadie responde.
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

# Corre docker compose con los dos archivos (sistema + puerta Wi-Fi) mostrando lo que dice.
# Out-Host: lo que escribe Docker se muestra, pero no se mezcla con el código que devuelve.
function Docker-Compose([string[]]$argumentos) {
  $ErrorActionPreference = 'Continue'
  & docker @compose @argumentos | Out-Host
  $codigo = $LASTEXITCODE
  $ErrorActionPreference = 'Stop'
  return $codigo
}

function Puerta-Encendida {
  $ErrorActionPreference = 'Continue'
  $id = & docker @compose ps -q --status running puerta-wifi 2>$null
  $ErrorActionPreference = 'Stop'
  return -not [string]::IsNullOrWhiteSpace(($id | Out-String))
}

# Direcciones de esta PC en la red local (las que puede usar el celular).
function Direcciones-Locales {
  $lista = @()
  if ($enWindows) {
    try {
      $lista = @(Get-NetIPConfiguration -ErrorAction Stop |
        Where-Object { $null -ne $_.IPv4DefaultGateway -and $_.NetAdapter.Status -eq 'Up' } |
        ForEach-Object { $_.IPv4Address } | ForEach-Object { $_.IPAddress })
    } catch { $lista = @() }
  } else {
    try { $lista = @((& hostname -I) -split '\s+') } catch { $lista = @() }
  }
  return @($lista | Where-Object { $_ -match '^(10\.|192\.168\.|172\.(1[6-9]|2[0-9]|3[01])\.)' } | Select-Object -Unique)
}

# Windows: el cortafuegos debe dejar entrar al puerto 8081 desde la red privada (casa u oficina).
function Preparar-Windows {
  $regla = 'CECOM SISOL - pruebas por Wi-Fi (puerto 8081)'
  $existe = $false
  try { $existe = $null -ne (Get-NetFirewallRule -DisplayName $regla -ErrorAction Stop) } catch { $existe = $false }
  $publicas = @()
  try {
    $publicas = @(Get-NetConnectionProfile -ErrorAction Stop | Where-Object { [string]$_.NetworkCategory -eq 'Public' })
  } catch { $publicas = @() }
  $comandos = @()
  if (-not $existe) {
    $comandos += "New-NetFirewallRule -DisplayName '$regla' -Direction Inbound -Protocol TCP -LocalPort $puerto -Action Allow -Profile Private | Out-Null"
  }
  if ($publicas.Count -gt 0) {
    $nombres = (@($publicas | ForEach-Object { [string]$_.Name }) -join ', ')
    Decir "     Tu red ($nombres) está marcada como «Pública». En una red pública Windows no deja que el celular llegue a esta PC." 'Yellow'
    $respuesta = Read-Host '     ¿La marco como «Privada» (red de tu casa u oficina)? Escribe S y pulsa Enter'
    if ($respuesta -match '^[sS]') {
      foreach ($p in $publicas) { $comandos += "Set-NetConnectionProfile -InterfaceIndex $($p.InterfaceIndex) -NetworkCategory Private" }
    } else {
      Decir '     La red sigue como «Pública»: es probable que el celular no pueda conectarse.' 'Yellow'
    }
  }
  if ($comandos.Count -eq 0) {
    Decir '     El cortafuegos ya deja pasar el puerto 8081 en redes privadas.'
    return
  }
  Decir '     Windows te va a pedir permiso de administrador para ese ajuste. Pulsa «Sí».' 'Yellow'
  $codificado = [Convert]::ToBase64String([System.Text.Encoding]::Unicode.GetBytes(($comandos -join '; ')))
  try {
    $p = Start-Process -FilePath 'powershell.exe' -Verb RunAs -Wait -PassThru `
      -ArgumentList @('-NoProfile', '-ExecutionPolicy', 'Bypass', '-EncodedCommand', $codificado)
    if ($p.ExitCode -eq 0) {
      Decir '     Listo: el cortafuegos deja pasar el puerto 8081 solo en redes privadas.'
    } else {
      Decir '     Windows no terminó el ajuste del cortafuegos. Si el celular no conecta, avísale a Claude.' 'Yellow'
    }
  } catch {
    Decir '     No se dio el permiso de administrador: el celular quizá no pueda conectarse.' 'Yellow'
  }
}

function Mostrar-Direcciones {
  $ips = @(Direcciones-Locales)
  if ($ips.Count -eq 0) {
    Decir '  - No encontré la dirección de esta PC en tu red. ¿Está conectada al Wi-Fi o al router por cable?' 'Yellow'
  } else {
    foreach ($ip in $ips) { Decir "  - En tu celular (mismo Wi-Fi) abre el navegador en:  http://$($ip):$puerto" 'Cyan' }
    Decir '    Ahí descargas la app de pruebas y ves la dirección que debes escribir en la app.'
  }
  if (-not (Test-Path -LiteralPath (Join-Path $carpeta $archivoApp))) {
    Decir "  - Todavía no está la app en la carpeta app-pruebas ($archivoApp)." 'Yellow'
  }
  Decir '  - La consola sigue solo en esta PC: http://localhost:8080. No la abras desde otros equipos.'
  Decir '  - Usa solo datos ficticios mientras el modo Wi-Fi esté encendido.' 'Yellow'
  Decir '  - Para apagarlo: vuelve a hacer doble clic en modo-wifi.bat. También se apaga al reiniciar la PC.'
}

function Encender {
  Decir '1/4  Comprobando que el sistema esté encendido...'
  if ((Correr-Callado 'docker' @('info')) -ne 0) {
    Fallar 'Docker no responde. Abre Docker Desktop, espera a que diga "Engine running" y vuelve a intentar.'
  }
  if ((Codigo-Http 'http://127.0.0.1:8080/actuator/health') -ne 200) {
    Fallar 'el sistema no está encendido. Primero haz doble clic en instalar.bat y espera a que diga INSTALACIÓN CORRECTA.'
  }
  if (-not (Test-Path -LiteralPath $carpeta)) { [void](New-Item -ItemType Directory -Path $carpeta) }

  Decir '2/4  Encendiendo la puerta del modo Wi-Fi (solo las rutas del celular)...'
  if ((Docker-Compose @('up', '-d', '--no-deps', 'puerta-wifi')) -ne 0) {
    Fallar 'Docker no pudo encender la puerta del modo Wi-Fi. Copia el texto de arriba y pégaselo a Claude.'
  }

  Decir '3/4  Comprobando que solo pasen las rutas del celular...'
  $lista = $false
  for ($i = 0; $i -lt 30; $i++) {
    if ((Codigo-Http "http://127.0.0.1:$puerto/api/app/v1/version") -eq 200) { $lista = $true; break }
    Start-Sleep -Seconds 1
  }
  if (-not $lista) {
    [void](Docker-Compose @('logs', '--tail', '40', 'puerta-wifi'))
    [void](Docker-Compose @('rm', '--stop', '--force', 'puerta-wifi'))
    Fallar 'la puerta del modo Wi-Fi no respondió y se apagó. Copia el texto de arriba y pégaselo a Claude.'
  }
  foreach ($ruta in @('/api/v1/hora', '/ingreso.html', '/actuator/health')) {
    $codigo = Codigo-Http "http://127.0.0.1:$puerto$ruta"
    if ($codigo -ne 404) {
      [void](Docker-Compose @('rm', '--stop', '--force', 'puerta-wifi'))
      Fallar "la consola respondió por el puerto del modo Wi-Fi ($ruta, código $codigo). Se apagó por seguridad. Avísale a Claude."
    }
  }

  if ($enWindows) {
    Decir '4/4  Revisando el cortafuegos de Windows...'
    Preparar-Windows
  } else {
    Decir '4/4  No es Windows: no hay cortafuegos que revisar.'
  }

  Decir ''
  Decir 'MODO WI-FI ENCENDIDO' 'Green'
  Mostrar-Direcciones
}

function Apagar {
  Decir 'Apagando el modo Wi-Fi...'
  if ((Docker-Compose @('rm', '--stop', '--force', 'puerta-wifi')) -ne 0) {
    Fallar 'Docker no pudo apagar la puerta del modo Wi-Fi. Copia el texto de arriba y pégaselo a Claude.'
  }
  if ((Codigo-Http "http://127.0.0.1:$puerto/") -ne 0) {
    Fallar "el puerto $puerto sigue respondiendo. Haz doble clic en apagar.bat y avísale a Claude."
  }
  Decir ''
  Decir 'MODO WI-FI APAGADO' 'Green'
  Decir '  - El sistema sigue encendido y responde solo en esta PC: http://localhost:8080'
}

Decir ''
Decir '== CECOM SISOL: modo de pruebas por Wi-Fi ==' 'Cyan'
$accion = $env:CECOM_WIFI_ACCION
if ([string]::IsNullOrEmpty($accion)) {
  if (Puerta-Encendida) {
    Decir 'El modo Wi-Fi está ENCENDIDO: tu celular puede conectarse a esta PC.'
    $respuesta = Read-Host '¿Lo apagas? Escribe S y pulsa Enter (cualquier otra cosa lo deja encendido)'
    if ($respuesta -match '^[sS]') { $accion = 'apagar' } else { $accion = 'mostrar' }
  } else {
    $accion = 'encender'
  }
}
switch ($accion) {
  'encender' { Encender }
  'apagar' { Apagar }
  'mostrar' { Mostrar-Direcciones }
  default { Fallar "acción desconocida: $accion (usa encender o apagar)." }
}
exit 0
