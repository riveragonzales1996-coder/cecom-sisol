-- =====================================================================
-- V43 · Agentes sin celular: su ingreso lo registra una persona (D274).
--   * El administrador marca a quien no tiene celular, con su motivo, y quita la marca cuando lo
--     repone. Se guarda desde y hasta cuándo, y quién. Con la app activa la marca no vale.
--   * A quien tiene la marca, el operador o el administrador le registra el ingreso escribiendo la
--     hora en que llegó y el motivo. Se guardan las dos horas: la escrita y la del registro.
--   * Se corrige con otro registro (otra hora, o anulado): nada se cambia ni se borra. También con el
--     turno ya terminado: el operador hasta 2 días después; el administrador, siempre.
--   * Vale también para marcar que se queda en un doble turno autorizado (D273). Las horas extras (doble
--     turno o cobertura por horas) se registran solo mientras duran, igual que con celular.
-- Un ingreso a mano NUNCA lleva ubicación ni distancia: no se inventa ninguna.
-- Quien tiene su app sigue exactamente igual. Las funciones copiadas parten de su última versión
-- (la de cada título), con solo lo que se comenta.
-- =====================================================================

-- ---------- 1) Quién no tiene celular, desde cuándo y hasta cuándo ----------
CREATE TABLE agente_sin_celular (
    id           bigserial PRIMARY KEY,
    agente_id    bigint NOT NULL REFERENCES agente(id),
    motivo       text NOT NULL CHECK (length(btrim(motivo)) BETWEEN 10 AND 500),
    desde        timestamptz NOT NULL DEFAULT now(),
    puesta_por   bigint NOT NULL REFERENCES usuario(id),
    hasta        timestamptz,                       -- vacío = sigue sin celular
    quitada_por  bigint REFERENCES usuario(id),     -- vacío con «hasta» = se quitó al activar su app
    CONSTRAINT agente_sin_celular_orden CHECK (hasta IS NULL OR hasta >= desde),
    CONSTRAINT agente_sin_celular_quien CHECK (quitada_por IS NULL OR hasta IS NOT NULL)
);
CREATE UNIQUE INDEX agente_sin_celular_vigente_uq ON agente_sin_celular (agente_id) WHERE hasta IS NULL;
CREATE INDEX agente_sin_celular_agente_ix ON agente_sin_celular (agente_id, desde);

CREATE FUNCTION agente_sin_celular_reglas() RETURNS trigger
LANGUAGE plpgsql SET search_path = public, pg_temp AS $$
BEGIN
  IF TG_OP = 'DELETE' THEN
    RAISE EXCEPTION 'SOLO_AGREGAR: la marca «no tiene celular» se quita, no se borra'
      USING ERRCODE = 'insufficient_privilege';
  END IF;
  IF TG_OP = 'INSERT' THEN
    IF NEW.hasta IS NOT NULL OR NOT EXISTS (SELECT 1 FROM agente g WHERE g.id = NEW.agente_id AND g.activo) THEN
      RAISE EXCEPTION 'SIN_CELULAR_INVALIDO: la marca se pone a un agente vigente y nace abierta'
        USING ERRCODE = 'check_violation';
    END IF;
    IF NOT tiene_permiso(NEW.puesta_por, 'PERSONAL_GESTIONAR') THEN
      RAISE EXCEPTION 'SIN_CELULAR_SIN_PERMISO: la marca la pone quien administra al personal'
        USING ERRCODE = 'check_violation';
    END IF;
    NEW.desde := now();   -- la hora la pone la base
    RETURN NEW;
  END IF;
  -- Lo único que cambia, y una sola vez, es que se quite.
  IF OLD.hasta IS NOT NULL OR NEW.hasta IS NULL
     OR (to_jsonb(NEW) - ARRAY['hasta','quitada_por']) <> (to_jsonb(OLD) - ARRAY['hasta','quitada_por']) THEN
    RAISE EXCEPTION 'SIN_CELULAR_INVALIDO: la marca solo se quita, una vez; para cambiarla se pone otra'
      USING ERRCODE = 'check_violation';
  END IF;
  -- La quita quien administra al personal, o el sistema cuando el agente activa su app.
  IF (NEW.quitada_por IS NOT NULL AND NOT tiene_permiso(NEW.quitada_por, 'PERSONAL_GESTIONAR'))
     OR (NEW.quitada_por IS NULL AND NOT EXISTS (
           SELECT 1 FROM app_dispositivo d WHERE d.agente_id = OLD.agente_id AND d.revocado_en IS NULL)) THEN
    RAISE EXCEPTION 'SIN_CELULAR_SIN_PERMISO: la marca la quita quien administra al personal'
      USING ERRCODE = 'check_violation';
  END IF;
  NEW.hasta := now();
  RETURN NEW;
