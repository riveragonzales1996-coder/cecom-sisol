-- V27 · F2.2 (segunda parte): la llegada del retén y del cambio de sede también se valida sola con
-- la app (D179), el estado del celular para la consola y el relevo de equipos (D51, D54, D70).

-- ---------- 1) Una sola definición de «lectura válida para que el sistema decida solo» ----------
-- La lectura es del agente, la envió su celular vigente (no el simulador), no es simulada ni
-- dudosa, llegó a tiempo, es reciente según la hora del SERVIDOR y está dentro de la geocerca de
-- la sede (el mayor radio entre el punto principal y sus pines). Si algo falta, devuelve false.
CREATE FUNCTION lectura_valida_para_sistema(p_lectura bigint, p_agente bigint, p_sede smallint,
                                            p_distancia numeric)
RETURNS boolean LANGUAGE sql STABLE SET search_path = public, pg_temp AS $$
  SELECT coalesce(
    p_distancia IS NOT NULL
    AND p_distancia <= (SELECT greatest(s.radio_m, coalesce((SELECT max(p.radio_m) FROM sede_punto p
                                                             WHERE p.sede_id = s.id AND p.activo), 0))
                          FROM sede s WHERE s.id = p_sede)
    AND EXISTS (
      SELECT 1 FROM lectura_ubicacion l
        JOIN app_dispositivo d ON d.id = l.dispositivo_id
       WHERE l.id = p_lectura AND l.agente_id = p_agente AND l.origen = 'APP'
         AND d.agente_id = p_agente AND d.revocado_en IS NULL
         AND NOT (l.simulada OR l.baja_confianza OR l.salto_imposible OR l.hora_futura OR l.tardia)
         AND l.hora_toma IS NOT NULL
         AND l.hora_toma >= now() - make_interval(mins => coalesce(
               (SELECT valor::integer FROM configuracion WHERE clave = 'relevo.lectura_max_edad_min'), 5))
         AND l.estado = 'EN_PUESTO'),
    false)
$$;

-- ---------- 2) El sistema también cubre el puesto con el retén o el cambio de sede ----------
ALTER TABLE relevo DROP CONSTRAINT relevo_validado_completo;
ALTER TABLE relevo ADD CONSTRAINT relevo_validado_completo CHECK (
  (estado = 'PENDIENTE' AND NOT validado_por_sistema)
  OR (estado <> 'PENDIENTE' AND validado_en IS NOT NULL AND validado_por IS NOT NULL
      AND NOT validado_por_sistema)
  OR (estado IN ('VALIDADO', 'CUBIERTO_RETEN', 'CUBIERTO_CAMBIO_SEDE') AND validado_en IS NOT NULL
      AND validado_por IS NULL AND validado_por_sistema));

CREATE OR REPLACE FUNCTION relevo_validado_por_sistema() RETURNS trigger
LANGUAGE plpgsql SET search_path = public, pg_temp AS $$
DECLARE
  quien bigint;
