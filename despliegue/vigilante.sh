#!/usr/bin/env bash
# =====================================================================
# CECOM SISOL: vigilante del servidor (D241).
# El servidor lo ejecuta solo cada 2 minutos (/etc/cron.d/cecom), de día y de noche. Revisa:
#   1. Que Docker y las tres piezas del sistema (base, sistema y puerta HTTPS) estén encendidas.
#   2. Que el sistema responda (salud UP). Si deja de responder 8 minutos seguidos, lo reinicia.
#   3. Que la puerta HTTPS responda. Si falla 8 minutos seguidos con el sistema bien, la reinicia.
#   4. Que el disco no se llene: desde el 85 % borra lo que sobra de Docker (nunca datos).
#   5. Que el respaldo de la base sea de las últimas 30 horas.
#   6. Que al certificado HTTPS le queden más de 14 días (Caddy lo renueva solo a los 30).
# No reinicia más de 2 veces por hora la misma pieza: si no se arregla así, deja de insistir y
# pide revisión. Nunca borra datos, respaldos, fotos ni registros de la bitácora.
#
# Deja el resultado en https://DOMINIO/estado-servidor: «CECOM-OK» o «CECOM-REVISAR: …» con el
# nombre del problema (sin números ni datos de nadie). Google Cloud lo mira cada 5 minutos desde
# fuera y manda un correo si dice REVISAR o si no contesta (despliegue/crear-avisos-gcp.sh).
# Lo que hace queda en /var/log/cecom-vigilante.log.
#
# A mano:   sudo cecom-vigilante                    (una revisión ahora)
#           sudo cecom-vigilante --probar-aviso     (pide revisión 20 minutos, para probar el correo)
# =====================================================================
set -uo pipefail

DIR="${CECOM_DIR:-/opt/cecom-sisol}"
ESTADO="${CECOM_VIGILANTE_ESTADO:-/var/lib/cecom-vigilante}"
PUBLICO="${CECOM_ESTADO_PUBLICO:-$DIR/estado-servidor}"
RESPALDOS="${CECOM_RESPALDOS:-/var/backups/cecom}"
CANDADO_INSTALACION="${CECOM_CANDADO_INSTALACION:-/run/cecom-instalando}"
FALLAS_PARA_REINICIAR="${CECOM_FALLAS_PARA_REINICIAR:-4}" # 4 revisiones x 2 min = 8 min
MAX_REINICIOS_HORA="${CECOM_MAX_REINICIOS_HORA:-2}"
DISCO_LIMPIAR="${CECOM_DISCO_LIMPIAR:-85}"
DISCO_REVISAR="${CECOM_DISCO_REVISAR:-90}"
RESPALDO_HORAS="${CECOM_RESPALDO_HORAS:-30}"
CERT_DIAS="${CECOM_CERT_DIAS:-14}"

ahora() { date +%s; }
anotar() { printf '%s %s\n' "$(date '+%F %T')" "$*"; }

[[ $EUID -eq 0 ]] || {
  echo "ERROR: ejecútalo con sudo." >&2
  exit 1
}
install -d -m 0700 "$ESTADO"

if [[ "${1:-}" == "--probar-aviso" ]]; then
  MINUTOS="${2:-20}"
  [[ "$MINUTOS" =~ ^[0-9]{1,3}$ ]] || MINUTOS=20
  echo $(($(ahora) + MINUTOS * 60)) >"$ESTADO/prueba-hasta"
  anotar "PRUEBA: se pide revisión durante $MINUTOS minutos para comprobar que llega el correo."
  echo "Listo: durante $MINUTOS minutos el servidor dirá «CECOM-REVISAR: prueba»."
  echo "El correo de Google llega en unos 10 minutos; al terminar llega otro de «resuelto»."
fi

# Una sola revisión a la vez.
exec 9>"$ESTADO/.candado"
flock -n 9 || exit 0

# Mientras se instala o se actualiza el sistema, no se toca nada (hasta 90 minutos).
if [[ -f "$CANDADO_INSTALACION" ]] && (($(ahora) - $(stat -c %Y "$CANDADO_INSTALACION") < 5400)); then
  exit 0
