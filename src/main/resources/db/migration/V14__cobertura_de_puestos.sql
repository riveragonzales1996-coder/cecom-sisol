-- =====================================================================
-- V14 · Fase F1.6 (segunda parte): cubrir un puesto sin asignar (D113).
--   * Un puesto «sin asignar» es una plaza que la sede pide en el turno y
--     que nadie tiene programada. Para cubrirla, el operador REGISTRA una
--     solicitud (sede, turno, agente y motivo) y la AUTORIZA el supervisor
--     de la zona o el administrador. Recién autorizada, el agente queda
--     programado en ese puesto y el día entra a su tareo.
--   * Quien cubre puede estar en su día de descanso o en un feriado libre:
--     al autorizar, ese día deja de ser libre (D118). No puede cubrir quien
--     está de permiso, descanso médico o vacaciones.
--   * El retén se sigue enviando como hasta ahora, sin esta solicitud.
-- =====================================================================

INSERT INTO permiso (id, codigo, descripcion) VALUES
  (34, 'COBERTURA_SOLICITAR', 'Pedir que un agente cubra un puesto sin asignar'),
  (35, 'COBERTURA_AUTORIZAR', 'Autorizar o rechazar la cobertura de un puesto sin asignar');
INSERT INTO rol_permiso SELECT 1, id, 'TODO' FROM permiso WHERE codigo IN ('COBERTURA_SOLICITAR', 'COBERTURA_AUTORIZAR');
INSERT INTO rol_permiso SELECT 2, id, 'TODO' FROM permiso WHERE codigo = 'COBERTURA_SOLICITAR';
INSERT INTO rol_permiso SELECT 3, id, 'ZONA' FROM permiso WHERE codigo = 'COBERTURA_AUTORIZAR';

CREATE TABLE cobertura (
    id                bigserial PRIMARY KEY,
    sede_id           smallint NOT NULL REFERENCES sede(id),
    zona_id           smallint NOT NULL REFERENCES zona(id),      -- zona de esa sede
    fecha_operativa   date NOT NULL,
    turno             text NOT NULL CHECK (turno IN ('DIURNO','NOCTURNO')),
    agente_id         bigint NOT NULL REFERENCES agente(id),      -- quien cubriría el puesto
    motivo            text NOT NULL CHECK (length(btrim(motivo)) BETWEEN 10 AND 300),
    estado            text NOT NULL DEFAULT 'PENDIENTE'
                      CHECK (estado IN ('PENDIENTE','AUTORIZADA','RECHAZADA','SIN_EFECTO')),
    solicitado_por    bigint NOT NULL REFERENCES usuario(id),
    solicitado_en     timestamptz NOT NULL DEFAULT now(),
    resuelto_por      bigint REFERENCES usuario(id),
    resuelto_en       timestamptz,
    motivo_resolucion text CHECK (motivo_resolucion IS NULL OR length(btrim(motivo_resolucion)) BETWEEN 10 AND 500),
    asignacion_id     bigint UNIQUE REFERENCES asignacion(id),    -- el turno que nació al autorizar
    version           integer NOT NULL DEFAULT 0,
    CONSTRAINT cobertura_resuelta_completa CHECK
      ((estado = 'PENDIENTE') = (resuelto_en IS NULL) AND (estado = 'PENDIENTE') = (resuelto_por IS NULL)),
    CONSTRAINT cobertura_autorizada_con_turno CHECK ((estado = 'AUTORIZADA') = (asignacion_id IS NOT NULL))
);
-- Un agente tiene a lo más una solicitud pendiente por día.
CREATE UNIQUE INDEX cobertura_agente_pendiente_uq ON cobertura (agente_id, fecha_operativa) WHERE estado = 'PENDIENTE';
CREATE INDEX cobertura_estado_ix ON cobertura (estado, zona_id, solicitado_en);
CREATE INDEX cobertura_turno_ix  ON cobertura (fecha_operativa, turno, sede_id);

CREATE FUNCTION cobertura_reglas() RETURNS trigger
LANGUAGE plpgsql SET search_path = public, pg_temp AS $$
DECLARE
  zona_sede smallint;
  rol_res text;
  zona_res smallint;
