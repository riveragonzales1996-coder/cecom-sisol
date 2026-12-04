# CHANGELOG

## [0.1.3-F1.1] · 2026-12-04 (revisión 3)
### Seguridad
- BouncyCastle 1.87 (5 vulnerabilidades en 1.81) y OSV-Scanner 2.7.1.
- V6: candados en la base (retención de lecturas, historial de geocerca, supervisor con zona, retén de la misma zona, horas extras, relevo, matriz de permisos, configuración).
### Integración continua
- Cuarto filtro: instalación con Docker igual que la guía. Acciones actualizadas. Dependabot con Java 21 fijo.
### Pruebas
- BD: 86 → 116.

## [0.1.2-F1.1] · 2026-12-03 (cierre de F1.1)
### Integración continua
- Respaldo y restauración con `pg_dump`/`pg_restore` de la misma versión del servidor (16) y `--exit-on-error`.
- gitleaks ejecutado directamente (binario verificado por SHA-256) sobre todo el historial.
- Código formateado con Google Java Format (solo presentación; verificado token por token). El formato vuelve a bloquear.

## [0.1.1-F1.1] · 2026-12-03 (doble filtro, revisión 2)
### Seguridad
- La verificación de arranque corre antes de migrar la base y de abrir el puerto; rechaza perfiles desconocidos (H1).
- Cabeceras del proxy solo de IP internas (H2). Registro de sesiones en la base (H7).
- `docker-compose`: el sistema ya no recibe la clave del superusuario ni la de respaldos (H5).
- V5: la base exige la excepción con motivo antes de «validado con excepción» (H3); la aplicación ya no usa la secuencia de la bitácora (H6).
### Corregido
- Falso «salto imposible» por el margen de error del GPS (H4).
- Datos de prueba como migración repetible `R__` (H10).
- El formato del código ya no pone en rojo el doble filtro (H8).
### Pruebas
- BD: 79 → 86. Núcleo Java: 37 → 38. Verificación de arranque: +2.

## [0.1.0-F1.1] · 2026-12-03 (fase abierta)
### Agregado
- Modelo de datos completo (V1): usuarios, roles, permisos, zonas, sedes con geocerca e historial, agentes, asignaciones y retenes, lecturas de ubicación, estado vivo por agente, relevos, excepciones, contingencias, horas extras, pulsos, alertas, novedades, consentimientos, registro de acceso a ubicaciones, configuración, eventos para n8n (outbox), importaciones, sesiones.
- Bitácora de solo agregar con cadena de hashes SHA-256, anulación como registro nuevo con motivo, verificación de integridad (V2).
- Privilegios mínimos para `cecom_app` y `cecom_backup` (V3). Datos base y matriz de permisos configurable (V4).
- Núcleo de reglas en Java: Haversine, estados GPS, baja confianza, salto imposible, hora futura, lecturas tardías, fecha operativa, ventana de relevo, pulso nocturno, neutralización de fórmulas Excel.
- Esqueleto Spring Boot 4.1: seguridad HTTP (CSP, HSTS, cookies seguras, CSRF, 401 por defecto), arranque seguro por defecto en producción, reloj del servidor.
- Doble filtro en GitHub Actions; Dependabot; Docker y docker-compose; guía de instalación.
### Corregido (durante las pruebas)
- Anulación de bitácora sin motivo era posible (regla SQL con NULL).
- Agente en el borde exacto de la geocerca quedaba fuera por redondeo.
- Números de bitácora saltaban de 2 en 2.
- Perfil por defecto pasaba a producción (antes desarrollo).
