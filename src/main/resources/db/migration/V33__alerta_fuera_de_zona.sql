-- =====================================================================
-- V33 · Alerta «salió de su puesto» (D227).
--   * Durante su turno, si un agente que YA estuvo en su puesto queda
--     fuera de la geocerca de su sede (N lecturas confiables seguidas,
--     gps.lecturas_fuera_alerta), se abre una alerta FUERA_GEOCERCA
--     (el tipo ya existía desde V1).
--   * La ven y la atienden el operador, los supervisores y el
--     administrador; al agente le suena en su celular.
--   * Si vuelve a su puesto, la alerta anota la hora (regreso_en) y,
--     si nadie la había atendido, se cierra sola.
--   * Ninguna ubicación se modifica (regla 2): solo se clasifica.
-- =====================================================================

ALTER TABLE alerta ADD COLUMN regreso_en timestamptz;

-- Última vez que el agente estuvo dentro de la geocerca y de qué sede:
-- sin esto no se sabe si «salió» o si todavía no llega.
ALTER TABLE estado_agente_actual ADD COLUMN en_puesto_sede_id smallint REFERENCES sede(id);
ALTER TABLE estado_agente_actual ADD COLUMN en_puesto_en timestamptz;
ALTER TABLE estado_agente_actual ADD CONSTRAINT estado_en_puesto_completo
  CHECK ((en_puesto_sede_id IS NULL) = (en_puesto_en IS NULL));

CREATE INDEX alerta_fuera_abierta_ix ON alerta (agente_id)
  WHERE tipo = 'FUERA_GEOCERCA' AND regreso_en IS NULL;