END $$;
CREATE TRIGGER agente_sin_celular_reglas_trg BEFORE INSERT OR UPDATE OR DELETE ON agente_sin_celular
  FOR EACH ROW EXECUTE FUNCTION agente_sin_celular_reglas();

-- ¿Está sin celular AHORA? Solo con la marca puesta y sin una app activa.
CREATE FUNCTION sin_celular(p_agente bigint) RETURNS boolean
LANGUAGE sql STABLE SET search_path = public, pg_temp AS $$
  SELECT EXISTS (SELECT 1 FROM agente_sin_celular m WHERE m.agente_id = p_agente AND m.hasta IS NULL)
     AND NOT EXISTS (SELECT 1 FROM app_dispositivo d WHERE d.agente_id = p_agente AND d.revocado_en IS NULL)
$$;

-- ¿Tuvo la marca en algún momento de ese turno, aunque hoy ya tenga su app?
CREATE FUNCTION estuvo_sin_celular(p_agente bigint, p_inicio timestamptz, p_fin timestamptz) RETURNS boolean
LANGUAGE sql STABLE SET search_path = public, pg_temp AS $$
  SELECT EXISTS (SELECT 1 FROM agente_sin_celular m
                  WHERE m.agente_id = p_agente AND m.desde < p_fin AND coalesce(m.hasta, 'infinity') > p_inicio)
$$;

-- ---------- 2) Los ingresos a mano y sus correcciones (solo agregar) ----------
CREATE TABLE ingreso_a_mano (
    id              bigserial PRIMARY KEY,
    relevo_id       bigint NOT NULL REFERENCES relevo(id),
    agente_id       bigint NOT NULL REFERENCES agente(id),
    solicitud_id    bigint UNIQUE REFERENCES solicitud(id),       -- lleno = se quedó en ese doble turno
    accion          text NOT NULL CHECK (accion IN ('REGISTRO','CORRECCION','ANULACION')),
    corrige_a       bigint UNIQUE REFERENCES ingreso_a_mano(id),  -- cada uno se corrige una sola vez
    llego_en        timestamptz,                                  -- la hora que escribió la persona
    motivo          text NOT NULL CHECK (length(btrim(motivo)) BETWEEN 10 AND 500),
    registrado_por  bigint NOT NULL REFERENCES usuario(id),
    registrado_en   timestamptz NOT NULL DEFAULT now(),           -- la hora del registro
    CONSTRAINT ingreso_a_mano_corrige CHECK ((accion = 'REGISTRO') = (corrige_a IS NULL)),
    CONSTRAINT ingreso_a_mano_hora    CHECK ((accion = 'ANULACION') = (llego_en IS NULL)),
    CONSTRAINT ingreso_a_mano_doble   CHECK (solicitud_id IS NULL OR accion = 'REGISTRO')
);
CREATE INDEX ingreso_a_mano_relevo_ix ON ingreso_a_mano (relevo_id, id);
CREATE TRIGGER solo_agregar_trg BEFORE UPDATE OR DELETE ON ingreso_a_mano
  FOR EACH ROW EXECUTE FUNCTION solo_agregar();

