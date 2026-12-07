-- =====================================================================
-- V13 · Fase F1.6 (primera parte): tareo de asistencia.
-- El tareo no guarda datos nuevos: se calcula con lo que ya existe (turnos
-- programados, relevos validados, días libres, dobles turnos y feriados).
-- Aquí solo van los permisos (D114): el ADMIN lo ve y lo corregirá; el
-- OPERADOR lo ve completo; el SUPERVISOR ve solo a los agentes de su zona.
-- =====================================================================

INSERT INTO permiso (id, codigo, descripcion) VALUES
  (32, 'TAREO_VER',      'Ver el tareo de asistencia'),
  (33, 'TAREO_CORREGIR', 'Corregir la asistencia (con motivo; queda en bitácora)');
INSERT INTO rol_permiso SELECT 1, id, 'TODO' FROM permiso WHERE codigo IN ('TAREO_VER', 'TAREO_CORREGIR');
INSERT INTO rol_permiso SELECT 2, id, 'TODO' FROM permiso WHERE codigo = 'TAREO_VER';
INSERT INTO rol_permiso SELECT 3, id, 'ZONA' FROM permiso WHERE codigo = 'TAREO_VER';

-- El tareo lee un mes entero de turnos.
CREATE INDEX asignacion_fecha_ix ON asignacion (fecha_operativa) WHERE estado <> 'CANCELADA';
CREATE INDEX hora_extra_fecha_ix ON hora_extra (fecha_operativa);
