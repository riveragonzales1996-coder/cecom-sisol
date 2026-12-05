-- =====================================================================
-- V7 · Fase F1.3: relevos y contingencias.
--   * Solicitudes que alguien debe autorizar: doble turno (supervisor de la
--     zona, D35) y cambio de sede (administrador, D41), con autorización
--     urgente por un supervisor de otra zona si nadie responde (D69).
--   * Candados: un puesto solo queda "cubierto" si existe la autorización o
--     el despacho que lo respalda; las horas extras salen solo de un doble
--     turno autorizado y por las horas autorizadas.
-- Regla D25: cada migración concede sus permisos explícitamente.
-- =====================================================================

-- ---------- Permisos nuevos ----------
INSERT INTO permiso (id, codigo, descripcion) VALUES
  (26,'DOBLE_TURNO_AUTORIZAR', 'Autorizar o rechazar un doble turno'),
  (27,'CAMBIO_SEDE_SOLICITAR', 'Solicitar un cambio de sede en apoyo'),
  (28,'CAMBIO_SEDE_AUTORIZAR', 'Autorizar o rechazar un cambio de sede'),
  (29,'AUTORIZACION_URGENTE',  'Autorizar una solicitud de otra zona que nadie respondió a tiempo');
UPDATE permiso SET descripcion = 'Solicitar doble turno (lo autoriza el supervisor de la zona)'
 WHERE codigo = 'CONTINGENCIA_REGISTRAR';

-- ADMIN: todo. OPERADOR: pide cambios de sede. SUPERVISOR (solo su zona): autoriza dobles
-- turnos, pide cambios de sede y, en urgencia, autoriza solicitudes de otra zona (D69).
INSERT INTO rol_permiso SELECT 1, id, 'TODO' FROM permiso WHERE id BETWEEN 26 AND 29;
INSERT INTO rol_permiso SELECT 2, id, 'TODO' FROM permiso WHERE codigo = 'CAMBIO_SEDE_SOLICITAR';
INSERT INTO rol_permiso SELECT 3, id, 'ZONA' FROM permiso
 WHERE codigo IN ('DOBLE_TURNO_AUTORIZAR','CAMBIO_SEDE_SOLICITAR','AUTORIZACION_URGENTE');

-- ---------- Configuración nueva ----------
INSERT INTO configuracion (clave, valor, tipo, minimo, maximo, descripcion) VALUES
  ('autorizacion.urgente_min',    '10', 'ENTERO', 1, 120,
   'Minutos sin respuesta antes de que un supervisor de otra zona pueda autorizar'),
  ('cambio_sede.otra_zona',       '0',  'ENTERO', 0, 1,
   'Cambio de sede con agentes de otra zona (0 = no se permite, 1 = sí)'),
  ('relevo.lectura_max_edad_min', '5',  'ENTERO', 1, 60,
   'Edad máxima de la lectura del celular que valida un relevo');

-- ---------- Relevo: nuevo estado "cubierto por cambio de sede" ----------
ALTER TABLE relevo DROP CONSTRAINT relevo_estado_check;
ALTER TABLE relevo ADD CONSTRAINT relevo_estado_check CHECK (estado IN
  ('PENDIENTE','VALIDADO','VALIDADO_CON_EXCEPCION','CUBIERTO_DOBLE_TURNO','CUBIERTO_RETEN','CUBIERTO_CAMBIO_SEDE'));

