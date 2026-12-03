-- =====================================================================
-- V3 · Privilegios mínimos del usuario de la aplicación (cecom_app)
-- y del usuario de respaldos (cecom_backup).
-- Regla: lo que no está concedido aquí, está prohibido.
-- =====================================================================

REVOKE ALL ON ALL TABLES IN SCHEMA public FROM cecom_app;
-- Funciones propias: nadie las ejecuta salvo a quien se le conceda abajo.
-- (Las de la extensión pgcrypto pertenecen a la extensión y no se tocan.)
REVOKE ALL ON FUNCTION bitacora_verificar_cadena(), bitacora_texto_canonico(bitacora),
  turno_de(timestamptz), bitacora_encadenar(), prohibir_cambios(), solo_agregar(), lectura_inmutable()
FROM PUBLIC;

-- Lectura de todo lo operativo.
GRANT SELECT ON ALL TABLES IN SCHEMA public TO cecom_app;
GRANT USAGE ON ALL SEQUENCES IN SCHEMA public TO cecom_app;

-- Tablas que la aplicación puede crear y modificar (pero NO borrar).
GRANT INSERT, UPDATE ON
  usuario, sede, agente, asignacion, relevo, estado_agente_actual,
  alerta, configuracion, evento_salida, importacion, texto_consentimiento
TO cecom_app;
-- Matriz de permisos editable por el ADMIN.
GRANT INSERT, DELETE ON rol_permiso TO cecom_app;

-- Tablas de solo agregar: INSERT y nada más.
GRANT INSERT ON
  ingreso_historial, sede_geocerca_historial, excepcion_relevo, contingencia,
  hora_extra, pulso, novedad, consentimiento, acceso_ubicacion_log
TO cecom_app;

-- Lecturas: se agregan y se borran SOLO por la tarea de retención (90 días).
GRANT INSERT, DELETE ON lectura_ubicacion TO cecom_app;

-- Sesiones web.
GRANT INSERT, UPDATE, DELETE ON spring_session, spring_session_attributes TO cecom_app;

-- Bitácora: solo INSERT y solo de las columnas que la aplicación puede llenar.
-- id, hora_servidor y los hashes los pone la base de datos.
GRANT INSERT (usuario_id, usuario_nombre, rol, sede_id, accion, detalle, origen, anula_a, motivo_anulacion)
  ON bitacora TO cecom_app;

-- Funciones que la aplicación usa.
GRANT EXECUTE ON FUNCTION bitacora_verificar_cadena(), bitacora_texto_canonico(bitacora),
  turno_de(timestamptz)
TO cecom_app;
-- Funciones de disparadores: las ejecuta la base, no el usuario.
GRANT EXECUTE ON FUNCTION bitacora_encadenar(), prohibir_cambios(), solo_agregar(), lectura_inmutable()
TO cecom_app;

-- Respaldos: solo lectura.
GRANT SELECT ON ALL TABLES IN SCHEMA public TO cecom_backup;
GRANT SELECT ON ALL SEQUENCES IN SCHEMA public TO cecom_backup;
