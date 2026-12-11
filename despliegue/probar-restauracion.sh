#!/usr/bin/env bash
# =====================================================================
# CECOM SISOL: comprueba que el último respaldo se puede restaurar (F1.9, D214; regla 9:
# «respaldos probados»). Lo restaura en una base temporal, compara la bitácora (que es de solo
# agregar) con la base real hasta el último registro del respaldo, y borra la base temporal.
# El servidor lo ejecuta los domingos a las 04:45. A mano:  sudo cecom-probar-restauracion
# =====================================================================
set -euo pipefail

DIR="${CECOM_DIR:-/opt/cecom-sisol}"
DESTINO="${CECOM_RESPALDOS:-/var/backups/cecom}"
PRUEBA=cecom_prueba_restauracion

cd "$DIR"
ULTIMO="$(find "$DESTINO" -maxdepth 1 -name 'cecom-*.dump' -printf '%T@ %p\n' 2>/dev/null | sort -n | tail -1 | cut -d' ' -f2-)"
if [[ -z "$ULTIMO" ]]; then
  echo "ERROR: no hay respaldos en $DESTINO" >&2
  exit 1
fi

valor() { grep -E "^$1=" .env | cut -d= -f2-; }
# Ejecuta una consulta en el contenedor de la base. La clave entra por la entrada estándar.
# Uso: sql USUARIO BASE CLAVE CONSULTA
sql() {
  # shellcheck disable=SC2016
  printf '%s\n' "$3" | docker compose exec -T bd sh -c \
    'read -r PGPASSWORD; export PGPASSWORD; exec psql -h 127.0.0.1 -X -q -v ON_ERROR_STOP=1 -U "$0" -d "$1" -Atc "$2"' \
    "$1" "$2" "$4"
}

SUPER="$(valor POSTGRES_SUPERUSUARIO_CLAVE)"
DUENO="$(valor CECOM_DB_OWNER_CLAVE)"

limpiar() {
  docker compose exec -T bd rm -f /tmp/prueba-restauracion.dump >/dev/null 2>&1 || true
  sql postgres postgres "$SUPER" "DROP DATABASE IF EXISTS $PRUEBA" >/dev/null 2>&1 || true
}
trap limpiar EXIT

sql postgres postgres "$SUPER" "DROP DATABASE IF EXISTS $PRUEBA"
sql postgres postgres "$SUPER" "CREATE DATABASE $PRUEBA OWNER cecom_owner"
docker compose cp "$ULTIMO" bd:/tmp/prueba-restauracion.dump >/dev/null
# shellcheck disable=SC2016
printf '%s\n' "$DUENO" | docker compose exec -T bd sh -c \
  'read -r PGPASSWORD; export PGPASSWORD; exec pg_restore -h 127.0.0.1 -U cecom_owner -d "$0" --no-owner --role=cecom_owner --exit-on-error /tmp/prueba-restauracion.dump' \
  "$PRUEBA"

# La bitácora solo crece: hasta el último registro del respaldo, la restaurada y la real deben
# ser idénticas (cantidad y huella de cada registro).
HASTA="$(sql cecom_owner "$PRUEBA" "$DUENO" "SELECT coalesce(max(id), 0) FROM bitacora")"
CONSULTA="SELECT count(*) || ':' || coalesce(md5(string_agg(encode(hash, 'hex'), '' ORDER BY id)), 'vacia') FROM bitacora WHERE id <= $HASTA"
REAL="$(sql cecom_owner cecom "$DUENO" "$CONSULTA")"
RESTAURADA="$(sql cecom_owner "$PRUEBA" "$DUENO" "$CONSULTA")"
MIGRACIONES="$(sql cecom_owner "$PRUEBA" "$DUENO" "SELECT count(*) FROM flyway_schema_history WHERE success")"

if [[ -n "$REAL" && "$REAL" == "$RESTAURADA" && "$MIGRACIONES" -gt 0 ]]; then
  echo "$(date '+%F %T') RESTAURACIÓN COMPROBADA: $(basename "$ULTIMO"), bitácora ${RESTAURADA%%:*} registros idénticos, $MIGRACIONES migraciones."
else
  echo "$(date '+%F %T') ERROR: la restauración no coincide (real $REAL, restaurada $RESTAURADA, migraciones $MIGRACIONES)." >&2
  exit 1
fi
