# CECOM SISOL - Crea una llave NUEVA para firmar la app de pruebas (D186). Se usa con doble clic en
# crear-llave-pruebas.bat.
#
# La llave se crea en esta PC, dentro de Docker y sin internet, y queda SOLO en tu portapapeles para
# que la pegues en GitHub (secreto FIRMA_PRUEBAS_P12). No se guarda en ningún archivo ni pasa por
# Claude. Solo se guarda su huella, que no es secreta, en huella-llave-pruebas.txt: con ella el
# filtro de GitHub comprueba que la app se firmó con esta llave y no con otra.

$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath $PSScriptRoot

# La misma imagen que ya usa CECOM (trae keytool). Sin comillas dobles dentro: PowerShell 5.1 las
# pasaría mal a Docker.
$imagen = 'eclipse-temurin:21-jre'
$sh = 'set -e; cd /tmp; ' +
  'keytool -genkeypair -alias pruebas -keyalg EC -groupname secp256r1 -sigalg SHA256withECDSA ' +
  '-validity 10950 -storetype PKCS12 -keystore k.p12 -storepass solo-pruebas -keypass solo-pruebas ' +
  '-dname CN=CECOM-Agente-pruebas,O=CECOM-SISOL,C=PE >/dev/null 2>&1; ' +
  'keytool -list -v -storetype PKCS12 -keystore k.p12 -storepass solo-pruebas 2>/dev/null | grep SHA256: ; ' +
  'printf LLAVE=; base64 -w0 k.p12; echo'

Write-Host 'Creando la llave nueva de la app de pruebas (tarda unos segundos)...'
$salida = @(docker run --rm --network none $imagen sh -c $sh)
if ($LASTEXITCODE -ne 0) {
  throw 'Docker no pudo crear la llave. Revisa que Docker Desktop esté abierto y vuelve a intentarlo.'
}

$llave = ''
$huella = ''
foreach ($linea in $salida) {
  if ($linea -like 'LLAVE=*') {
    $llave = $linea.Substring(6).Trim()
  } elseif ($linea -match 'SHA256:\s*([0-9A-F:]{95})') {
    $huella = $Matches[1]
  }
}
$salida = $null
if ($llave.Length -lt 500 -or $huella.Length -ne 95) {
  throw 'La llave no se creó bien. Vuelve a intentarlo.'
}

Set-Clipboard -Value $llave
$llave = $null
[System.IO.File]::WriteAllText((Join-Path $PSScriptRoot 'huella-llave-pruebas.txt'), $huella + "`r`n")

Write-Host ''
Write-Host 'Listo. La llave nueva quedó COPIADA en tu portapapeles.' -ForegroundColor Green
Write-Host 'Pégala (Ctrl+V) en GitHub, en el secreto FIRMA_PRUEBAS_P12, y pulsa "Add secret".'
Write-Host 'Después copia cualquier otra cosa, para que la llave no se quede en el portapapeles.'
Write-Host "Huella (no es secreta): $huella"
