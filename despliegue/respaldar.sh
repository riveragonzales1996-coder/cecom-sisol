#!/usr/bin/env bash
# =====================================================================
# CECOM SISOL: respaldo de la base de datos (F1.9, D214).
# Usa el usuario cecom_backup, que solo puede leer. El servidor lo ejecuta todos los días a las
# 03:15 (/etc/cron.d/cecom) y guarda los últimos 7 días (D240) en /var/backups/cecom (solo root).
# A mano:  sudo cecom-respaldar
# =====================================================================
set -euo pipefail

DIR="${CECOM_DIR:-/opt/cecom-sisol}"
DESTINO="${CECOM_RESPALDOS:-/var/backups/cecom}"
DIAS="${CECOM_DIAS_RESPALDO:-7}"

cd "$DIR"
umask 077
mkdir -p "$DESTINO"
CLAVE="$(grep -E '^CECOM_DB_BACKUP_CLAVE=' .env | cut -d= -f2-)"
if [[ -z "$CLAVE" ]]; then
  echo "ERROR: falta CECOM_DB_BACKUP_CLAVE en $DIR/.env" >&2
  exit 1
fi

ARCHIVO="$DESTINO/cecom-$(date +%Y%m%d-%H%M%S).dump"
# La clave entra por la entrada estándar: no aparece en la lista de procesos del servidor.
# shellcheck disable=SC2016
printf '%s\n' "$CLAVE" | docker compose exec -T bd sh -c \
  'read -r PGPASSWORD; export PGPASSWORD; exec pg_dump -h 127.0.0.1 -U cecom_backup -d cecom -Fc' \
  >"$ARCHIVO.parcial"
if [[ ! -s "$ARCHIVO.parcial" ]]; then
  rm -f "$ARCHIVO.parcial"
  echo "ERROR: el respaldo salió vacío." >&2
  exit 1
fi
mv "$ARCHIVO.parcial" "$ARCHIVO"
find "$DESTINO" -maxdepth 1 -name 'cecom-*.dump' -mtime +"$DIAS" -delete
echo "$(date '+%F %T') respaldo listo: $ARCHIVO ($(stat -c %s "$ARCHIVO") bytes)"
