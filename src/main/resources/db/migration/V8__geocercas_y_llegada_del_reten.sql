-- =====================================================================
-- V8 · Fase F1.4: mapa y geocercas, y decisiones del 2026-12-07.
--   * Geocercas editables (D83): mover el punto y cambiar el radio (40 a 300 m)
--     con motivo; cada cambio queda en el historial, que nunca se borra, y se
--     puede volver a cualquier versión anterior o al punto original.
--     Edita el ADMIN (todas) y el SUPERVISOR (solo su zona).
--   * El retén confirma su llegada (D76, cambiada): enviarlo NO cubre el puesto;
--     lo cubre cuando el servidor comprueba que está dentro de la geocerca.
--   * El cambio de sede lo autoriza el ADMIN o el SUPERVISOR de la zona (D84).
-- Regla D25: cada migración concede sus permisos explícitamente.
-- =====================================================================

-- ---------- Permisos ----------
INSERT INTO rol_permiso SELECT 3, id, 'ZONA' FROM permiso
 WHERE codigo IN ('GEOCERCA_EDITAR', 'CAMBIO_SEDE_AUTORIZAR');
UPDATE permiso SET descripcion = 'Enviar un retén (cubre el puesto cuando se confirma su llegada)'
 WHERE codigo = 'RETEN_DESPACHAR';

-- ---------- Historial de geocerca: motivo y vuelta a una versión anterior ----------
ALTER TABLE sede_geocerca_historial
  ADD COLUMN motivo     text CHECK (motivo IS NULL OR length(motivo) BETWEEN 10 AND 500),
  ADD COLUMN restaura_a bigint REFERENCES sede_geocerca_historial(id);
ALTER TABLE sede_geocerca_historial DROP CONSTRAINT sede_geocerca_historial_tipo_check;
ALTER TABLE sede_geocerca_historial ADD CONSTRAINT sede_geocerca_historial_tipo_check
  CHECK (tipo IN ('EDICION', 'RESTAURACION', 'RESTAURAR_ORIGINAL', 'IMPORTACION'));
ALTER TABLE sede_geocerca_historial ADD CONSTRAINT sede_geocerca_historial_con_motivo
  CHECK (tipo = 'IMPORTACION' OR motivo IS NOT NULL);
ALTER TABLE sede_geocerca_historial ADD CONSTRAINT sede_geocerca_historial_restaura
  CHECK ((tipo = 'RESTAURACION') = (restaura_a IS NOT NULL));
CREATE INDEX sede_geocerca_historial_sede_ix ON sede_geocerca_historial (sede_id, id DESC);

-- Cada registro del historial debe ser verdad: parte del punto y radio que la sede TIENE en ese
-- momento, lo hace alguien con permiso (el supervisor solo en su zona), el punto queda en Lima
-- y, si es una restauración, lleva exactamente a la versión que dice.
CREATE FUNCTION geocerca_historial_reglas() RETURNS trigger
LANGUAGE plpgsql SET search_path = public, pg_temp AS $$
DECLARE
  s sede%ROWTYPE;
  previa sede_geocerca_historial%ROWTYPE;
  rol_u text;
  zona_u smallint;
