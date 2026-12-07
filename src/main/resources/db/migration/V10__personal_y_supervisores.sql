-- =====================================================================
-- V10 · Fase F1.5 (primera parte): personal, supervisores, agentes por sede
-- y feriados. Todo lo edita solo el ADMIN (respuesta del usuario, 2026-12-07).
--   * Agentes (D95): titular (con sede y turno habituales) o descansero (sin
--     sede fija, D44 y D89). No se borran: se dan de baja con motivo.
--   * Agentes por sede y turno (D87): editable, de 0 a 50.
--   * Supervisores (D92): lista propia con datos 100 % editables: turno,
--     zonas a cargo (una o varias) y días de descanso habituales.
--   * Feriados (D96): lista editable; se cargan los feriados nacionales.
-- Regla D25: cada migración concede sus permisos explícitamente.
-- =====================================================================

-- ---------- Permiso nuevo ----------
INSERT INTO permiso (id, codigo, descripcion) VALUES
  (31, 'PERSONAL_GESTIONAR', 'Administrar agentes, supervisores, agentes por sede y feriados');
INSERT INTO rol_permiso SELECT 1, id, 'TODO' FROM permiso WHERE codigo = 'PERSONAL_GESTIONAR';

-- ---------- Agentes ----------
ALTER TABLE agente
  ADD COLUMN tipo        text NOT NULL DEFAULT 'TITULAR' CHECK (tipo IN ('TITULAR', 'DESCANSERO')),
  ADD COLUMN sede_id     smallint REFERENCES sede(id),
  ADD COLUMN turno       text CHECK (turno IN ('DIURNO', 'NOCTURNO')),
  ADD COLUMN creado_por  bigint REFERENCES usuario(id),
  ADD COLUMN baja_por    bigint REFERENCES usuario(id),
  ADD COLUMN baja_motivo text CHECK (baja_motivo IS NULL OR length(baja_motivo) BETWEEN 10 AND 500);
-- La sede y el turno habituales van juntos; el descansero no tiene sede fija.
ALTER TABLE agente ADD CONSTRAINT agente_sede_con_turno CHECK ((sede_id IS NULL) = (turno IS NULL));
ALTER TABLE agente ADD CONSTRAINT agente_descansero_sin_sede CHECK (tipo <> 'DESCANSERO' OR sede_id IS NULL);
CREATE INDEX agente_sede_ix ON agente (sede_id, turno) WHERE activo;

CREATE FUNCTION agente_reglas() RETURNS trigger
LANGUAGE plpgsql SET search_path = public, pg_temp AS $$
DECLARE
  s sede%ROWTYPE;
BEGIN
  IF TG_OP = 'INSERT' THEN
    -- Un agente creado por una persona: debe tener el permiso. (Las cargas de datos no llevan autor.)
    IF NEW.creado_por IS NOT NULL AND NOT tiene_permiso(NEW.creado_por, 'PERSONAL_GESTIONAR') THEN
      RAISE EXCEPTION 'PERSONAL_SIN_PERMISO: quien registra al agente debe ser un usuario activo con permiso'
        USING ERRCODE = 'check_violation';
    END IF;
    IF NOT NEW.activo THEN
      RAISE EXCEPTION 'AGENTE_INVALIDO: un agente nuevo empieza activo' USING ERRCODE = 'check_violation';
    END IF;
  ELSE
    IF NEW.creado_por IS DISTINCT FROM OLD.creado_por THEN
      RAISE EXCEPTION 'AGENTE_INVALIDO: quién registró al agente no se cambia' USING ERRCODE = 'check_violation';
    END IF;
    IF OLD.activo AND NOT NEW.activo THEN
      IF NEW.baja_motivo IS NULL OR NOT tiene_permiso(NEW.baja_por, 'PERSONAL_GESTIONAR') THEN
        RAISE EXCEPTION 'PERSONAL_SIN_PERMISO: la baja de un agente lleva motivo y la hace un usuario activo con permiso'
          USING ERRCODE = 'check_violation';
      END IF;
      IF EXISTS (SELECT 1 FROM asignacion a
                  WHERE a.agente_id = NEW.id AND a.estado <> 'CANCELADA' AND a.fin > now()) THEN
        RAISE EXCEPTION 'AGENTE_CON_TURNOS: el agente tiene turnos programados ahora o más adelante; primero se reprograman'
          USING ERRCODE = 'check_violation';
      END IF;
      NEW.baja_en := now();
    ELSIF NOT OLD.activo AND NEW.activo THEN
      IF NEW.baja_por IS NOT NULL OR NEW.baja_motivo IS NOT NULL OR NEW.baja_en IS NOT NULL THEN
        RAISE EXCEPTION 'AGENTE_INVALIDO: al reactivar se limpian los datos de la baja' USING ERRCODE = 'check_violation';
      END IF;
    END IF;
  END IF;
  -- El titular pertenece a la zona de su sede, y la sede debe estar vigente.
  IF NEW.sede_id IS NOT NULL
     AND (TG_OP = 'INSERT' OR NEW.sede_id IS DISTINCT FROM OLD.sede_id) THEN
    SELECT * INTO s FROM sede WHERE id = NEW.sede_id;
    IF NOT s.activa THEN
      RAISE EXCEPTION 'SEDE_DE_BAJA: no se asigna un agente a una sede dada de baja' USING ERRCODE = 'check_violation';
    END IF;
    NEW.zona_id := s.zona_id;
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER agente_reglas_trg BEFORE INSERT OR UPDATE ON agente
  FOR EACH ROW EXECUTE FUNCTION agente_reglas();

