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
1. En github.com abre tu repositorio → pestaña **Actions**. Verás «doble-filtro» ejecutándose (3 a 8 minutos), con seis filtros: base de datos, Java, seguridad, instalación, instalador de Windows y prototipo.
   - ✅ verde = pasó. ❌ rojo = algo falló: entra, copia el texto rojo del paso que falló y pégamelo.
   - Si falla el paso de formato, no es grave: pide a Claude que aplique el formato pendiente.
2. Activa las alertas de seguridad: *Settings → Code security* → activa **Dependabot alerts** y **Dependabot security updates**. Si aparece **Secret scanning**, actívalo también (en repositorios privados gratuitos puede no estar disponible; el filtro automático ya busca secretos con gitleaks).

## Parte D · Ejecutar el sistema en tu PC

### Forma fácil (recomendada): doble clic

1. Abre **Docker Desktop** y espera a que abajo a la izquierda diga **Engine running**.
2. Abre la carpeta `C:\cecom-sisol` y haz **doble clic en `instalar.bat`**.
   - Si Windows muestra «Windows protegió su PC»: *Más información* → *Ejecutar de todas formas*.
   - Si ya habías ejecutado una versión anterior, borra primero la base de prueba: abre PowerShell en la carpeta, escribe `docker compose down -v` y pulsa Enter.
3. Espera. La primera vez tarda de 5 a 15 minutos (descarga y compila). El instalador hace cuatro cosas y avisa de cada una:
   1. Crea el archivo `.env` con cuatro claves al azar de 40 caracteres, distintas entre sí.
   2. Comprueba que Docker esté encendido.
   3. Enciende la base de datos y el sistema.
   4. Verifica que el sistema responde y que rechaza a quien no tiene sesión.
4. Al final debe decir **INSTALACIÓN CORRECTA** en verde, con la dirección, el usuario del primer administrador (`admin.cecom`) y su **clave temporal**. Anótalos. Si dice **NO SE PUDO INSTALAR**, copia el texto de la ventana (nunca el archivo `.env`) y pégaselo a Claude.
5. Abre `http://localhost:8080` en el navegador, ingresa con ese usuario y esa clave temporal, y elige tu propia clave cuando el sistema te lo pida. El paso a paso está en `docs/MANUAL_DE_USO.md`.
   - Comprobación técnica opcional: `http://localhost:8080/actuator/health` debe mostrar `{"status":"UP"}`.
6. Para apagar: doble clic en **`apagar.bat`**. Los datos de prueba se conservan. Para encender de nuevo: otra vez `instalar.bat` (ya no crea claves nuevas: usa las que existen).
7. Abre el archivo `.env` con el Bloc de notas y guarda una copia de las claves en tu gestor de contraseñas. No lo envíes a nadie.

Qué deja protegido el instalador: la base de datos no se publica fuera de Docker, el sistema corre sin permisos de administrador y sin poder escribir en su propio disco, y el archivo `.env` solo lo puede leer tu usuario de Windows.

### Forma manual (si prefieres hacerlo paso a paso)

1. En `C:\cecom-sisol`, copia el archivo `.env.ejemplo` y renombra la copia a `.env`.
   - Si Windows oculta las extensiones: en el Explorador, *Vista → Mostrar → Extensiones de nombre de archivo*.
2. Abre `.env` con el Bloc de notas y llena cada clave con una contraseña larga distinta (generada en el gestor). Deja `CECOM_ESRI_CLAVE` vacía por ahora.
3. Abre **PowerShell** en la carpeta: en el Explorador, dentro de `C:\cecom-sisol`, escribe `powershell` en la barra de dirección y pulsa Enter.
4. Escribe `docker compose up --build` y pulsa Enter. Termina cuando ves una línea con `Started CecomApplication`.
5. Para crear al primer administrador a mano, llena antes en `.env` las líneas `CECOM_ADMIN_USUARIO` y `CECOM_ADMIN_CLAVE_INICIAL` (mínimo 12 caracteres). Luego entra a `http://localhost:8080`.
6. Para apagar: en PowerShell pulsa `Ctrl + C`. Para borrar TODO lo de prueba (incluida la base): `docker compose down -v`.

### n8n en tu PC (gratis)

n8n es el programa que más adelante enviará los avisos por correo y WhatsApp. Hoy CECOM todavía no le envía nada; esto sirve para armar y probar flujos sin la prueba de la nube.

1. Con **Docker Desktop** encendido, haz **doble clic en `n8n.bat`**. La primera vez descarga el programa y tarda unos minutos.
2. Se abre `http://localhost:5678`. La primera vez n8n te pide crear tu usuario: ese usuario solo existe en esta PC. Guarda la clave en tu gestor de contraseñas.
3. Para traer un flujo de la nube: en n8n de la nube, abre el flujo, menú **⋯ → Download**. En tu PC: menú **⋯ → Import from File**. Las claves de WhatsApp o correo no viajan con el flujo: vuelve a ponerlas.
4. Para apagarlo: otro doble clic en `n8n.bat` y responde **S**. Tus flujos se conservan. `instalar.bat` y `apagar.bat` no lo encienden ni lo apagan.
5. Solo funciona mientras la PC está encendida. No subas los flujos descargados al repositorio.

### Lo que esta instalación todavía no tiene

Tiene el ingreso seguro y la administración de usuarios (fase F1.2). Aún no hay pantallas de operación ni app del agente: se construyen en las fases siguientes (`docs/PLAN_CONSTRUCCION.md`). Lo que ves en el prototipo interactivo es el diseño acordado.

## Qué NO hacer
- No subas el archivo `.env` a ningún lado ni lo mandes por WhatsApp o correo.
- No hagas público el repositorio.
- No pongas datos reales de agentes (DNI, celulares) en tu PC de pruebas: se usan datos ficticios hasta el despliegue.
