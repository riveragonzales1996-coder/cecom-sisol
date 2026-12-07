# Informe de pruebas · F1.5 (primera parte): personal, agentes por sede, supervisores y feriados

Fecha: 2026-12-07 · Rama `f1.5-personal` · Versión 0.5.0-F1.5a

**Esta revisión no reemplaza una auditoría independiente.** Antes de cargar datos reales de personal (DNI, celulares) hacen falta la auditoría externa, la revisión legal (Ley 29733) y el despliegue con HTTPS.

## 1. Qué se construyó
Pestaña **Programación**, solo para el administrador (D97), con cuatro partes:
- **Personal** (D95): alta, edición y baja de agentes; titular (sede y turno habituales) o descansero (sin sede fija, de una zona); reactivación.
- **Agentes por sede** (D87, D98): cuántos agentes pide cada sede de día y de noche (0 a 50), comparado con sus titulares.
- **Supervisores** (D92): lista 100 % editable (nombres, DNI, celular, turno, zonas a cargo, días de descanso); se quitan con motivo.
- **Feriados** (D96): nacionales cargados (fin de 2026 y 2027); se agregan, renombran y quitan.

Todavía NO incluye (partes siguientes de la F1.5): la programación semanal por persona, el panel «Servicios del día» y el acceso de los supervisores a varias zonas (D88, D99).

## 2. Filtro 1 · estructura y ejecución
Seis filtros de GitHub en verde (ejecución 47881327037):

| Filtro | Resultado |
|---|---|
| Base de datos (PostgreSQL 16 real) | **314 de 314** (53 nuevas) + respaldo restaurado idéntico |
| Java | 62 unitarias + **48 de integración** con PostgreSQL real (5 nuevas, `PersonalIT`); SpotBugs 0; formato oficial |
| Seguridad | sin secretos; dependencias sin vulnerabilidades conocidas |
| Instalación con Docker | completa, igual que la guía |
| Instalador de Windows | preparación correcta |
| Prototipo | sin cambios, en verde |

Sin marcadores de relleno ni funciones sin definir. Los archivos de la pantalla pasan la revisión de sintaxis y no usan `innerHTML`.

## 3. Filtro 2 · seguridad y reglas

| # | Punto | Estado |
|---|---|---|
| 1 | Permisos en servidor | OK. Todas las rutas `/api/v1/personal…` exigen `PERSONAL_GESTIONAR` (solo ADMIN) en tres capas: la ruta, el servicio y la base de datos. Probado: operador, supervisor y televisor reciben 403 al leer y al cambiar; sin sesión, 401. |
| 2 | Autenticación | OK (sin cambios; las rutas nuevas exigen sesión y ficha CSRF). |
| 3 | Inyección / XSS | OK. SQL siempre con parámetros (las listas de zonas y días se arman solo con números ya validados). Nombres y apellidos: solo letras, espacios, punto, apóstrofo y guion. Todo texto se pinta con `textContent`. |
| 4 | Geocerca | NO APLICA (esta parte no toca ubicaciones). |
| 5 | Bitácora | OK. Cada alta, edición (con el antes y el después), baja y reactivación queda registrada con quién la hizo. Agentes, supervisores y feriados no se borran: la base lo impide. |
| 6 | Excepciones | NO APLICA. |
| 7 | Secretos | OK. Nada nuevo. |
| 8 | Datos personales | OK con pendientes. El DNI y el celular solo los ve el administrador; en la bitácora el DNI va por sus 3 últimos dígitos y el celular nunca (probado). **Pendiente:** plazo de conservación y borrado de los datos de quien se da de baja, y registro de quién consulta la lista (revisión legal). |
| 9 | Transporte y respaldo | OK en pruebas (las tablas nuevas entran en el respaldo); HTTPS se configura al desplegar. |
| 10 | Casos límite | OK: dos personas editando el mismo registro (versión → «otra persona lo cambió»); DNI repetido; baja de un agente con turnos programados (rechazada); reactivar a un agente cuya sede ya fue dada de baja (vuelve sin sede); pasar de titular a descansero; supervisor sin zonas o con siete días de descanso; feriado en fecha repetida. |
| 11 | Dependencias | OK. Ninguna nueva. |
| 12 | Exportaciones | NO APLICA (aún no hay Excel). |

