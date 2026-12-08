-- =====================================================================
-- V22 · Fase F1.8 (primera parte): emergencia (D150 a D153).
--   * La emergencia de un agente le llega a TODOS a la vez:
--     administrador, supervisores y operador. Suena en la consola hasta
--     que alguien la atiende escribiendo qué se hizo.
--   * La atiende cualquiera de los tres: permiso EMERGENCIA_ATENDER.
--   * Se guarda en novedad (solo agregar) y en alerta (tipo EMERGENCIA).
-- =====================================================================

INSERT INTO permiso (id, codigo, descripcion) VALUES
  (38, 'EMERGENCIA_ATENDER', 'Atender una emergencia (escribir qué se hizo)');
INSERT INTO rol_permiso SELECT 1, id, 'TODO' FROM permiso WHERE codigo = 'EMERGENCIA_ATENDER';
INSERT INTO rol_permiso SELECT 2, id, 'TODO' FROM permiso WHERE codigo = 'EMERGENCIA_ATENDER';
INSERT INTO rol_permiso SELECT 3, id, 'ZONA' FROM permiso WHERE codigo = 'EMERGENCIA_ATENDER';

CREATE INDEX alerta_emergencia_activa_ix ON alerta (agente_id) WHERE tipo = 'EMERGENCIA' AND fin IS NULL;