BEGIN
  SELECT * INTO s FROM sede WHERE id = NEW.sede_id FOR UPDATE;
  IF NEW.latitud_antes <> s.latitud OR NEW.longitud_antes <> s.longitud OR NEW.radio_antes <> s.radio_m THEN
    RAISE EXCEPTION 'HISTORIAL_INCOHERENTE: el punto o el radio de la sede % cambiaron antes de guardar', s.codigo
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.latitud_nueva = s.latitud AND NEW.longitud_nueva = s.longitud AND NEW.radio_nuevo = s.radio_m THEN
    RAISE EXCEPTION 'GEOCERCA_SIN_CAMBIOS: el punto y el radio son los mismos que ya tiene la sede'
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.latitud_nueva NOT BETWEEN -12.60 AND -11.55 OR NEW.longitud_nueva NOT BETWEEN -77.25 AND -76.55 THEN
    RAISE EXCEPTION 'GEOCERCA_FUERA_DE_LIMA: el punto debe quedar en Lima Metropolitana'
      USING ERRCODE = 'check_violation';
  END IF;
  SELECT ro.codigo, u.zona_id INTO rol_u, zona_u
    FROM usuario u JOIN rol ro ON ro.id = u.rol_id
   WHERE u.id = NEW.usuario_id AND u.estado = 'ACTIVO';
  IF NOT FOUND OR NOT tiene_permiso(NEW.usuario_id,
       CASE WHEN NEW.tipo = 'IMPORTACION' THEN 'IMPORTAR' ELSE 'GEOCERCA_EDITAR' END) THEN
    RAISE EXCEPTION 'GEOCERCA_SIN_PERMISO: quien cambia la geocerca debe ser un usuario activo con permiso'
      USING ERRCODE = 'check_violation';
  END IF;
  IF rol_u = 'SUPERVISOR' AND zona_u IS DISTINCT FROM s.zona_id THEN
    RAISE EXCEPTION 'GEOCERCA_SIN_PERMISO: la sede no es de su zona' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.tipo = 'RESTAURAR_ORIGINAL' AND (NEW.latitud_nueva <> s.latitud_original
       OR NEW.longitud_nueva <> s.longitud_original OR NEW.radio_nuevo <> s.radio_original) THEN
    RAISE EXCEPTION 'HISTORIAL_INCOHERENTE: «restaurar original» debe volver al punto y radio originales'
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.tipo = 'RESTAURACION' THEN
    SELECT * INTO previa FROM sede_geocerca_historial WHERE id = NEW.restaura_a;
    IF NOT FOUND OR previa.sede_id <> NEW.sede_id OR previa.latitud_nueva <> NEW.latitud_nueva
       OR previa.longitud_nueva <> NEW.longitud_nueva OR previa.radio_nuevo <> NEW.radio_nuevo THEN
      RAISE EXCEPTION 'HISTORIAL_INCOHERENTE: la restauración debe volver exactamente a esa versión de la misma sede'
        USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  NEW.hora := now();
  RETURN NEW;
END $$;
CREATE TRIGGER geocerca_historial_reglas_trg BEFORE INSERT ON sede_geocerca_historial
  FOR EACH ROW EXECUTE FUNCTION geocerca_historial_reglas();

-- El punto original no se mueve nunca (es la referencia para «restaurar original»).
CREATE FUNCTION sede_original_fija() RETURNS trigger
LANGUAGE plpgsql SET search_path = public, pg_temp AS $$
BEGIN
  IF NEW.latitud_original <> OLD.latitud_original OR NEW.longitud_original <> OLD.longitud_original
     OR NEW.radio_original <> OLD.radio_original OR NEW.codigo <> OLD.codigo THEN
    RAISE EXCEPTION 'SEDE_ORIGINAL_FIJA: el código y el punto original de una sede no se cambian'
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER sede_original_fija_trg BEFORE UPDATE ON sede
  FOR EACH ROW EXECUTE FUNCTION sede_original_fija();

-- ---------- Retén: envío y llegada ----------
CREATE TABLE envio_reten (
    id                   bigserial PRIMARY KEY,
    relevo_id            bigint NOT NULL REFERENCES relevo(id),
    asignacion_reten_id  bigint NOT NULL REFERENCES asignacion(id),
    agente_id            bigint NOT NULL REFERENCES agente(id),
    sede_id              smallint NOT NULL REFERENCES sede(id),
    estado               text NOT NULL DEFAULT 'EN_CAMINO'
                         CHECK (estado IN ('EN_CAMINO', 'LLEGO', 'CANCELADO', 'SIN_EFECTO')),
    enviado_por          bigint NOT NULL REFERENCES usuario(id),
    enviado_en           timestamptz NOT NULL DEFAULT now(),
    llegada_en           timestamptz,
    llegada_distancia_m  numeric(8,1),
    llegada_lectura_id   bigint REFERENCES lectura_ubicacion(id) ON DELETE SET NULL,
    cerrado_por          bigint REFERENCES usuario(id),
    cerrado_en           timestamptz,
    motivo_cierre        text CHECK (motivo_cierre IS NULL OR length(motivo_cierre) BETWEEN 10 AND 500),
    version              integer NOT NULL DEFAULT 0,
    CONSTRAINT envio_reten_llegada CHECK ((estado = 'LLEGO') = (llegada_en IS NOT NULL)),
    CONSTRAINT envio_reten_llegada_distancia CHECK (estado <> 'LLEGO' OR llegada_distancia_m IS NOT NULL),
    CONSTRAINT envio_reten_cierre CHECK ((estado = 'EN_CAMINO') = (cerrado_en IS NULL)),
    CONSTRAINT envio_reten_cancelado_con_motivo CHECK (estado <> 'CANCELADO' OR motivo_cierre IS NOT NULL)
);
-- Un solo retén en camino por puesto, y un retén no va a dos puestos a la vez.
CREATE UNIQUE INDEX envio_reten_en_camino_uq ON envio_reten (relevo_id) WHERE estado = 'EN_CAMINO';
CREATE UNIQUE INDEX envio_reten_asignacion_uq ON envio_reten (asignacion_reten_id)
  WHERE estado IN ('EN_CAMINO', 'LLEGO');
