# Manual de uso · Centro de Control CECOM SISOL

Este manual crece con el sistema: cada fase terminada y verificada agrega su capítulo.
**Versión del sistema: 0.2.0 (fase F1.2).** Hoy cubre: instalar, ingresar, cambiar la clave y administrar usuarios.
Las pantallas de operación (relevos, mapa, programación, tareo, reportes, ocurrencias) y la app del agente todavía no existen en el sistema real; llegarán con sus capítulos.

> **Importante:** esta instalación es de prueba. No registres datos reales de personas hasta que el sistema esté completo, auditado y con visto bueno legal.

---

## 1. Qué necesitas

- Una computadora con Windows 10 u 11 y al menos 8 GB de memoria.
- **Docker Desktop** instalado y encendido (abajo a la izquierda debe decir «Engine running»).
- La carpeta del proyecto en `C:\cecom-sisol` (descomprime ahí el ZIP de instalación o clónala con GitHub Desktop).

## 2. Instalar y encender

1. Abre Docker Desktop y espera a que diga **Engine running**.
2. Abre la carpeta `C:\cecom-sisol` y haz **doble clic en `instalar.bat`**.
   - Si Windows muestra «Windows protegió su PC»: *Más información* → *Ejecutar de todas formas*.
3. Espera. La primera vez tarda de 5 a 15 minutos. La ventana avisa cada paso (1/4 a 4/4).
4. Al final verás **INSTALACIÓN CORRECTA** y tres datos que debes anotar:
   - la dirección: `http://localhost:8080`
   - el usuario del primer administrador: `admin.cecom`
   - su **clave temporal** (16 letras y números).
5. Si dice **NO SE PUDO INSTALAR**, copia el texto de la ventana (nunca el archivo `.env`) y envíaselo a quien te da soporte.

Para **apagar**: doble clic en `apagar.bat`. Los datos se conservan.
Para **encender de nuevo**: otra vez `instalar.bat`. No crea claves nuevas ni borra nada.
Para **borrar todo y empezar de cero** (solo en pruebas): abre PowerShell en la carpeta, escribe `docker compose down -v`, borra el archivo `.env` y vuelve a instalar.

El archivo `.env` guarda las claves internas del sistema. No lo envíes a nadie ni lo subas a internet. Guarda una copia en tu gestor de contraseñas.

## 3. Ingresar por primera vez

1. Abre el navegador (Chrome, Edge o Firefox) y entra a `http://localhost:8080`. Verás la pantalla **Ingresar**.
2. Escribe el usuario `admin.cecom` y la clave temporal que mostró el instalador. Pulsa **Ingresar**.
3. El sistema te lleva a **Cambiar mi clave**. Con una clave temporal no se puede hacer nada más hasta cambiarla.
4. Escribe la clave temporal en «Clave actual» y tu clave nueva dos veces. Pulsa **Guardar clave**.
5. Aparece el menú completo. Ya estás dentro.

Reglas de una clave propia:
- Mínimo **12 caracteres**. Una frase larga que recuerdes es mejor que una clave corta y complicada.
- No puede contener tu nombre de usuario ni ser muy repetitiva (por ejemplo, «aaaaaaaaaaaa»).
- Debe ser distinta de la que tenías.

## 4. La pantalla principal

- **Arriba** se ve la hora del servidor en Lima, el turno en curso, tu usuario y tu rol.
- **Menú:** «Inicio», «Usuarios» (solo si eres administrador) y «Mi clave».
- **Salir:** cierra tu sesión. Úsalo siempre al terminar, sobre todo en una computadora compartida.

La sesión se cierra sola a los **15 minutos sin uso**. Si pasa, el sistema te devuelve a la pantalla de ingreso.

## 5. Cambiar tu clave cuando quieras

1. Menú → **Mi clave**.
2. Escribe tu clave actual y la nueva dos veces.
3. **Guardar clave**. Si tenías el sistema abierto en otra computadora, esa otra sesión se cierra.

## 6. Administrar usuarios (solo el administrador)

Menú → **Usuarios**. Aquí se crean las cuentas de quienes entran a la consola.

### 6.1 Crear un usuario

1. **Usuario:** de 3 a 40 letras minúsculas, números, punto o guion. Recomendado: `nombre.apellido` (por ejemplo `maria.rios`).
2. **Nombre completo** de la persona.
3. **Rol** (ver tabla de abajo). Si eliges **Supervisor**, aparece **Zona**: es obligatoria.
4. Pulsa **Crear usuario**.
5. Aparece un recuadro amarillo con la **clave temporal**. Se muestra **una sola vez**: el sistema no la guarda legible y nadie puede volver a verla.
6. Entrégale la clave a la persona, en persona o por teléfono. Vence en **60 minutos** y deberá cambiarla al ingresar.
7. Pulsa **Ya la entregué: ocultar**.

