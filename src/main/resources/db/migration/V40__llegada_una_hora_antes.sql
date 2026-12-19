-- =====================================================================
-- V40 · La llegada se puede marcar desde una hora antes y cada llegada libera a uno solo de los que
-- salen (D265).
--
-- Hay sedes que se relevan a las 06:00 o a las 06:30 para el turno de las 07:00. Cuando quien
-- entrega el puesto se va, el sistema mira si ya llegó alguien a relevarlo: si llegó, no es una
-- salida indebida. Esta tabla guarda quién salió con la llegada de quién, para que una misma
-- llegada no libere a dos y para que el sistema deje de pedirle la ubicación a quien ya se fue
-- (regla 8). Solo se agrega: nada se cambia ni se borra (regla 5).
-- =====================================================================

-- ---------- 1) Quién ocupa un puesto ----------
-- El retén o el agente del cambio de sede que llegaron a cubrirlo, el del doble turno autorizado o,
-- si nadie lo cubre, su titular (mientras no lo hayan mandado a otra sede). Vacío si no hay nadie.
CREATE FUNCTION ocupante_del_puesto(p_relevo bigint) RETURNS bigint
LANGUAGE sql STABLE SET search_path = public, pg_temp AS $$
  SELECT CASE r.estado
           WHEN 'CUBIERTO_RETEN' THEN
             (SELECT e.agente_id FROM envio_reten e
               WHERE e.relevo_id = r.id AND e.estado = 'LLEGO' ORDER BY e.id DESC LIMIT 1)
           WHEN 'CUBIERTO_CAMBIO_SEDE' THEN
             (SELECT s.agente_id FROM solicitud s
               WHERE s.relevo_id = r.id AND s.tipo = 'CAMBIO_SEDE' AND s.estado = 'AUTORIZADA'
                 AND s.llegada_en IS NOT NULL ORDER BY s.id DESC LIMIT 1)
           WHEN 'CUBIERTO_DOBLE_TURNO' THEN
             (SELECT s.agente_id FROM solicitud s
               WHERE s.relevo_id = r.id AND s.tipo = 'DOBLE_TURNO' AND s.estado = 'AUTORIZADA'
               ORDER BY s.id DESC LIMIT 1)
           ELSE
             (SELECT a.agente_id FROM asignacion a
               WHERE a.id = r.asignacion_id AND a.estado <> 'CANCELADA'
                 AND NOT EXISTS (SELECT 1 FROM solicitud s
                                  WHERE s.relevo_origen_id = r.id AND s.estado = 'AUTORIZADA'
                                    AND cambio_vigente(s)))
         END
    FROM relevo r WHERE r.id = p_relevo
$$;

-- ---------- 2) Cuándo llegó alguien a su turno ----------
-- A su propio puesto, o al que fue a cubrir como retén o por un cambio de sede autorizado. Vacío si
-- todavía no llega.
CREATE FUNCTION llegada_a_su_turno(p_asignacion bigint) RETURNS timestamptz
LANGUAGE sql STABLE SET search_path = public, pg_temp AS $$
  SELECT least(
           (SELECT min(r.validado_en) FROM relevo r
             WHERE r.asignacion_id = a.id AND r.estado IN ('VALIDADO', 'VALIDADO_CON_EXCEPCION')),
           (SELECT min(e.llegada_en) FROM envio_reten e
             WHERE e.asignacion_reten_id = a.id AND e.estado = 'LLEGO'),
           (SELECT min(s.llegada_en) FROM solicitud s
             WHERE s.agente_id = a.agente_id AND s.fecha_operativa = a.fecha_operativa
               AND s.turno = a.turno AND s.tipo = 'CAMBIO_SEDE' AND s.estado = 'AUTORIZADA'))
    FROM asignacion a WHERE a.id = p_asignacion
$$;

-- Desde cuándo cuentan las ubicaciones de alguien para un turno: una hora antes de que empiece. Si
-- viene de trabajar el turno anterior (programado o por doble turno), solo desde 10 minutos antes o
-- desde que llegó: las de antes son del puesto que entrega (hallazgo 105, regla 8).
CREATE FUNCTION ubicaciones_desde(p_asignacion bigint) RETURNS timestamptz
LANGUAGE sql STABLE SET search_path = public, pg_temp AS $$
  SELECT CASE
           WHEN EXISTS (SELECT 1 FROM asignacion p
                         WHERE p.agente_id = a.agente_id AND p.estado <> 'CANCELADA'
                           AND p.inicio < a.inicio AND p.fin > a.inicio - interval '1 hour')
             OR EXISTS (SELECT 1 FROM solicitud s
                         WHERE s.agente_id = a.agente_id AND s.tipo = 'DOBLE_TURNO'
                           AND s.estado = 'AUTORIZADA' AND s.turno <> a.turno
                           AND s.fecha_operativa = a.fecha_operativa
                                                   - CASE a.turno WHEN 'DIURNO' THEN 1 ELSE 0 END)
           THEN least(a.inicio - interval '10 minutes',
                      llegada_a_su_turno(a.id) - interval '5 minutes')
           ELSE a.inicio - interval '1 hour'
         END
    FROM asignacion a WHERE a.id = p_asignacion
