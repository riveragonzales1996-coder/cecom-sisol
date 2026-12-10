-- V26 · F2.2 (primera parte): la app envía la ubicación durante el turno y su llegada se valida
-- sola (D164), con un candado en la base. Reglas: D168 (el servidor decide con su propia hora),
-- D177 (lo que llega tarde lo decide una persona), regla 2 (nunca se corrige una ubicación).

-- ---------- 1) Lecturas que envía la app ----------
-- hora_toma: la calcula el SERVIDOR (hora de recepción menos la edad que midió el reloj interno del
-- celular, que no cambia aunque se cambie la hora en los ajustes). Vacía si no se pudo comprobar
-- (por ejemplo, el celular se reinició entre la toma y el envío).
ALTER TABLE lectura_ubicacion
  ADD COLUMN hora_toma      timestamptz,
  ADD COLUMN edad_envio_ms  integer CHECK (edad_envio_ms BETWEEN 0 AND 86400000),
  ADD COLUMN secuencia      integer CHECK (secuencia >= 0),
  ADD COLUMN simulada       boolean NOT NULL DEFAULT false,
  ADD COLUMN proveedor      text CHECK (proveedor ~ '^[a-z_]{1,20}$'),
  ADD COLUMN dispositivo_id bigint REFERENCES app_dispositivo(id);
ALTER TABLE lectura_ubicacion ADD CONSTRAINT lectura_hora_toma_coherente
  CHECK (hora_toma IS NULL OR (hora_toma <= hora_recepcion AND edad_envio_ms IS NOT NULL));
ALTER TABLE lectura_ubicacion ADD CONSTRAINT lectura_celular_solo_de_la_app
  CHECK (dispositivo_id IS NULL OR origen = 'APP');
CREATE INDEX lectura_agente_toma_ix ON lectura_ubicacion (agente_id, coalesce(hora_toma, hora_celular) DESC);

-- ---------- 2) Relevo validado por el sistema ----------
-- Antes, todo relevo cerrado tenía una persona en validado_por. Ahora también puede cerrarlo el
-- sistema, pero SOLO como «VALIDADO» y SOLO con el candado de la función de abajo.
ALTER TABLE relevo ADD COLUMN validado_por_sistema boolean NOT NULL DEFAULT false;
ALTER TABLE relevo DROP CONSTRAINT relevo_validado_completo;
ALTER TABLE relevo ADD CONSTRAINT relevo_validado_completo CHECK (
  (estado = 'PENDIENTE' AND NOT validado_por_sistema)
  OR (estado <> 'PENDIENTE' AND validado_en IS NOT NULL AND validado_por IS NOT NULL
      AND NOT validado_por_sistema)
  OR (estado = 'VALIDADO' AND validado_en IS NOT NULL AND validado_por IS NULL
      AND validado_por_sistema));

CREATE FUNCTION relevo_validado_por_sistema() RETURNS trigger
LANGUAGE plpgsql SET search_path = public, pg_temp AS $$
DECLARE
  l          lectura_ubicacion%ROWTYPE;
  agente     bigint;
  edad_max   integer;
  radio_max  integer;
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
  IF TG_OP <> 'UPDATE' OR OLD.estado <> 'PENDIENTE' OR NEW.estado <> 'VALIDADO' THEN
    RAISE EXCEPTION 'VALIDACION_SISTEMA: el sistema solo valida un puesto pendiente'
      USING ERRCODE = 'check_violation';
  END IF;
  SELECT a.agente_id INTO agente FROM asignacion a WHERE a.id = NEW.asignacion_id;
  SELECT * INTO l FROM lectura_ubicacion WHERE id = NEW.lectura_id;
  edad_max := coalesce((SELECT valor::integer FROM configuracion
                         WHERE clave = 'relevo.lectura_max_edad_min'), 5);
  SELECT greatest(s.radio_m, coalesce(max(p.radio_m), 0)) INTO radio_max
    FROM sede s LEFT JOIN sede_punto p ON p.sede_id = s.id AND p.activo
   WHERE s.id = NEW.sede_id GROUP BY s.radio_m;
  -- La lectura debe ser del mismo agente, enviada por su celular registrado (no por el
  -- simulador ni simulada), confiable, a tiempo, reciente según la hora del SERVIDOR, y dentro.
  IF l.id IS NULL OR l.agente_id IS DISTINCT FROM agente OR l.origen <> 'APP'
     OR l.dispositivo_id IS NULL
     OR NOT EXISTS (SELECT 1 FROM app_dispositivo d
                     WHERE d.id = l.dispositivo_id AND d.agente_id = agente
                       AND d.revocado_en IS NULL)
     OR l.simulada OR l.baja_confianza OR l.salto_imposible OR l.hora_futura OR l.tardia
     OR l.hora_toma IS NULL OR l.hora_toma < now() - make_interval(mins => edad_max)
     OR l.estado IS DISTINCT FROM 'EN_PUESTO'
     OR NEW.distancia_m IS NULL OR NEW.distancia_m > radio_max THEN
    RAISE EXCEPTION 'VALIDACION_SISTEMA: sin una lectura de la app confiable, reciente y dentro de la geocerca'
      USING ERRCODE = 'check_violation';
  END IF;
  NEW.validado_en := now();
  RETURN NEW;
END $$;
CREATE TRIGGER relevo_validado_por_sistema_trg BEFORE INSERT OR UPDATE ON relevo
  FOR EACH ROW EXECUTE FUNCTION relevo_validado_por_sistema();

-- ---------- 3) Configuración ----------
INSERT INTO configuracion (clave, valor, tipo, minimo, maximo, descripcion) VALUES
  ('gps.intervalo_envio_seg', '120', 'ENTERO', 30, 240,
   'Cada cuántos segundos envía la app la ubicación durante el turno');

REVOKE ALL ON FUNCTION relevo_validado_por_sistema() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION relevo_validado_por_sistema() TO cecom_app;