Si la clave venció o se perdió, usa **Clave temporal** (6.3) para crear otra.

| Rol | Para quién | Qué puede hacer hoy |
|---|---|---|
| Administrador | Responsable del sistema | Todo, incluida la administración de usuarios |
| Operador | Personal de la base central | Entrar y cambiar su clave (sus pantallas llegan en las próximas fases) |
| Supervisor | Supervisor de una zona | Entrar y cambiar su clave; verá solo su zona |
| Pantalla | El televisor de la sala | Entrar; solo mostrará el modo televisor |

Los agentes de vigilancia no entran a la consola: usarán la app Android.

### 6.2 Bloquear y desbloquear

- **Bloquear:** la persona no puede ingresar y, si estaba dentro, **su sesión se cierra en ese momento**. Úsalo ante una sospecha o una salida temporal.
- **Desbloquear:** le devuelve el acceso. También sirve para quien quedó «Bloqueado por intentos» y no quiere esperar los 15 minutos.

### 6.3 Clave temporal

Crea una clave nueva de un solo uso para quien olvidó la suya. La clave anterior deja de servir y sus sesiones se cierran. El sistema la muestra una sola vez, igual que al crear el usuario.

### 6.4 Cambiar rol o zona

En la fila de la persona, elige el rol (y la zona si es supervisor) y pulsa **Guardar rol**. La persona debe volver a ingresar.

### 6.5 Dar de baja

Para quien ya no trabajará con el sistema. No podrá ingresar nunca más con esa cuenta. **Nada se borra:** su historial y sus registros en la bitácora se conservan.

### 6.6 Lo que el sistema no te deja hacer (a propósito)

- Bloquearte, darte de baja o quitarte el rol de administrador a ti mismo.
- Dejar al sistema sin ningún administrador activo.
- Crear un supervisor sin zona, o dos usuarios con el mismo nombre.

### 6.7 Estados que verás en la lista

| Estado | Significa |
|---|---|
| Activo | Puede ingresar |
| Clave temporal pendiente | Aún no ha entrado a cambiar su clave temporal |
| Bloqueado por intentos | Falló la clave 5 veces; se libera solo a los 15 minutos o con «Desbloquear» |
| Bloqueado | Lo bloqueó un administrador |
| De baja | Cuenta cerrada; se conserva solo como historial |

## 7. Reglas de seguridad que conviene conocer

- **5 intentos fallidos** bloquean el usuario **15 minutos**, aunque después escriba la clave correcta.
- El mensaje de error es siempre el mismo («Usuario o clave incorrectos…»): así nadie puede averiguar qué usuarios existen.
- Demasiados intentos fallidos desde una misma conexión detienen esa conexión por 10 minutos.
- Como máximo **3 sesiones abiertas** por persona; al abrir una cuarta se cierra la más antigua.
- Cada alta, bloqueo, baja, cambio de rol y restablecimiento de clave queda en la **bitácora**, que no se puede editar ni borrar. Las claves nunca se escriben en ella.
- Nunca compartas tu usuario. Cada persona debe tener el suyo: la bitácora dice quién hizo cada cosa.

## 8. Problemas frecuentes

| Qué pasa | Qué hacer |
|---|---|
| «Usuario o clave incorrectos» y estás seguro de la clave | Puede estar bloqueado por intentos: espera 15 minutos o pide al administrador «Desbloquear» |
| La clave temporal no funciona | Vence a los 60 minutos: pide otra al administrador |
| «La página venció. Recárgala e intenta de nuevo» | Pulsa F5 y vuelve a escribir tus datos |
| El sistema te saca a la pantalla de ingreso | Pasaron 15 minutos sin uso, o el administrador bloqueó o cambió tu cuenta |
| El administrador olvidó su clave y no hay otro administrador | En una instalación de prueba: borra todo y reinstala (sección 2). En operación real se resolverá con un procedimiento de recuperación que se definirá antes del despliegue |
| `http://localhost:8080` no abre | Revisa que Docker Desktop diga «Engine running» y vuelve a ejecutar `instalar.bat` |
| «Demasiados intentos desde esta conexión» | Espera 10 minutos |

## 9. Próximos capítulos

Se agregarán al terminar cada fase: relevos y contingencias; mapa y geocercas; personal y programación; tareo e intercambio con Excel; reportes y alertas; ocurrencias, emergencia y televisor; app Android del agente; operación en la nube.
