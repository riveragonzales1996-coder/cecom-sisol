#!/usr/bin/env bash
# =====================================================================
# CECOM SISOL: crea el servidor en Google Cloud e instala el sistema (F1.9, D214).
# Se pega en Cloud Shell (el botón >_ arriba a la derecha de console.cloud.google.com):
#   bash <(curl -fsSL https://raw.githubusercontent.com/riveragonzales1996-coder/cecom-sisol/RAMA/despliegue/crear-servidor-gcp.sh) DOMINIO CORREO
# Crea, o reutiliza si ya existen: una IP fija, la regla del cortafuegos para HTTP y HTTPS, la
# copia diaria del disco (se guardan 14 días, en Santiago) y el servidor (e2-medium, Debian 12,
# 30 GB) en Santiago de Chile. Después entra al servidor y ejecuta despliegue/instalar-servidor.sh.
# La puerta de mantenimiento (SSH) solo se abre desde Google (IAP): para entrar hay que pasar por
# la cuenta de Google del proyecto. No queda abierta a internet (revisión del 12/12, hallazgo 135).
# Al final activa el aviso por correo de Google Cloud (despliegue/crear-avisos-gcp.sh, D241).
# Se puede volver a ejecutar: no duplica nada y actualiza el sistema.
# =====================================================================
set -euo pipefail

DOMINIO="${1:-}"
CORREO="${2:-}"
RAMA="${CECOM_RAMA:-main}"
REGION="${CECOM_REGION:-southamerica-west1}"
ZONA="${CECOM_ZONA:-${REGION}-a}"
NOMBRE=cecom-servidor
URL="https://raw.githubusercontent.com/riveragonzales1996-coder/cecom-sisol/$RAMA/despliegue/instalar-servidor.sh"

decir() { printf '\n== %s\n' "$*"; }
fallar() {
  printf '\nERROR: %s\n' "$*" >&2
  exit 1
}

[[ -n "$DOMINIO" && -n "$CORREO" ]] ||
  fallar "falta el dominio o el correo. Ejemplo: ... cecom-miempresa.com micorreo@gmail.com"
[[ "${DOMINIO,,}" =~ ^([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z]{2,}$ ]] ||
  fallar "el dominio «$DOMINIO» no es válido (ejemplo: cecom-miempresa.com)."
[[ "$CORREO" =~ ^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}$ ]] ||
  fallar "el correo «$CORREO» no es válido."
command -v gcloud >/dev/null 2>&1 ||
  fallar "esto se ejecuta en Cloud Shell (console.cloud.google.com, botón >_ arriba a la derecha)."

PROYECTO="$(gcloud config get-value project 2>/dev/null || true)"
if [[ -z "$PROYECTO" || "$PROYECTO" == "(unset)" ]]; then
  PROYECTO="$(gcloud projects list --format='value(projectId)' --limit 1 2>/dev/null || true)"
  [[ -n "$PROYECTO" ]] || fallar "no hay ningún proyecto. Crea uno en console.cloud.google.com y vuelve a pegar el comando."
  gcloud config set project "$PROYECTO" >/dev/null
fi
echo "Proyecto de Google Cloud: $PROYECTO"

decir "1/6 Activando el servicio de servidores (Compute Engine; puede tardar 1 o 2 minutos)"
gcloud services enable compute.googleapis.com ||
  fallar "no se pudo activar Compute Engine. Revisa que el proyecto tenga la facturación de la prueba gratuita."

decir "2/6 Dirección fija (IP) del servidor"
if ! gcloud compute addresses describe cecom-ip --region "$REGION" >/dev/null 2>&1; then
  gcloud compute addresses create cecom-ip --region "$REGION" --description "CECOM SISOL"
fi
IP="$(gcloud compute addresses describe cecom-ip --region "$REGION" --format='value(address)')"
echo "IP fija: $IP"

decir "3/6 Cortafuegos: HTTP y HTTPS hacia el servidor; SSH solo desde Google (IAP)"
if ! gcloud compute firewall-rules describe cecom-web >/dev/null 2>&1; then
  gcloud compute firewall-rules create cecom-web --network default --direction INGRESS \
    --allow tcp:80,tcp:443,udp:443 --target-tags cecom-web \
    --description "CECOM SISOL: HTTPS (y HTTP solo para redirigir a HTTPS)"
