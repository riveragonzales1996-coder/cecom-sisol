-- =====================================================================
-- V9 · Fase F1.4 (segunda parte): agregar y quitar sedes y pines de geocerca.
--   * Sedes nuevas (D90): las crea el ADMIN desde el mapa. Una sede no se borra:
--     se da de baja con motivo (y se puede reactivar). No se da de baja si tiene
--     agentes programados en el turno actual o en turnos futuros.
--   * Varios pines por sede (D91): además del punto principal, hasta 5 pines
--     adicionales (otra puerta, otro acceso), cada uno con su radio. El agente
--     está «en su puesto» dentro de cualquiera. Un pin adicional queda a 500 m o
--     menos del punto principal. Se agregan y se eliminan con motivo; no se
--     editan (para moverlo: eliminar y agregar). Nada se borra.
-- Regla D25: cada migración concede sus permisos explícitamente.
-- =====================================================================

-- ---------- Permiso nuevo ----------
INSERT INTO permiso (id, codigo, descripcion) VALUES
  (30, 'SEDES_GESTIONAR', 'Crear sedes, darlas de baja y reactivarlas');
INSERT INTO rol_permiso SELECT 1, id, 'TODO' FROM permiso WHERE codigo = 'SEDES_GESTIONAR';

-- ---------- Distancia entre dos puntos (Haversine), igual que la del servidor ----------
CREATE FUNCTION distancia_m(lat1 numeric, lon1 numeric, lat2 numeric, lon2 numeric)
RETURNS double precision
LANGUAGE sql IMMUTABLE SET search_path = public, pg_temp AS $$
  SELECT 2 * 6371008.8 * asin(least(1.0, sqrt(
           power(sin(radians((lat2 - lat1)::double precision) / 2), 2)
           + cos(radians(lat1::double precision)) * cos(radians(lat2::double precision))
             * power(sin(radians((lon2 - lon1)::double precision) / 2), 2))))
$$;

-- ---------- Sedes: alta y baja ----------
ALTER TABLE sede
  ADD COLUMN creado_por  bigint REFERENCES usuario(id),
  ADD COLUMN creado_en   timestamptz,
  ADD COLUMN baja_por    bigint REFERENCES usuario(id),
  ADD COLUMN baja_en     timestamptz,
  ADD COLUMN baja_motivo text CHECK (baja_motivo IS NULL OR length(baja_motivo) BETWEEN 10 AND 500);
ALTER TABLE sede ADD CONSTRAINT sede_baja_coherente
  CHECK (activa = (baja_en IS NULL) AND activa = (baja_por IS NULL) AND activa = (baja_motivo IS NULL));
ALTER TABLE sede ADD CONSTRAINT sede_en_lima
  CHECK (latitud BETWEEN -12.60 AND -11.55 AND longitud BETWEEN -77.25 AND -76.55);
-- Dos sedes vigentes no llevan el mismo nombre.
CREATE UNIQUE INDEX sede_nombre_vigente_uq ON sede (upper(nombre)) WHERE activa;

CREATE FUNCTION sede_alta_y_baja() RETURNS trigger
LANGUAGE plpgsql SET search_path = public, pg_temp AS $$
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NOT NEW.activa THEN
      RAISE EXCEPTION 'SEDE_INVALIDA: una sede nueva empieza activa' USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.latitud <> NEW.latitud_original OR NEW.longitud <> NEW.longitud_original
       OR NEW.radio_m <> NEW.radio_original THEN
      RAISE EXCEPTION 'SEDE_INVALIDA: el punto original de una sede nueva es su primer punto'
        USING ERRCODE = 'check_violation';
    END IF;
    -- Una sede creada por una persona: debe tener el permiso. (Las cargas de datos no llevan autor.)
    IF NEW.creado_por IS NOT NULL THEN
      IF NOT tiene_permiso(NEW.creado_por, 'SEDES_GESTIONAR') THEN
        RAISE EXCEPTION 'SEDE_SIN_PERMISO: quien crea la sede debe ser un usuario activo con permiso'
          USING ERRCODE = 'check_violation';
      END IF;
      NEW.creado_en := now();
    END IF;
    RETURN NEW;
  END IF;

  IF NEW.creado_por IS DISTINCT FROM OLD.creado_por OR NEW.creado_en IS DISTINCT FROM OLD.creado_en THEN
    RAISE EXCEPTION 'SEDE_INVALIDA: quién creó la sede no se cambia' USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.activa AND NOT NEW.activa THEN
    IF NOT tiene_permiso(NEW.baja_por, 'SEDES_GESTIONAR') THEN
      RAISE EXCEPTION 'SEDE_SIN_PERMISO: quien da de baja la sede debe ser un usuario activo con permiso'
        USING ERRCODE = 'check_violation';
    END IF;
    IF EXISTS (SELECT 1 FROM asignacion a
                WHERE (a.sede_id = NEW.id OR a.sede_despacho_id = NEW.id)
                  AND a.estado <> 'CANCELADA' AND a.fin > now()) THEN
      RAISE EXCEPTION 'SEDE_CON_PUESTOS: la sede % tiene agentes programados en el turno actual o en turnos futuros', NEW.codigo
        USING ERRCODE = 'check_violation';
    END IF;
    NEW.baja_en := now();
  ELSIF NOT OLD.activa AND NEW.activa THEN
    -- Reactivar: lo hace alguien con permiso; la aplicación lo deja en la bitácora.
    NULL;
  ELSIF NOT NEW.activa AND (NEW.baja_en IS DISTINCT FROM OLD.baja_en OR NEW.baja_por IS DISTINCT FROM OLD.baja_por
        OR NEW.baja_motivo IS DISTINCT FROM OLD.baja_motivo OR NEW.latitud <> OLD.latitud
        OR NEW.longitud <> OLD.longitud OR NEW.radio_m <> OLD.radio_m) THEN
    RAISE EXCEPTION 'SEDE_DE_BAJA: una sede de baja no se modifica; primero se reactiva'
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER sede_alta_y_baja_trg BEFORE INSERT OR UPDATE ON sede
  FOR EACH ROW EXECUTE FUNCTION sede_alta_y_baja();

