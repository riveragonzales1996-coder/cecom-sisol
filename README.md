# Centro de Control CECOM SISOL · Fase 1

Consola web + servidor + modo televisor para 32 sedes y 140 agentes de vigilancia de SISOL (Lima).
Uso en operación real con personas reales.

- **Cómo instalar y arrancar:** [`docs/GUIA_INSTALACION.md`](docs/GUIA_INSTALACION.md) · **Cómo se usa:** [`docs/MANUAL_DE_USO.md`](docs/MANUAL_DE_USO.md)
- **Plan de construcción (qué falta y en qué orden):** [`docs/PLAN_CONSTRUCCION.md`](docs/PLAN_CONSTRUCCION.md)
- **Decisiones y estado:** [`DECISIONES.md`](DECISIONES.md) · **Pendiente / fuera de alcance:** [`OPCIONES_PENDIENTES.md`](OPCIONES_PENDIENTES.md)
- **Pruebas de la fase actual:** [`docs/INFORME_PRUEBAS_F1.1.md`](docs/INFORME_PRUEBAS_F1.1.md) · **Revisión del demo:** [`docs/REVISION_DEMO.md`](docs/REVISION_DEMO.md)

## Arranque rápido (con Docker)
En Windows: abre Docker Desktop y haz **doble clic en `instalar.bat`**. Crea las claves, enciende todo y verifica que responde. Para apagar: `apagar.bat`.

A mano (Linux o Mac):
```
cp .env.ejemplo .env      # y llena las claves (o: pwsh ./instalar.ps1)
docker compose up --build
# http://localhost:8080/actuator/health  ->  {"status":"UP"}
```

**Estado real (2026-12-05):** están construidas la base segura (F1.1) y el ingreso con administración de usuarios (F1.2). Después de instalar se entra por `http://localhost:8080` con el administrador que crea el instalador. Todavía **no hay** pantallas de operación ni app del agente: lo que se ve en el prototipo (`docs/mockup/`) es el diseño acordado, aún por construir según `docs/PLAN_CONSTRUCCION.md`. **No usar con datos reales de personas.**

## Estructura
| Carpeta | Contenido |
|---|---|
| `src/main/java/pe/sisol/cecom/dominio` | Reglas de negocio puras: geocerca (Haversine), estados GPS, turnos y ventana de relevo, pulso, texto seguro |
| `src/main/java/pe/sisol/cecom/config`, `web` | Seguridad HTTP, verificación de arranque, endpoints |
| `src/main/java/pe/sisol/cecom/acceso`, `registro` | Ingreso, sesiones, usuarios y permisos; escritura en la bitácora |
| `src/main/resources/static` | Pantallas de la consola (HTML, CSS y JavaScript propios, sin librerías externas) |
| `src/main/resources/db/migration` | Migraciones Flyway (modelo de datos, bitácora protegida, privilegios, datos base) |
| `src/main/resources/db/dev-data` | Datos de prueba (solo perfiles dev/test, migración repetible `R__`): catálogo de 32 sedes del demo, sin verificar |
| `db/init/00_roles.sql` | Crea los usuarios de base de datos (una vez, por el administrador de PostgreSQL) |
| `db/init/01_endurecer.sql` | Refuerzos de la base: límites de tiempo y conexiones, respaldo de solo lectura, base cerrada a ajenos (se puede repetir) |
| `db/pruebas/probar_bd.py` | 128 pruebas de la base contra PostgreSQL real |
| `instalar.bat`, `instalar.ps1`, `apagar.bat` | Instalación de prueba con doble clic (Windows) |
| `n8n.bat`, `docker-compose.n8n.yml` | n8n en la PC de pruebas, gratis y aparte del sistema (D204) |
| `docs/mockup/` | Prototipo de la consola y de la app del agente (datos ficticios) y sus pruebas |
| `.github/workflows/doble-filtro.yml` | Doble filtro automático en cada subida |

## Reglas que nunca se rompen
La geocerca la calcula el servidor · nadie mueve la ubicación de un agente · la bitácora solo se agrega · permisos siempre en el servidor · secretos solo en variables de entorno.

## Base de datos: usuarios
`cecom_owner` (migraciones) · `cecom_app` (la aplicación: sin borrar, sin tocar la bitácora salvo agregar) · `cecom_backup` (solo lectura).
Cada migración nueva debe conceder sus permisos explícitamente a `cecom_app` y `cecom_backup`.