ALTER TABLE relevo ADD COLUMN ingreso_a_mano_id bigint REFERENCES ingreso_a_mano(id);  -- vacío = ingreso normal
ALTER TABLE relevo ADD CONSTRAINT relevo_a_mano_sin_ubicacion CHECK (ingreso_a_mano_id IS NULL
  OR (estado = 'VALIDADO' AND NOT validado_por_sistema AND lectura_id IS NULL AND distancia_m IS NULL));

CREATE FUNCTION ingreso_a_mano_reglas() RETURNS trigger
LANGUAGE plpgsql SET search_path = public, pg_temp AS $$
DECLARE
  r relevo%ROWTYPE;
  a asignacion%ROWTYPE;
  s solicitud%ROWTYPE;
  horas_desde timestamptz;   -- solo si son horas extras: desde y hasta cuándo duran
  horas_hasta timestamptz;
BEGIN
  NEW.registrado_en := now();
  SELECT * INTO r FROM relevo WHERE id = NEW.relevo_id FOR UPDATE;
  SELECT * INTO a FROM asignacion WHERE id = r.asignacion_id;
  IF NOT tiene_permiso(NEW.registrado_por, 'RELEVO_VALIDAR') THEN
    RAISE EXCEPTION 'INGRESO_A_MANO_SIN_PERMISO: no tiene permiso para registrar ingresos'
      USING ERRCODE = 'check_violation';
  END IF;
  -- Una cobertura por horas que ya terminó (termino_en) no se registra, pero sí se corrige o se anula.
  IF a.id IS NULL OR a.estado = 'CANCELADA' OR (a.termino_en IS NOT NULL AND NEW.accion = 'REGISTRO') THEN
    RAISE EXCEPTION 'INGRESO_A_MANO_INVALIDO: ese puesto ya no está en la programación' USING ERRCODE = 'check_violation';
  END IF;
  IF now() >= a.fin + interval '2 days' AND NOT tiene_permiso(NEW.registrado_por, 'TAREO_CORREGIR') THEN
    RAISE EXCEPTION 'INGRESO_A_MANO_TARDE: pasados 2 días del turno, solo quien corrige el tareo'
      USING ERRCODE = 'check_violation';
  END IF;

  IF NEW.accion = 'REGISTRO' THEN
    IF r.estado <> 'PENDIENTE' THEN
      RAISE EXCEPTION 'INGRESO_A_MANO_INVALIDO: el puesto ya está validado o cubierto' USING ERRCODE = 'check_violation';
    END IF;
    -- En curso: sin celular ahora. De un turno propio ya terminado: también si lo estuvo ese día.
    IF NOT (sin_celular(NEW.agente_id) OR (NEW.solicitud_id IS NULL AND a.fin <= now()
                                           AND estuvo_sin_celular(NEW.agente_id, a.inicio, a.fin))) THEN
      RAISE EXCEPTION 'INGRESO_A_MANO_CON_CELULAR: solo a quien está marcado «no tiene celular» y no tiene la app activa'
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.solicitud_id IS NOT NULL THEN
      SELECT * INTO s FROM solicitud x
       WHERE x.id = NEW.solicitud_id AND x.relevo_id = r.id AND x.agente_id = NEW.agente_id
         AND x.tipo = 'DOBLE_TURNO' AND x.estado = 'AUTORIZADA' AND x.llegada_en IS NULL AND x.termino_en IS NULL
         AND NOT EXISTS (SELECT 1 FROM bitacora an WHERE an.anula_a = x.bitacora_id);
      IF NOT FOUND THEN
        RAISE EXCEPTION 'INGRESO_A_MANO_INVALIDO: ese agente no tiene un doble turno autorizado y sin marcar en ese puesto'
          USING ERRCODE = 'check_violation';
      END IF;
      horas_desde := a.inicio;
      horas_hasta := coalesce(s.cuenta_desde, a.inicio) + s.horas * interval '1 hour';
    ELSIF NEW.agente_id <> a.agente_id THEN
      RAISE EXCEPTION 'INGRESO_A_MANO_INVALIDO: ese puesto no es de ese agente' USING ERRCODE = 'check_violation';
    ELSIF EXISTS (SELECT 1 FROM cobertura c WHERE c.asignacion_id = a.id AND c.horas IS NOT NULL) THEN
      horas_desde := a.inicio;
      horas_hasta := a.fin;
    END IF;
    -- Quien acaba de trabajar ahí todavía está en la sede: eso no dice que se queda (D273).
    IF now() < horas_desde OR now() >= horas_hasta THEN
      RAISE EXCEPTION 'INGRESO_A_MANO_HORAS: las horas extras se registran solo mientras duran'
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.solicitud_id IS NOT NULL THEN
      NEW.llego_en := now();   -- ya estaba en la sede: cuenta desde que se registra, como al marcarlo
      RETURN NEW;
    END IF;
  ELSE
    IF r.ingreso_a_mano_id IS DISTINCT FROM NEW.corrige_a OR NEW.agente_id <> a.agente_id THEN
      RAISE EXCEPTION 'INGRESO_A_MANO_INVALIDO: solo se corrige el ingreso a mano vigente de ese puesto'
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.accion = 'ANULACION' THEN
      IF EXISTS (SELECT 1 FROM solicitud x WHERE x.relevo_origen_id = r.id AND cambio_vigente(x)) THEN
        RAISE EXCEPTION 'INGRESO_A_MANO_CON_CAMBIO: ese agente tiene un cambio de sede en curso desde ese puesto'
          USING ERRCODE = 'check_violation';
      END IF;
      RETURN NEW;
    END IF;
  END IF;

  -- Si ya había llegado y lo cambiaron de sede por fuerza mayor, a la nueva no llegó antes de eso.
  IF NEW.llego_en IS NULL OR NEW.llego_en > now() OR NEW.llego_en >= a.fin
     OR NEW.llego_en < greatest(a.inicio - interval '1 hour',
                                (SELECT date_trunc('minute', max(c.hora)) FROM cambio_fuerza_mayor c
                                  WHERE c.relevo_id = r.id AND c.estado_antes = 'VALIDADO')) THEN
    RAISE EXCEPTION 'INGRESO_A_MANO_HORA: la hora no puede ser futura, ni de más de una hora antes del turno, ni de después de su fin, ni de antes de un cambio por fuerza mayor'
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER ingreso_a_mano_reglas_trg BEFORE INSERT ON ingreso_a_mano
  FOR EACH ROW EXECUTE FUNCTION ingreso_a_mano_reglas();

