#!/usr/bin/env bash
# =====================================================================
# CECOM SISOL: instala (o actualiza) el sistema en un servidor Linux en internet (F1.9, D214).
# Probado con Debian 12. Deja:
#   - el sistema en modo producción (sin datos ficticios ni simulador);
#   - HTTPS con certificado automático (Caddy) para el dominio;
#   - respaldo diario de la base (03:15, se guardan 7 días) y prueba semanal de restauración;
#   - el vigilante (D241): cada 2 minutos revisa el sistema, lo reinicia si se cuelga y publica
#     https://DOMINIO/estado-servidor para el aviso por correo de Google Cloud;
#   - actualizaciones de seguridad automáticas y registros de Docker con tope de tamaño.
#
# Uso, como administrador del servidor:
#   sudo bash instalar-servidor.sh DOMINIO CORREO
# Volver a ejecutarlo ACTUALIZA el sistema a la última versión de la rama y conserva las claves.
#
# Las claves se crean aquí, al azar, en /opt/cecom-sisol/.env (solo las lee root). Nunca pasan
# por el chat ni por GitHub.
# Variables para las pruebas automáticas: CECOM_DIR (usar un código ya descargado),
# CECOM_SIN_PAQUETES=1 (no instalar paquetes), CECOM_TLS_INTERNO=1 (certificado interno).
# =====================================================================
set -euo pipefail

DOMINIO="${1:-}"
CORREO="${2:-}"
REPO="https://github.com/riveragonzales1996-coder/cecom-sisol.git"
RAMA="${CECOM_RAMA:-main}"
DIR="${CECOM_DIR:-/opt/cecom-sisol}"

decir() { printf '\n== %s\n' "$*"; }
fallar() {
  printf '\nERROR: %s\n' "$*" >&2
  printf '== FIN CON ERROR ==\n'
  exit 1
}

[[ $EUID -eq 0 ]] || fallar "ejecútalo con sudo."
DOMINIO="${DOMINIO,,}"
[[ "$DOMINIO" =~ ^([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z]{2,}$ ]] ||
  fallar "el dominio «$DOMINIO» no es válido (ejemplo: cecom-miempresa.com)."
[[ "$CORREO" =~ ^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}$ ]] ||
  fallar "el correo «$CORREO» no es válido."
TLS="$CORREO"
if [[ "${CECOM_TLS_INTERNO:-0}" == 1 ]]; then TLS=internal; fi

# Mientras dura la instalación, el vigilante (D241) no reinicia nada.
CANDADO=/run/cecom-instalando
touch "$CANDADO"
trap 'rm -f "$CANDADO"' EXIT

# ------------------------------------------------------------------ 1. Paquetes
decir "1/7 Paquetes, Docker y actualizaciones automáticas de seguridad"
if [[ "${CECOM_SIN_PAQUETES:-0}" != 1 ]]; then
  export DEBIAN_FRONTEND=noninteractive
  apt-get update -q
  apt-get install -y -q ca-certificates curl git python3 unattended-upgrades openssl logrotate
  if ! command -v docker >/dev/null 2>&1; then
    # shellcheck disable=SC1091
    . /etc/os-release
    install -m 0755 -d /etc/apt/keyrings
    curl -fsSL "https://download.docker.com/linux/${ID}/gpg" -o /etc/apt/keyrings/docker.asc
    chmod a+r /etc/apt/keyrings/docker.asc
    echo "deb [arch=$(dpkg --print-architecture) signed-by=/etc/apt/keyrings/docker.asc] https://download.docker.com/linux/${ID} ${VERSION_CODENAME} stable" \
      >/etc/apt/sources.list.d/docker.list
    apt-get update -q
    apt-get install -y -q docker-ce docker-ce-cli containerd.io docker-buildx-plugin docker-compose-plugin
  fi
  # Parches de seguridad del sistema operativo, todos los días, sin intervención.
  printf 'APT::Periodic::Update-Package-Lists "1";\nAPT::Periodic::Unattended-Upgrade "1";\n' \
    >/etc/apt/apt.conf.d/20auto-upgrades
  # Registros de Docker con tope de tamaño: no llenan el disco.
  if [[ ! -f /etc/docker/daemon.json ]]; then
    printf '{\n  "log-driver": "json-file",\n  "log-opts": { "max-size": "10m", "max-file": "5" }\n}\n' \
      >/etc/docker/daemon.json
    systemctl restart docker
  fi
  timedatectl set-timezone America/Lima 2>/dev/null || true
