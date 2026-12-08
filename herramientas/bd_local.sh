#!/bin/bash
# =====================================================================
# Base de datos DESECHABLE para probar las migraciones en el entorno de
# trabajo de Claude (Linux, con PostgreSQL 16 instalado). No se usa en la
# PC del usuario ni en el servidor: ahí la base la crea Docker.
#
# Uso:  bash herramientas/bd_local.sh
#       python3 -I db/pruebas/probar_bd.py --host /tmp/pgsock --port 55432
#
# Hace lo mismo que el filtro «BD» de GitHub: borra la base anterior, crea
# los usuarios con db/init, aplica todas las migraciones y los datos de
# ejemplo. Los accesos son sin clave y solo por un archivo local (no hay
# puerto de red abierto).
# =====================================================================
set -e
RAIZ="$(cd "$(dirname "$0")/.." && pwd)"
BIN=/usr/lib/postgresql/16/bin
DATOS=/tmp/pgdata
ENCHUFE=/tmp/pgsock
PUERTO=55432

su postgres -c "$BIN/pg_ctl -D $DATOS stop -m fast" >/dev/null 2>&1 || true
rm -rf "$DATOS" "$ENCHUFE"
mkdir -p "$ENCHUFE"
chown postgres "$ENCHUFE"
su postgres -c "$BIN/initdb -D $DATOS -A trust -U postgres" >/dev/null
su postgres -c "$BIN/pg_ctl -D $DATOS -o '-p $PUERTO -k $ENCHUFE -c listen_addresses=' -l /tmp/pg.log start" >/dev/null
sleep 2

P="psql -X -q -h $ENCHUFE -p $PUERTO"
$P -U postgres -d postgres -v owner_pass=o -v app_pass=a -v backup_pass=b -f "$RAIZ/db/init/00_roles.sql" >/dev/null
$P -U postgres -d postgres -f "$RAIZ/db/init/01_endurecer.sql" >/dev/null
for f in $(ls "$RAIZ"/src/main/resources/db/migration/V*.sql | sort -V) \
         $(LC_ALL=C ls "$RAIZ"/src/main/resources/db/dev-data/R__*.sql); do
  $P -U cecom_owner -d cecom -v ON_ERROR_STOP=1 -1 -f "$f" >/dev/null
done
echo "Base local lista en $ENCHUFE (puerto $PUERTO)."
