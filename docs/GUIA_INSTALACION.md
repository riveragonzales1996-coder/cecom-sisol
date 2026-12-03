# Guía de instalación paso a paso (para quien no programa)

Tiempo total aproximado: 1 a 2 horas la primera vez. Computadora: Windows 10/11 con al menos 8 GB de RAM.
No necesitas instalar Java ni programas de base de datos: Docker los trae dentro.

---

## Parte A · Cuentas (una sola vez)

1. **GitHub** (donde se guarda el código y se ejecuta el doble filtro automático).
   - Entra a github.com → *Sign up*. Usa un correo de SISOL, no uno personal.
   - Activa la verificación en dos pasos: *Settings → Password and authentication → Two-factor authentication*.
2. **ArcGIS Location Platform** (mapas Esri). Se necesita recién en la fase F1.4; puedes crearla ya.
   - Crea la cuenta a nombre de SISOL. **No me envíes la clave por el chat**: se guardará directamente en el servidor.
   - Al crearla, lee los términos y busca si permiten que **nuestro servidor pida los mapas en nombre del navegador** (lo llaman *proxy*). Anota la respuesta para la decisión D2.
3. **Nube** (fase F1.9): todavía no. Te propondré opciones con costos.

## Parte B · Programas en tu computadora

| Programa | Para qué | Dónde |
|---|---|---|
| **GitHub Desktop** | Subir el código a GitHub sin escribir comandos | desktop.github.com |
| **Docker Desktop** | Ejecutar el sistema y la base de datos en tu PC | docker.com → *Docker Desktop* |
| Un gestor de contraseñas (Bitwarden o KeePassXC) | Crear y guardar las claves largas | bitwarden.com o keepassxc.org |

Instalación de Docker Desktop:
1. Descarga el instalador para Windows y ejecútalo. Si pregunta, deja marcada la opción **WSL 2**.
2. Reinicia la PC cuando lo pida.
3. Abre Docker Desktop y espera a que abajo a la izquierda diga **Engine running** (en verde).
   - Si muestra un error sobre «virtualización», hay que activarla en la BIOS: pide ayuda al área de sistemas.

## Parte C · Subir el proyecto a GitHub (repositorio PRIVADO `cecom-sisol`)

**Camino 1 (recomendado): que Claude lo suba.** En claude.ai → *Settings → Connectors* → **GitHub**: conéctalo e instala la aplicación de GitHub dando acceso al repositorio `cecom-sisol`. Luego escribe en el chat «sube el proyecto». Claude sube los cambios con su historial.

**Camino 2: tú, con GitHub Desktop** (si el repositorio ya existe en github.com):
1. Descomprime el ZIP que te envió Claude en una carpeta temporal, por ejemplo `C:\temp\cecom-sisol`.
2. Abre GitHub Desktop → *File → Clone repository* → pestaña *GitHub.com* → elige `riveragonzales1996-coder/cecom-sisol` → *Local path*: `C:\cecom-sisol` → **Clone**.
3. Copia **todo el contenido** de `C:\temp\cecom-sisol` dentro de `C:\cecom-sisol` (si pregunta, *Reemplazar los archivos*). Deben quedar juntos `pom.xml` y la carpeta `.git`.
   - En Windows, la carpeta `.github` empieza con punto: verifica que se copió (*Vista → Mostrar → Elementos ocultos*).
4. Vuelve a GitHub Desktop: a la izquierda verás los archivos cambiados. Revisa que **no** aparezca un archivo `.env` (solo `.env.ejemplo`).
5. Abajo, en *Summary*, escribe `F1.1 revisado con doble filtro` → **Commit to main** → arriba **Push origin**.
6. En github.com → *Settings → General*: el repositorio debe decir **Private**.

**Después de subir (cualquiera de los dos caminos):**
1. En github.com abre tu repositorio → pestaña **Actions**. Verás «doble-filtro» ejecutándose (3 a 8 minutos).
   - ✅ verde = pasó. ❌ rojo = algo falló: entra, copia el texto rojo del paso que falló y pégamelo.
   - **Es posible que la primera vez falle «Filtro Java»**: esa parte no se pudo compilar donde trabaja Claude. Es normal; con el error que pegues se corrige.
   - Un aviso amarillo de «formato» **no** es una falla: descarga el archivo `formato-pendiente` (abajo, en *Artifacts*) y envíalo en el chat.
2. Activa las alertas de seguridad: *Settings → Code security* → activa **Dependabot alerts** y **Secret scanning**.

## Parte D · Ejecutar el sistema en tu PC

1. En `C:\cecom-sisol`, copia el archivo `.env.ejemplo` y renombra la copia a `.env`.
   - Si Windows oculta las extensiones: en el Explorador, *Vista → Mostrar → Extensiones de nombre de archivo*.
2. Abre `.env` con el Bloc de notas y llena cada clave con una contraseña larga distinta (generada en el gestor). Deja `CECOM_ESRI_CLAVE` vacía por ahora.
3. Abre **PowerShell** en la carpeta: en el Explorador, dentro de `C:\cecom-sisol`, escribe `powershell` en la barra de dirección y pulsa Enter.
4. **Si ya habías ejecutado el sistema antes de esta versión**, borra primero la base de prueba (cambió la forma de cargar los datos de ejemplo): escribe `docker compose down -v` y pulsa Enter.
5. Escribe y pulsa Enter:
   ```
   docker compose up --build
   ```
   La primera vez tarda 5 a 15 minutos (descarga y compila). Termina cuando ves una línea con `Started CecomApplication`.
6. Prueba en el navegador:
   - `http://localhost:8080/actuator/health` → debe mostrar `{"status":"UP"}`.
   - `http://localhost:8080/api/v1/hora` → debe responder **401** (sin permiso). **Eso es lo correcto**: todavía no existe la pantalla de ingreso (fase F1.2) y el sistema está cerrado por defecto.
7. Para apagar: en PowerShell pulsa `Ctrl + C`. Para borrar TODO lo de prueba (incluida la base): `docker compose down -v`.

## Qué NO hacer
- No subas el archivo `.env` a ningún lado ni lo mandes por WhatsApp o correo.
- No hagas público el repositorio.
- No pongas datos reales de agentes (DNI, celulares) en tu PC de pruebas: se usan datos ficticios hasta el despliegue.