fi
if ! command -v docker >/dev/null 2>&1 || ! docker compose version >/dev/null 2>&1; then
  fallar "falta Docker con «docker compose»."
fi

# ------------------------------------------------------------------ 2. Código
decir "2/7 Código del sistema (rama $RAMA)"
if [[ -n "${CECOM_DIR:-}" ]]; then
  [[ -f "$DIR/docker-compose.yml" ]] || fallar "no encuentro el sistema en $DIR."
  echo "Se usa el código que ya está en $DIR."
elif [[ -d "$DIR/.git" ]]; then
  git -C "$DIR" fetch -q --depth 1 origin "$RAMA"
  git -C "$DIR" checkout -q -f -B "$RAMA" FETCH_HEAD
  echo "Versión: $(git -C "$DIR" log -1 --format='%h %s' | cut -c1-90)"
else
  git clone -q --depth 1 --branch "$RAMA" "$REPO" "$DIR"
  echo "Versión: $(git -C "$DIR" log -1 --format='%h %s' | cut -c1-90)"
fi
cd "$DIR"

# ------------------------------------------------------------------ 3. Claves
decir "3/7 Claves (archivo .env: solo lo lee el administrador del servidor)"
# Letras y números al azar con el generador seguro del sistema (sin 0/O ni 1/l/I, que se confunden).
clave() {
  python3 -c 'import secrets, sys
a = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789"
print("".join(secrets.choice(a) for _ in range(int(sys.argv[1]))))' "${1:-40}"
}
NUEVO=0
if [[ ! -f .env ]]; then
  NUEVO=1
  (
    umask 077
    {
      echo "# Creado por instalar-servidor.sh el $(date '+%F %T'). NO lo subas a GitHub ni lo envíes por"
      echo "# chat, WhatsApp o correo. Sin estas claves no se puede abrir la base de datos."
      echo "COMPOSE_FILE=docker-compose.yml:despliegue/docker-compose.servidor.yml"
      echo "SPRING_PROFILES_ACTIVE=prod"
      echo "CECOM_DOMINIO=$DOMINIO"
      echo "CECOM_TLS=$TLS"
      echo "POSTGRES_SUPERUSUARIO_CLAVE=$(clave)"
      echo "CECOM_DB_OWNER_CLAVE=$(clave)"
      echo "CECOM_DB_APP_CLAVE=$(clave)"
      echo "CECOM_DB_BACKUP_CLAVE=$(clave)"
      echo "# Primer administrador: su clave es temporal y el sistema obliga a cambiarla al entrar."
      echo "CECOM_ADMIN_USUARIO=admin.cecom"
      echo "CECOM_ADMIN_CLAVE_INICIAL=$(clave 16)"
      echo "CECOM_ESRI_CLAVE="
    } >.env
  )
  echo "Se creó el archivo .env con claves nuevas, largas y distintas."
else
  sed -i -e "s|^CECOM_DOMINIO=.*|CECOM_DOMINIO=$DOMINIO|" -e "s|^CECOM_TLS=.*|CECOM_TLS=$TLS|" .env
  echo "Ya existe el archivo .env: se conservan sus claves."
