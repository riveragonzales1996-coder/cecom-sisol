#!/usr/bin/env bash
# =====================================================================
# CECOM SISOL: aviso por correo si el servidor deja de responder o pide revisión (D241).
# Se pega en Cloud Shell (también lo llama crear-servidor-gcp.sh al terminar de instalar):
#   bash <(curl -fsSL https://raw.githubusercontent.com/riveragonzales1996-coder/cecom-sisol/RAMA/despliegue/crear-avisos-gcp.sh) DOMINIO CORREO
# Crea en Google Cloud (Cloud Monitoring), o actualiza si ya existen:
#   - el canal de correo hacia CORREO;
#   - dos revisiones desde fuera, cada 5 minutos y desde varios países:
#       «CECOM sistema»: https://DOMINIO/actuator/health debe decir "UP" (con certificado válido);
#       «CECOM vigilante»: https://DOMINIO/estado-servidor debe decir «CECOM-OK»;
#   - la regla que manda el correo si cualquiera de las dos falla 5 minutos seguidos desde dos
#     lugares o más (así un corte de segundos al actualizar no avisa). Al arreglarse llega otro
#     correo de «resuelto».
# Costo: las revisiones entran en lo gratis (1 millón al mes); la regla cuesta US$ 0,10 al mes por
# cada una de sus 2 condiciones (US$ 0,20 al mes).
# Se puede volver a ejecutar: no duplica nada.
# =====================================================================
set -euo pipefail

DOMINIO="${1:-}"
CORREO="${2:-}"
NOMBRE_SISTEMA="CECOM sistema"
NOMBRE_VIGILANTE="CECOM vigilante"
NOMBRE_REGLA="CECOM: el servidor no responde o pide revisión"

decir() { printf '\n== %s\n' "$*"; }
fallar() {
  printf '\nERROR: %s\n' "$*" >&2
  exit 1
}

[[ -n "$DOMINIO" && -n "$CORREO" ]] ||
  fallar "falta el dominio o el correo. Ejemplo: ... cecomcontrol.com micorreo@gmail.com"
DOMINIO="${DOMINIO,,}"
[[ "$DOMINIO" =~ ^([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z]{2,}$ ]] ||
  fallar "el dominio «$DOMINIO» no es válido."
[[ "$CORREO" =~ ^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}$ ]] ||
  fallar "el correo «$CORREO» no es válido."
command -v gcloud >/dev/null 2>&1 || fallar "esto se ejecuta en Cloud Shell."
command -v python3 >/dev/null 2>&1 || fallar "falta python3 (Cloud Shell lo trae)."

PROYECTO="$(gcloud config get-value project 2>/dev/null || true)"
[[ -n "$PROYECTO" && "$PROYECTO" != "(unset)" ]] ||
  fallar "no hay proyecto elegido. Ejecuta primero crear-servidor-gcp.sh."
echo "Proyecto de Google Cloud: $PROYECTO"

decir "1/4 Activando Cloud Monitoring (puede tardar 1 minuto)"
gcloud services enable monitoring.googleapis.com ||
  fallar "no se pudo activar Cloud Monitoring."

API="https://monitoring.googleapis.com/v3/projects/$PROYECTO"
TOKEN="$(gcloud auth print-access-token)"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
# Llama a la API de Cloud Monitoring. Uso: api MÉTODO URL [ARCHIVO_JSON]; deja la respuesta en $TMP/r.
api() {
  local datos=()
  [[ -n "${3:-}" ]] && datos=(--data-binary "@$3")
  local codigo
  codigo="$(curl -sS -o "$TMP/r" -w '%{http_code}' -X "$1" "$2" \
    -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' "${datos[@]}")"
  if [[ "$codigo" != 2* ]]; then
    cat "$TMP/r" >&2
    fallar "Google respondió $codigo en $1 $2"
  fi
}
# Lee la respuesta guardada con un pequeño programa de Python que recibe la respuesta por la entrada.
py() { python3 -c "$1" "${@:2}" <"$TMP/r"; }

decir "2/4 Canal de correo hacia $CORREO"
api GET "$API/notificationChannels?pageSize=200"
CANAL="$(py 'import json, sys
for c in json.load(sys.stdin).get("notificationChannels", []):
    if c.get("type") == "email" and c.get("labels", {}).get("email_address", "").lower() == sys.argv[1].lower():
        print(c["name"]); break' "$CORREO")"
if [[ -z "$CANAL" ]]; then
  python3 -c 'import json, sys
print(json.dumps({"type": "email", "displayName": "CECOM avisos (" + sys.argv[1] + ")",
                  "labels": {"email_address": sys.argv[1]}}))' "$CORREO" >"$TMP/canal.json"
  api POST "$API/notificationChannels" "$TMP/canal.json"
  CANAL="$(py 'import json, sys; print(json.load(sys.stdin)["name"])')"
  echo "Canal creado."
else
  echo "El canal ya existía."
fi