BEGIN
  IF TG_OP = 'UPDATE' AND OLD.validado_por_sistema THEN
    IF NEW.validado_por_sistema IS DISTINCT FROM OLD.validado_por_sistema
       OR NEW.lectura_id IS DISTINCT FROM OLD.lectura_id
       OR NEW.distancia_m IS DISTINCT FROM OLD.distancia_m
       OR NEW.validado_en IS DISTINCT FROM OLD.validado_en THEN
      RAISE EXCEPTION 'VALIDACION_SISTEMA: un relevo validado por el sistema no se cambia'
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF NOT NEW.validado_por_sistema THEN
    RETURN NEW;
  END IF;
  IF TG_OP <> 'UPDATE' OR OLD.estado <> 'PENDIENTE' THEN
    RAISE EXCEPTION 'VALIDACION_SISTEMA: el sistema solo valida un puesto pendiente'
      USING ERRCODE = 'check_violation';
  END IF;
  -- De quién debe ser la lectura: del titular, del retén cuya llegada registró el propio sistema
  -- o del agente del cambio de sede autorizado, siempre con la MISMA lectura que probó la llegada.
  IF NEW.estado = 'VALIDADO' THEN
    SELECT a.agente_id INTO quien FROM asignacion a WHERE a.id = NEW.asignacion_id;
  ELSIF NEW.estado = 'CUBIERTO_RETEN' THEN
    SELECT e.agente_id INTO quien FROM envio_reten e
     WHERE e.relevo_id = NEW.id AND e.estado = 'LLEGO' AND e.cerrado_por_sistema
       AND e.llegada_lectura_id = NEW.lectura_id;
  ELSIF NEW.estado = 'CUBIERTO_CAMBIO_SEDE' THEN
    SELECT s.agente_id INTO quien FROM solicitud s
     WHERE s.relevo_id = NEW.id AND s.tipo = 'CAMBIO_SEDE' AND s.estado = 'AUTORIZADA'
       AND s.llegada_en IS NOT NULL AND s.llegada_lectura_id = NEW.lectura_id;
  ELSE
    RAISE EXCEPTION 'VALIDACION_SISTEMA: el sistema solo registra llegadas (titular, retén o cambio de sede)'
      USING ERRCODE = 'check_violation';
  END IF;
  IF quien IS NULL
     OR lectura_valida_para_sistema(NEW.lectura_id, quien, NEW.sede_id, NEW.distancia_m) IS NOT TRUE THEN
    RAISE EXCEPTION 'VALIDACION_SISTEMA: sin una lectura de la app confiable, reciente y dentro de la geocerca'
      USING ERRCODE = 'check_violation';
  END IF;
  NEW.validado_en := now();
  RETURN NEW;
END $$;

-- ---------- 3) La llegada del retén la puede registrar el sistema ----------
ALTER TABLE envio_reten ADD COLUMN cerrado_por_sistema boolean NOT NULL DEFAULT false;

