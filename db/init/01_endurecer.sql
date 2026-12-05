-- =====================================================================
-- Refuerzos de seguridad de la base. Lo ejecuta el administrador de
-- PostgreSQL (superusuario) DESPUÉS de 00_roles.sql.
--
-- Se puede repetir las veces que haga falta: no crea nada, solo ajusta
-- límites. La instalación con Docker lo ejecuta en cada arranque, así un
-- cambio hecho a mano por error se corrige solo.
-- =====================================================================
\set ON_ERROR_STOP on

-- 1) A la base solo entran los tres usuarios del sistema. Cualquier otro usuario que alguien
--    cree en el servidor de base de datos NO puede conectarse a "cecom" ni crear tablas temporales.
REVOKE ALL ON DATABASE cecom FROM PUBLIC;
GRANT CONNECT ON DATABASE cecom TO cecom_app, cecom_backup;

-- 2) Usuario de la aplicación: ninguna consulta puede colgar el sistema.
ALTER ROLE cecom_app SET statement_timeout = '30s';                    -- una consulta, máximo 30 s
ALTER ROLE cecom_app SET lock_timeout = '10s';                         -- esperar un candado, máximo 10 s
ALTER ROLE cecom_app SET idle_in_transaction_session_timeout = '60s';  -- transacción abandonada: se corta
ALTER ROLE cecom_app CONNECTION LIMIT 40;                              -- el sistema usa 20; el resto es margen

-- 3) Usuario de respaldos: sus sesiones nacen en modo de solo lectura y son pocas.
ALTER ROLE cecom_backup SET default_transaction_read_only = on;
ALTER ROLE cecom_backup CONNECTION LIMIT 3;

-- 4) Dueño de las tablas: solo lo usa Flyway al arrancar; no necesita muchas conexiones.
ALTER ROLE cecom_owner CONNECTION LIMIT 5;

-- 5) Todo cambio de estructura (crear, alterar o borrar tablas) queda en el registro del servidor.
ALTER DATABASE cecom SET log_statement = 'ddl';