decir "3/4 Revisiones desde fuera cada 5 minutos"
api GET "$API/uptimeCheckConfigs?pageSize=200"
cp "$TMP/r" "$TMP/revisiones.json"
# Devuelve el nombre de la revisión; la crea si no existe. Uso: revision NOMBRE RUTA TEXTO_ESPERADO
revision() {
  local nombre
  nombre="$(python3 -c 'import json, sys
for c in json.load(open(sys.argv[1])).get("uptimeCheckConfigs", []):
    if c.get("displayName") == sys.argv[2]:
        print(c["name"]); break' "$TMP/revisiones.json" "$1")"
  if [[ -n "$nombre" ]]; then
    echo "$nombre"
    return
  fi
  python3 -c 'import json, sys
nombre, ruta, texto, dominio, proyecto = sys.argv[1:6]
print(json.dumps({
    "displayName": nombre,
    "monitoredResource": {"type": "uptime_url", "labels": {"host": dominio, "project_id": proyecto}},
    "httpCheck": {"path": ruta, "port": 443, "useSsl": True, "validateSsl": True, "requestMethod": "GET"},
    "period": "300s",
    "timeout": "10s",
    "contentMatchers": [{"content": texto, "matcher": "CONTAINS_STRING"}],
}))' "$1" "$2" "$3" "$DOMINIO" "$PROYECTO" >"$TMP/revision.json"
  api POST "$API/uptimeCheckConfigs" "$TMP/revision.json"
  py 'import json, sys; print(json.load(sys.stdin)["name"])'
}
REV_SISTEMA="$(revision "$NOMBRE_SISTEMA" /actuator/health '"UP"')"
REV_VIGILANTE="$(revision "$NOMBRE_VIGILANTE" /estado-servidor CECOM-OK)"
echo "Revisión del sistema:   ${REV_SISTEMA##*/}"
echo "Revisión del vigilante: ${REV_VIGILANTE##*/}"

decir "4/4 Regla del correo"
python3 -c 'import json, sys
nombre, canal, rev_sis, rev_vig, dominio = sys.argv[1:6]
def condicion(titulo, revision):
    return {"displayName": titulo, "conditionThreshold": {
        "filter": ("metric.type=\"monitoring.googleapis.com/uptime_check/check_passed\" "
                   "AND resource.type=\"uptime_url\" "
                   "AND metric.label.\"check_id\"=\"" + revision.rsplit("/", 1)[1] + "\""),
        "aggregations": [{"alignmentPeriod": "1200s", "perSeriesAligner": "ALIGN_NEXT_OLDER",
                          "crossSeriesReducer": "REDUCE_COUNT_FALSE",
                          "groupByFields": ["resource.label.\"project_id\"", "resource.label.\"host\""]}],
        "comparison": "COMPARISON_GT", "thresholdValue": 1,
        "duration": "300s", "trigger": {"count": 1}}}
texto = ("**El servidor de CECOM necesita revisión.**\n\n"
         "- Si falla «La consola no responde»: https://" + dominio + " no abre o su certificado no vale.\n"
         "- Si falla «El vigilante pide revisión»: abre https://" + dominio + "/estado-servidor y mira "
         "la palabra después de CECOM-REVISAR (sistema, https, certificado, disco, respaldo o prueba).\n\n"
         "El vigilante ya intentó arreglarlo solo (reinicia hasta 2 veces por hora). "
         "Reenvía este correo a Claude, o pega en Cloud Shell:\n\n"
         "gcloud compute ssh cecom-servidor --zone southamerica-west1-a --tunnel-through-iap "
         "--command \"sudo tail -n 40 /var/log/cecom-vigilante.log\"\n\n"
         "y pásale lo que salga. Cuando se arregle llegará otro correo de «resuelto».")
print(json.dumps({
    "displayName": nombre,
    "combiner": "OR",
    "conditions": [condicion("La consola no responde", rev_sis),
                   condicion("El vigilante pide revisión", rev_vig)],
    "notificationChannels": [canal],
    "alertStrategy": {"autoClose": "3600s"},
    "documentation": {"mimeType": "text/markdown", "subject": "CECOM: revisar el servidor",
                      "content": texto},
    "enabled": True,
}))' "$NOMBRE_REGLA" "$CANAL" "$REV_SISTEMA" "$REV_VIGILANTE" "$DOMINIO" >"$TMP/regla.json"
api GET "$API/alertPolicies?pageSize=200"
REGLA="$(py 'import json, sys
for p in json.load(sys.stdin).get("alertPolicies", []):
    if p.get("displayName") == sys.argv[1]:
        print(p["name"]); break' "$NOMBRE_REGLA")"
if [[ -z "$REGLA" ]]; then
  api POST "$API/alertPolicies" "$TMP/regla.json"
  echo "Regla creada."
else
  # Sin lista de campos, Google reemplaza la regla entera por la nueva (por si cambió el correo).
  api PATCH "https://monitoring.googleapis.com/v3/$REGLA" "$TMP/regla.json"
  echo "La regla ya existía: actualizada."
fi

echo
echo "=========================================================="
echo " Aviso por correo listo."
echo "  - Llega a: $CORREO (revisa también la carpeta de spam la primera vez)."
echo "  - Cuándo: si https://$DOMINIO no responde, o si el vigilante pide revisión,"
echo "    durante 5 minutos seguidos. Tarda unos 10 minutos en llegar."
echo "  - Para probarlo (opcional): pega en Cloud Shell"
echo "      gcloud compute ssh cecom-servidor --zone southamerica-west1-a --tunnel-through-iap --command 'sudo cecom-vigilante --probar-aviso'"
echo "    Te llega un correo en unos 10 minutos y otro de «resuelto» unos 20 minutos después."
echo "=========================================================="
echo "== AVISOS OK =="