-- ---------- Agentes por sede y turno: tope razonable ----------
ALTER TABLE sede ADD CONSTRAINT sede_dotacion_tope
  CHECK (dot_diurno_con_arma + dot_diurno_sin_arma <= 50
     AND dot_nocturno_con_arma + dot_nocturno_sin_arma <= 50);

-- ---------- Supervisores ----------
-- Días de descanso habituales: 1 = lunes … 7 = domingo. Zonas: 1 Norte, 2 Sur, 3 Este, 4 Centro.
CREATE TABLE supervisor (
    id          bigserial PRIMARY KEY,
    dni         char(8) NOT NULL CHECK (dni ~ '^[0-9]{8}$'),
    nombres     text NOT NULL CHECK (length(nombres) BETWEEN 2 AND 80),
    apellidos   text NOT NULL CHECK (length(apellidos) BETWEEN 2 AND 80),
    celular     text CHECK (celular ~ '^9[0-9]{8}$'),
    turno       text NOT NULL CHECK (turno IN ('DIURNO', 'NOCTURNO')),
    zonas       smallint[] NOT NULL
                CHECK (cardinality(zonas) BETWEEN 1 AND 4 AND zonas <@ ARRAY[1, 2, 3, 4]::smallint[]),
    descansos   smallint[] NOT NULL DEFAULT '{}'
                CHECK (cardinality(descansos) <= 6 AND descansos <@ ARRAY[1, 2, 3, 4, 5, 6, 7]::smallint[]),
    activo      boolean NOT NULL DEFAULT true,
    creado_por  bigint NOT NULL REFERENCES usuario(id),
    creado_en   timestamptz NOT NULL DEFAULT now(),
    baja_por    bigint REFERENCES usuario(id),
    baja_en     timestamptz,
    baja_motivo text CHECK (baja_motivo IS NULL OR length(baja_motivo) BETWEEN 10 AND 500),
    version     integer NOT NULL DEFAULT 0,
    CONSTRAINT supervisor_baja_coherente
      CHECK (activo = (baja_en IS NULL) AND activo = (baja_por IS NULL) AND activo = (baja_motivo IS NULL))
);
CREATE UNIQUE INDEX supervisor_dni_uq ON supervisor (dni) WHERE activo;

CREATE FUNCTION supervisor_reglas() RETURNS trigger
LANGUAGE plpgsql SET search_path = public, pg_temp AS $$
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NOT NEW.activo OR NOT tiene_permiso(NEW.creado_por, 'PERSONAL_GESTIONAR') THEN
      RAISE EXCEPTION 'PERSONAL_SIN_PERMISO: quien registra al supervisor debe ser un usuario activo con permiso'
        USING ERRCODE = 'check_violation';
    END IF;
    NEW.creado_en := now();
    RETURN NEW;
  END IF;
  IF NEW.creado_por <> OLD.creado_por OR NEW.creado_en <> OLD.creado_en THEN
    RAISE EXCEPTION 'SUPERVISOR_INVALIDO: quién lo registró no se cambia' USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.activo AND NOT NEW.activo THEN
    IF NOT tiene_permiso(NEW.baja_por, 'PERSONAL_GESTIONAR') THEN
      RAISE EXCEPTION 'PERSONAL_SIN_PERMISO: la baja de un supervisor la hace un usuario activo con permiso'
        USING ERRCODE = 'check_violation';
    END IF;
    NEW.baja_en := now();
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER supervisor_reglas_trg BEFORE INSERT OR UPDATE ON supervisor
  FOR EACH ROW EXECUTE FUNCTION supervisor_reglas();
