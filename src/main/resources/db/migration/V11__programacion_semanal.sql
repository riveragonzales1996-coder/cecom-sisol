-- =====================================================================
-- V11 · Fase F1.5 (segunda parte): programación semanal.
--   * Días de descanso habituales de cada agente (D100): con ellos el
--     sistema arma la semana; se pueden dejar vacíos.
--   * Día libre (D50, D52): descanso, permiso, descanso médico, vacaciones
--     o feriado libre. Solo dice que ese día la persona no trabaja y por
--     qué tipo de día; nunca guarda un diagnóstico ni un detalle médico.
--   * Asignación: quién cubre a quién (descansero, D44) y motivo del
--     cambio de sede programado (D43).
--   * Candados: una persona nunca trabaja en su día libre; un turno quitado
--     queda como historia y no se reactiva; un turno con
--     actividad (relevo validado, solicitud o retén en camino) no se
--     cancela; un puesto cancelado no se valida.
-- «Un solo turno programado por día» lo exige el servicio de programación:
-- la base no lo impide porque el doble turno autorizado (D74) parte de dos
-- turnos seguidos de la misma persona.
-- La edita quien tiene ASIGNACIONES_EDITAR (hoy, solo el ADMIN).
-- =====================================================================

-- ---------- Días de descanso habituales del agente (1 = lunes … 7 = domingo) ----------
ALTER TABLE agente
  ADD COLUMN descansos smallint[] NOT NULL DEFAULT '{}'
    CHECK (cardinality(descansos) <= 6 AND descansos <@ ARRAY[1, 2, 3, 4, 5, 6, 7]::smallint[]);

-- ---------- Asignación: cobertura y motivo ----------
ALTER TABLE asignacion
  ADD COLUMN cubre_a         bigint REFERENCES agente(id),
  ADD COLUMN motivo          text CHECK (motivo IS NULL OR length(btrim(motivo)) BETWEEN 10 AND 300),
  ADD COLUMN actualizado_por bigint REFERENCES usuario(id);
ALTER TABLE asignacion ADD CONSTRAINT asignacion_cubre_a_otro
  CHECK (cubre_a IS NULL OR (cubre_a <> agente_id AND tipo = 'TITULAR'));
CREATE INDEX asignacion_agente_fecha_ix ON asignacion (agente_id, fecha_operativa);
-- Un turno quitado de la programación (CANCELADA) queda como historia y no vuelve: si ese día se
-- programa de nuevo, es un turno nuevo. Por eso «uno por persona, día y turno» cuenta solo los vigentes.
ALTER TABLE asignacion DROP CONSTRAINT asignacion_unica;
CREATE UNIQUE INDEX asignacion_unica ON asignacion (agente_id, fecha_operativa, turno) WHERE estado <> 'CANCELADA';
CREATE INDEX asignacion_cubre_ix ON asignacion (cubre_a, fecha_operativa) WHERE cubre_a IS NOT NULL;

-- ---------- Día libre ----------
CREATE TABLE dia_libre (
    id              bigserial PRIMARY KEY,
    agente_id       bigint NOT NULL REFERENCES agente(id),
    fecha           date NOT NULL CHECK (fecha BETWEEN DATE '2020-01-01' AND DATE '2100-12-31'),
    tipo            text NOT NULL CHECK (tipo IN ('DESCANSO', 'PERMISO', 'DESCANSO_MEDICO', 'VACACIONES', 'FERIADO')),
    activo          boolean NOT NULL DEFAULT true,
    creado_por      bigint NOT NULL REFERENCES usuario(id),
    creado_en       timestamptz NOT NULL DEFAULT now(),
    actualizado_por bigint REFERENCES usuario(id),
    actualizado_en  timestamptz,
    version         integer NOT NULL DEFAULT 0,
    CONSTRAINT dia_libre_unico UNIQUE (agente_id, fecha)
);
CREATE INDEX dia_libre_fecha_ix ON dia_libre (fecha) WHERE activo;

-- Una misma persona no se programa dos veces a la vez: los cambios de sus días van en fila.
CREATE FUNCTION programacion_en_fila(agente bigint) RETURNS void
LANGUAGE sql SET search_path = public, pg_temp AS $$
  SELECT pg_advisory_xact_lock(7411, (agente % 2147483647)::integer);
$$;

CREATE FUNCTION dia_libre_reglas() RETURNS trigger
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
    IF NOT tiene_permiso(NEW.actualizado_por, 'ASIGNACIONES_EDITAR') THEN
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
CREATE TRIGGER dia_libre_reglas_trg BEFORE INSERT OR UPDATE ON dia_libre
  FOR EACH ROW EXECUTE FUNCTION dia_libre_reglas();