BEGIN
  -- ------------------------------------------------------------ nueva solicitud
  IF TG_OP = 'INSERT' THEN
    IF NEW.estado <> 'PENDIENTE' OR NEW.resuelto_por IS NOT NULL OR NEW.resuelto_en IS NOT NULL
       OR NEW.motivo_resolucion IS NOT NULL OR NEW.asignacion_id IS NOT NULL THEN
      RAISE EXCEPTION 'COBERTURA_INVALIDA: una solicitud nace pendiente y sin resolver'
        USING ERRCODE = 'check_violation';
    END IF;
    NEW.solicitado_en := now();   -- la hora la pone la base, nunca quien la envía
    NEW.version := 0;
    IF NOT tiene_permiso(NEW.solicitado_por, 'COBERTURA_SOLICITAR') THEN
      RAISE EXCEPTION 'COBERTURA_SIN_PERMISO: quien pide la cobertura debe ser un usuario activo con permiso'
        USING ERRCODE = 'check_violation';
    END IF;
    SELECT zona_id INTO zona_sede FROM sede WHERE id = NEW.sede_id AND activa;
    IF NOT FOUND THEN
      RAISE EXCEPTION 'SEDE_DE_BAJA: la sede no existe o está dada de baja' USING ERRCODE = 'check_violation';
    END IF;
    IF zona_sede <> NEW.zona_id THEN
      RAISE EXCEPTION 'COBERTURA_INCOHERENTE: la zona no es la de la sede' USING ERRCODE = 'check_violation';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM agente WHERE id = NEW.agente_id AND activo) THEN
      RAISE EXCEPTION 'AGENTE_DE_BAJA: el agente no está activo' USING ERRCODE = 'check_violation';
    END IF;
    IF EXISTS (SELECT 1 FROM asignacion a
                WHERE a.agente_id = NEW.agente_id AND a.fecha_operativa = NEW.fecha_operativa
                  AND a.estado <> 'CANCELADA') THEN
      RAISE EXCEPTION 'COBERTURA_INVALIDA: ese agente ya tiene un turno programado ese día'
        USING ERRCODE = 'check_violation';
    END IF;
    IF EXISTS (SELECT 1 FROM dia_libre d
                WHERE d.agente_id = NEW.agente_id AND d.fecha = NEW.fecha_operativa AND d.activo
                  AND d.tipo NOT IN ('DESCANSO', 'FERIADO')) THEN
      RAISE EXCEPTION 'COBERTURA_INVALIDA: ese agente está de permiso, descanso médico o vacaciones'
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  -- ------------------------------------------------------------ decisión
  IF OLD.estado <> 'PENDIENTE' THEN
    RAISE EXCEPTION 'COBERTURA_RESUELTA: esta solicitud ya fue resuelta y no se cambia'
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.sede_id <> OLD.sede_id OR NEW.zona_id <> OLD.zona_id OR NEW.fecha_operativa <> OLD.fecha_operativa
     OR NEW.turno <> OLD.turno OR NEW.agente_id <> OLD.agente_id OR NEW.motivo <> OLD.motivo
     OR NEW.solicitado_por <> OLD.solicitado_por OR NEW.solicitado_en <> OLD.solicitado_en THEN
    RAISE EXCEPTION 'COBERTURA_INVALIDA: de una solicitud solo cambia su decisión'
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.estado = 'PENDIENTE' THEN
    RAISE EXCEPTION 'COBERTURA_INVALIDA: una solicitud pendiente solo se decide o se retira'
      USING ERRCODE = 'check_violation';
  END IF;
  NEW.resuelto_en := now();
  NEW.version := OLD.version + 1;

  IF NEW.estado = 'SIN_EFECTO' THEN
    -- La retira quien la pidió, o la deja sin efecto quien podía decidirla (el puesto ya se cubrió).
    IF NEW.resuelto_por IS DISTINCT FROM OLD.solicitado_por
       AND NOT tiene_permiso(NEW.resuelto_por, 'COBERTURA_AUTORIZAR') THEN
      RAISE EXCEPTION 'AUTORIZACION_INVALIDA: solo la retira quien la pidió' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  -- AUTORIZADA o RECHAZADA: ¿quién decide?
  SELECT ro.codigo, u.zona_id INTO rol_res, zona_res
    FROM usuario u JOIN rol ro ON ro.id = u.rol_id
   WHERE u.id = NEW.resuelto_por AND u.estado = 'ACTIVO';
  IF NOT FOUND OR NOT tiene_permiso(NEW.resuelto_por, 'COBERTURA_AUTORIZAR') THEN
    RAISE EXCEPTION 'AUTORIZACION_INVALIDA: no tiene permiso para decidir esta solicitud'
      USING ERRCODE = 'check_violation';
  END IF;
  IF rol_res = 'SUPERVISOR' AND zona_res IS DISTINCT FROM NEW.zona_id THEN
    RAISE EXCEPTION 'AUTORIZACION_INVALIDA: la solicitud no es de su zona' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.estado = 'AUTORIZADA' AND NOT EXISTS (
       SELECT 1 FROM asignacion a
        WHERE a.id = NEW.asignacion_id AND a.agente_id = NEW.agente_id AND a.sede_id = NEW.sede_id
          AND a.fecha_operativa = NEW.fecha_operativa AND a.turno = NEW.turno
          AND a.tipo = 'TITULAR' AND a.estado <> 'CANCELADA') THEN
    RAISE EXCEPTION 'COBERTURA_INCOHERENTE: el turno no corresponde a la solicitud autorizada'
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER cobertura_reglas_trg BEFORE INSERT OR UPDATE ON cobertura
  FOR EACH ROW EXECUTE FUNCTION cobertura_reglas();