CREATE INDEX envio_reten_relevo_ix ON envio_reten (relevo_id);

CREATE FUNCTION envio_reten_reglas() RETURNS trigger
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
    SELECT radio_m INTO radio FROM sede WHERE id = NEW.sede_id;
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
CREATE TRIGGER envio_reten_reglas_trg BEFORE INSERT OR UPDATE ON envio_reten
  FOR EACH ROW EXECUTE FUNCTION envio_reten_reglas();
CREATE TRIGGER envio_reten_sin_borrar BEFORE DELETE ON envio_reten
  FOR EACH ROW EXECUTE FUNCTION prohibir_cambios();

-- Si el retén no llega (cancelado o sin efecto), vuelve a estar disponible en su zona.
CREATE FUNCTION envio_reten_libera() RETURNS trigger
LANGUAGE plpgsql SET search_path = public, pg_temp AS $$
BEGIN
  UPDATE asignacion SET estado = 'PROGRAMADA', sede_despacho_id = NULL, version = version + 1
   WHERE id = NEW.asignacion_reten_id AND estado = 'DESPACHADO';
  RETURN NULL;
END $$;
CREATE TRIGGER envio_reten_libera_trg AFTER UPDATE OF estado ON envio_reten
  FOR EACH ROW WHEN (OLD.estado = 'EN_CAMINO' AND NEW.estado IN ('CANCELADO', 'SIN_EFECTO'))
  EXECUTE FUNCTION envio_reten_libera();

-- Un puesto «cubierto por retén» exige que el retén haya llegado (antes bastaba con enviarlo).
CREATE OR REPLACE FUNCTION relevo_cobertura_requerida() RETURNS trigger
LANGUAGE plpgsql SET search_path = public, pg_temp AS $$
BEGIN
  IF TG_OP = 'UPDATE' AND OLD.estado IS NOT DISTINCT FROM NEW.estado THEN
    RETURN NEW;
  END IF;
  IF (NEW.estado = 'CUBIERTO_DOBLE_TURNO' AND NOT EXISTS (
         SELECT 1 FROM contingencia c WHERE c.relevo_id = NEW.id AND c.tipo = 'DOBLE_TURNO'))
     OR (NEW.estado = 'CUBIERTO_RETEN' AND NOT EXISTS (
         SELECT 1 FROM contingencia c JOIN envio_reten e
             ON e.relevo_id = c.relevo_id AND e.asignacion_reten_id = c.asignacion_reten_id
          WHERE c.relevo_id = NEW.id AND c.tipo = 'DESPACHO_RETEN' AND e.estado = 'LLEGO'))
     OR (NEW.estado = 'CUBIERTO_CAMBIO_SEDE' AND NOT EXISTS (
         SELECT 1 FROM solicitud s WHERE s.relevo_id = NEW.id AND s.tipo = 'CAMBIO_SEDE'
            AND s.estado = 'AUTORIZADA' AND s.llegada_en IS NOT NULL)) THEN
    RAISE EXCEPTION 'COBERTURA_REQUERIDA: el puesto % no tiene registrada la cobertura que dice tener', NEW.id
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;

-- La contingencia de retén se registra solo con la llegada confirmada de ESE retén a ESE puesto.
CREATE OR REPLACE FUNCTION contingencia_con_autorizacion() RETURNS trigger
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
  ELSIF NOT EXISTS (SELECT 1 FROM envio_reten e
                     WHERE e.relevo_id = NEW.relevo_id AND e.asignacion_reten_id = NEW.asignacion_reten_id
                       AND e.agente_id = NEW.agente_que_cubre_id AND e.estado = 'LLEGO') THEN
    RAISE EXCEPTION 'RETEN_SIN_LLEGADA: el retén cubre el puesto recién cuando se confirma su llegada'
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;

-- ---------- Permisos de la base ----------
GRANT SELECT, INSERT, UPDATE ON envio_reten TO cecom_app;
GRANT USAGE ON SEQUENCE envio_reten_id_seq TO cecom_app;
GRANT SELECT ON envio_reten TO cecom_backup;
GRANT SELECT ON SEQUENCE envio_reten_id_seq TO cecom_backup;

REVOKE ALL ON FUNCTION geocerca_historial_reglas(), sede_original_fija(), envio_reten_reglas(),
  envio_reten_libera() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION geocerca_historial_reglas(), sede_original_fija(), envio_reten_reglas(),
  envio_reten_libera() TO cecom_app;