-- ---------- Solicitudes ----------
CREATE TABLE solicitud (
    id                  bigserial PRIMARY KEY,
    tipo                text NOT NULL CHECK (tipo IN ('DOBLE_TURNO','CAMBIO_SEDE')),
    relevo_id           bigint NOT NULL REFERENCES relevo(id),   -- puesto que se quiere cubrir
    sede_id             smallint NOT NULL REFERENCES sede(id),
    zona_id             smallint NOT NULL REFERENCES zona(id),   -- zona de esa sede
    fecha_operativa     date NOT NULL,
    turno               text NOT NULL CHECK (turno IN ('DIURNO','NOCTURNO')),
    agente_id           bigint NOT NULL REFERENCES agente(id),   -- quien cubriría el puesto
    horas               smallint CHECK (horas BETWEEN 1 AND 12),
    sede_origen_id      smallint REFERENCES sede(id),            -- cambio de sede: de dónde sale
    relevo_origen_id    bigint REFERENCES relevo(id),
    motivo              text CHECK (motivo IS NULL OR length(btrim(motivo)) BETWEEN 10 AND 500),
    estado              text NOT NULL DEFAULT 'PENDIENTE'
                        CHECK (estado IN ('PENDIENTE','AUTORIZADA','RECHAZADA','SIN_EFECTO')),
    solicitado_por      bigint NOT NULL REFERENCES usuario(id),
    solicitado_en       timestamptz NOT NULL DEFAULT now(),
    resuelto_por        bigint REFERENCES usuario(id),
    resuelto_en         timestamptz,
    urgente             boolean NOT NULL DEFAULT false,
    motivo_resolucion   text CHECK (motivo_resolucion IS NULL OR length(btrim(motivo_resolucion)) BETWEEN 10 AND 500),
    llegada_en          timestamptz,
    llegada_distancia_m numeric(9,1),
    llegada_lectura_id  bigint REFERENCES lectura_ubicacion(id) ON DELETE SET NULL,
    version             integer NOT NULL DEFAULT 0,
    CONSTRAINT solicitud_doble_con_horas  CHECK ((tipo = 'DOBLE_TURNO') = (horas IS NOT NULL)),
    CONSTRAINT solicitud_cambio_con_origen CHECK
      ((tipo = 'CAMBIO_SEDE') = (sede_origen_id IS NOT NULL AND relevo_origen_id IS NOT NULL)),
    CONSTRAINT solicitud_cambio_con_motivo CHECK (tipo <> 'CAMBIO_SEDE' OR motivo IS NOT NULL),
    CONSTRAINT solicitud_resuelta_completa CHECK
      ((estado = 'PENDIENTE') = (resuelto_en IS NULL)
       AND (estado NOT IN ('AUTORIZADA','RECHAZADA') OR resuelto_por IS NOT NULL)),
    CONSTRAINT solicitud_urgente_con_motivo CHECK (NOT urgente OR motivo_resolucion IS NOT NULL),
    CONSTRAINT solicitud_llegada_coherente CHECK
      (llegada_en IS NULL OR (tipo = 'CAMBIO_SEDE' AND estado = 'AUTORIZADA' AND llegada_distancia_m IS NOT NULL))
);
-- Un puesto tiene a lo más una solicitud pendiente y una autorizada.
CREATE UNIQUE INDEX solicitud_pendiente_uq  ON solicitud (relevo_id) WHERE estado = 'PENDIENTE';
CREATE UNIQUE INDEX solicitud_autorizada_uq ON solicitud (relevo_id) WHERE estado = 'AUTORIZADA';
-- Un agente no cubre dos puestos en el mismo turno (ni por doble turno ni por cambio de sede).
CREATE UNIQUE INDEX solicitud_agente_doble_uq ON solicitud (agente_id, fecha_operativa, turno)
  WHERE tipo = 'DOBLE_TURNO' AND estado IN ('PENDIENTE','AUTORIZADA');
CREATE UNIQUE INDEX solicitud_agente_cambio_uq ON solicitud (agente_id, fecha_operativa, turno)
  WHERE tipo = 'CAMBIO_SEDE' AND estado IN ('PENDIENTE','AUTORIZADA');
CREATE INDEX solicitud_estado_ix ON solicitud (estado, zona_id, solicitado_en);
CREATE INDEX solicitud_turno_ix  ON solicitud (fecha_operativa, turno);

-- La contingencia (doble turno o retén) guarda su autorización y su registro de bitácora: si ese
-- registro se anula, el tareo deja de contar las horas (decisión D33).
ALTER TABLE contingencia ADD COLUMN solicitud_id bigint UNIQUE REFERENCES solicitud(id);
ALTER TABLE contingencia ADD COLUMN bitacora_id  bigint REFERENCES bitacora(id);