fi

cd "$DIR" || {
  anotar "ERROR: no encuentro el sistema en $DIR."
  exit 1
}
dato_env() { grep -E "^$1=" .env 2>/dev/null | head -1 | cut -d= -f2-; }
DOMINIO="$(dato_env CECOM_DOMINIO)"
TLS="$(dato_env CECOM_TLS)"

PROBLEMAS=()
problema() {
  local p
  for p in "${PROBLEMAS[@]}"; do [[ "$p" == "$1" ]] && return; done
  PROBLEMAS+=("$1")
}

# Contadores que sobreviven entre revisiones (archivos en $ESTADO).
leer() { cat "$ESTADO/$1" 2>/dev/null || echo 0; }
guardar() { echo "$2" >"$ESTADO/$1"; }

# ¿Puede reiniciarse esta pieza ahora? (no más de MAX_REINICIOS_HORA en la última hora)
puede_reiniciar() {
  local archivo="$ESTADO/reinicios-$1" limite n
  limite=$(($(ahora) - 3600))
  touch "$archivo"
  awk -v l="$limite" '$1 >= l' "$archivo" >"$archivo.tmp" && mv "$archivo.tmp" "$archivo"
  n=$(wc -l <"$archivo")
  ((n < MAX_REINICIOS_HORA))
}
apuntar_reinicio() { ahora >>"$ESTADO/reinicios-$1"; }

# ------------------------------------------------------------------ 1. Docker y piezas
if ! docker info >/dev/null 2>&1 && puede_reiniciar docker; then
  anotar "Docker no responde: se reinicia Docker."
  apuntar_reinicio docker
  systemctl restart docker
  sleep 20
fi
if ! docker info >/dev/null 2>&1; then
  anotar "Docker sigue sin responder después de reiniciarlo."
  problema sistema
else
  ESTADOS="$(docker compose ps -a --format '{{.Service}} {{.State}}' 2>/dev/null)"
  for pieza in bd app web; do
    est="$(awk -v s="$pieza" '$1 == s { print $2 }' <<<"$ESTADOS")"
    [[ "$est" == running ]] && continue
    if puede_reiniciar "$pieza"; then
      anotar "La pieza «$pieza» estaba ${est:-sin crear}: se enciende."
      apuntar_reinicio "$pieza"
      docker compose up -d --no-build "$pieza" >/dev/null 2>&1 ||
        anotar "No se pudo encender «$pieza»."
    else
      anotar "La pieza «$pieza» sigue ${est:-sin crear} después de $MAX_REINICIOS_HORA intentos en la hora."
      problema sistema
    fi
  done
fi

# ------------------------------------------------------------------ 2. El sistema responde
APP_OK=0
if curl -fsS -m 10 http://127.0.0.1:8080/actuator/health 2>/dev/null | grep -q '"UP"'; then
  APP_OK=1
  guardar fallas-app 0
else
  n=$(($(leer fallas-app) + 1))
  guardar fallas-app "$n"
  if ((n >= FALLAS_PARA_REINICIAR)); then
    if puede_reiniciar app; then
      anotar "El sistema no responde hace $n revisiones: se reinicia."
      apuntar_reinicio app
      guardar fallas-app 0
      docker compose restart app >/dev/null 2>&1 || anotar "No se pudo reiniciar el sistema."
    else
      anotar "El sistema sigue sin responder después de $MAX_REINICIOS_HORA reinicios en la hora."
      problema sistema
    fi
  fi
fi