### Hallazgos

| # | Hallazgo | Severidad | Dónde | Corrección | Estado |
|---|---|---|---|---|---|
| 1 | Una prueba esperaba «versión vieja» donde el servidor respondía «no cambiaste nada» | Baja | `PersonalIT` | Se corrigió la prueba (el servidor estaba bien) | Corregido |
| 2 | Si una sede se da de baja, sus titulares quedaban apuntando a ella sin aviso | Baja | Pantalla Personal | La lista avisa «Sede dada de baja: asígnale otra» | Corregido |
| 3 | La base acepta agentes sin autor (para las cargas de datos); el servicio siempre lo pone | Baja | V10, `agente_reglas` | Se acepta: la aplicación es la única que escribe y siempre indica el autor | Aceptado |
| 4 | La lista de supervisores no cambia todavía lo que cada uno ve en la consola | Media (funcional) | D99 | Parte siguiente de la F1.5; la pantalla lo advierte | Pendiente |
| 5 | Conservación y borrado de datos de personal dado de baja; registro de consultas | Media (legal) | Punto 8 | Definir con la revisión legal antes de datos reales | Pendiente |

Sin hallazgos críticos ni altos. **Sigue sin estar listo para datos reales** por lo ya conocido: falta la app con consentimiento, el despliegue con HTTPS, la revisión legal y la auditoría externa.

## 4. Prueba en la PC del usuario (2026-12-07, 12:45)
Claude copió la versión a `C:\cecom-sisol`, ejecutó `instalar.bat` («INSTALACIÓN CORRECTA»; la migración V10 se aplicó sobre los datos existentes) y probó desde el navegador integrado con la sesión del administrador, usando la pantalla (no atajos):

| Prueba | Resultado |
|---|---|
| Aparece la pestaña Programación con sus cuatro partes | Bien |
| Personal: 148 vigentes (70 de día, 70 de noche, 8 descanseros), cada titular con su sede y turno | Bien |
| Alta con DNI corto y sin sede | Rechazadas, con el motivo arriba y junto al botón |
| Alta de un titular ficticio en S05 de noche; el buscador lo encuentra | Bien; «Agentes por sede» mostró que a S05 le sobraba 1 de noche |
| Editar sin cambios; pasarlo a descansero de la zona Sur con celular | «No cambiaste ningún dato»; luego guardado |
| Baja sin motivo, baja con motivo, «Ver los de baja», reactivar y baja final | Bien |
| Agentes por sede: 51 (rechazado); S05 a 8 y 1 («Faltan 4», «Sobran 3»; totales 74 y 67); vuelta a 4 y 4 | Bien |
| Supervisor ficticio: sin zonas (rechazado); alta con Norte y Este, descanso domingo; edición a noche con las cuatro zonas, otro DNI y descanso lunes y martes; quitar con motivo | Bien |
| Feriados: los 19 nacionales con su día de la semana; fecha repetida (rechazada); agregar, renombrar y quitar | Bien |
| Bitácora: 13 registros nuevos con nombres en español; sin DNI completo ni celular | Bien |
| Errores en el navegador | Ninguno (solo los rechazos esperados) |

**Quedó en la PC:** un agente ficticio de baja («Prueba Uno, Agente Ficticio») y un supervisor ficticio fuera de la lista («Prueba Dos, Supervisor Ficticio»). No estorban: no cuentan en ningún total. La lista de supervisores vigentes está vacía, lista para que el usuario cargue los suyos.

## 5. Cómo probarlo tú
1. Abre `http://localhost:8080`, entra como administrador y pulsa **Programación**.
2. En **Supervisores**, pulsa «Nuevo supervisor…» y registra uno: debe aparecer en la lista con su turno, zonas y descansos. Pulsa «Editar» y cambia cualquier dato.
3. En **Agentes por sede**, cambia el número de una sede y pulsa «Guardar» en esa fila: deben cambiar los totales de arriba.
4. En **Personal**, pulsa «Nuevo agente…», regístralo y luego dalo de baja con un motivo: debe pasar a «Ver los de baja».
5. En **Bitácora** deben aparecer todos esos cambios con tu usuario.

En esta PC de pruebas usa **datos inventados** (no DNI ni celulares reales) hasta el despliegue con HTTPS.