-- ¿La persona está activa y su rol tiene ese permiso?
CREATE FUNCTION tiene_permiso(p_usuario bigint, p_permiso text) RETURNS boolean
LANGUAGE sql STABLE SET search_path = public, pg_temp AS $$
  SELECT EXISTS (
    SELECT 1 FROM usuario u
      JOIN rol_permiso rp ON rp.rol_id = u.rol_id
      JOIN permiso p ON p.id = rp.permiso_id
     WHERE u.id = p_usuario AND u.estado = 'ACTIVO' AND p.codigo = p_permiso)
$$;

-- ¿El agente de este cambio de sede está fuera de su sede de origen? Sí mientras la solicitud está
-- pendiente o autorizada, SALVO que el puesto de destino se haya cubierto de otra forma antes de
-- que llegara (por ejemplo, llegó su titular): entonces vuelve a su sede.
CREATE FUNCTION cambio_vigente(s solicitud) RETURNS boolean
LANGUAGE sql STABLE SET search_path = public, pg_temp AS $$
  SELECT s.tipo = 'CAMBIO_SEDE'
     AND (s.estado = 'PENDIENTE'
          OR (s.estado = 'AUTORIZADA'
              AND (s.llegada_en IS NOT NULL
                   OR (SELECT d.estado FROM relevo d WHERE d.id = s.relevo_id) = 'PENDIENTE')))
$$;

-- Agentes de una sede que siguen "en su puesto" en un turno, sin contar al puesto indicado ni a
-- quienes salieron (o van a salir) por un cambio de sede.
CREATE FUNCTION agentes_que_quedan(p_sede smallint, p_fecha date, p_turno text, p_excepto bigint)
RETURNS integer LANGUAGE sql STABLE SET search_path = public, pg_temp AS $$
  SELECT count(*)::integer FROM relevo r
   WHERE r.sede_id = p_sede AND r.fecha_operativa = p_fecha AND r.turno = p_turno
     AND r.id <> p_excepto AND r.estado IN ('VALIDADO','VALIDADO_CON_EXCEPCION')
     AND NOT EXISTS (SELECT 1 FROM solicitud s
                      WHERE s.relevo_origen_id = r.id AND cambio_vigente(s))
$$;

CREATE FUNCTION solicitud_reglas() RETURNS trigger
LANGUAGE plpgsql SET search_path = public, pg_temp AS $$
DECLARE
  r relevo%ROWTYPE;
  ro relevo%ROWTYPE;
  titular bigint;
  zona_sede smallint;
  zona_origen smallint;
  rol_res text;
  zona_res smallint;
  espera integer;
  mutables text[] := ARRAY['estado','resuelto_por','resuelto_en','urgente','motivo_resolucion',
                           'llegada_en','llegada_distancia_m','llegada_lectura_id','version'];
