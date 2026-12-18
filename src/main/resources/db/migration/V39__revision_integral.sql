-- =====================================================================
-- V39 · Revisión integral del 17/12/2026 (hallazgos 151 en adelante)
-- =====================================================================

-- ---------- 1) Hallazgo 152: el borrado de 90 días no se traba con una llegada del sistema ----------
-- Al borrar una lectura vencida, la base deja en blanco el enlace de los registros que apuntaban a
-- ella (ON DELETE SET NULL). En un relevo validado por el sistema ese cambio lo rechazaba el candado
-- de V26/V32: fallaba el grupo entero de 5000 lecturas y, como cada hora se reintenta el mismo
-- grupo, el borrado de 90 días (aviso al agente, Ley 29733) se detenía para siempre.
-- Ahora se acepta ese único cambio, y solo si la lectura ya no existe: nadie puede quitar a mano la
-- prueba de una llegada mientras la lectura siga guardada. Es el mismo criterio que ya tenían el
-- retén (V8, V27) y el cambio de sede (V31). Lo demás del candado queda igual que en V32.
CREATE OR REPLACE FUNCTION relevo_validado_por_sistema() RETURNS trigger
LANGUAGE plpgsql SET search_path = public, pg_temp AS $$
DECLARE
  quien bigint;
BEGIN
  IF TG_OP = 'UPDATE' AND OLD.validado_por_sistema THEN
    IF NEW.lectura_id IS NULL AND OLD.lectura_id IS NOT NULL
       AND (to_jsonb(NEW) - 'lectura_id') = (to_jsonb(OLD) - 'lectura_id')
       AND NOT EXISTS (SELECT 1 FROM lectura_ubicacion l WHERE l.id = OLD.lectura_id) THEN
      RETURN NEW;
    END IF;
    IF NEW.estado = 'PENDIENTE' AND NOT NEW.validado_por_sistema AND NEW.lectura_id IS NULL
       AND NEW.distancia_m IS NULL AND NEW.validado_en IS NULL
       AND fuerza_mayor_en_curso(OLD.id, NEW.sede_id) THEN
      RETURN NEW;
    END IF;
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

-- ---------- 2) Hallazgo 158: el texto del aviso que aceptaron los agentes no se cambia ----------
-- La aplicación solo lee el texto del aviso (consentimiento, regla 8). Si pudiera cambiarlo, el
-- texto que un agente aceptó podría reescribirse después. Una versión nueva del aviso se agrega con
-- una migración, como la 0.1.
REVOKE INSERT, UPDATE ON texto_consentimiento FROM cecom_app;

-- ---------- 3) Hallazgo 151: ningún agente queda con su «última lectura» en el futuro ----------
-- Una lectura sin edad medida y con la hora del celular adelantada dejaba el resumen del agente
-- con una hora futura, y las lecturas reales siguientes ya no lo actualizaban. La aplicación ya no
-- lo hace; esto corrige, una sola vez, a quien hubiera quedado así: vale la hora en que esa lectura
-- llegó al servidor.
UPDATE estado_agente_actual e
   SET hora_ultima_lectura = coalesce(
         (SELECT l.hora_recepcion FROM lectura_ubicacion l WHERE l.id = e.ultima_lectura_id), now()),
       actualizado_en = now()
 WHERE e.hora_ultima_lectura > now();