-- A una sede de baja no se le programan agentes.
CREATE FUNCTION asignacion_sede_vigente() RETURNS trigger
LANGUAGE plpgsql SET search_path = public, pg_temp AS $$
BEGIN
  IF EXISTS (SELECT 1 FROM sede s
              WHERE s.id IN (NEW.sede_id, NEW.sede_despacho_id) AND NOT s.activa) THEN
    RAISE EXCEPTION 'SEDE_DE_BAJA: no se programan agentes en una sede dada de baja'
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER asignacion_sede_vigente_trg BEFORE INSERT OR UPDATE OF sede_id, sede_despacho_id ON asignacion
  FOR EACH ROW EXECUTE FUNCTION asignacion_sede_vigente();

-- ---------- Pines adicionales de geocerca ----------
CREATE TABLE sede_punto (
    id          bigserial PRIMARY KEY,
    sede_id     smallint NOT NULL REFERENCES sede(id),
    nombre      text NOT NULL CHECK (length(nombre) BETWEEN 2 AND 60),
    latitud     numeric(9,6) NOT NULL,
    longitud    numeric(9,6) NOT NULL,
    radio_m     smallint NOT NULL CHECK (radio_m BETWEEN 40 AND 300),
    motivo      text NOT NULL CHECK (length(motivo) BETWEEN 10 AND 500),
    creado_por  bigint NOT NULL REFERENCES usuario(id),
    creado_en   timestamptz NOT NULL DEFAULT now(),
    activo      boolean NOT NULL DEFAULT true,
    baja_por    bigint REFERENCES usuario(id),
    baja_en     timestamptz,
    baja_motivo text CHECK (baja_motivo IS NULL OR length(baja_motivo) BETWEEN 10 AND 500),
    CONSTRAINT sede_punto_baja_coherente
      CHECK (activo = (baja_en IS NULL) AND activo = (baja_por IS NULL) AND activo = (baja_motivo IS NULL)),
    CONSTRAINT sede_punto_en_lima
      CHECK (latitud BETWEEN -12.60 AND -11.55 AND longitud BETWEEN -77.25 AND -76.55)
);
CREATE INDEX sede_punto_sede_ix ON sede_punto (sede_id) WHERE activo;
CREATE UNIQUE INDEX sede_punto_nombre_uq ON sede_punto (sede_id, upper(nombre)) WHERE activo;

-- ¿Puede esta persona cambiar las geocercas de esta sede? (permiso, y el supervisor solo en su zona)
CREATE FUNCTION puede_editar_geocerca(p_usuario bigint, p_zona smallint) RETURNS boolean
LANGUAGE sql STABLE SET search_path = public, pg_temp AS $$
  SELECT tiene_permiso(p_usuario, 'GEOCERCA_EDITAR')
     AND EXISTS (SELECT 1 FROM usuario u JOIN rol ro ON ro.id = u.rol_id
                  WHERE u.id = p_usuario AND u.estado = 'ACTIVO'
                    AND (ro.codigo <> 'SUPERVISOR' OR u.zona_id = p_zona))
$$;

CREATE FUNCTION sede_punto_reglas() RETURNS trigger
LANGUAGE plpgsql SET search_path = public, pg_temp AS $$
DECLARE
  s sede%ROWTYPE;
