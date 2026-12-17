-- =====================================================================
-- V36 · Alerta «ubicación simulada» (D247).
--   * Si el celular de un agente envía, durante su turno, una ubicación
--     que el propio celular marca como simulada (una app de «GPS
--     falso»), se abre una alerta UBICACION_SIMULADA para el centro de
--     control, en el mismo panel que «salió de su puesto».
--   * No se cierra sola ni al cambiar el turno: queda hasta que alguien
--     la atienda con una nota.
--   * Ninguna ubicación se modifica (regla 2): la lectura se guarda tal
--     como llegó, marcada como simulada, y no vale para nada.
-- =====================================================================

ALTER TABLE alerta DROP CONSTRAINT alerta_tipo_check;
ALTER TABLE alerta ADD CONSTRAINT alerta_tipo_check CHECK (tipo IN
  ('SEDE_SIN_RELEVO','FUERA_GEOCERCA','PULSO_OMITIDO','EMERGENCIA','SIN_CONFIRMAR','NO_ASISTIRA',
   'UBICACION_SIMULADA'));

CREATE INDEX alerta_simulada_ix ON alerta (agente_id) WHERE tipo = 'UBICACION_SIMULADA';