BEGIN
  -- ------------------------------------------------------------ nueva solicitud
  IF TG_OP = 'INSERT' THEN
    IF NEW.estado <> 'PENDIENTE' OR NEW.resuelto_por IS NOT NULL OR NEW.resuelto_en IS NOT NULL
       OR NEW.urgente OR NEW.motivo_resolucion IS NOT NULL OR NEW.llegada_en IS NOT NULL
       OR NEW.llegada_distancia_m IS NOT NULL OR NEW.llegada_lectura_id IS NOT NULL THEN
      RAISE EXCEPTION 'SOLICITUD_INVALIDA: una solicitud nace pendiente y sin resolver'
        USING ERRCODE = 'check_violation';
    END IF;
    NEW.solicitado_en := now();   -- la hora la pone la base, nunca quien la envía
    SELECT * INTO r FROM relevo WHERE id = NEW.relevo_id;
    IF NOT FOUND THEN
      RAISE EXCEPTION 'SOLICITUD_INVALIDA: el puesto % no existe', NEW.relevo_id USING ERRCODE = 'check_violation';
    END IF;
    SELECT zona_id INTO zona_sede FROM sede WHERE id = r.sede_id;
    IF r.sede_id <> NEW.sede_id OR r.fecha_operativa <> NEW.fecha_operativa OR r.turno <> NEW.turno
       OR zona_sede <> NEW.zona_id THEN
      RAISE EXCEPTION 'SOLICITUD_INCOHERENTE: sede, zona, fecha o turno no coinciden con el puesto %', NEW.relevo_id
        USING ERRCODE = 'check_violation';
    END IF;
    IF r.estado <> 'PENDIENTE' THEN
      RAISE EXCEPTION 'SOLICITUD_INVALIDA: el puesto ya está validado o cubierto' USING ERRCODE = 'check_violation';
    END IF;
    SELECT agente_id INTO titular FROM asignacion WHERE id = r.asignacion_id;
    IF titular = NEW.agente_id THEN
      RAISE EXCEPTION 'SOLICITUD_INVALIDA: el titular no puede cubrir su propio puesto' USING ERRCODE = 'check_violation';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM agente WHERE id = NEW.agente_id AND activo) THEN
      RAISE EXCEPTION 'SOLICITUD_INVALIDA: el agente no está activo' USING ERRCODE = 'check_violation';
    END IF;

    IF NEW.tipo = 'DOBLE_TURNO' THEN
      -- Cubre quien sale: trabajó en ESA sede el turno anterior y no tiene puesto propio ahora.
      IF NOT EXISTS (
           SELECT 1 FROM asignacion a
            WHERE a.agente_id = NEW.agente_id AND a.tipo = 'TITULAR' AND a.estado <> 'CANCELADA'
              AND a.sede_id = NEW.sede_id
              AND (a.fecha_operativa, a.turno) = (
                    CASE WHEN NEW.turno = 'DIURNO' THEN NEW.fecha_operativa - 1 ELSE NEW.fecha_operativa END,
                    CASE WHEN NEW.turno = 'DIURNO' THEN 'NOCTURNO' ELSE 'DIURNO' END)) THEN
        RAISE EXCEPTION 'DOBLE_TURNO_INVALIDO: solo cubre el agente que trabajó en esta sede el turno anterior'
          USING ERRCODE = 'check_violation';
      END IF;
      IF EXISTS (SELECT 1 FROM asignacion a WHERE a.agente_id = NEW.agente_id AND a.estado <> 'CANCELADA'
                    AND a.fecha_operativa = NEW.fecha_operativa AND a.turno = NEW.turno) THEN
        RAISE EXCEPTION 'DOBLE_TURNO_INVALIDO: el agente ya tiene un puesto en este turno'
          USING ERRCODE = 'check_violation';
      END IF;
    ELSE
      -- Cambio de sede: sale un agente ya validado en otra sede, que queda con al menos otro agente.
      SELECT * INTO ro FROM relevo WHERE id = NEW.relevo_origen_id;
      SELECT agente_id INTO titular FROM asignacion WHERE id = ro.asignacion_id;
      IF NOT FOUND OR ro.sede_id <> NEW.sede_origen_id OR ro.sede_id = NEW.sede_id
         OR ro.fecha_operativa <> NEW.fecha_operativa OR ro.turno <> NEW.turno
         OR titular <> NEW.agente_id THEN
        RAISE EXCEPTION 'CAMBIO_SEDE_INVALIDO: el agente debe salir de su propio puesto, en otra sede y en el mismo turno'
          USING ERRCODE = 'check_violation';
      END IF;
      IF ro.estado NOT IN ('VALIDADO','VALIDADO_CON_EXCEPCION') THEN
        RAISE EXCEPTION 'CAMBIO_SEDE_INVALIDO: solo sale un agente que ya validó su relevo'
          USING ERRCODE = 'check_violation';
      END IF;
      -- Candado sobre la sede de origen: si dos personas piden a la vez sacar agentes de la misma
      -- sede, la segunda espera a la primera y cuenta con su solicitud ya guardada.
      SELECT zona_id INTO zona_origen FROM sede WHERE id = ro.sede_id FOR UPDATE;
      IF zona_origen <> NEW.zona_id AND coalesce(
           (SELECT valor::integer FROM configuracion WHERE clave = 'cambio_sede.otra_zona'), 0) <> 1 THEN
        RAISE EXCEPTION 'CAMBIO_SEDE_INVALIDO: no se permiten cambios de sede entre zonas'
          USING ERRCODE = 'check_violation';
      END IF;
      IF agentes_que_quedan(ro.sede_id, ro.fecha_operativa, ro.turno, ro.id) < 1 THEN
        RAISE EXCEPTION 'ORIGEN_SIN_AGENTES: la sede de origen se quedaría sin ningún agente'
          USING ERRCODE = 'check_violation';
      END IF;
    END IF;
    RETURN NEW;
  END IF;

  -- ------------------------------------------------------------ cambios
  IF (to_jsonb(NEW) - mutables) <> (to_jsonb(OLD) - mutables) THEN
    RAISE EXCEPTION 'SOLICITUD_INMUTABLE: lo que se pidió no se modifica' USING ERRCODE = 'check_violation';
  END IF;

  IF OLD.estado <> 'PENDIENTE' THEN
    -- Ya resuelta: solo se registra UNA vez la llegada de un cambio de sede autorizado (o la base
    -- pone en blanco la lectura al vencer su plazo de retención).
    IF NEW.estado <> OLD.estado OR NEW.resuelto_por IS DISTINCT FROM OLD.resuelto_por
       OR NEW.resuelto_en IS DISTINCT FROM OLD.resuelto_en OR NEW.urgente <> OLD.urgente
       OR NEW.motivo_resolucion IS DISTINCT FROM OLD.motivo_resolucion THEN
      RAISE EXCEPTION 'SOLICITUD_RESUELTA: la solicitud % ya fue resuelta', OLD.id USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.llegada_en IS DISTINCT FROM OLD.llegada_en OR NEW.llegada_distancia_m IS DISTINCT FROM OLD.llegada_distancia_m THEN
      IF OLD.llegada_en IS NOT NULL OR OLD.tipo <> 'CAMBIO_SEDE' OR OLD.estado <> 'AUTORIZADA'
         OR NEW.llegada_en IS NULL OR NEW.llegada_distancia_m IS NULL THEN
        RAISE EXCEPTION 'LLEGADA_INVALIDA: la llegada se registra una sola vez y solo en un cambio de sede autorizado'
          USING ERRCODE = 'check_violation';
      END IF;
      NEW.llegada_en := now();
    ELSIF NEW.llegada_lectura_id IS DISTINCT FROM OLD.llegada_lectura_id AND NEW.llegada_lectura_id IS NOT NULL THEN
      RAISE EXCEPTION 'LLEGADA_INVALIDA: la lectura de llegada no se cambia' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  IF NEW.llegada_en IS NOT NULL OR NEW.llegada_distancia_m IS NOT NULL OR NEW.llegada_lectura_id IS NOT NULL THEN
    RAISE EXCEPTION 'LLEGADA_INVALIDA: primero se autoriza el cambio de sede' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.estado = 'PENDIENTE' THEN
    IF NEW.resuelto_por IS NOT NULL OR NEW.urgente OR NEW.motivo_resolucion IS NOT NULL THEN
      RAISE EXCEPTION 'SOLICITUD_INVALIDA: una solicitud pendiente no tiene resolución' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  NEW.resuelto_en := now();
  SELECT * INTO r FROM relevo WHERE id = NEW.relevo_id;

  IF NEW.estado = 'SIN_EFECTO' THEN
    -- Queda sin efecto si el puesto ya se cubrió de otra forma, o si la retira quien la pidió.
    IF NEW.urgente OR (r.estado = 'PENDIENTE' AND NEW.resuelto_por IS DISTINCT FROM NEW.solicitado_por) THEN
      RAISE EXCEPTION 'SOLICITUD_INVALIDA: solo queda sin efecto si el puesto ya se cubrió o si la retira quien la pidió'
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  -- AUTORIZADA o RECHAZADA: ¿quién decide?
  SELECT ro2.codigo, u.zona_id INTO rol_res, zona_res
    FROM usuario u JOIN rol ro2 ON ro2.id = u.rol_id
   WHERE u.id = NEW.resuelto_por AND u.estado = 'ACTIVO';
  IF NOT FOUND THEN
    RAISE EXCEPTION 'AUTORIZACION_INVALIDA: quien decide debe ser un usuario activo' USING ERRCODE = 'check_violation';
  END IF;
  IF NOT NEW.urgente THEN
    IF NOT tiene_permiso(NEW.resuelto_por,
             CASE NEW.tipo WHEN 'DOBLE_TURNO' THEN 'DOBLE_TURNO_AUTORIZAR' ELSE 'CAMBIO_SEDE_AUTORIZAR' END) THEN
      RAISE EXCEPTION 'AUTORIZACION_INVALIDA: no tiene permiso para decidir esta solicitud' USING ERRCODE = 'check_violation';
    END IF;
    IF rol_res = 'SUPERVISOR' AND zona_res IS DISTINCT FROM NEW.zona_id THEN
      RAISE EXCEPTION 'AUTORIZACION_INVALIDA: la solicitud no es de su zona' USING ERRCODE = 'check_violation';
    END IF;
  ELSE
    -- Urgencia (D69): un supervisor de OTRA zona, solo para autorizar, con motivo y tras la espera.
    IF NEW.estado <> 'AUTORIZADA' OR rol_res <> 'SUPERVISOR' OR zona_res = NEW.zona_id
       OR NOT tiene_permiso(NEW.resuelto_por, 'AUTORIZACION_URGENTE') THEN
      RAISE EXCEPTION 'AUTORIZACION_INVALIDA: la autorización urgente es solo para un supervisor de otra zona'
        USING ERRCODE = 'check_violation';
    END IF;
    espera := coalesce((SELECT valor::integer FROM configuracion WHERE clave = 'autorizacion.urgente_min'), 10);
    IF OLD.solicitado_en > now() - make_interval(mins => espera) THEN
      RAISE EXCEPTION 'AUTORIZACION_ANTICIPADA: aún no pasan % minutos sin respuesta', espera
        USING ERRCODE = 'check_violation';
    END IF;
  END IF;

  IF NEW.estado = 'AUTORIZADA' THEN
    IF r.estado <> 'PENDIENTE' THEN
      RAISE EXCEPTION 'SOLICITUD_INVALIDA: el puesto ya está validado o cubierto' USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.tipo = 'CAMBIO_SEDE' THEN
      SELECT * INTO ro FROM relevo WHERE id = NEW.relevo_origen_id;
      PERFORM 1 FROM sede WHERE id = ro.sede_id FOR UPDATE;
      IF ro.estado NOT IN ('VALIDADO','VALIDADO_CON_EXCEPCION') THEN
        RAISE EXCEPTION 'CAMBIO_SEDE_INVALIDO: el agente ya no está validado en su sede' USING ERRCODE = 'check_violation';
      END IF;
      -- Al revisar, esta misma solicitud aún figura como pendiente: no se cuenta dos veces.
      IF agentes_que_quedan(ro.sede_id, ro.fecha_operativa, ro.turno, ro.id) < 1 THEN
        RAISE EXCEPTION 'ORIGEN_SIN_AGENTES: la sede de origen se quedaría sin ningún agente'
          USING ERRCODE = 'check_violation';
      END IF;
    END IF;
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER solicitud_reglas_trg BEFORE INSERT OR UPDATE ON solicitud
  FOR EACH ROW EXECUTE FUNCTION solicitud_reglas();