-- El puesto dice exactamente lo mismo que su ingreso a mano (hora y quién), y solo cambia junto con
-- un registro nuevo hecho en ESTA misma operación (como en fuerza_mayor_en_curso, V32).
CREATE FUNCTION relevo_a_mano() RETURNS trigger
LANGUAGE plpgsql SET search_path = public, pg_temp AS $$
BEGIN
  IF NEW.estado = 'PENDIENTE' THEN
    NEW.ingreso_a_mano_id := NULL;   -- anulado, o vuelve a pendiente por fuerza mayor (D226)
    RETURN NEW;
  END IF;
  IF NEW.ingreso_a_mano_id IS NULL AND (TG_OP = 'INSERT' OR OLD.ingreso_a_mano_id IS NULL) THEN
    RETURN NEW;                      -- un ingreso normal: aquí no se mira nada más
  END IF;
  IF TG_OP = 'UPDATE' AND NEW.ingreso_a_mano_id IS NOT DISTINCT FROM OLD.ingreso_a_mano_id
     AND NEW.validado_en IS NOT DISTINCT FROM OLD.validado_en
     AND NEW.validado_por IS NOT DISTINCT FROM OLD.validado_por THEN
    RETURN NEW;
  END IF;
  IF TG_OP = 'INSERT' OR NOT EXISTS (
       SELECT 1 FROM ingreso_a_mano m
        WHERE m.id = NEW.ingreso_a_mano_id AND m.relevo_id = NEW.id AND m.solicitud_id IS NULL
          AND m.accion <> 'ANULACION' AND m.registrado_en = now()
          AND m.llego_en = NEW.validado_en AND m.registrado_por = NEW.validado_por
          AND m.corrige_a IS NOT DISTINCT FROM OLD.ingreso_a_mano_id
          AND (m.accion = 'REGISTRO') = (OLD.estado = 'PENDIENTE')) THEN
    RAISE EXCEPTION 'RELEVO_A_MANO: el ingreso a mano de un puesto solo cambia con un registro nuevo que diga lo mismo'
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER relevo_a_mano_trg BEFORE INSERT OR UPDATE ON relevo
  FOR EACH ROW EXECUTE FUNCTION relevo_a_mano();

