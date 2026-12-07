-- =====================================================================
-- V16 · Fase F1.6 (tercera parte): correcciones del tareo (D123, D124).
--   * Solo el administrador (permiso TAREO_CORREGIR) corrige QUÉ PASÓ un
--     día de un agente: trabajó, falta, descanso, permiso, descanso médico,
--     vacaciones o feriado libre. No se tocan las horas de ingreso y salida.
--   * Siempre con motivo. Nada se pisa: cada corrección es un registro
--     nuevo y vale la última. «ORIGINAL» deja el día como lo calcula el
--     sistema. No se cambian ni se borran (historial completo).
-- =====================================================================

CREATE TABLE tareo_correccion (
    id         bigserial PRIMARY KEY,
    agente_id  bigint NOT NULL REFERENCES agente(id),
    fecha      date NOT NULL,
    estado     text NOT NULL CHECK (estado IN
               ('TRABAJADO','FALTA','DESCANSO','PERMISO','DESCANSO_MEDICO','VACACIONES','FERIADO_LIBRE','ORIGINAL')),
    sede_id    smallint REFERENCES sede(id),     -- dónde trabajó (solo si TRABAJADO)
    turno      text CHECK (turno IN ('DIURNO','NOCTURNO')),
    antes      text NOT NULL CHECK (length(antes) BETWEEN 1 AND 40),   -- lo que mostraba el tareo
    motivo     text NOT NULL CHECK (length(btrim(motivo)) BETWEEN 10 AND 300),
    creado_por bigint NOT NULL REFERENCES usuario(id),
    creado_en  timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT tareo_correccion_trabajado_completo CHECK
      ((estado = 'TRABAJADO') = (sede_id IS NOT NULL AND turno IS NOT NULL))
);
CREATE INDEX tareo_correccion_dia_ix ON tareo_correccion (agente_id, fecha, id);
CREATE INDEX tareo_correccion_fecha_ix ON tareo_correccion (fecha);

CREATE FUNCTION tareo_correccion_reglas() RETURNS trigger
LANGUAGE plpgsql SET search_path = public, pg_temp AS $$
BEGIN
  IF NOT tiene_permiso(NEW.creado_por, 'TAREO_CORREGIR') THEN
    RAISE EXCEPTION 'TAREO_SIN_PERMISO: solo corrige el tareo un usuario activo con ese permiso'
      USING ERRCODE = 'check_violation';
  END IF;
  NEW.creado_en := now();   -- la hora la pone la base
  IF NEW.fecha >= (now() AT TIME ZONE 'America/Lima')::date THEN
    RAISE EXCEPTION 'TAREO_DIA_ABIERTO: solo se corrigen días que ya terminaron'
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.estado = 'FERIADO_LIBRE'
     AND NOT EXISTS (SELECT 1 FROM feriado f WHERE f.fecha = NEW.fecha AND f.activo) THEN
    RAISE EXCEPTION 'NO_ES_FERIADO: ese día no está en la lista de feriados' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER tareo_correccion_reglas_trg BEFORE INSERT ON tareo_correccion
  FOR EACH ROW EXECUTE FUNCTION tareo_correccion_reglas();
CREATE TRIGGER tareo_correccion_sin_cambios BEFORE UPDATE OR DELETE ON tareo_correccion
  FOR EACH ROW EXECUTE FUNCTION prohibir_cambios();

GRANT SELECT, INSERT ON tareo_correccion TO cecom_app;
GRANT USAGE ON SEQUENCE tareo_correccion_id_seq TO cecom_app;
GRANT SELECT ON tareo_correccion TO cecom_backup;
GRANT SELECT ON SEQUENCE tareo_correccion_id_seq TO cecom_backup;

REVOKE ALL ON FUNCTION tareo_correccion_reglas() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION tareo_correccion_reglas() TO cecom_app;