CREATE OR REPLACE FUNCTION envio_reten_reglas() RETURNS trigger
LANGUAGE plpgsql SET search_path = public, pg_temp AS $$
DECLARE
  r relevo%ROWTYPE;
  a asignacion%ROWTYPE;
  radio smallint;
  inmutables text[] := ARRAY['id','relevo_id','asignacion_reten_id','agente_id','sede_id','enviado_por','enviado_en'];
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.estado <> 'EN_CAMINO' OR NEW.llegada_en IS NOT NULL OR NEW.llegada_distancia_m IS NOT NULL
       OR NEW.llegada_lectura_id IS NOT NULL OR NEW.cerrado_por IS NOT NULL OR NEW.motivo_cierre IS NOT NULL
       OR NEW.cerrado_por_sistema THEN
      RAISE EXCEPTION 'ENVIO_INVALIDO: un envío nuevo empieza «en camino»' USING ERRCODE = 'check_violation';
    END IF;
    SELECT * INTO r FROM relevo WHERE id = NEW.relevo_id;
    SELECT * INTO a FROM asignacion WHERE id = NEW.asignacion_reten_id;
    IF r.estado <> 'PENDIENTE' THEN
      RAISE EXCEPTION 'ENVIO_INVALIDO: el puesto ya está validado o cubierto' USING ERRCODE = 'check_violation';
    END IF;
    IF r.sede_id <> NEW.sede_id OR a.tipo <> 'RETEN' OR a.agente_id <> NEW.agente_id
       OR a.fecha_operativa <> r.fecha_operativa OR a.turno <> r.turno
       OR a.zona_id <> (SELECT zona_id FROM sede WHERE id = NEW.sede_id)
       OR a.estado <> 'DESPACHADO' OR a.sede_despacho_id IS DISTINCT FROM NEW.sede_id THEN
      RAISE EXCEPTION 'RETEN_INVALIDO: debe ser un retén de la misma zona y turno, despachado a esta sede'
        USING ERRCODE = 'check_violation';
    END IF;
    NEW.enviado_en := now();
    RETURN NEW;
  END IF;

  IF (SELECT jsonb_object_agg(k, to_jsonb(NEW) -> k) FROM unnest(inmutables) k)
     IS DISTINCT FROM (SELECT jsonb_object_agg(k, to_jsonb(OLD) -> k) FROM unnest(inmutables) k) THEN
    RAISE EXCEPTION 'ENVIO_INMUTABLE: a quién se envió y a dónde no se modifica' USING ERRCODE = 'check_violation';
  END IF;

  IF OLD.estado <> 'EN_CAMINO' THEN
    -- Cerrado: solo la base pone en blanco la lectura al vencer su plazo de retención.
    IF NEW.llegada_lectura_id IS NULL AND OLD.llegada_lectura_id IS NOT NULL
       AND (to_jsonb(NEW) - 'llegada_lectura_id') = (to_jsonb(OLD) - 'llegada_lectura_id') THEN
      RETURN NEW;
    END IF;
    RAISE EXCEPTION 'ENVIO_CERRADO: el envío % ya terminó', OLD.id USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.estado = 'EN_CAMINO' THEN
    RAISE EXCEPTION 'ENVIO_INVALIDO: un envío en camino solo puede llegar, cancelarse o quedar sin efecto'
      USING ERRCODE = 'check_violation';
  END IF;
  -- Lo cierra una persona, o el sistema, y el sistema SOLO registra la llegada (F2.2, D179).
  IF NEW.cerrado_por_sistema THEN
    IF NEW.estado <> 'LLEGO' OR NEW.cerrado_por IS NOT NULL THEN
      RAISE EXCEPTION 'ENVIO_INVALIDO: el sistema solo registra la llegada del retén'
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF NEW.cerrado_por IS NULL THEN
    RAISE EXCEPTION 'ENVIO_INVALIDO: falta quién cierra el envío' USING ERRCODE = 'check_violation';
  END IF;
  NEW.cerrado_en := now();
  SELECT * INTO r FROM relevo WHERE id = NEW.relevo_id;

  IF NEW.estado = 'LLEGO' THEN
    -- El mayor radio entre el punto principal y los pines adicionales vigentes de la sede (V9):
    -- el servidor mide contra el pin que corresponde; aquí se comprueba el tope.
    SELECT greatest(s.radio_m, coalesce((SELECT max(p.radio_m) FROM sede_punto p
                                           WHERE p.sede_id = s.id AND p.activo), 0))
      INTO radio FROM sede s WHERE s.id = NEW.sede_id;
    IF r.estado <> 'PENDIENTE' OR NEW.llegada_distancia_m IS NULL OR NEW.llegada_distancia_m > radio
       OR NEW.llegada_lectura_id IS NULL THEN
      RAISE EXCEPTION 'LLEGADA_INVALIDA: el retén llega solo a un puesto pendiente y dentro de la geocerca'
        USING ERRCODE = 'check_violation';
    END IF;
    -- La lectura que prueba la llegada es del celular del propio retén, y de después del envío.
    IF NOT EXISTS (SELECT 1 FROM lectura_ubicacion l WHERE l.id = NEW.llegada_lectura_id
                      AND l.agente_id = NEW.agente_id AND l.hora_recepcion >= OLD.enviado_en) THEN
      RAISE EXCEPTION 'LLEGADA_INVALIDA: la ubicación debe ser del celular del retén y posterior al envío'
        USING ERRCODE = 'check_violation';
    END IF;
    -- Si la registra el sistema, la lectura además debe ser válida para decidir solo.
    IF NEW.cerrado_por_sistema
       AND lectura_valida_para_sistema(NEW.llegada_lectura_id, NEW.agente_id, NEW.sede_id,
                                       NEW.llegada_distancia_m) IS NOT TRUE THEN
      RAISE EXCEPTION 'VALIDACION_SISTEMA: sin una lectura de la app confiable, reciente y dentro de la geocerca'
        USING ERRCODE = 'check_violation';
    END IF;
    NEW.llegada_en := now();
  ELSIF NEW.llegada_en IS NOT NULL OR NEW.llegada_distancia_m IS NOT NULL OR NEW.llegada_lectura_id IS NOT NULL THEN
    RAISE EXCEPTION 'ENVIO_INVALIDO: un envío cancelado o sin efecto no tiene llegada' USING ERRCODE = 'check_violation';
  ELSIF NEW.estado = 'SIN_EFECTO' AND r.estado = 'PENDIENTE' THEN
    RAISE EXCEPTION 'ENVIO_INVALIDO: queda sin efecto solo si el puesto ya se cubrió de otra forma'
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;