-- Una solicitud no se borra nunca (queda como historia y para el tareo de cambios de sede, D42).
CREATE TRIGGER solicitud_sin_borrar BEFORE DELETE ON solicitud
  FOR EACH ROW EXECUTE FUNCTION prohibir_cambios();

-- Un puesto "cubierto" exige el registro que lo respalda (mismo espíritu que V5).
CREATE FUNCTION relevo_cobertura_requerida() RETURNS trigger
LANGUAGE plpgsql SET search_path = public, pg_temp AS $$
BEGIN
  IF TG_OP = 'UPDATE' AND OLD.estado IS NOT DISTINCT FROM NEW.estado THEN
    RETURN NEW;
  END IF;
  IF (NEW.estado = 'CUBIERTO_DOBLE_TURNO' AND NOT EXISTS (
         SELECT 1 FROM contingencia c WHERE c.relevo_id = NEW.id AND c.tipo = 'DOBLE_TURNO'))
     OR (NEW.estado = 'CUBIERTO_RETEN' AND NOT EXISTS (
         SELECT 1 FROM contingencia c WHERE c.relevo_id = NEW.id AND c.tipo = 'DESPACHO_RETEN'))
     OR (NEW.estado = 'CUBIERTO_CAMBIO_SEDE' AND NOT EXISTS (
         SELECT 1 FROM solicitud s WHERE s.relevo_id = NEW.id AND s.tipo = 'CAMBIO_SEDE'
            AND s.estado = 'AUTORIZADA' AND s.llegada_en IS NOT NULL)) THEN
    RAISE EXCEPTION 'COBERTURA_REQUERIDA: el puesto % no tiene registrada la cobertura que dice tener', NEW.id
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER relevo_cobertura_requerida_trg BEFORE INSERT OR UPDATE ON relevo
  FOR EACH ROW EXECUTE FUNCTION relevo_cobertura_requerida();