fi
chown root:root .env
chmod 600 .env
for k in POSTGRES_SUPERUSUARIO_CLAVE CECOM_DB_OWNER_CLAVE CECOM_DB_APP_CLAVE CECOM_DB_BACKUP_CLAVE CECOM_ADMIN_CLAVE_INICIAL; do
  v="$(grep -E "^$k=" .env | cut -d= -f2-)"
  [[ ${#v} -ge 12 ]] || fallar "la clave $k del archivo .env está vacía o es muy corta."
done

# Qué versión se instala (D284): el commit, el pull request que lo trajo y cuándo se unió. Se pasa al
# sistema al encenderlo y se ve en Configuración. Solo letras y números: nada del texto del commit.
# Si ya estaba encendida esta misma versión, se conserva la fecha en que se instaló.
V_DATOS="$(git -c safe.directory="$DIR" -C "$DIR" log -1 --format='%H%n%ct%n%s' 2>/dev/null || true)"
V_CODIGO="$(sed -n '1s/^\([0-9a-f]\{7\}\)[0-9a-f]*$/\1/p' <<<"$V_DATOS")"
V_APROBADA="$(sed -n '2s/^\([0-9]\{1,11\}\)$/\1/p' <<<"$V_DATOS")"
V_CAMBIO="$(sed -n -e '3s/^Merge pull request #\([0-9]\{1,7\}\) from .*/\1/p' -e '3s/^.*(#\([0-9]\{1,7\}\))$/\1/p' <<<"$V_DATOS" | head -1)"
V_INSTALADA=""
if [[ -n "$V_CODIGO" ]]; then
  V_ANTES="$(docker compose ps -aq app 2>/dev/null | head -1 | xargs -r docker inspect -f '{{range .Config.Env}}{{println .}}{{end}}' 2>/dev/null || true)"
  if grep -qx "CECOM_VERSION_CODIGO=$V_CODIGO" <<<"$V_ANTES"; then
    V_INSTALADA="$(sed -n 's/^CECOM_VERSION_INSTALADA=\([0-9]\{1,11\}\)$/\1/p' <<<"$V_ANTES")"
  fi
  V_INSTALADA="${V_INSTALADA:-$(date +%s)}"
fi
anotar() { # anotar NOMBRE VALOR: cambia esa línea de .env, o la agrega si no existe
  if grep -q "^$1=" .env; then
    sed -i "s|^$1=.*|$1=$2|" .env
  else
    [[ -z "$(tail -c 1 .env)" ]] || echo >>.env
    echo "$1=$2" >>.env
  fi
}
anotar CECOM_VERSION_CODIGO "$V_CODIGO"
anotar CECOM_VERSION_CAMBIO "$V_CAMBIO"
anotar CECOM_VERSION_APROBADA "$V_APROBADA"
anotar CECOM_VERSION_INSTALADA "$V_INSTALADA"

# ------------------------------------------------------------------ 4. Encender
decir "4/7 Encendiendo el sistema (la primera vez tarda de 5 a 15 minutos)"
# Carpeta del estado que publica el vigilante (D241); la puerta HTTPS la lee.
install -d -m 0755 estado-servidor
docker compose up -d --build --remove-orphans
# Caddy lee su configuración al arrancar: se reinicia para que tome la del código nuevo (corta
# HTTPS unos segundos). Revisión 12/12: antes un cambio del Caddyfile no se aplicaba.
docker compose up -d --force-recreate --no-deps web
LISTO=0
for _ in $(seq 1 90); do
  if curl -fsS -m 5 http://127.0.0.1:8080/actuator/health 2>/dev/null | grep -q '"UP"'; then
    LISTO=1
    break
  fi
  sleep 10
done
if [[ $LISTO != 1 ]]; then
  docker compose logs --tail 60 app || true
  fallar "el sistema no respondió en 15 minutos."
fi
echo "El sistema responde."

# ------------------------------------------------------------------ 5. Respaldo
decir "5/7 Respaldo diario de la base, prueba de restauración y vigilante"
install -m 0755 despliegue/respaldar.sh /usr/local/sbin/cecom-respaldar
install -m 0755 despliegue/probar-restauracion.sh /usr/local/sbin/cecom-probar-restauracion
install -m 0755 despliegue/vigilante.sh /usr/local/sbin/cecom-vigilante
cat >/etc/cron.d/cecom <<EOF
# CECOM SISOL (instalar-servidor.sh): respaldo diario, prueba semanal de restauración y
# vigilante cada 2 minutos (D241).
SHELL=/bin/bash
PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin
CECOM_DIR=$DIR
15 3 * * * root /usr/local/sbin/cecom-respaldar >> /var/log/cecom-respaldo.log 2>&1
45 4 * * 0 root /usr/local/sbin/cecom-probar-restauracion >> /var/log/cecom-respaldo.log 2>&1
*/2 * * * * root /usr/local/sbin/cecom-vigilante >> /var/log/cecom-vigilante.log 2>&1
EOF
chmod 644 /etc/cron.d/cecom
# Los registros del respaldo y del vigilante no crecen sin fin: se guardan 8 semanas.
cat >/etc/logrotate.d/cecom <<'EOF'
/var/log/cecom-respaldo.log /var/log/cecom-vigilante.log {
    weekly
    rotate 8
    compress
    missingok
    notifempty
}
EOF
chmod 644 /etc/logrotate.d/cecom
CECOM_DIR="$DIR" /usr/local/sbin/cecom-respaldar
CECOM_DIR="$DIR" /usr/local/sbin/cecom-probar-restauracion

# ------------------------------------------------------------------ 6. Página de la app
decir "6/7 Página para instalar la app de los agentes (https://$DOMINIO/app/)"
# Mientras no exista la llave real de la app, se publica la app de pruebas de la rama apk-pruebas
# (la deja el filtro de GitHub, firmada con la llave de pruebas). Se comprueba su huella. Si no se
# puede bajar, la página queda como estaba y el sistema sigue funcionando (D222).
APP_BASE="https://raw.githubusercontent.com/riveragonzales1996-coder/cecom-sisol/${CECOM_RAMA_APK:-apk-pruebas}"
APP_DIR="$DIR/descarga-app"
APP_TMP="$(mktemp -d)"
install -d -m 0755 "$APP_DIR"
APP_ESTADO="sin cambios"
if curl -fsSL -m 180 "$APP_BASE/cecom-agente-pruebas.apk" -o "$APP_TMP/app.apk" &&
  curl -fsSL -m 30 "$APP_BASE/cecom-agente-pruebas.apk.sha256" -o "$APP_TMP/app.sha256" &&
  curl -fsSL -m 30 "$APP_BASE/ORIGEN.txt" -o "$APP_TMP/origen.txt"; then
  ESPERADA="$(awk 'NR == 1 { print $1 }' "$APP_TMP/app.sha256")"
  HUELLA="$(sha256sum "$APP_TMP/app.apk" | awk '{ print $1 }')"
  if [[ "$ESPERADA" =~ ^[0-9a-f]{64}$ && "$HUELLA" == "$ESPERADA" ]]; then
    ORIGEN="$(sed -n 's/^Commit: \([0-9a-f]\{7\}\).*/\1/p' "$APP_TMP/origen.txt" | head -1)"
    ORIGEN="${ORIGEN:-?} · $(sed -n 's/^Compilada (UTC): //p' "$APP_TMP/origen.txt" | head -1 | tr -cd '0-9TZ:-')"
    install -m 0644 "$APP_TMP/app.apk" "$APP_DIR/cecom-agente-pruebas.apk"
    sed -e "s|__HUELLA__|$HUELLA|" -e "s|__ORIGEN__|$ORIGEN|" despliegue/descarga/index.html >"$APP_TMP/index.html"
    install -m 0644 "$APP_TMP/index.html" "$APP_DIR/index.html"
    APP_ESTADO="publicada ($ORIGEN)"
  else
    echo "AVISO: la huella de la app no coincide; no se publica."
  fi
else
  echo "AVISO: no se pudo bajar la app de GitHub; la página queda como estaba."
fi
rm -rf "$APP_TMP"
if [[ ! -f "$APP_DIR/index.html" ]]; then
  sed -e "s|__HUELLA__|-|" -e "s|__ORIGEN__|todavía no publicada|" despliegue/descarga/index.html >"$APP_DIR/index.html"
  chmod 644 "$APP_DIR/index.html"
fi
echo "App de los agentes: $APP_ESTADO"

# ------------------------------------------------------------------ 7. HTTPS
decir "7/7 Conexión segura (HTTPS)"
IP="$(curl -fsS -m 3 -H 'Metadata-Flavor: Google' \
  http://metadata.google.internal/computeMetadata/v1/instance/network-interfaces/0/access-configs/0/external-ip \
  2>/dev/null || true)"
APUNTA="$(getent ahostsv4 "$DOMINIO" 2>/dev/null | awk 'NR == 1 { print $1 }' || true)"
HTTPS=0
if [[ "$TLS" != internal ]]; then
  for _ in $(seq 1 12); do
    if curl -fsS -m 10 "https://$DOMINIO/actuator/health" 2>/dev/null | grep -q '"UP"'; then
      HTTPS=1
      break
    fi
    if [[ -n "$IP" && "$APUNTA" != "$IP" ]]; then break; fi
    sleep 10
  done
fi

# Primera revisión del vigilante, ya sin el candado de la instalación.
rm -f "$CANDADO"
CECOM_DIR="$DIR" /usr/local/sbin/cecom-vigilante >>/var/log/cecom-vigilante.log 2>&1 || true
VIGILANTE="$(head -1 "$DIR/estado-servidor/estado.txt" 2>/dev/null || echo 'sin resultado')"

echo
echo "=========================================================="
echo " CECOM SISOL instalado."
echo "  - Dirección: https://$DOMINIO"
if [[ $HTTPS == 1 ]]; then
  echo "  - HTTPS: funcionando, con certificado válido."
elif [[ "$TLS" == internal ]]; then
  echo "  - HTTPS: con certificado interno (solo para pruebas)."
else
  echo "  - HTTPS: todavía no. Falta que el dominio apunte a este servidor. En la página"
  echo "    donde compraste el dominio, crea un registro A:  nombre @ (o vacío)  ->  ${IP:-la IP del servidor}"
  if [[ -n "$APUNTA" ]]; then echo "    Hoy $DOMINIO apunta a $APUNTA."; fi
  echo "    Cuando apunte, el certificado se pide solo en unos minutos: no hay que volver a instalar."
fi
if [[ $NUEVO == 1 ]]; then
  echo "  - Usuario:        $(grep '^CECOM_ADMIN_USUARIO=' .env | cut -d= -f2-)"
  echo "  - Clave temporal: $(grep '^CECOM_ADMIN_CLAVE_INICIAL=' .env | cut -d= -f2-)"
  echo "    Anótala ahora: solo sirve la primera vez y el sistema te pedirá cambiarla."
  echo "    No la escribas en el chat."
else
  echo "  - El administrador ya existía: entra con tu propia clave."
fi
  echo "  - App de los agentes: https://$DOMINIO/app/ ($APP_ESTADO)"
echo "  - Respaldo diario a las 03:15 en /var/backups/cecom (7 días) y prueba de"
echo "    restauración los domingos (registro: /var/log/cecom-respaldo.log)."
echo "  - Vigilante cada 2 minutos: $VIGILANTE"
echo "    (https://$DOMINIO/estado-servidor; registro: /var/log/cecom-vigilante.log)."
echo "=========================================================="
echo "== FIN OK =="