CREATE TRIGGER dia_libre_sin_borrar BEFORE DELETE ON dia_libre
  FOR EACH ROW EXECUTE FUNCTION prohibir_cambios();

-- ---------- Candados de la asignación ----------
CREATE FUNCTION asignacion_programacion_reglas() RETURNS trigger
LANGUAGE plpgsql SET search_path = public, pg_temp AS $$
DECLARE
  vigente_antes boolean := TG_OP = 'UPDATE' AND OLD.estado <> 'CANCELADA';
  vigente_ahora boolean := NEW.estado <> 'CANCELADA';
BEGIN
  PERFORM programacion_en_fila(NEW.agente_id);
  IF TG_OP = 'UPDATE' AND OLD.estado = 'CANCELADA' THEN
    RAISE EXCEPTION 'TURNO_CANCELADO: un turno quitado de la programación no se cambia ni se reactiva; se programa uno nuevo'
      USING ERRCODE = 'check_violation';
  END IF;
  IF vigente_ahora AND (NOT vigente_antes OR NEW.fecha_operativa <> OLD.fecha_operativa
                        OR NEW.agente_id <> OLD.agente_id) THEN
    IF EXISTS (SELECT 1 FROM dia_libre d
                WHERE d.agente_id = NEW.agente_id AND d.fecha = NEW.fecha_operativa AND d.activo) THEN
      RAISE EXCEPTION 'DIA_LIBRE: esa persona no trabaja ese día (descanso, permiso, vacaciones o feriado)'
        USING ERRCODE = 'check_violation';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM agente g WHERE g.id = NEW.agente_id AND g.activo) THEN
      RAISE EXCEPTION 'AGENTE_DE_BAJA: no se programa a un agente dado de baja'
        USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  IF vigente_antes AND NOT vigente_ahora THEN
    IF OLD.estado = 'DESPACHADO'
       OR EXISTS (SELECT 1 FROM relevo r
                   WHERE r.asignacion_id = NEW.id
                     AND (r.estado <> 'PENDIENTE'
                          OR EXISTS (SELECT 1 FROM solicitud s
                                      WHERE (s.relevo_id = r.id OR s.relevo_origen_id = r.id)
                                        AND s.estado IN ('PENDIENTE', 'AUTORIZADA'))
                          OR EXISTS (SELECT 1 FROM envio_reten e
                                      WHERE e.relevo_id = r.id AND e.estado = 'EN_CAMINO'))) THEN
      RAISE EXCEPTION 'TURNO_CON_ACTIVIDAD: ese turno ya tiene un relevo validado, una solicitud o un retén en camino; no se quita de la programación'
        USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER asignacion_programacion_reglas_trg BEFORE INSERT OR UPDATE ON asignacion
  FOR EACH ROW EXECUTE FUNCTION asignacion_programacion_reglas();

-- Un puesto quitado de la programación no se valida ni se cubre.
CREATE FUNCTION relevo_asignacion_vigente() RETURNS trigger
LANGUAGE plpgsql SET search_path = public, pg_temp AS $$
BEGIN
  IF NEW.estado <> 'PENDIENTE' AND OLD.estado = 'PENDIENTE'
     AND EXISTS (SELECT 1 FROM asignacion a WHERE a.id = NEW.asignacion_id AND a.estado = 'CANCELADA') THEN
    RAISE EXCEPTION 'PUESTO_CANCELADO: ese puesto se quitó de la programación; actualiza la pantalla'
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER relevo_asignacion_vigente_trg BEFORE UPDATE OF estado ON relevo
  FOR EACH ROW EXECUTE FUNCTION relevo_asignacion_vigente();

-- ---------- Permisos de la base ----------
GRANT SELECT, INSERT, UPDATE ON dia_libre TO cecom_app;
GRANT USAGE ON SEQUENCE dia_libre_id_seq TO cecom_app;
GRANT SELECT ON dia_libre TO cecom_backup;
GRANT SELECT ON SEQUENCE dia_libre_id_seq TO cecom_backup;

REVOKE ALL ON FUNCTION programacion_en_fila(bigint), dia_libre_reglas(), asignacion_programacion_reglas(),
  relevo_asignacion_vigente() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION programacion_en_fila(bigint), dia_libre_reglas(), asignacion_programacion_reglas(),
  relevo_asignacion_vigente() TO cecom_app;
