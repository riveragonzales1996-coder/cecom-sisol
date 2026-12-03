-- =====================================================================
-- Se ejecuta UNA SOLA VEZ, por el administrador de PostgreSQL (superusuario),
-- antes de arrancar el sistema. No va dentro de Flyway porque crear
-- usuarios de base de datos exige privilegios que la aplicación no tiene.
--
-- Las contraseñas NO están aquí: se pasan como variables de psql:
--   psql -v owner_pass="..." -v app_pass="..." -v backup_pass="..." -f 00_roles.sql
-- =====================================================================
\set ON_ERROR_STOP on

-- Dueño de las tablas: solo lo usa Flyway para crear y migrar.
CREATE ROLE cecom_owner LOGIN PASSWORD :'owner_pass' NOSUPERUSER NOCREATEDB NOCREATEROLE;
-- Usuario de la aplicación: privilegios mínimos (los da cada migración).
CREATE ROLE cecom_app   LOGIN PASSWORD :'app_pass'   NOSUPERUSER NOCREATEDB NOCREATEROLE;
-- Usuario de respaldos: solo lectura.
CREATE ROLE cecom_backup LOGIN PASSWORD :'backup_pass' NOSUPERUSER NOCREATEDB NOCREATEROLE;

CREATE DATABASE cecom OWNER cecom_owner ENCODING 'UTF8' TEMPLATE template0;

\connect cecom
-- Nadie más puede crear objetos en el esquema público.
REVOKE ALL ON SCHEMA public FROM PUBLIC;
GRANT USAGE, CREATE ON SCHEMA public TO cecom_owner;
GRANT USAGE ON SCHEMA public TO cecom_app, cecom_backup;
ALTER DATABASE cecom SET timezone TO 'UTC';