-- Una contingencia solo cubre un puesto pendiente; un doble turno necesita su autorización.
CREATE FUNCTION contingencia_con_autorizacion() RETURNS trigger
LANGUAGE plpgsql SET search_path = public, pg_temp AS $$
DECLARE
  s solicitud%ROWTYPE;
BEGIN
  IF (SELECT estado FROM relevo WHERE id = NEW.relevo_id) <> 'PENDIENTE' THEN
    RAISE EXCEPTION 'CONTINGENCIA_INVALIDA: el puesto ya está validado o cubierto' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.tipo = 'DOBLE_TURNO' THEN
    SELECT * INTO s FROM solicitud WHERE id = NEW.solicitud_id;
    IF NOT FOUND OR s.tipo <> 'DOBLE_TURNO' OR s.estado <> 'AUTORIZADA' OR s.relevo_id <> NEW.relevo_id
       OR s.agente_id <> NEW.agente_que_cubre_id THEN
      RAISE EXCEPTION 'DOBLE_TURNO_SIN_AUTORIZACION: el doble turno no tiene una autorización que coincida'
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF NEW.solicitud_id IS NOT NULL THEN
    RAISE EXCEPTION 'CONTINGENCIA_INCOHERENTE: el despacho de retén no lleva solicitud' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER contingencia_con_autorizacion_trg BEFORE INSERT ON contingencia
  FOR EACH ROW EXECUTE FUNCTION contingencia_con_autorizacion();