BEGIN
  -- Con la sede bloqueada: dos personas no agregan pines a la vez sin verse.
  SELECT * INTO s FROM sede WHERE id = NEW.sede_id FOR UPDATE;
  IF TG_OP = 'INSERT' THEN
    IF NOT NEW.activo OR NEW.baja_por IS NOT NULL OR NEW.baja_motivo IS NOT NULL THEN
      RAISE EXCEPTION 'PIN_INVALIDO: un pin nuevo empieza vigente' USING ERRCODE = 'check_violation';
    END IF;
    IF NOT s.activa THEN
      RAISE EXCEPTION 'SEDE_DE_BAJA: no se agregan pines a una sede dada de baja' USING ERRCODE = 'check_violation';
    END IF;
    IF NOT puede_editar_geocerca(NEW.creado_por, s.zona_id) THEN
      RAISE EXCEPTION 'GEOCERCA_SIN_PERMISO: quien agrega el pin debe tener permiso sobre esa sede'
        USING ERRCODE = 'check_violation';
    END IF;
    IF distancia_m(s.latitud, s.longitud, NEW.latitud, NEW.longitud) > 500 THEN
      RAISE EXCEPTION 'PIN_LEJOS: un pin adicional debe quedar a 500 m o menos del punto principal de la sede'
        USING ERRCODE = 'check_violation';
    END IF;
    IF (SELECT count(*) FROM sede_punto p WHERE p.sede_id = NEW.sede_id AND p.activo) >= 5 THEN
      RAISE EXCEPTION 'PIN_TOPE: una sede admite como máximo 5 pines adicionales' USING ERRCODE = 'check_violation';
    END IF;
    NEW.creado_en := now();
    RETURN NEW;
  END IF;

  IF NOT OLD.activo THEN
    RAISE EXCEPTION 'PIN_ELIMINADO: el pin % ya fue eliminado', OLD.id USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.activo OR (to_jsonb(NEW) - ARRAY['activo','baja_por','baja_en','baja_motivo'])
                   <> (to_jsonb(OLD) - ARRAY['activo','baja_por','baja_en','baja_motivo']) THEN
    RAISE EXCEPTION 'PIN_INMUTABLE: un pin no se edita; se elimina y se agrega de nuevo'
      USING ERRCODE = 'check_violation';
  END IF;
  IF NOT puede_editar_geocerca(NEW.baja_por, s.zona_id) THEN
    RAISE EXCEPTION 'GEOCERCA_SIN_PERMISO: quien elimina el pin debe tener permiso sobre esa sede'
      USING ERRCODE = 'check_violation';
  END IF;
  NEW.baja_en := now();
  RETURN NEW;
END $$;
CREATE TRIGGER sede_punto_reglas_trg BEFORE INSERT OR UPDATE ON sede_punto
  FOR EACH ROW EXECUTE FUNCTION sede_punto_reglas();
CREATE TRIGGER sede_punto_sin_borrar BEFORE DELETE ON sede_punto
  FOR EACH ROW EXECUTE FUNCTION prohibir_cambios();

-- Si el punto principal se mueve, los pines adicionales deben seguir a 500 m o menos.
CREATE FUNCTION sede_pines_cerca() RETURNS trigger
LANGUAGE plpgsql SET search_path = public, pg_temp AS $$
BEGIN
  IF EXISTS (SELECT 1 FROM sede_punto p WHERE p.sede_id = NEW.id AND p.activo
                AND distancia_m(NEW.latitud, NEW.longitud, p.latitud, p.longitud) > 500) THEN
    RAISE EXCEPTION 'PIN_LEJOS: algún pin adicional quedaría a más de 500 m del punto principal; elimínalo primero'
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER sede_pines_cerca_trg BEFORE UPDATE OF latitud, longitud ON sede
  FOR EACH ROW WHEN (OLD.latitud IS DISTINCT FROM NEW.latitud OR OLD.longitud IS DISTINCT FROM NEW.longitud)
  EXECUTE FUNCTION sede_pines_cerca();

-- ---------- La llegada del retén: el tope es el mayor radio de los pines de la sede ----------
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
       OR NEW.llegada_lectura_id IS NOT NULL OR NEW.cerrado_por IS NOT NULL OR NEW.motivo_cierre IS NOT NULL THEN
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
  IF NEW.cerrado_por IS NULL THEN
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
    NEW.llegada_en := now();
  ELSIF NEW.llegada_en IS NOT NULL OR NEW.llegada_distancia_m IS NOT NULL OR NEW.llegada_lectura_id IS NOT NULL THEN
    RAISE EXCEPTION 'ENVIO_INVALIDO: un envío cancelado o sin efecto no tiene llegada' USING ERRCODE = 'check_violation';
  ELSIF NEW.estado = 'SIN_EFECTO' AND r.estado = 'PENDIENTE' THEN
    RAISE EXCEPTION 'ENVIO_INVALIDO: queda sin efecto solo si el puesto ya se cubrió de otra forma'
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;

-- ---------- Permisos de la base ----------
GRANT SELECT, INSERT, UPDATE ON sede_punto TO cecom_app;
GRANT USAGE ON SEQUENCE sede_punto_id_seq TO cecom_app;
GRANT SELECT ON sede_punto TO cecom_backup;
GRANT SELECT ON SEQUENCE sede_punto_id_seq TO cecom_backup;

REVOKE ALL ON FUNCTION distancia_m(numeric, numeric, numeric, numeric), sede_alta_y_baja(),
  asignacion_sede_vigente(), puede_editar_geocerca(bigint, smallint), sede_punto_reglas(),
  sede_pines_cerca() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION distancia_m(numeric, numeric, numeric, numeric), sede_alta_y_baja(),
  asignacion_sede_vigente(), puede_editar_geocerca(bigint, smallint), sede_punto_reglas(),
  sede_pines_cerca() TO cecom_app;
