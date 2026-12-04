# Centro de Control CECOM SISOL · Fase 1

Consola web + servidor + modo televisor para 32 sedes y 140 agentes de vigilancia de SISOL (Lima).
Uso en operación real con personas reales.

- **Cómo instalar y arrancar:** [`docs/GUIA_INSTALACION.md`](docs/GUIA_INSTALACION.md)
- **Decisiones y estado:** [`DECISIONES.md`](DECISIONES.md) · **Pendiente / fuera de alcance:** [`OPCIONES_PENDIENTES.md`](OPCIONES_PENDIENTES.md)
- **Pruebas de la fase actual:** [`docs/INFORME_PRUEBAS_F1.1.md`](docs/INFORME_PRUEBAS_F1.1.md) · **Revisión del demo:** [`docs/REVISION_DEMO.md`](docs/REVISION_DEMO.md)

## Arranque rápido (con Docker)
```
cp .env.ejemplo .env      # y llena las claves
docker compose up --build
# http://localhost:8080/actuator/health  ->  {"status":"UP"}
```

## Estructura
| Carpeta | Contenido |
|---|---|
| `src/main/java/pe/sisol/cecom/dominio` | Reglas de negocio puras: geocerca (Haversine), estados GPS, turnos y ventana de relevo, pulso, texto seguro |
| `src/main/java/pe/sisol/cecom/config`, `web` | Seguridad HTTP, verificación de arranque, endpoints |
| `src/main/resources/db/migration` | Migraciones Flyway (modelo de datos, bitácora protegida, privilegios, datos base) |
| `src/main/resources/db/dev-data` | Datos de prueba (solo perfiles dev/test, migración repetible `R__`): catálogo de 32 sedes del demo, sin verificar |
| `db/init/00_roles.sql` | Crea los usuarios de base de datos (una vez, por el administrador de PostgreSQL) |
| `db/pruebas/probar_bd.py` | 116 pruebas de la base contra PostgreSQL real |
| `.github/workflows/doble-filtro.yml` | Doble filtro automático en cada subida |

## Reglas que nunca se rompen
La geocerca la calcula el servidor · nadie mueve la ubicación de un agente · la bitácora solo se agrega · permisos siempre en el servidor · secretos solo en variables de entorno.

## Base de datos: usuarios
`cecom_owner` (migraciones) · `cecom_app` (la aplicación: sin borrar, sin tocar la bitácora salvo agregar) · `cecom_backup` (solo lectura).
Cada migración nueva debe conceder sus permisos explícitamente a `cecom_app` y `cecom_backup`.