-- Las horas extras son exactamente las autorizadas. (Si están fuera de 1 a 12, el límite de la
-- tabla ya las rechaza con su propio mensaje.)
CREATE FUNCTION hora_extra_segun_autorizacion() RETURNS trigger
LANGUAGE plpgsql SET search_path = public, pg_temp AS $$
DECLARE
  autorizadas smallint;
BEGIN
  SELECT s.horas INTO autorizadas FROM contingencia c JOIN solicitud s ON s.id = c.solicitud_id
   WHERE c.id = NEW.contingencia_id;
  IF NEW.horas BETWEEN 1 AND 12 AND autorizadas IS DISTINCT FROM NEW.horas THEN
    RAISE EXCEPTION 'HORA_EXTRA_INCOHERENTE: las horas no coinciden con las autorizadas' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER hora_extra_segun_autorizacion_trg BEFORE INSERT ON hora_extra
  FOR EACH ROW EXECUTE FUNCTION hora_extra_segun_autorizacion();

-- ---------- Permisos de la base ----------
GRANT SELECT, INSERT, UPDATE ON solicitud TO cecom_app;
GRANT USAGE ON SEQUENCE solicitud_id_seq TO cecom_app;
GRANT SELECT ON solicitud TO cecom_backup;
GRANT SELECT ON SEQUENCE solicitud_id_seq TO cecom_backup;

REVOKE ALL ON FUNCTION tiene_permiso(bigint, text), cambio_vigente(solicitud),
  agentes_que_quedan(smallint, date, text, bigint),
  solicitud_reglas(), relevo_cobertura_requerida(), contingencia_con_autorizacion(),
  hora_extra_segun_autorizacion()
FROM PUBLIC;
GRANT EXECUTE ON FUNCTION tiene_permiso(bigint, text), cambio_vigente(solicitud),
  agentes_que_quedan(smallint, date, text, bigint),
  solicitud_reglas(), relevo_cobertura_requerida(), contingencia_con_autorizacion(),
  hora_extra_segun_autorizacion()
TO cecom_app;