# ------------------------------------------------------------------ 3. Puerta HTTPS
OPC_TLS=()
[[ "$TLS" == internal ]] && OPC_TLS=(-k)
if [[ -n "$DOMINIO" && $APP_OK == 1 ]]; then
  if curl -fsS -m 10 "${OPC_TLS[@]}" --resolve "$DOMINIO:443:127.0.0.1" \
    "https://$DOMINIO/actuator/health" 2>/dev/null | grep -q '"UP"'; then
    guardar fallas-web 0
  else
    n=$(($(leer fallas-web) + 1))
    guardar fallas-web "$n"
    if ((n >= FALLAS_PARA_REINICIAR)); then
      if puede_reiniciar web; then
        anotar "La puerta HTTPS no responde hace $n revisiones: se reinicia."
        apuntar_reinicio web
        guardar fallas-web 0
        docker compose restart web >/dev/null 2>&1 || anotar "No se pudo reiniciar la puerta HTTPS."
      else
        anotar "La puerta HTTPS sigue sin responder después de $MAX_REINICIOS_HORA reinicios en la hora."
        problema https
      fi
    fi
  fi
fi

# ------------------------------------------------------------------ 4. Certificado
if [[ -n "$DOMINIO" && -n "$TLS" && "$TLS" != internal ]] && command -v openssl >/dev/null 2>&1; then
  FIN="$(openssl s_client -connect 127.0.0.1:443 -servername "$DOMINIO" </dev/null 2>/dev/null |
    openssl x509 -noout -enddate 2>/dev/null | cut -d= -f2-)"
  if [[ -n "$FIN" ]]; then
    DIAS=$((($(date -d "$FIN" +%s) - $(ahora)) / 86400))
    if ((DIAS < CERT_DIAS)); then
      [[ "$(leer aviso-cert)" == "$DIAS" ]] ||
        anotar "Al certificado HTTPS le quedan $DIAS días y no se ha renovado."
      guardar aviso-cert "$DIAS"
      problema certificado
    fi
  fi
fi

# ------------------------------------------------------------------ 5. Disco
uso_disco() { df -P / | awk 'NR == 2 { gsub("%", "", $5); print $5 }'; }
USO="$(uso_disco)"
if ((USO >= DISCO_LIMPIAR)) && (($(ahora) - $(leer limpieza) > 3600)); then
  guardar limpieza "$(ahora)"
  anotar "Disco al $USO %: se borra lo que sobra de Docker (copias viejas de programas)."
  docker image prune -f >/dev/null 2>&1 || true
  docker builder prune -f >/dev/null 2>&1 || true
  journalctl --vacuum-size=200M >/dev/null 2>&1 || true
  USO="$(uso_disco)"
  anotar "Disco después de limpiar: $USO %."
fi
((USO >= DISCO_REVISAR)) && problema disco

# ------------------------------------------------------------------ 6. Respaldo
ULTIMO="$(find "$RESPALDOS" -maxdepth 1 -name 'cecom-*.dump' -printf '%T@\n' 2>/dev/null | sort -n | tail -1)"
if [[ -z "$ULTIMO" ]] || (($(ahora) - ${ULTIMO%.*} > RESPALDO_HORAS * 3600)); then
  problema respaldo
fi

# ------------------------------------------------------------------ Prueba del aviso
if (($(leer prueba-hasta) > $(ahora))); then
  problema prueba
fi

# ------------------------------------------------------------------ Resultado
if ((${#PROBLEMAS[@]} == 0)); then
  RESULTADO="CECOM-OK"
else
  RESULTADO="CECOM-REVISAR: ${PROBLEMAS[*]}"
fi
ANTES="$(leer ultimo-resultado)"
if [[ "$RESULTADO" != "$ANTES" ]]; then
  [[ "$ANTES" == 0 ]] && ANTES="primera revisión"
  anotar "Estado: $RESULTADO (antes: $ANTES)"
elif [[ "$(date +%M)" == 00 ]]; then
  anotar "Revisión de la hora: $RESULTADO (disco $USO %)"
fi
guardar ultimo-resultado "$RESULTADO"

install -d -m 0755 "$PUBLICO"
printf '%s\nRevisado: %s (hora del servidor)\n' "$RESULTADO" "$(date '+%F %H:%M')" >"$PUBLICO/.estado.tmp"
chmod 644 "$PUBLICO/.estado.tmp"
mv -f "$PUBLICO/.estado.tmp" "$PUBLICO/estado.txt"
exit 0