CREATE TRIGGER cobertura_sin_borrar BEFORE DELETE ON cobertura
  FOR EACH ROW EXECUTE FUNCTION prohibir_cambios();

-- ---------- Día libre: quien autoriza una cobertura puede dejar sin efecto un descanso ----------
-- Solo eso: quitar (no poner ni cambiar) un DESCANSO o un FERIADO libre. Todo lo demás sigue
-- siendo de quien programa (ASIGNACIONES_EDITAR).
CREATE OR REPLACE FUNCTION dia_libre_reglas() RETURNS trigger
LANGUAGE plpgsql SET search_path = public, pg_temp AS $$
BEGIN
  PERFORM programacion_en_fila(NEW.agente_id);
  IF TG_OP = 'INSERT' THEN
    IF NOT tiene_permiso(NEW.creado_por, 'ASIGNACIONES_EDITAR') THEN
      RAISE EXCEPTION 'PROGRAMACION_SIN_PERMISO: quien programa debe ser un usuario activo con permiso'
        USING ERRCODE = 'check_violation';
    END IF;
    NEW.creado_en := now();
  ELSE
    IF NEW.agente_id <> OLD.agente_id OR NEW.fecha <> OLD.fecha OR NEW.creado_por <> OLD.creado_por
       OR NEW.creado_en <> OLD.creado_en THEN
      RAISE EXCEPTION 'DIA_LIBRE_INVALIDO: de un día libre solo cambian el tipo y si sigue vigente'
        USING ERRCODE = 'check_violation';
    END IF;
    IF NOT tiene_permiso(NEW.actualizado_por, 'ASIGNACIONES_EDITAR')
       AND NOT (OLD.activo AND NOT NEW.activo AND NEW.tipo = OLD.tipo
                AND OLD.tipo IN ('DESCANSO', 'FERIADO')
                AND tiene_permiso(NEW.actualizado_por, 'COBERTURA_AUTORIZAR')) THEN
      RAISE EXCEPTION 'PROGRAMACION_SIN_PERMISO: quien programa debe ser un usuario activo con permiso'
        USING ERRCODE = 'check_violation';
    END IF;
    NEW.actualizado_en := now();
  END IF;
  IF NEW.activo AND (TG_OP = 'INSERT' OR NOT OLD.activo) THEN
    IF EXISTS (SELECT 1 FROM asignacion a
                WHERE a.agente_id = NEW.agente_id AND a.fecha_operativa = NEW.fecha
                  AND a.estado <> 'CANCELADA') THEN
      RAISE EXCEPTION 'DIA_OCUPADO: esa persona tiene un turno programado ese día; primero se le quita'
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.tipo = 'FERIADO' AND NOT EXISTS (SELECT 1 FROM feriado f WHERE f.fecha = NEW.fecha AND f.activo) THEN
      RAISE EXCEPTION 'NO_ES_FERIADO: ese día no está en la lista de feriados' USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN NEW;
END $$;

-- ---------- Permisos de la base ----------
GRANT SELECT, INSERT, UPDATE ON cobertura TO cecom_app;
GRANT USAGE ON SEQUENCE cobertura_id_seq TO cecom_app;
GRANT SELECT ON cobertura TO cecom_backup;
GRANT SELECT ON SEQUENCE cobertura_id_seq TO cecom_backup;

REVOKE ALL ON FUNCTION cobertura_reglas() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION cobertura_reglas() TO cecom_app;