fi
gcloud services enable iap.googleapis.com ||
  fallar "no se pudo activar el acceso por Google (IAP)."
if ! gcloud compute firewall-rules describe cecom-ssh-iap >/dev/null 2>&1; then
  gcloud compute firewall-rules create cecom-ssh-iap --network default --direction INGRESS \
    --allow tcp:22 --source-ranges 35.235.240.0/20 \
    --description "CECOM SISOL: SSH solo por IAP (Cloud Shell con la cuenta de Google)"
fi
# Las reglas que trae Google por defecto dejan SSH y escritorio remoto abiertos a todo internet.
for regla in default-allow-ssh default-allow-rdp; do
  if gcloud compute firewall-rules describe "$regla" >/dev/null 2>&1; then
    gcloud compute firewall-rules delete "$regla" --quiet
  fi
done

decir "4/6 Servidor (e2-medium, Debian 12, 30 GB) con copia diaria del disco"
if ! gcloud compute resource-policies describe cecom-copia-diaria --region "$REGION" >/dev/null 2>&1; then
  gcloud compute resource-policies create snapshot-schedule cecom-copia-diaria --region "$REGION" \
    --max-retention-days 14 --on-source-disk-delete keep-auto-snapshots \
    --daily-schedule --start-time 08:00 --storage-location "$REGION" \
    --description "CECOM SISOL: copia diaria del disco, 03:00 hora de Lima, 14 días"
fi
if ! gcloud compute instances describe "$NOMBRE" --zone "$ZONA" >/dev/null 2>&1; then
  gcloud compute instances create "$NOMBRE" --zone "$ZONA" --machine-type e2-medium \
    --image-family debian-12 --image-project debian-cloud \
    --boot-disk-size 30GB --boot-disk-type pd-balanced \
    --address "$IP" --tags cecom-web \
    --shielded-secure-boot --shielded-vtpm --shielded-integrity-monitoring
fi
if ! gcloud compute disks describe "$NOMBRE" --zone "$ZONA" --format='value(resourcePolicies)' | grep -q cecom-copia-diaria; then
  gcloud compute disks add-resource-policies "$NOMBRE" --zone "$ZONA" --resource-policies cecom-copia-diaria ||
    echo "AVISO: no se pudo activar la copia diaria del disco. Dile a Claude."
fi

decir "5/6 Instalando el sistema dentro del servidor (de 10 a 20 minutos; no cierres esta ventana)"
for _ in $(seq 1 12); do
  if gcloud compute ssh "$NOMBRE" --zone "$ZONA" --tunnel-through-iap --quiet --command true >/dev/null 2>&1; then break; fi
  sleep 15
done
# La instalación sigue en el servidor aunque se cierre esta ventana; aquí solo se va mostrando.
gcloud compute ssh "$NOMBRE" --zone "$ZONA" --tunnel-through-iap --quiet --command "umask 077; \
curl -fsSL '$URL' -o /tmp/instalar-servidor.sh && : > /tmp/cecom-instalacion.log && \
{ sudo env CECOM_RAMA='$RAMA' setsid nohup bash /tmp/instalar-servidor.sh '$DOMINIO' '$CORREO' \
>> /tmp/cecom-instalacion.log 2>&1 < /dev/null & } && tail -n +1 -f --pid=\$! /tmp/cecom-instalacion.log"

decir "6/6 Aviso por correo si el servidor deja de responder (D241)"
AVISOS="https://raw.githubusercontent.com/riveragonzales1996-coder/cecom-sisol/$RAMA/despliegue/crear-avisos-gcp.sh"
if ! bash <(curl -fsSL "$AVISOS") "$DOMINIO" "$CORREO"; then
  echo "AVISO: no se pudo activar el aviso por correo; el sistema funciona igual. Dile a Claude."
fi

echo
echo "Si esta ventana se cerró antes del final, la instalación sigue en el servidor. Para ver cómo va:"
echo "  gcloud compute ssh $NOMBRE --zone $ZONA --tunnel-through-iap --command 'tail -n 30 /tmp/cecom-instalacion.log'"
echo
echo "Si todavía no lo hiciste: en la página donde compraste el dominio, crea un registro A:"
echo "   Tipo: A    Nombre: @ (o vacío)    Valor: $IP"