-- ---------- 4) La contingencia del retén que llegó solo la registra el sistema ----------
ALTER TABLE contingencia ALTER COLUMN creado_por DROP NOT NULL;
ALTER TABLE contingencia ADD COLUMN creado_por_sistema boolean NOT NULL DEFAULT false;
ALTER TABLE contingencia ADD CONSTRAINT contingencia_autor CHECK ((creado_por IS NULL) = creado_por_sistema);

CREATE FUNCTION contingencia_por_sistema() RETURNS trigger
LANGUAGE plpgsql SET search_path = public, pg_temp AS $$
BEGIN
  IF NEW.creado_por_sistema AND (NEW.tipo <> 'DESPACHO_RETEN' OR NOT EXISTS (
       SELECT 1 FROM envio_reten e
        WHERE e.relevo_id = NEW.relevo_id AND e.asignacion_reten_id = NEW.asignacion_reten_id
          AND e.agente_id = NEW.agente_que_cubre_id AND e.estado = 'LLEGO' AND e.cerrado_por_sistema)) THEN
    RAISE EXCEPTION 'CONTINGENCIA_INVALIDA: el sistema solo registra el retén cuya llegada validó'
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER contingencia_por_sistema_trg BEFORE INSERT ON contingencia
  FOR EACH ROW EXECUTE FUNCTION contingencia_por_sistema();

-- ---------- 5) Estado del celular (lo envía la app con sus ubicaciones) ----------
ALTER TABLE app_dispositivo
  ADD COLUMN gps_activo        boolean,
  ADD COLUMN permiso_ubicacion text CHECK (permiso_ubicacion IN ('PRECISA', 'APROXIMADA', 'NINGUNO')),
  ADD COLUMN ahorro_bateria    boolean,
  ADD COLUMN estado_en         timestamptz;
GRANT UPDATE (gps_activo, permiso_ubicacion, ahorro_bateria, estado_en) ON app_dispositivo TO cecom_app;

-- ---------- 6) Relevo de equipos (D51, D54, D70): solo agregar ----------
-- Lo registra quien llegó al puesto, desde su celular vigente. Lo no marcado es faltante: lo
-- calcula la base. Un faltante solo avisa: el relevo sigue su curso (D70). El arma es un dato
-- informativo (D51).
CREATE TABLE relevo_equipos (
    id              bigserial PRIMARY KEY,
    uuid            uuid NOT NULL UNIQUE,
    relevo_id       bigint NOT NULL REFERENCES relevo(id),
    agente_id       bigint NOT NULL REFERENCES agente(id),
    sede_id         smallint NOT NULL REFERENCES sede(id),
    dispositivo_id  bigint NOT NULL REFERENCES app_dispositivo(id),
    recibidos       text[] NOT NULL
                    CHECK (recibidos <@ ARRAY['CELULAR','LINTERNA','RADIO','CUADERNO','GARRET']::text[]),
    arma            boolean NOT NULL,
    arma_recibidos  text[] NOT NULL DEFAULT '{}'
                    CHECK (arma_recibidos <@ ARRAY['MUNICION','CORREA','FUNDA']::text[]),
    faltantes       text[] NOT NULL DEFAULT '{}',
    comentario      text CHECK (comentario IS NULL OR length(comentario) BETWEEN 1 AND 500),
    hora_celular    timestamptz NOT NULL,
    hora_recepcion  timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT relevo_equipos_arma CHECK (arma OR cardinality(arma_recibidos) = 0)
);
CREATE INDEX relevo_equipos_relevo_ix ON relevo_equipos (relevo_id, id DESC);

