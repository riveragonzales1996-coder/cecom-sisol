-- =====================================================================
-- V37 · Alerta «sin señal» (D249).
--   * Si un agente en servicio, con la app activada en su celular, deja
--     de enviar su ubicación durante gps.sin_ubicacion_alerta_min
--     minutos (el celular cerró la app, tiene el GPS apagado o se quedó
--     sin datos), se abre una alerta SIN_UBICACION para el centro de
--     control, en el mismo panel que «salió de su puesto».
--   * Cuando vuelve a llegar una ubicación, la alerta anota la hora
--     (regreso_en) y, si nadie la había atendido, se cierra sola.
-- =====================================================================

ALTER TABLE alerta DROP CONSTRAINT alerta_tipo_check;
ALTER TABLE alerta ADD CONSTRAINT alerta_tipo_check CHECK (tipo IN
  ('SEDE_SIN_RELEVO','FUERA_GEOCERCA','PULSO_OMITIDO','EMERGENCIA','SIN_CONFIRMAR','NO_ASISTIRA',
   'UBICACION_SIMULADA','SIN_UBICACION'));

CREATE INDEX alerta_sin_ubicacion_abierta_ix ON alerta (agente_id)
  WHERE tipo = 'SIN_UBICACION' AND regreso_en IS NULL;

INSERT INTO configuracion (clave, valor, tipo, minimo, maximo, descripcion) VALUES
  ('gps.sin_ubicacion_alerta_min', '10', 'ENTERO', 5, 120,
   'Minutos sin recibir la ubicación de un agente en servicio para que salte la alerta «sin señal»');