CREATE TRIGGER supervisor_sin_borrar BEFORE DELETE ON supervisor
  FOR EACH ROW EXECUTE FUNCTION prohibir_cambios();

-- ---------- Feriados ----------
CREATE TABLE feriado (
    id              bigserial PRIMARY KEY,
    fecha           date NOT NULL CHECK (fecha BETWEEN DATE '2020-01-01' AND DATE '2100-12-31'),
    nombre          text NOT NULL CHECK (length(nombre) BETWEEN 3 AND 80),
    activo          boolean NOT NULL DEFAULT true,
    creado_por      bigint REFERENCES usuario(id),
    creado_en       timestamptz NOT NULL DEFAULT now(),
    actualizado_por bigint REFERENCES usuario(id),
    actualizado_en  timestamptz,
    version         integer NOT NULL DEFAULT 0
);
-- Un solo feriado vigente por fecha.
CREATE UNIQUE INDEX feriado_fecha_uq ON feriado (fecha) WHERE activo;

CREATE FUNCTION feriado_reglas() RETURNS trigger
LANGUAGE plpgsql SET search_path = public, pg_temp AS $$
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.creado_por IS NOT NULL AND NOT tiene_permiso(NEW.creado_por, 'PERSONAL_GESTIONAR') THEN
      RAISE EXCEPTION 'PERSONAL_SIN_PERMISO: quien agrega el feriado debe ser un usuario activo con permiso'
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF NEW.fecha <> OLD.fecha OR NEW.creado_por IS DISTINCT FROM OLD.creado_por THEN
    RAISE EXCEPTION 'FERIADO_INVALIDO: la fecha de un feriado no se cambia; se quita y se agrega otro'
      USING ERRCODE = 'check_violation';
  END IF;
  IF NOT tiene_permiso(NEW.actualizado_por, 'PERSONAL_GESTIONAR') THEN
    RAISE EXCEPTION 'PERSONAL_SIN_PERMISO: quien cambia el feriado debe ser un usuario activo con permiso'
      USING ERRCODE = 'check_violation';
  END IF;
  NEW.actualizado_en := now();
  RETURN NEW;
END $$;
CREATE TRIGGER feriado_reglas_trg BEFORE INSERT OR UPDATE ON feriado
  FOR EACH ROW EXECUTE FUNCTION feriado_reglas();
CREATE TRIGGER feriado_sin_borrar BEFORE DELETE ON feriado
  FOR EACH ROW EXECUTE FUNCTION prohibir_cambios();

-- Feriados nacionales del Perú (D. Leg. 713 y leyes posteriores): lo que queda de 2026 y todo 2027.
-- La lista es editable: si una ley la cambia, el administrador la corrige en la consola.
INSERT INTO feriado (fecha, nombre) VALUES
  ('2026-12-08', 'Inmaculada Concepción'),
  ('2026-12-09', 'Batalla de Ayacucho'),
  ('2026-12-25', 'Navidad'),
  ('2027-01-01', 'Año Nuevo'),
  ('2027-03-25', 'Jueves Santo'),
  ('2027-03-26', 'Viernes Santo'),
  ('2027-05-01', 'Día del Trabajo'),
  ('2027-06-07', 'Batalla de Arica y Día de la Bandera'),
  ('2027-06-29', 'San Pedro y San Pablo'),
  ('2027-07-23', 'Día de la Fuerza Aérea del Perú'),
  ('2027-07-28', 'Fiestas Patrias'),
  ('2027-07-29', 'Fiestas Patrias'),
  ('2027-08-06', 'Batalla de Junín'),
  ('2027-08-30', 'Santa Rosa de Lima'),
  ('2027-10-08', 'Combate de Angamos'),
  ('2027-11-01', 'Día de Todos los Santos'),
  ('2027-12-08', 'Inmaculada Concepción'),
  ('2027-12-09', 'Batalla de Ayacucho'),
  ('2027-12-25', 'Navidad');

-- ---------- Permisos de la base ----------
GRANT SELECT, INSERT, UPDATE ON supervisor, feriado TO cecom_app;
GRANT USAGE ON SEQUENCE supervisor_id_seq, feriado_id_seq TO cecom_app;
GRANT SELECT ON supervisor, feriado TO cecom_backup;
GRANT SELECT ON SEQUENCE supervisor_id_seq, feriado_id_seq TO cecom_backup;

REVOKE ALL ON FUNCTION agente_reglas(), supervisor_reglas(), feriado_reglas() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION agente_reglas(), supervisor_reglas(), feriado_reglas() TO cecom_app;