-- (V42) Un ingreso a mano anulado en esta misma operación también vuelve a «pendiente».
CREATE OR REPLACE FUNCTION relevo_coherente() RETURNS trigger
LANGUAGE plpgsql SET search_path = public, pg_temp AS $$
DECLARE
  a asignacion%ROWTYPE;
BEGIN
  IF TG_OP = 'UPDATE' THEN
    IF NEW.asignacion_id <> OLD.asignacion_id THEN
      RAISE EXCEPTION 'RELEVO_INCOHERENTE: un relevo no cambia de puesto' USING ERRCODE = 'check_violation';
    END IF;
    IF OLD.estado <> 'PENDIENTE' AND NEW.estado = 'PENDIENTE'
       AND NOT (OLD.estado = 'VALIDADO' AND fuerza_mayor_en_curso(OLD.id, NEW.sede_id))
       AND NOT (OLD.estado = 'CUBIERTO_DOBLE_TURNO' AND NEW.sede_id = OLD.sede_id
                AND doble_turno_terminado(OLD.id))
       AND NOT (OLD.ingreso_a_mano_id IS NOT NULL AND NEW.sede_id = OLD.sede_id
                AND EXISTS (SELECT 1 FROM ingreso_a_mano m
                             WHERE m.corrige_a = OLD.ingreso_a_mano_id AND m.accion = 'ANULACION'
                               AND m.registrado_en = now())) THEN
      RAISE EXCEPTION 'RELEVO_NO_RETROCEDE: el relevo % ya fue validado o cubierto', OLD.id
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.sede_id <> OLD.sede_id AND NOT fuerza_mayor_en_curso(OLD.id, NEW.sede_id) THEN
      RAISE EXCEPTION 'RELEVO_INCOHERENTE: un relevo solo cambia de sede por fuerza mayor' USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  SELECT * INTO a FROM asignacion WHERE id = NEW.asignacion_id;
  IF a.tipo <> 'TITULAR' OR a.sede_id <> NEW.sede_id
     OR a.fecha_operativa <> NEW.fecha_operativa OR a.turno <> NEW.turno THEN
    RAISE EXCEPTION 'RELEVO_INCOHERENTE: sede, fecha o turno no coinciden con la asignación %', NEW.asignacion_id
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;

-- ---------- 3) Doble turno de quien no tiene celular ----------
-- La llegada lleva la distancia que midió el servidor o, solo en un doble turno, su ingreso a mano.
ALTER TABLE solicitud ADD COLUMN ingreso_a_mano_id bigint REFERENCES ingreso_a_mano(id);
ALTER TABLE solicitud DROP CONSTRAINT solicitud_llegada_coherente;
ALTER TABLE solicitud ADD CONSTRAINT solicitud_llegada_coherente CHECK (
  (llegada_en IS NULL AND ingreso_a_mano_id IS NULL)
  OR (estado = 'AUTORIZADA' AND ingreso_a_mano_id IS NULL AND llegada_distancia_m IS NOT NULL)
  OR (estado = 'AUTORIZADA' AND ingreso_a_mano_id IS NOT NULL AND tipo = 'DOBLE_TURNO'
      AND llegada_en IS NOT NULL AND llegada_distancia_m IS NULL AND llegada_lectura_id IS NULL));