$$;

-- ---------- 3) Quién salió con la llegada de quién ----------
CREATE TABLE salida_por_relevo (
    id               bigserial PRIMARY KEY,
    -- El puesto que se entrega y el puesto del turno siguiente cuya llegada lo libera. Cada uno
    -- aparece una sola vez: una llegada no libera a dos.
    saliente_id      bigint NOT NULL UNIQUE REFERENCES relevo(id),
    entrante_id      bigint NOT NULL UNIQUE REFERENCES relevo(id),
    agente_id        bigint NOT NULL REFERENCES agente(id),   -- quien se fue
    sede_id          smallint NOT NULL REFERENCES sede(id),
    fecha_operativa  date NOT NULL,                           -- el turno que terminó
    turno            text NOT NULL CHECK (turno IN ('DIURNO','NOCTURNO')),
    relevo_llego_en  timestamptz NOT NULL,
    salida_en        timestamptz NOT NULL,
    hora             timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT salida_por_relevo_una_por_turno UNIQUE (agente_id, fecha_operativa, turno),
    CONSTRAINT salida_por_relevo_despues_de_llegar CHECK (salida_en >= relevo_llego_en),
    CONSTRAINT salida_por_relevo_otro_puesto CHECK (saliente_id <> entrante_id)
);
CREATE INDEX salida_por_relevo_fecha_idx ON salida_por_relevo (fecha_operativa, turno);
CREATE TRIGGER solo_agregar_trg BEFORE UPDATE OR DELETE ON salida_por_relevo
  FOR EACH ROW EXECUTE FUNCTION solo_agregar();

-- Lo que se guarda tiene que coincidir con los dos puestos tal como están: la misma sede, el turno
-- que sigue, alguien que de verdad llegó (no un doble turno) y que no es la misma persona.
CREATE FUNCTION salida_por_relevo_coherente() RETURNS trigger
LANGUAGE plpgsql SET search_path = public, pg_temp AS $$
DECLARE
  sal relevo%ROWTYPE;
  ent relevo%ROWTYPE;
  llego bigint;
BEGIN
  SELECT * INTO sal FROM relevo WHERE id = NEW.saliente_id;
  SELECT * INTO ent FROM relevo WHERE id = NEW.entrante_id;
  llego := ocupante_del_puesto(NEW.entrante_id);
  IF sal.id IS NULL OR ent.id IS NULL
     OR sal.sede_id <> NEW.sede_id OR ent.sede_id <> NEW.sede_id
     OR sal.fecha_operativa <> NEW.fecha_operativa OR sal.turno <> NEW.turno
     OR ent.turno = sal.turno
     OR ent.fecha_operativa <> sal.fecha_operativa
                               + (CASE sal.turno WHEN 'NOCTURNO' THEN 1 ELSE 0 END)
     OR ent.estado NOT IN ('VALIDADO', 'VALIDADO_CON_EXCEPCION', 'CUBIERTO_RETEN',
                           'CUBIERTO_CAMBIO_SEDE')
     OR ent.validado_en IS DISTINCT FROM NEW.relevo_llego_en
     OR ocupante_del_puesto(sal.id) IS DISTINCT FROM NEW.agente_id
     OR llego IS NULL OR llego = NEW.agente_id THEN
    RAISE EXCEPTION 'SALIDA_INCOHERENTE: el puesto % no lo releva la llegada del puesto %',
      NEW.saliente_id, NEW.entrante_id USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER salida_por_relevo_coherente_trg BEFORE INSERT ON salida_por_relevo
  FOR EACH ROW EXECUTE FUNCTION salida_por_relevo_coherente();

-- ---------- Permisos de la base ----------
GRANT SELECT, INSERT ON salida_por_relevo TO cecom_app;
GRANT USAGE ON SEQUENCE salida_por_relevo_id_seq TO cecom_app;
GRANT SELECT ON salida_por_relevo TO cecom_backup;
GRANT SELECT ON SEQUENCE salida_por_relevo_id_seq TO cecom_backup;
REVOKE ALL ON FUNCTION ocupante_del_puesto(bigint), llegada_a_su_turno(bigint),
  ubicaciones_desde(bigint), salida_por_relevo_coherente()
FROM PUBLIC;
GRANT EXECUTE ON FUNCTION ocupante_del_puesto(bigint), llegada_a_su_turno(bigint),
  ubicaciones_desde(bigint), salida_por_relevo_coherente()
TO cecom_app;