CREATE FUNCTION relevo_equipos_reglas() RETURNS trigger
LANGUAGE plpgsql SET search_path = public, pg_temp AS $$
DECLARE
  r relevo%ROWTYPE;
BEGIN
  SELECT * INTO r FROM relevo WHERE id = NEW.relevo_id;
  IF NOT FOUND OR r.sede_id <> NEW.sede_id THEN
    RAISE EXCEPTION 'EQUIPOS_INVALIDO: el puesto y la sede no coinciden' USING ERRCODE = 'check_violation';
  END IF;
  IF NOT ((r.estado IN ('VALIDADO', 'VALIDADO_CON_EXCEPCION')
            AND (SELECT a.agente_id FROM asignacion a WHERE a.id = r.asignacion_id) = NEW.agente_id)
       OR (r.estado = 'CUBIERTO_RETEN' AND EXISTS (
            SELECT 1 FROM envio_reten e
             WHERE e.relevo_id = r.id AND e.estado = 'LLEGO' AND e.agente_id = NEW.agente_id))
       OR (r.estado = 'CUBIERTO_CAMBIO_SEDE' AND EXISTS (
            SELECT 1 FROM solicitud s
             WHERE s.relevo_id = r.id AND s.tipo = 'CAMBIO_SEDE' AND s.estado = 'AUTORIZADA'
               AND s.llegada_en IS NOT NULL AND s.agente_id = NEW.agente_id))) THEN
    RAISE EXCEPTION 'EQUIPOS_SIN_LLEGADA: los equipos los registra quien llegó a ese puesto'
      USING ERRCODE = 'check_violation';
  END IF;
  IF NOT EXISTS (SELECT 1 FROM app_dispositivo d
                  WHERE d.id = NEW.dispositivo_id AND d.agente_id = NEW.agente_id
                    AND d.revocado_en IS NULL) THEN
    RAISE EXCEPTION 'EQUIPOS_INVALIDO: se registran desde el celular vigente del agente'
      USING ERRCODE = 'check_violation';
  END IF;
  NEW.faltantes :=
    ARRAY(SELECT x FROM unnest(ARRAY['CELULAR','LINTERNA','RADIO','CUADERNO','GARRET']) WITH ORDINALITY AS t(x, n)
           WHERE NOT x = ANY (NEW.recibidos) ORDER BY n)
    || CASE WHEN NEW.arma THEN
         ARRAY(SELECT x FROM unnest(ARRAY['MUNICION','CORREA','FUNDA']) WITH ORDINALITY AS t(x, n)
                WHERE NOT x = ANY (NEW.arma_recibidos) ORDER BY n)
       ELSE '{}'::text[] END;
  NEW.hora_recepcion := now();
  RETURN NEW;
END $$;
CREATE TRIGGER relevo_equipos_reglas_trg BEFORE INSERT ON relevo_equipos
  FOR EACH ROW EXECUTE FUNCTION relevo_equipos_reglas();
CREATE TRIGGER relevo_equipos_solo_agregar_trg BEFORE UPDATE OR DELETE ON relevo_equipos
  FOR EACH ROW EXECUTE FUNCTION solo_agregar();

-- ---------- 7) Permisos de la base ----------
REVOKE ALL ON FUNCTION lectura_valida_para_sistema(bigint, bigint, smallint, numeric),
                       contingencia_por_sistema(), relevo_equipos_reglas() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION lectura_valida_para_sistema(bigint, bigint, smallint, numeric),
                          contingencia_por_sistema(), relevo_equipos_reglas() TO cecom_app;
GRANT SELECT, INSERT ON relevo_equipos TO cecom_app;
GRANT USAGE ON SEQUENCE relevo_equipos_id_seq TO cecom_app;
GRANT SELECT ON relevo_equipos TO cecom_backup;
GRANT SELECT ON SEQUENCE relevo_equipos_id_seq TO cecom_backup;
