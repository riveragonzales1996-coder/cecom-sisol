#!/usr/bin/env bash
# Corre todas las pruebas del mockup (consola y app). Necesita Node.js.
# Uso:  bash docs/mockup/pruebas/correr.sh
set -euo pipefail
cd "$(dirname "$0")"
node plantilla.js ../Main.dc.html main | tail -1
node plantilla.js ../App.dc.html app | tail -1
node consola_funciones.js ../Main.dc.html
node consola_coherencia.js ../Main.dc.html
node app_funciones.js ../App.dc.html
echo "MOCKUP: todas las pruebas pasaron"
