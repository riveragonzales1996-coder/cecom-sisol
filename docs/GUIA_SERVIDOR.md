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

## Lo que deja funcionando

- **HTTPS**: el certificado se pide y se renueva solo. Quien entra por `http://` pasa a `https://`.
- **Respaldo de la base** todos los días a las 03:15 (se guardan 14 días) y **prueba de restauración** cada domingo. También se prueba en cada instalación.
- **Copia de todo el disco** cada día a las 03:00, guardada 14 días en Google Cloud (Santiago). Sirve si se pierde el servidor completo.
- **Parches de seguridad** del sistema operativo, automáticos.

## Cuidados

- **La prueba gratuita termina a los 90 días o al gastar los US$ 300.** Antes de eso, pasa a cuenta pagada (en Google Cloud: Facturación). Si no, Google apaga el servidor y puede borrarlo. Al pasar, se conserva todo.
- **Actualizar el sistema:** pega de nuevo el mismo comando del paso 2. Conserva las claves y los datos.
- **Los datos quedan en Chile**, fuera del Perú: que lo revise el abogado (Ley 29733).
- El archivo de claves (`/opt/cecom-sisol/.env`) está solo en el servidor. Nunca lo pidas por chat ni lo envíes.
