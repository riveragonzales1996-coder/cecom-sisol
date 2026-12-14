# Guía: el sistema en internet (Google Cloud)

F1.9, primera parte (D214). Deja el sistema en un servidor de Google Cloud, en Santiago de Chile, con conexión segura (HTTPS), copia de seguridad diaria y su prueba de restauración. Tiempo: unos 30 minutos, casi todo de espera.

Lo que necesitas: tu cuenta de Google Cloud con la prueba gratuita activa y un dominio comprado.

## Paso 1: comprar el dominio

- Cómpralo en la tienda de dominios que prefieras. Un `.com` cuesta unos US$ 10 a 15 al año; un `.pe` cuesta más.
- Elige un nombre corto con el nombre de tu empresa, por ejemplo `cecom-miempresa.com`. Que no parezca la página oficial de SISOL.
- Piénsalo bien: la app de los agentes quedará conectada a este dominio y cambiarlo después obliga a reinstalar la app en todos los celulares.

## Paso 2: crear el servidor (un solo comando)

1. Entra a `console.cloud.google.com` con tu cuenta.
2. Arriba a la derecha, pulsa el botón **`>_`** («Activar Cloud Shell»). Abajo se abre una ventana negra. Si pregunta, pulsa **Continuar** y **Autorizar**.
3. Copia este comando, **cambia** `cecom-miempresa.com` por tu dominio y `micorreo@gmail.com` por tu correo, pégalo en la ventana negra y pulsa Enter:

```
CECOM_RAMA=f1.9-servidor bash <(curl -fsSL https://raw.githubusercontent.com/riveragonzales1996-coder/cecom-sisol/f1.9-servidor/despliegue/crear-servidor-gcp.sh) cecom-miempresa.com micorreo@gmail.com
```

4. Espera de 15 a 25 minutos. Si pregunta algo, pulsa Enter.
5. Al final aparecen la **IP** del servidor, el usuario **admin.cecom** y una **clave temporal**. **Anota la clave en un lugar seguro y no la escribas en el chat.** Solo sirve la primera vez.

(Cuando la F1.9 pase a la versión principal, el comando usará `main` en vez de `f1.9-servidor`.)

## Paso 3: apuntar el dominio al servidor

En la página donde compraste el dominio, busca la parte de **DNS** y agrega un registro:

| Tipo | Nombre | Valor |
|---|---|---|
| A | `@` (o vacío) | la IP del paso 2 |

En unos minutos (a veces una hora), el servidor pide solo el certificado de seguridad. No hay que volver a instalar.

## Paso 4: entrar

Abre `https://tu-dominio`, entra con **admin.cecom** y la clave temporal, y elige tu clave nueva. Guárdala en un gestor de contraseñas.

El servidor empieza **vacío**: sin agentes ficticios ni sedes. Los datos reales de personas se cargan **solo después** de la revisión del abogado y de la persona técnica externa.

## La app de los agentes

- Los agentes instalan la app desde **https://tu-dominio/app/** (en este sistema, https://cecomcontrol.com/app/): abren el enlace en su celular, tocan «Descargar la app» y la instalan. La app ya viene conectada a este servidor; el agente solo escribe su DNI y el código que le da el administrador.
- La página la arma el instalador con la última app que dejó el filtro de GitHub (comprueba su huella). Para publicar una app nueva, pega otra vez el comando del paso 2.
- Por ahora es la **versión de pruebas** (D222). Cuando exista la llave real de la app, la página pasará a la app real.

## Lo que deja funcionando

- **HTTPS**: el certificado se pide y se renueva solo. Quien entra por `http://` pasa a `https://`.
- **Respaldo de la base** todos los días a las 03:15 (se guardan 7 días, D240) y **prueba de restauración** cada domingo. También se prueba en cada instalación.
- **Copia de todo el disco** cada día a las 03:00, guardada 14 días en Google Cloud (Santiago). Sirve si se pierde el servidor completo.
- **Parches de seguridad** del sistema operativo, automáticos.
- **Vigilante** (D241), ver abajo.

## El vigilante y el aviso por correo (D241)

El servidor se revisa solo, de día y de noche, y avisa por correo cuando necesita a una persona.

**En el servidor, cada 2 minutos**, el vigilante revisa:

| Qué revisa | Qué hace solo | Cuándo pide revisión |
|---|---|---|
| Que la base, el sistema y la puerta HTTPS estén encendidos | Los enciende | Si siguen apagados tras 2 intentos en una hora |
| Que el sistema responda | Si no responde 8 minutos seguidos, lo reinicia | Si sigue igual tras 2 reinicios en una hora |
| Que la puerta HTTPS responda | Igual: la reinicia a los 8 minutos | Igual |
| El disco | Desde el 85 % borra copias viejas de programas de Docker (nunca datos, fotos ni respaldos) | Desde el 90 % |
| El respaldo de la base | Nada | Si el último tiene más de 30 horas |
| El certificado HTTPS | Nada (Caddy lo renueva solo) | Si le quedan menos de 14 días |

Mientras se instala o se actualiza el sistema, el vigilante no toca nada. Lo que hace queda en `/var/log/cecom-vigilante.log`.

El resultado se ve en **https://tu-dominio/estado-servidor** (en este sistema, https://cecomcontrol.com/estado-servidor): dice `CECOM-OK` o `CECOM-REVISAR:` con el nombre del problema (`sistema`, `https`, `certificado`, `disco`, `respaldo` o `prueba`). No muestra números ni datos de nadie.

**Desde fuera, cada 5 minutos**, Google Cloud entra a la consola y a esa página desde varios países. Si la consola no abre, el certificado no vale o el vigilante pide revisión durante 5 minutos seguidos, llega un correo («CECOM: revisar el servidor») al correo del paso 2. Cuando se arregla llega otro de «resuelto». Avisa aunque el servidor esté apagado del todo. Lo activa solo el comando del paso 2 (paso 6/6); si hace falta activarlo aparte:

```
bash <(curl -fsSL https://raw.githubusercontent.com/riveragonzales1996-coder/cecom-sisol/main/despliegue/crear-avisos-gcp.sh) cecomcontrol.com TU_CORREO
```

Costo: las revisiones entran en lo gratis de Google; la regla del correo cuesta US$ 0,20 al mes.

**Para probar que el correo llega** (en Cloud Shell):

```
gcloud compute ssh cecom-servidor --zone southamerica-west1-a --tunnel-through-iap --command 'sudo cecom-vigilante --probar-aviso'
```

Durante 20 minutos el servidor dice `CECOM-REVISAR: prueba`: el correo llega en unos 10 minutos y el de «resuelto» unos 20 minutos después. El sistema sigue funcionando normal.

**Si llega un correo:** reenvíaselo a Claude, o pega esto en Cloud Shell y pásale lo que salga:

```
gcloud compute ssh cecom-servidor --zone southamerica-west1-a --tunnel-through-iap --command 'sudo tail -n 40 /var/log/cecom-vigilante.log'
```

## Cuidados

- **La prueba gratuita termina a los 90 días o al gastar los US$ 300.** Antes de eso, pasa a cuenta pagada (en Google Cloud: Facturación). Si no, Google apaga el servidor y puede borrarlo. Al pasar, se conserva todo.
- **Actualizar el sistema:** pega de nuevo el mismo comando del paso 2. Conserva las claves y los datos.
- **Los datos quedan en Chile**, fuera del Perú: que lo revise el abogado (Ley 29733).
- El archivo de claves (`/opt/cecom-sisol/.env`) está solo en el servidor. Nunca lo pidas por chat ni lo envíes.