-- (V42) Marcar un doble turno: con su ubicación o, sin celular, con su ingreso a mano. Y soltar el
-- cambio de sede que ya no venía, al anular el ingreso a mano del titular.
CREATE OR REPLACE FUNCTION solicitud_reglas() RETURNS trigger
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
  ultimo_fin timestamptz;
  mutables text[] := ARRAY['estado','resuelto_por','resuelto_en','urgente','motivo_resolucion',
                           'llegada_en','llegada_distancia_m','llegada_lectura_id','bitacora_id',
                           'termino_en','ingreso_a_mano_id','version'];
BEGIN
  -- ------------------------------------------------------------ nueva solicitud
  IF TG_OP = 'INSERT' THEN
    IF NEW.estado <> 'PENDIENTE' OR NEW.resuelto_por IS NOT NULL OR NEW.resuelto_en IS NOT NULL
       OR NEW.urgente OR NEW.motivo_resolucion IS NOT NULL OR NEW.llegada_en IS NOT NULL
       OR NEW.llegada_distancia_m IS NOT NULL OR NEW.llegada_lectura_id IS NOT NULL
       OR NEW.bitacora_id IS NOT NULL OR NEW.termino_en IS NOT NULL THEN
      RAISE EXCEPTION 'SOLICITUD_INVALIDA: una solicitud nace pendiente y sin resolver'
        USING ERRCODE = 'check_violation';
    END IF;
    NEW.solicitado_en := now();   -- la hora la pone la base, nunca quien la envía
    NEW.cuenta_desde := NULL;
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
                    AND a.termino_en IS NULL
                    AND a.fecha_operativa = NEW.fecha_operativa AND a.turno = NEW.turno) THEN
        RAISE EXCEPTION 'DOBLE_TURNO_INVALIDO: el agente ya tiene un puesto en este turno'
          USING ERRCODE = 'check_violation';
      END IF;
      -- Desde cuándo se cuentan las horas: desde que empezó el turno (D115). Si en ese turno ya
      -- terminó otro doble turno de ese puesto o de ese mismo agente (en cualquier puesto, también
      -- por una cobertura D121), desde que se pide: esas horas ya se pagaron. Uno anulado en la
      -- bitácora no cuenta.
      SELECT max(u.fin) INTO ultimo_fin FROM (
        SELECT x.termino_en AS fin FROM solicitud x JOIN contingencia c ON c.solicitud_id = x.id
         WHERE x.fecha_operativa = NEW.fecha_operativa AND x.turno = NEW.turno
           AND (x.relevo_id = NEW.relevo_id OR x.agente_id = NEW.agente_id)
           AND NOT EXISTS (SELECT 1 FROM bitacora an WHERE an.anula_a = c.bitacora_id)
        UNION ALL
        SELECT a.termino_en FROM asignacion a
         WHERE a.agente_id = NEW.agente_id AND a.fecha_operativa = NEW.fecha_operativa
           AND a.turno = NEW.turno) u;
      IF ultimo_fin IS NOT NULL THEN
        NEW.cuenta_desde := greatest(date_trunc('minute', now()), ultimo_fin);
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
    -- Un doble turno autorizado que nadie marcó queda sin efecto: se retiró, se cubrió con otro o
    -- pasaron sus horas. No cambia nada más: quién y cuándo lo autorizó se conserva.
    IF OLD.tipo = 'DOBLE_TURNO' AND OLD.estado = 'AUTORIZADA' AND NEW.estado = 'SIN_EFECTO'
       AND (to_jsonb(NEW) - ARRAY['estado','version']) = (to_jsonb(OLD) - ARRAY['estado','version'])
       AND NOT EXISTS (SELECT 1 FROM contingencia c WHERE c.solicitud_id = OLD.id) THEN
      RETURN NEW;
    END IF;
    -- (V43) Un cambio de sede autorizado que ya no venía, porque al titular se le registró el ingreso
    -- a mano: al anular ese ingreso, en esta misma operación, queda sin efecto. Si no, al volver el
    -- puesto a «pendiente» valdría otra vez. Tampoco cambia nada más.
    IF OLD.tipo = 'CAMBIO_SEDE' AND OLD.estado = 'AUTORIZADA' AND OLD.llegada_en IS NULL AND NEW.estado = 'SIN_EFECTO'
       AND (to_jsonb(NEW) - ARRAY['estado','version']) = (to_jsonb(OLD) - ARRAY['estado','version'])
       AND EXISTS (SELECT 1 FROM ingreso_a_mano m WHERE m.relevo_id = OLD.relevo_id
                      AND m.accion = 'ANULACION' AND m.registrado_en = now()) THEN
      RETURN NEW;
    END IF;
    -- Ya resuelta: solo se registra UNA vez la llegada de un cambio de sede o de un doble turno
    -- autorizado (o la base pone en blanco la lectura al vencer su plazo de retención).
    IF NEW.estado <> OLD.estado OR NEW.resuelto_por IS DISTINCT FROM OLD.resuelto_por
       OR NEW.resuelto_en IS DISTINCT FROM OLD.resuelto_en OR NEW.urgente <> OLD.urgente
       OR NEW.motivo_resolucion IS DISTINCT FROM OLD.motivo_resolucion THEN
      RAISE EXCEPTION 'SOLICITUD_RESUELTA: la solicitud % ya fue resuelta', OLD.id USING ERRCODE = 'check_violation';
    END IF;
    -- El registro de la autorización se anota una sola vez, antes de la llegada.
    IF NEW.bitacora_id IS DISTINCT FROM OLD.bitacora_id
       AND (OLD.bitacora_id IS NOT NULL OR OLD.tipo <> 'DOBLE_TURNO' OR OLD.estado <> 'AUTORIZADA'
            OR OLD.llegada_en IS NOT NULL) THEN
      RAISE EXCEPTION 'SOLICITUD_INMUTABLE: el registro de la autorización no se cambia' USING ERRCODE = 'check_violation';
    END IF;
    -- El fin de un doble turno se anota una sola vez, si alguien lo marcó y nunca en el futuro.
    IF NEW.termino_en IS DISTINCT FROM OLD.termino_en
       AND (OLD.termino_en IS NOT NULL OR NEW.termino_en IS NULL OR OLD.tipo <> 'DOBLE_TURNO'
            OR OLD.estado <> 'AUTORIZADA' OR NEW.termino_en > clock_timestamp()
            OR NOT EXISTS (SELECT 1 FROM contingencia c WHERE c.solicitud_id = OLD.id)) THEN
      RAISE EXCEPTION 'DOBLE_TURNO_INVALIDO: el fin se anota una sola vez y solo en un doble turno marcado'
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.llegada_en IS DISTINCT FROM OLD.llegada_en OR NEW.llegada_distancia_m IS DISTINCT FROM OLD.llegada_distancia_m
       OR NEW.ingreso_a_mano_id IS DISTINCT FROM OLD.ingreso_a_mano_id THEN
      IF OLD.llegada_en IS NOT NULL OR OLD.estado <> 'AUTORIZADA' OR NEW.llegada_en IS NULL
         OR (NEW.llegada_distancia_m IS NULL AND NEW.ingreso_a_mano_id IS NULL) THEN
        RAISE EXCEPTION 'LLEGADA_INVALIDA: la llegada se registra una sola vez y solo si está autorizado'
          USING ERRCODE = 'check_violation';
      END IF;
      -- El doble turno lo marca el propio agente con su app, dentro de la geocerca, después de
      -- autorizado y con el puesto todavía pendiente. Nadie lo marca por él, salvo a quien no tiene
      -- celular (V43): entonces vale el ingreso a mano de ESA solicitud, registrado en esta misma
      -- operación y sin ubicación.
      IF OLD.tipo = 'DOBLE_TURNO' AND (
           OLD.termino_en IS NOT NULL
           OR EXISTS (SELECT 1 FROM contingencia c WHERE c.solicitud_id = OLD.id)
           OR (SELECT estado FROM relevo WHERE id = OLD.relevo_id) <> 'PENDIENTE'
           OR (NEW.ingreso_a_mano_id IS NULL AND (
                 lectura_valida_para_sistema(NEW.llegada_lectura_id, OLD.agente_id, OLD.sede_id,
                                             NEW.llegada_distancia_m) IS NOT TRUE
                 OR NOT EXISTS (SELECT 1 FROM lectura_ubicacion l
                                 WHERE l.id = NEW.llegada_lectura_id
                                   AND l.hora_recepcion >= OLD.resuelto_en)))
           OR (NEW.ingreso_a_mano_id IS NOT NULL AND NOT EXISTS (
                 SELECT 1 FROM ingreso_a_mano m
                  WHERE m.id = NEW.ingreso_a_mano_id AND m.solicitud_id = OLD.id
                    AND m.registrado_en = now()))) THEN
        RAISE EXCEPTION 'DOBLE_TURNO_SIN_MARCA: falta la ubicación del propio agente, dentro de la sede y de después de la autorización'
          USING ERRCODE = 'check_violation';
      END IF;
      NEW.llegada_en := now();
    ELSIF NEW.llegada_lectura_id IS DISTINCT FROM OLD.llegada_lectura_id AND NEW.llegada_lectura_id IS NOT NULL THEN
      RAISE EXCEPTION 'LLEGADA_INVALIDA: la lectura de llegada no se cambia' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  IF NEW.llegada_en IS NOT NULL OR NEW.llegada_distancia_m IS NOT NULL OR NEW.llegada_lectura_id IS NOT NULL
     OR NEW.bitacora_id IS NOT NULL OR NEW.termino_en IS NOT NULL THEN
    RAISE EXCEPTION 'LLEGADA_INVALIDA: primero se autoriza' USING ERRCODE = 'check_violation';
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
    IF rol_res = 'SUPERVISOR' AND NOT usuario_tiene_zona(NEW.resuelto_por, NEW.zona_id) THEN
      RAISE EXCEPTION 'AUTORIZACION_INVALIDA: la solicitud no es de su zona' USING ERRCODE = 'check_violation';
    END IF;
  ELSE
    -- Urgencia (D69): un supervisor de OTRA zona, solo para autorizar, con motivo y tras la espera.
    IF NEW.estado <> 'AUTORIZADA' OR rol_res <> 'SUPERVISOR' OR usuario_tiene_zona(NEW.resuelto_por, NEW.zona_id)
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

-- ---------- Permisos de la base (D25) ----------
GRANT SELECT, INSERT ON agente_sin_celular TO cecom_app;
GRANT UPDATE (hasta, quitada_por) ON agente_sin_celular TO cecom_app;
GRANT SELECT, INSERT ON ingreso_a_mano TO cecom_app;
GRANT USAGE ON SEQUENCE agente_sin_celular_id_seq, ingreso_a_mano_id_seq TO cecom_app;
GRANT SELECT ON agente_sin_celular, ingreso_a_mano TO cecom_backup;
GRANT SELECT ON SEQUENCE agente_sin_celular_id_seq, ingreso_a_mano_id_seq TO cecom_backup;
REVOKE ALL ON FUNCTION agente_sin_celular_reglas(), sin_celular(bigint),
  estuvo_sin_celular(bigint, timestamptz, timestamptz), ingreso_a_mano_reglas(), relevo_a_mano() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION agente_sin_celular_reglas(), sin_celular(bigint),
  estuvo_sin_celular(bigint, timestamptz, timestamptz), ingreso_a_mano_reglas(), relevo_a_mano() TO cecom_app;
