#!/usr/bin/env python3
"""
Pruebas de la base de datos de CECOM SISOL contra un PostgreSQL REAL.

Uso:  python3 probar_bd.py --host /tmp/pgsock --port 55432
Requisito: base 'cecom' creada con db/init/00_roles.sql + 01_endurecer.sql y migraciones aplicadas
(incluido db/dev-data/R__sedes_demo.sql).

Cada prueba dice qué rol la ejecuta, el SQL, y qué se espera:
  ("ok", None)            -> debe ejecutarse sin error
  ("error", "texto")      -> debe fallar y el error debe contener "texto"
  ("valor", "esperado")   -> la consulta debe devolver exactamente "esperado"
"""
import argparse, os, subprocess, sys, threading

ARG = argparse.ArgumentParser()
ARG.add_argument("--host", default="/tmp/pgsock")
ARG.add_argument("--port", default="55432")
A = ARG.parse_args()

# Las claves (si hacen falta) se leen de ~/.pgpass; nunca de este archivo.
ENTORNO = {k: v for k, v in os.environ.items() if k != "PGPASSWORD"}

def psql(rol, sql):
    r = subprocess.run(
        ["psql", "-X", "-q", "-A", "-t", "-h", A.host, "-p", A.port, "-U", rol, "-d", "cecom",
         "-v", "ON_ERROR_STOP=1", "-c", sql],
        capture_output=True, text=True, env=ENTORNO)
    return r.returncode, r.stdout.strip(), r.stderr.strip()

ARGON = "$argon2id$v=19$m=19456,t=2,p=1$c2FsdHNhbHQ$aGFzaGhhc2g"
FIX = f"""
INSERT INTO usuario (usuario, nombre, rol_id, hash_clave) VALUES ('admin.prueba','Admin Prueba',1,'{ARGON}');
INSERT INTO agente (dni, nombres, apellidos, celular, zona_id) VALUES
  ('40000001','Ana','Prueba','912345678',3), ('40000002','Luis','Prueba','912345679',3);
INSERT INTO asignacion (agente_id, tipo, sede_id, zona_id, fecha_operativa, turno, inicio, fin)
  SELECT a.id,'TITULAR',(SELECT id FROM sede WHERE codigo='S01'),3,'2026-12-03','NOCTURNO',
         '2026-12-04 00:00Z','2026-12-04 12:00Z' FROM agente a WHERE dni='40000001';
INSERT INTO asignacion (agente_id, tipo, sede_id, zona_id, fecha_operativa, turno, inicio, fin)
  SELECT a.id,'TITULAR',(SELECT id FROM sede WHERE codigo='S01'),3,'2026-12-04','DIURNO',
         '2026-12-04 12:00Z','2026-12-05 00:00Z' FROM agente a WHERE dni='40000001';
INSERT INTO relevo (asignacion_id, sede_id, fecha_operativa, turno)
  SELECT id, sede_id, fecha_operativa, turno FROM asignacion;
-- Agente 2: titular de S01 el turno ANTERIOR (2026-12-03 diurno): es el «saliente» que puede
-- quedarse en doble turno el nocturno. Se crea después de los relevos para no agregar un puesto.
INSERT INTO asignacion (agente_id, tipo, sede_id, zona_id, fecha_operativa, turno, inicio, fin)
  SELECT a.id,'TITULAR',(SELECT id FROM sede WHERE codigo='S01'),3,'2026-12-03','DIURNO',
         '2026-12-03 12:00Z','2026-12-04 00:00Z' FROM agente a WHERE dni='40000002';
INSERT INTO lectura_ubicacion (uuid, agente_id, latitud, longitud, precision_m, hora_celular, hora_recepcion)
  SELECT '11111111-1111-1111-1111-111111111111', id, -12.0265, -76.9182, 8, now() - interval '100 days', now() - interval '100 days'
  FROM agente WHERE dni='40000001';
INSERT INTO lectura_ubicacion (uuid, agente_id, latitud, longitud, precision_m, hora_celular)
  SELECT '22222222-2222-2222-2222-222222222222', id, -12.0265, -76.9182, 8, now() FROM agente WHERE dni='40000001';
"""

U = "(SELECT id FROM usuario WHERE usuario='admin.prueba')"
AG1 = "(SELECT id FROM agente WHERE dni='40000001')"
AG2 = "(SELECT id FROM agente WHERE dni='40000002')"
REL = "(SELECT min(id) FROM relevo)"
REL2 = "(SELECT max(id) FROM relevo)"
S01 = "(SELECT id FROM sede WHERE codigo='S01')"

def doble_autorizado(rel, agente, horas):
    """Solicitud de doble turno + autorización del ADMIN de prueba (como haría el sistema)."""
    return (f"INSERT INTO solicitud (tipo,relevo_id,sede_id,zona_id,fecha_operativa,turno,agente_id,horas,solicitado_por) "
            f"SELECT 'DOBLE_TURNO', r.id, r.sede_id, s.zona_id, r.fecha_operativa, r.turno, {agente}, {horas}, {U} "
            f"FROM relevo r JOIN sede s ON s.id=r.sede_id WHERE r.id={rel}; "
            f"UPDATE solicitud SET estado='AUTORIZADA', resuelto_por={U} WHERE relevo_id={rel} AND estado='PENDIENTE'; ")

def marcado(rel):
    """La marca del agente: como postgres y sin candados, porque aquí no hay un celular con la app."""
    return ("(preparación) el agente marcó su doble turno", "postgres",
            "SET session_replication_role = replica; UPDATE solicitud SET llegada_en=now(), llegada_distancia_m=5.0 "
            f"WHERE relevo_id={rel} AND tipo='DOBLE_TURNO' AND estado='AUTORIZADA' AND llegada_en IS NULL", ("ok", None))

def autorizada(rel):
    return f"(SELECT id FROM solicitud WHERE relevo_id={rel} AND estado='AUTORIZADA')"

def bit(detalle="{}", extra_cols="", extra_vals=""):
    return (f"INSERT INTO bitacora (usuario_id, usuario_nombre, rol, accion, detalle, origen{extra_cols}) "
            f"VALUES ({U}, 'admin.prueba', 'ADMIN', 'NOTA_MANUAL', '{detalle}', 'USUARIO'{extra_vals})")

PRUEBAS = [
  # --- Datos base y catálogo ---
  ("catalogo: 32 sedes", "cecom_app", "SELECT count(*) FROM sede", ("valor", "32")),
  ("catalogo: zonas 8/9/4/11", "cecom_app",
   "SELECT string_agg(n::text, '/' ORDER BY z) FROM (SELECT zona_id z, count(*) n FROM sede GROUP BY 1) t", ("valor", "8/9/4/11")),
  ("catalogo: dotación 70 diurno / 70 nocturno", "cecom_app",
   "SELECT sum(dot_diurno_con_arma+dot_diurno_sin_arma)||'/'||sum(dot_nocturno_con_arma+dot_nocturno_sin_arma) FROM sede", ("valor", "70/70")),
  # --- Matriz de permisos ---
  ("matriz: ADMIN tiene los 39 permisos", "cecom_app", "SELECT count(*) FROM rol_permiso WHERE rol_id=1", ("valor", "39")),
  ("matriz: las fotos de las ocurrencias las abren ADMIN, OPERADOR y SUPERVISOR (D155)", "cecom_app",
   "SELECT string_agg(r.codigo, ',' ORDER BY r.id) FROM rol_permiso rp JOIN permiso p ON p.id=rp.permiso_id JOIN rol r ON r.id=rp.rol_id WHERE p.codigo='OCURRENCIA_ATENDER'", ("valor", "ADMIN,OPERADOR,SUPERVISOR")),
  ("ocurrencias: 3 fotos y 90 días de retención (D58)", "cecom_app",
   "SELECT string_agg(valor, '/' ORDER BY clave) FROM configuracion WHERE clave LIKE 'ocurrencia.%'", ("valor", "3/90")),
  ("ocurrencias: la app no borra fotos", "cecom_app", "DELETE FROM ocurrencia_foto", ("error", "permission denied")),
  ("ocurrencias: la app no cambia el tamaño ni la fecha de una foto", "cecom_app",
   "UPDATE ocurrencia_foto SET creado_en = now() - interval '200 days'", ("error", "permission denied")),
  ("ocurrencias: la app no cambia ni borra una atención", "cecom_app", "UPDATE ocurrencia_atencion SET respuesta = 'otra cosa'", ("error", "permission denied")),
  ("ocurrencias: el respaldo solo lee las fotos", "cecom_backup", "SELECT count(*) FROM ocurrencia_foto", ("valor", "0")),
  ("matriz: la emergencia la atienden ADMIN, OPERADOR y SUPERVISOR (D151)", "cecom_app",
   "SELECT string_agg(r.codigo, ',' ORDER BY r.id) FROM rol_permiso rp JOIN permiso p ON p.id=rp.permiso_id JOIN rol r ON r.id=rp.rol_id WHERE p.codigo='EMERGENCIA_ATENDER'", ("valor", "ADMIN,OPERADOR,SUPERVISOR")),
  ("emergencia: la app no borra los avisos de los agentes", "cecom_app", "DELETE FROM novedad", ("error", "permission denied")),
  ("matriz: las alarmas de reportes también las atiende el SUPERVISOR (D149)", "cecom_app",
   "SELECT string_agg(r.codigo, ',' ORDER BY r.id) FROM rol_permiso rp JOIN permiso p ON p.id=rp.permiso_id JOIN rol r ON r.id=rp.rol_id WHERE p.codigo='ALERTA_SILENCIAR'", ("valor", "ADMIN,OPERADOR,SUPERVISOR")),
  ("matriz: las alertas de asistencia las atienden ADMIN, OPERADOR y SUPERVISOR (D146)", "cecom_app",
   "SELECT string_agg(r.codigo, ',' ORDER BY r.id) FROM rol_permiso rp JOIN permiso p ON p.id=rp.permiso_id JOIN rol r ON r.id=rp.rol_id WHERE p.codigo='ASISTENCIA_ATENDER'", ("valor", "ADMIN,OPERADOR,SUPERVISOR")),
  ("matriz: ver la programación sin cambiarla, solo ADMIN y SUPERVISOR (D136)", "cecom_app",
   "SELECT string_agg(r.codigo, ',' ORDER BY r.id) FROM rol_permiso rp JOIN permiso p ON p.id=rp.permiso_id JOIN rol r ON r.id=rp.rol_id WHERE p.codigo='PROGRAMACION_VER'", ("valor", "ADMIN,SUPERVISOR")),
  ("matriz: PANTALLA solo TV_VER", "cecom_app",
   "SELECT string_agg(p.codigo, ',') FROM rol_permiso rp JOIN permiso p ON p.id=rp.permiso_id WHERE rol_id=4", ("valor", "TV_VER")),
  ("matriz: PANTALLA sin DATOS_PERSONALES_VER ni EXPORTAR", "cecom_app",
   "SELECT count(*) FROM rol_permiso rp JOIN permiso p ON p.id=rp.permiso_id WHERE rol_id=4 AND p.codigo IN ('DATOS_PERSONALES_VER','EXPORTAR')", ("valor", "0")),
  ("matriz: SUPERVISOR sin permisos de escritura (ni geocercas, D134)", "cecom_app",
   "SELECT count(*) FROM rol_permiso rp JOIN permiso p ON p.id=rp.permiso_id WHERE rol_id=3 AND p.codigo IN "
   "('BITACORA_ESCRIBIR','BITACORA_ANULAR','RELEVO_VALIDAR','RELEVO_EXCEPCION','CONTINGENCIA_REGISTRAR','HORAS_EXTRA_REGISTRAR',"
   "'RETEN_DESPACHAR','USUARIOS_GESTIONAR','ASIGNACIONES_EDITAR','CONFIG_EDITAR','IMPORTAR','PING_GLOBAL')", ("valor", "0")),
  ("matriz: SUPERVISOR ya no edita geocercas (D134)", "cecom_app",
   "SELECT count(*) FROM rol_permiso rp JOIN permiso p ON p.id=rp.permiso_id WHERE rol_id=3 AND p.codigo='GEOCERCA_EDITAR'", ("valor", "0")),
  ("matriz: SUPERVISOR todo con alcance ZONA", "cecom_app",
   "SELECT count(*) FROM rol_permiso WHERE rol_id=3 AND alcance<>'ZONA'", ("valor", "0")),
  ("matriz: OPERADOR no edita geocercas ni usuarios", "cecom_app",
   "SELECT count(*) FROM rol_permiso rp JOIN permiso p ON p.id=rp.permiso_id WHERE rol_id=2 AND p.codigo IN ('GEOCERCA_EDITAR','USUARIOS_GESTIONAR','EXPORTAR_USUARIOS')", ("valor", "0")),
  ("matriz: AGENTE sin permisos de consola", "cecom_app", "SELECT count(*) FROM rol_permiso WHERE rol_id=5", ("valor", "0")),
  # --- Privilegios mínimos ---
  # --- Reportes de todos los agentes (F1.7, V19) ---
  ("reportes: de día cada 180 minutos y de noche cada 150 (D139)", "cecom_app",
   "SELECT string_agg(valor, '/' ORDER BY clave) FROM configuracion WHERE clave LIKE 'reporte.intervalo%'", ("valor", "180/150")),
  ("reportes: la alarma espera 10 minutos (D140)", "cecom_app",
   "SELECT valor FROM configuracion WHERE clave='pulso.tolerancia_min'", ("valor", "10")),
  ("reportes: un intervalo menor de 30 minutos se rechaza", "cecom_app",
   "UPDATE configuracion SET valor='20' WHERE clave='reporte.intervalo_dia_min'", ("error", "CONFIG_INVALIDA")),
  ("reportes: un intervalo mayor de 360 minutos se rechaza", "cecom_app",
   "UPDATE configuracion SET valor='400' WHERE clave='reporte.intervalo_noche_min'", ("error", "CONFIG_INVALIDA")),
  ("reportes: la ronda ya no se limita a tres horas fijas", "cecom_app",
   "SELECT count(*) FROM pg_constraint WHERE conname='pulso_ronda_check'", ("valor", "0")),
  ("reportes: el reporte guarda turno y origen", "cecom_app",
   "SELECT count(*) FROM information_schema.columns WHERE table_name='pulso' AND column_name IN ('turno','origen')", ("valor", "2")),
  ("reportes: un reporte con turno desconocido se rechaza", "cecom_app",
   "INSERT INTO pulso (uuid, agente_id, sede_id, fecha_operativa, turno, ronda, hora_celular, aceptado, motivo_rechazo) "
   "SELECT gen_random_uuid(), (SELECT min(id) FROM agente), 1, current_date, 'TARDE', '10:00', now(), false, 'SIN_LECTURA'", ("error", "pulso_turno_check")),
  ("reportes: la app no borra reportes", "cecom_app", "DELETE FROM pulso", ("error", "permission denied")),
  ("reportes: la app no borra alarmas", "cecom_app", "DELETE FROM alerta", ("error", "permission denied")),
  ("reportes: la nota de una alarma atendida tiene al menos 5 letras", "cecom_app",
   "INSERT INTO alerta (tipo, clave_unica, nota) VALUES ('PULSO_OMITIDO', 'PRUEBA:nota', 'no')", ("error", "alerta_nota_check")),
  # --- Confirmación de asistencia (F1.7, V20) ---
  ("asistencia: se confirma 120 minutos antes y la alerta salta a los 50 (D62, D63)", "cecom_app",
   "SELECT string_agg(valor, '/' ORDER BY clave DESC) FROM configuracion WHERE clave LIKE 'asistencia.%'", ("valor", "120/50")),
  ("asistencia: la respuesta no guarda ninguna ubicación (regla 8)", "cecom_app",
   "SELECT count(*) FROM information_schema.columns WHERE table_name='confirmacion_asistencia' AND (column_name LIKE '%lat%' OR column_name LIKE '%lon%' OR column_name LIKE '%lectura%')", ("valor", "0")),
  ("asistencia: avisar que no irá exige el motivo", "cecom_app",
   "INSERT INTO confirmacion_asistencia (uuid, asignacion_id, agente_id, fecha_operativa, turno, asistira, hora_celular) "
   "SELECT gen_random_uuid(), a.id, a.agente_id, a.fecha_operativa, a.turno, false, now() FROM asignacion a LIMIT 1", ("error", "confirmacion_motivo_si_no_ira")),
  ("asistencia: la app no borra respuestas", "cecom_app", "DELETE FROM confirmacion_asistencia", ("error", "permission denied")),
  ("asistencia: la app no cambia respuestas", "cecom_app", "UPDATE confirmacion_asistencia SET asistira = true", ("error", "permission denied")),
  ("asistencia: el respaldo solo lee las respuestas", "cecom_backup", "SELECT count(*) FROM confirmacion_asistencia", ("valor", "0")),
  ("asistencia: un tipo de alerta desconocido se rechaza", "cecom_app",
   "INSERT INTO alerta (tipo, clave_unica) VALUES ('OTRA_COSA', 'PRUEBA:tipo')", ("error", "alerta_tipo_check")),
  ("priv: app no puede crear tablas", "cecom_app", "CREATE TABLE x (id int)", ("error", "permission denied")),
  ("priv: app no puede borrar tablas", "cecom_app", "DROP TABLE sede", ("error", "must be owner")),
  ("priv: app no puede borrar usuarios", "cecom_app", f"DELETE FROM usuario", ("error", "permission denied")),
  ("priv: app no puede borrar sedes", "cecom_app", "DELETE FROM sede", ("error", "permission denied")),
  ("priv: app no toca la cabeza de la bitácora", "cecom_app", "UPDATE bitacora_cabeza SET ultimo_id=0", ("error", "permission denied")),
  ("priv: respaldo no puede escribir (sesión de solo lectura)", "cecom_backup", "INSERT INTO zona VALUES (9,'NORTE','x')", ("error", "read-only transaction")),
  ("priv: respaldo tampoco puede escribir si fuerza el modo de escritura", "cecom_backup",
   "BEGIN READ WRITE; INSERT INTO zona VALUES (9,'NORTE','x')", ("error", "permission denied")),
  ("priv: respaldo sí puede leer", "cecom_backup", "SELECT count(*) FROM zona", ("valor", "4")),
  # --- Refuerzos de db/init/01_endurecer.sql ---
  ("endurecido: una consulta de la app dura como máximo 30 s", "cecom_app", "SHOW statement_timeout", ("valor", "30s")),
  ("endurecido: la app espera un candado como máximo 10 s", "cecom_app", "SHOW lock_timeout", ("valor", "10s")),
  ("endurecido: transacción abandonada de la app se corta al minuto", "cecom_app",
   "SHOW idle_in_transaction_session_timeout", ("valor", "1min")),
  ("endurecido: una consulta que excede el tiempo se cancela", "cecom_app",
   "SET statement_timeout='300ms'; SELECT pg_sleep(2)", ("error", "statement timeout")),
  ("endurecido: la app no puede crear tablas temporales", "cecom_app",
   "CREATE TEMP TABLE intento (x int)", ("error", "permission denied")),
  ("endurecido: el respaldo nace en solo lectura", "cecom_backup", "SHOW default_transaction_read_only", ("valor", "on")),
  ("endurecido: el respaldo no puede crear tablas temporales", "cecom_backup",
   "BEGIN READ WRITE; CREATE TEMP TABLE intento (x int)", ("error", "permission denied")),
  ("endurecido: límites de conexiones app/respaldo/dueño", "postgres",
   "SELECT string_agg(rolconnlimit::text, '/' ORDER BY rolname) FROM pg_roles WHERE rolname IN ('cecom_app','cecom_backup','cecom_owner')",
   ("valor", "40/3/5")),
  ("endurecido: PUBLIC no tiene ningún permiso sobre la base", "postgres",
   "SELECT count(*) FROM pg_database d, aclexplode(d.datacl) a WHERE d.datname='cecom' AND a.grantee=0", ("valor", "0")),
  ("endurecido: un usuario ajeno no puede conectarse a la base", "postgres",
   "SELECT has_database_privilege('pg_monitor','cecom','CONNECT')", ("valor", "f")),
  ("endurecido: los cambios de estructura quedan registrados", "cecom_app", "SHOW log_statement", ("valor", "ddl")),
  # --- Bitácora ---
  ("bitacora: app agrega un registro", "cecom_app", bit('{"nota":"inicio"}'), ("ok", None)),
  ("bitacora: app NO puede UPDATE", "cecom_app", "UPDATE bitacora SET accion='X'", ("error", "permission denied")),
  ("bitacora: app NO puede DELETE", "cecom_app", "DELETE FROM bitacora", ("error", "permission denied")),
  ("bitacora: app NO puede TRUNCATE", "cecom_app", "TRUNCATE bitacora", ("error", "permission denied")),
  ("bitacora: ni el dueño puede UPDATE", "cecom_owner", "UPDATE bitacora SET accion='HACK'", ("error", "SOLO_AGREGAR")),
  ("bitacora: ni el dueño puede DELETE", "cecom_owner", "DELETE FROM bitacora", ("error", "SOLO_AGREGAR")),
  ("bitacora: ni el dueño puede TRUNCATE", "cecom_owner", "TRUNCATE bitacora CASCADE", ("error", "SOLO_AGREGAR")),
  ("bitacora: app no puede fijar su propio hash", "cecom_app",
   bit("{}", ", hash", ", '\\x00'"), ("error", "permission denied")),
  ("bitacora: app no puede fijar la hora", "cecom_app",
   bit("{}", ", hora_servidor", ", '2020-01-01'"), ("error", "permission denied")),
  ("bitacora: texto con XSS y SQL se guarda tal cual (inerte)", "cecom_app",
   bit('{"nota":"<script>alert(1)</script> \'\'; DROP TABLE sede;--"}'), ("ok", None)),
  ("bitacora: anular sin motivo falla", "cecom_app",
   bit("{}", ", anula_a", ", (SELECT min(id) FROM bitacora)"), ("error", "bitacora_anulacion_con_motivo")),
  ("bitacora: anular con motivo corto falla", "cecom_app",
   bit("{}", ", anula_a, motivo_anulacion", ", (SELECT min(id) FROM bitacora), 'corto'"), ("error", "bitacora_anulacion_con_motivo")),
  ("bitacora: anular con motivo crea registro nuevo", "cecom_app",
   bit("{}", ", anula_a, motivo_anulacion", ", (SELECT min(id) FROM bitacora), 'Registro duplicado por error del operador'"), ("ok", None)),
  ("bitacora: el original sigue intacto tras anular", "cecom_app",
   "SELECT detalle->>'nota' FROM bitacora WHERE id=(SELECT min(id) FROM bitacora)", ("valor", "inicio")),
  ("bitacora: no se anula dos veces", "cecom_app",
   bit("{}", ", anula_a, motivo_anulacion", ", (SELECT min(id) FROM bitacora), 'Segundo intento de anulación'"), ("error", "duplicate key")),
  ("bitacora: no se anula una anulación", "cecom_app",
   bit("{}", ", anula_a, motivo_anulacion", ", (SELECT max(id) FROM bitacora WHERE anula_a IS NOT NULL), 'Anular la anulación'"), ("error", "no se puede anular una anulación")),
  ("bitacora: anular registro inexistente falla", "cecom_app",
   bit("{}", ", anula_a, motivo_anulacion", ", 999999, 'Registro que no existe en la base'"), ("error", "")),
  ("bitacora: una inserción correcta consume exactamente 1 número", "cecom_owner",
   "DO $$ DECLARE antes bigint; nuevo bigint; BEGIN "
   "SELECT last_value INTO antes FROM bitacora_id_seq; "
   "INSERT INTO bitacora (usuario_nombre, rol, accion, origen) VALUES ('sistema','SISTEMA','PRUEBA_ID','SISTEMA') RETURNING id INTO nuevo; "
   "IF nuevo <> antes + 1 THEN RAISE EXCEPTION 'SALTO_DE_ID %', nuevo - antes; END IF; END $$", ("ok", None)),
  ("bitacora: cadena íntegra", "cecom_app", "SELECT coalesce(bitacora_verificar_cadena()::text,'INTEGRA')", ("valor", "INTEGRA")),
]

# --- Restricciones de negocio ---
PRUEBAS += [
  ("geocerca: radio 39 m rechazado", "cecom_app", f"UPDATE sede SET radio_m=39 WHERE id={S01}", ("error", "radio_m")),
  ("geocerca: radio 40 m aceptado (con su registro en el historial)", "cecom_app",
   f"INSERT INTO sede_geocerca_historial (sede_id,latitud_antes,longitud_antes,radio_antes,latitud_nueva,longitud_nueva,radio_nuevo,tipo,usuario_id,motivo) SELECT id,latitud,longitud,radio_m,latitud,longitud,40,'EDICION',{U},'Prueba de radio 40 m' FROM sede WHERE id={S01}; UPDATE sede SET radio_m=40 WHERE id={S01}", ("ok", None)),
  ("geocerca: radio 300 m aceptado (con su registro en el historial)", "cecom_app",
   f"INSERT INTO sede_geocerca_historial (sede_id,latitud_antes,longitud_antes,radio_antes,latitud_nueva,longitud_nueva,radio_nuevo,tipo,usuario_id,motivo) SELECT id,latitud,longitud,radio_m,latitud,longitud,300,'EDICION',{U},'Prueba de radio 300 m' FROM sede WHERE id={S01}; UPDATE sede SET radio_m=300 WHERE id={S01}", ("ok", None)),
  ("geocerca: cambiar el radio SIN registro en el historial rechazado", "cecom_app",
   f"UPDATE sede SET radio_m=120 WHERE id={S01}", ("error", "GEOCERCA_SIN_HISTORIAL")),
  ("geocerca: mover el pin SIN registro en el historial rechazado", "cecom_app",
   f"UPDATE sede SET latitud=-12.03 WHERE id={S01}", ("error", "GEOCERCA_SIN_HISTORIAL")),
  ("geocerca: un historial que no corresponde al cambio no sirve", "cecom_app",
   f"INSERT INTO sede_geocerca_historial (sede_id,latitud_antes,longitud_antes,radio_antes,latitud_nueva,longitud_nueva,radio_nuevo,tipo,usuario_id,motivo) "
   f"SELECT id,latitud,longitud,radio_m,latitud,longitud,100,'EDICION',{U},'Historial que dice otra cosa' FROM sede WHERE id={S01}; "
   f"UPDATE sede SET radio_m=250 WHERE id={S01}", ("error", "GEOCERCA_SIN_HISTORIAL")),
  ("geocerca: editar otros datos de la sede no exige historial", "cecom_app",
   f"UPDATE sede SET telefono='(01) 494-1101' WHERE id={S01}", ("ok", None)),
  ("geocerca: radio 301 m rechazado", "cecom_app", f"UPDATE sede SET radio_m=301 WHERE id={S01}", ("error", "radio_m")),
  ("usuario: hash que no es Argon2id rechazado", "cecom_app",
   "INSERT INTO usuario (usuario,nombre,rol_id,hash_clave) VALUES ('x.y','Nombre',2,'clave123')", ("error", "hash_clave")),
  ("usuario: DNI de 7 dígitos rechazado", "cecom_app",
   f"INSERT INTO usuario (usuario,nombre,rol_id,hash_clave,dni) VALUES ('x.z','Nombre',2,'{ARGON}','1234567')", ("error", "dni")),
  ("agente (D252): carnet de extranjería de 9 números aceptado", "cecom_app",
   "BEGIN; INSERT INTO agente (documento,dni,nombres,apellidos,zona_id) VALUES ('CE','004000091','Ana','Extranjera',1); ROLLBACK", ("ok", None)),
  ("agente (D252): carnet de extranjería de 12 números aceptado", "cecom_app",
   "BEGIN; INSERT INTO agente (documento,dni,nombres,apellidos,zona_id) VALUES ('CE','004000091234','Ana','Extranjera',1); ROLLBACK", ("ok", None)),
  ("agente (D252): carnet de extranjería de 8 números rechazado", "cecom_app",
   "INSERT INTO agente (documento,dni,nombres,apellidos,zona_id) VALUES ('CE','40000092','Ana','Extranjera',1)", ("error", "agente_dni_check")),
  ("agente (D252): carnet de extranjería con letras rechazado", "cecom_app",
   "INSERT INTO agente (documento,dni,nombres,apellidos,zona_id) VALUES ('CE','00400009A','Ana','Extranjera',1)", ("error", "agente_dni_check")),
  ("agente (D252): DNI de 9 números rechazado", "cecom_app",
   "INSERT INTO agente (dni,nombres,apellidos,zona_id) VALUES ('400000931','Ana','Peruana',1)", ("error", "agente_dni_check")),
  ("agente (D252): documento desconocido rechazado", "cecom_app",
   "INSERT INTO agente (documento,dni,nombres,apellidos,zona_id) VALUES ('PASAPORTE','004000094','Ana','Extranjera',1)", ("error", "check constraint")),
  ("agente (D252): los que ya existían quedan con DNI", "cecom_app",
   "SELECT count(*) FILTER (WHERE documento <> 'DNI') FROM agente", ("valor", "0")),
  ("usuario: nombre de usuario repetido (mayúsculas) rechazado", "cecom_app",
   f"INSERT INTO usuario (usuario,nombre,rol_id,hash_clave) VALUES ('admin.prueba','Otro',2,'{ARGON}')", ("error", "duplicate key")),
  ("usuario: usuario con caracteres peligrosos rechazado", "cecom_app",
   f"INSERT INTO usuario (usuario,nombre,rol_id,hash_clave) VALUES ('<script>','Otro',2,'{ARGON}')", ("error", "usuario_usuario_check")),
  ("asignacion: titular sin sede rechazado", "cecom_app",
   f"INSERT INTO asignacion (agente_id,tipo,zona_id,fecha_operativa,turno,inicio,fin) VALUES ({AG2},'TITULAR',3,'2026-12-03','DIURNO','2026-12-03 12:00Z','2026-12-04 00:00Z')",
   ("error", "asignacion_titular_con_sede")),
  ("lectura: UUID repetido no se duplica", "cecom_app",
   f"INSERT INTO lectura_ubicacion (uuid,agente_id,latitud,longitud,precision_m,hora_celular) VALUES ('11111111-1111-1111-1111-111111111111',{AG1},-12,-77,5,now())",
   ("error", "duplicate key")),
  ("lectura: reintento idempotente (ON CONFLICT) inserta 0", "cecom_app",
   f"WITH i AS (INSERT INTO lectura_ubicacion (uuid,agente_id,latitud,longitud,precision_m,hora_celular) VALUES ('11111111-1111-1111-1111-111111111111',{AG1},-12,-77,5,now()) ON CONFLICT (uuid) DO NOTHING RETURNING 1) SELECT count(*) FROM i",
   ("valor", "0")),
  ("lectura: la app no puede mover una ubicación", "cecom_app", "UPDATE lectura_ubicacion SET latitud=-12.0265", ("error", "permission denied")),
  ("lectura: ni el dueño puede mover una ubicación", "cecom_owner", "UPDATE lectura_ubicacion SET latitud=-12.0265", ("error", "UBICACION_INMUTABLE")),
  ("relevo: segundo relevo del mismo puesto rechazado", "cecom_app",
   "INSERT INTO relevo (asignacion_id,sede_id,fecha_operativa,turno) SELECT asignacion_id,sede_id,fecha_operativa,turno FROM relevo LIMIT 1",
   ("error", "duplicate key")),
  ("relevo: validado sin quién/cuándo rechazado", "cecom_app",
   f"UPDATE relevo SET estado='VALIDADO' WHERE id={REL}", ("error", "relevo_validado_completo")),
  ("excepción: motivo de menos de 10 letras rechazado", "cecom_app",
   f"INSERT INTO excepcion_relevo (relevo_id,motivo,operador_id) VALUES ({REL},'   corto  ',{U})", ("error", "excepcion_relevo_motivo_check")),
  ("contingencia: doble turno SIN autorización rechazado", "cecom_app",
   f"INSERT INTO contingencia (tipo,relevo_id,sede_id,fecha_operativa,turno,agente_que_cubre_id,creado_por) VALUES ('DOBLE_TURNO',{REL},{S01},'2026-12-03','NOCTURNO',{AG2},{U})",
   ("error", "DOBLE_TURNO_SIN_AUTORIZACION")),
  ("doble turno: autorizado (12 h), sin marcar", "cecom_app", doble_autorizado(REL, AG2, 12), ("ok", None)),
  ("contingencia: doble turno autorizado pero sin marcar, rechazada", "cecom_app",
   f"INSERT INTO contingencia (tipo,relevo_id,sede_id,fecha_operativa,turno,agente_que_cubre_id,creado_por,solicitud_id) VALUES ('DOBLE_TURNO',{REL},{S01},'2026-12-03','NOCTURNO',{AG2},{U},{autorizada(REL)})",
   ("error", "DOBLE_TURNO_SIN_LLEGADA")),
  marcado(REL),
  ("contingencia: doble turno marcado (12 h) registrado", "cecom_app",
   f"INSERT INTO contingencia (tipo,relevo_id,sede_id,fecha_operativa,turno,agente_que_cubre_id,creado_por,solicitud_id) VALUES ('DOBLE_TURNO',{REL},{S01},'2026-12-03','NOCTURNO',{AG2},{U},{autorizada(REL)})",
   ("ok", None)),
  ("contingencia: segunda contingencia del mismo puesto rechazada", "cecom_app",
   f"INSERT INTO contingencia (tipo,relevo_id,sede_id,fecha_operativa,turno,agente_que_cubre_id,creado_por,solicitud_id) VALUES ('DOBLE_TURNO',{REL},{S01},'2026-12-03','NOCTURNO',{AG2},{U},{autorizada(REL)})",
   ("error", "duplicate key")),
  ("horas extras: 0 horas rechazado", "cecom_app",
   f"INSERT INTO hora_extra (agente_id,fecha_operativa,turno,horas,contingencia_id,creado_por) VALUES ({AG2},'2026-12-03','NOCTURNO',0,(SELECT max(id) FROM contingencia),{U})",
   ("error", "hora_extra_horas_check")),
  ("horas extras: 13 horas rechazado", "cecom_app",
   f"INSERT INTO hora_extra (agente_id,fecha_operativa,turno,horas,contingencia_id,creado_por) VALUES ({AG2},'2026-12-03','NOCTURNO',13,(SELECT max(id) FROM contingencia),{U})",
   ("error", "hora_extra_horas_check")),
  ("horas extras: 12 horas aceptado", "cecom_app",
   f"INSERT INTO hora_extra (agente_id,fecha_operativa,turno,horas,contingencia_id,creado_por) VALUES ({AG2},'2026-12-03','NOCTURNO',12,(SELECT max(id) FROM contingencia),{U})",
   ("ok", None)),
  ("horas extras: doble registro mismo agente/fecha/turno rechazado", "cecom_app",
   f"INSERT INTO hora_extra (agente_id,fecha_operativa,turno,horas,contingencia_id,creado_por) VALUES ({AG2},'2026-12-03','NOCTURNO',12,(SELECT max(id) FROM contingencia),{U})",
   ("error", "duplicate key")),
  ("horas extras: distintas de las autorizadas (5 en vez de 12) rechazado", "cecom_app",
   f"INSERT INTO hora_extra (agente_id,fecha_operativa,turno,horas,contingencia_id,creado_por) VALUES ({AG2},'2026-12-03','NOCTURNO',5,(SELECT max(id) FROM contingencia),{U})",
   ("error", "HORA_EXTRA_INCOHERENTE")),
  ("doble turno: otro turno, autorizado (1 h)", "cecom_app",
   # El agente 2 trabajó el nocturno del 03 en S01: puede quedarse en doble turno el diurno del 04.
   f"INSERT INTO asignacion (agente_id,tipo,sede_id,zona_id,fecha_operativa,turno,inicio,fin) "
   f"VALUES ({AG2},'TITULAR',{S01},3,'2026-12-03','NOCTURNO','2026-12-04 00:00Z','2026-12-04 12:00Z'); " +
   doble_autorizado(REL2, AG2, 1), ("ok", None)),
  marcado(REL2),
  ("horas extras: 1 hora aceptado (otro turno)", "cecom_app",
   f"WITH c AS (INSERT INTO contingencia (tipo,relevo_id,sede_id,fecha_operativa,turno,agente_que_cubre_id,creado_por,solicitud_id) "
   f"VALUES ('DOBLE_TURNO',{REL2},{S01},'2026-12-04','DIURNO',{AG2},{U},{autorizada(REL2)}) RETURNING id) "
   f"INSERT INTO hora_extra (agente_id,fecha_operativa,turno,horas,contingencia_id,creado_por) "
   f"SELECT {AG2},'2026-12-04','DIURNO',1,id,{U} FROM c", ("ok", None)),
  ("horas extras: total del agente = 13 h en dos turnos", "cecom_app",
   f"SELECT sum(horas) FROM hora_extra WHERE agente_id={AG2}", ("valor", "13")),
  ("horas extras: la app no puede modificarlas", "cecom_app", "UPDATE hora_extra SET horas=1", ("error", "permission denied")),
  ("horas extras: ni el dueño puede modificarlas", "cecom_owner", "UPDATE hora_extra SET horas=1", ("error", "SOLO_AGREGAR")),
  ("pulso: aceptado", "cecom_app",
   f"INSERT INTO pulso (uuid,agente_id,sede_id,fecha_operativa,turno,ronda,hora_celular,lectura_id,aceptado) VALUES "
   f"('22222222-2222-2222-2222-222222222222',{AG1},{S01},'2026-12-03','NOCTURNO','00:00',now(),(SELECT id FROM lectura_ubicacion WHERE uuid='11111111-1111-1111-1111-111111111111'),true)", ("ok", None)),
  ("pulso: segundo aceptado de la misma ronda rechazado", "cecom_app",
   f"INSERT INTO pulso (uuid,agente_id,sede_id,fecha_operativa,turno,ronda,hora_celular,aceptado) VALUES "
   f"('22222222-2222-2222-2222-222222222223',{AG1},{S01},'2026-12-03','NOCTURNO','00:00',now(),true)", ("error", "duplicate key")),
  ("pulso: rechazado sin motivo no se permite", "cecom_app",
   f"INSERT INTO pulso (uuid,agente_id,sede_id,fecha_operativa,turno,ronda,hora_celular,aceptado) VALUES "
   f"('22222222-2222-2222-2222-222222222224',{AG1},{S01},'2026-12-03','NOCTURNO','02:30',now(),false)", ("error", "pulso_motivo_coherente")),
  ("pulso: sin turno no se guarda (V19)", "cecom_app",
   f"INSERT INTO pulso (uuid,agente_id,sede_id,fecha_operativa,ronda,hora_celular,aceptado,motivo_rechazo) VALUES "
   f"('22222222-2222-2222-2222-222222222225',{AG1},{S01},'2026-12-03','03:00',now(),false,'FUERA_GEOCERCA')", ("error", "null value")),
  # --- Regla 6: excepción con motivo antes de validar fuera de geocerca (V5) ---
  ("relevo: 'validado con excepción' SIN excepción registrada rechazado", "cecom_app",
   f"UPDATE relevo SET estado='VALIDADO_CON_EXCEPCION', validado_por={U}, validado_en=now() WHERE id={REL2}",
   ("error", "EXCEPCION_REQUERIDA")),
  ("relevo: tampoco se puede CREAR ya 'validado con excepción'", "cecom_app",
   f"WITH a AS (INSERT INTO asignacion (agente_id,tipo,sede_id,zona_id,fecha_operativa,turno,inicio,fin) "
   f"VALUES ({AG2},'TITULAR',{S01},3,'2026-12-05','DIURNO','2026-12-05 12:00Z','2026-12-06 00:00Z') RETURNING id, sede_id) "
   f"INSERT INTO relevo (asignacion_id,sede_id,fecha_operativa,turno,estado,validado_por,validado_en) "
   f"SELECT id, sede_id, '2026-12-05','DIURNO','VALIDADO_CON_EXCEPCION',{U},now() FROM a",
   ("error", "EXCEPCION_REQUERIDA")),
  ("excepción: con motivo escrito se registra", "cecom_app",
   f"INSERT INTO excepcion_relevo (relevo_id,motivo,operador_id,distancia_m,lectura_id) VALUES "
   f"({REL2},'Agente en puerta lateral, confirmado por llamada',{U},95.4,(SELECT id FROM lectura_ubicacion WHERE uuid='11111111-1111-1111-1111-111111111111'))",
   ("ok", None)),
  ("relevo: con excepción registrada sí se valida", "cecom_app",
   f"UPDATE relevo SET estado='VALIDADO_CON_EXCEPCION', validado_por={U}, validado_en=now(), "
   f"lectura_id=(SELECT id FROM lectura_ubicacion WHERE uuid='11111111-1111-1111-1111-111111111111'), distancia_m=95.4 WHERE id={REL2}",
   ("ok", None)),
  ("priv: app no puede consumir números de la bitácora", "cecom_app",
   "SELECT nextval('bitacora_id_seq')", ("error", "permission denied")),
  ("retención: borrar lecturas viejas deja el pulso con lectura en blanco", "cecom_app",
   "DELETE FROM lectura_ubicacion WHERE uuid='11111111-1111-1111-1111-111111111111'", ("ok", None)),
  ("retención: el pulso sigue existiendo", "cecom_app",
   "SELECT count(*)||'/'||count(lectura_id) FROM pulso", ("valor", "1/0")),
  ("retención: el relevo conserva estado y distancia; solo pierde el enlace a la lectura", "cecom_app",
   f"SELECT estado||'/'||distancia_m||'/'||coalesce(lectura_id::text,'sin-lectura') FROM relevo WHERE id={REL2}",
   ("valor", "VALIDADO_CON_EXCEPCION/95.4/sin-lectura")),
  ("retención: la excepción conserva motivo y distancia", "cecom_app",
   f"SELECT distancia_m||'/'||coalesce(lectura_id::text,'sin-lectura') FROM excepcion_relevo WHERE relevo_id={REL2}",
   ("valor", "95.4/sin-lectura")),
  ("retención: otros cambios al pulso siguen prohibidos", "cecom_owner", "UPDATE pulso SET aceptado=false, motivo_rechazo='FUERA_GEOCERCA'", ("error", "SOLO_AGREGAR")),
]

# --- Candados de la revisión 3 (V6) ---
RET = "(SELECT a.id FROM asignacion a JOIN agente g ON g.id=a.agente_id WHERE a.tipo='RETEN' AND g.dni='40000003')"
R10 = f"(SELECT id FROM relevo WHERE fecha_operativa='2026-12-10' AND sede_id={S01})"
R05 = "(SELECT id FROM relevo WHERE fecha_operativa='2026-12-10' AND sede_id=(SELECT id FROM sede WHERE codigo='S05'))"
R07 = "(SELECT id FROM relevo WHERE fecha_operativa='2026-12-10' AND sede_id=(SELECT id FROM sede WHERE codigo='S07'))"
AG3 = "(SELECT id FROM agente WHERE dni='40000003')"
RET5 = "(SELECT a.id FROM asignacion a JOIN agente g ON g.id=a.agente_id WHERE a.tipo='RETEN' AND g.dni='40000005')"
LEC3 = "(SELECT id FROM lectura_ubicacion WHERE uuid='33333333-3333-3333-3333-333333333333')"
PRUEBAS += [
  ("retención: una lectura reciente NO se puede borrar", "cecom_app",
   "DELETE FROM lectura_ubicacion WHERE uuid='22222222-2222-2222-2222-222222222222'", ("error", "RETENCION_VIGENTE")),
  ("retención: borrado masivo de lecturas recientes rechazado", "cecom_app",
   "DELETE FROM lectura_ubicacion", ("error", "RETENCION_VIGENTE")),
  ("retención: la lectura reciente sigue ahí", "cecom_app",
   "SELECT count(*) FROM lectura_ubicacion WHERE uuid='22222222-2222-2222-2222-222222222222'", ("valor", "1")),
  ("usuario: SUPERVISOR sin zona rechazado", "cecom_app",
   f"INSERT INTO usuario (usuario,nombre,rol_id,hash_clave) VALUES ('sup.sinzona','Supervisor Sin Zona',3,'{ARGON}')",
   ("error", "usuario_supervisor_con_zona")),
  ("usuario: SUPERVISOR con zona aceptado", "cecom_app",
   f"INSERT INTO usuario (usuario,nombre,rol_id,zona_id,hash_clave) VALUES ('sup.norte','Supervisor Norte',3,1,'{ARGON}')", ("ok", None)),
  ("usuario: quitarle la zona a un SUPERVISOR rechazado", "cecom_app",
   "UPDATE usuario SET zona_id=NULL WHERE usuario='sup.norte'", ("error", "usuario_supervisor_con_zona")),
  ("relevo: un relevo validado no vuelve a pendiente", "cecom_app",
   f"UPDATE relevo SET estado='PENDIENTE', validado_por=NULL, validado_en=NULL WHERE id={REL2}", ("error", "RELEVO_NO_RETROCEDE")),
  ("relevo: no se puede cambiar de sede (debe coincidir con su asignación)", "cecom_app",
   f"UPDATE relevo SET sede_id=(SELECT id FROM sede WHERE codigo='S05') WHERE id={REL}", ("error", "RELEVO_INCOHERENTE")),
  ("relevo: no se crea con turno distinto al de su asignación", "cecom_app",
   f"WITH a AS (INSERT INTO asignacion (agente_id,tipo,sede_id,zona_id,fecha_operativa,turno,inicio,fin) "
   f"VALUES ({AG2},'TITULAR',{S01},3,'2026-12-08','DIURNO','2026-12-08 12:00Z','2026-12-09 00:00Z') RETURNING id, sede_id) "
   f"INSERT INTO relevo (asignacion_id,sede_id,fecha_operativa,turno) SELECT id, sede_id, '2026-12-08','NOCTURNO' FROM a",
   ("error", "RELEVO_INCOHERENTE")),
  # Retén: preparación (zona Norte = 1; S05 COMAS es Norte; S01 ATE es Este)
  ("retén: preparación (agente retén Norte y puesto en COMAS)", "cecom_app",
   f"INSERT INTO agente (dni,nombres,apellidos,zona_id) VALUES ('40000003','Rosa','Reten',1), ('40000004','Juan','Titular',1); "
   f"INSERT INTO asignacion (agente_id,tipo,zona_id,fecha_operativa,turno,inicio,fin) "
   f"SELECT id,'RETEN',1,'2026-12-10','DIURNO','2026-12-10 12:00Z','2026-12-11 00:00Z' FROM agente WHERE dni='40000003'; "
   f"INSERT INTO asignacion (agente_id,tipo,sede_id,zona_id,fecha_operativa,turno,inicio,fin) "
   f"SELECT id,'TITULAR',(SELECT id FROM sede WHERE codigo='S05'),1,'2026-12-10','DIURNO','2026-12-10 12:00Z','2026-12-11 00:00Z' FROM agente WHERE dni='40000004'; "
   f"INSERT INTO asignacion (agente_id,tipo,sede_id,zona_id,fecha_operativa,turno,inicio,fin) "
   f"SELECT id,'TITULAR',{S01},3,'2026-12-10','DIURNO','2026-12-10 12:00Z','2026-12-11 00:00Z' FROM agente WHERE dni='40000001'; "
   f"INSERT INTO relevo (asignacion_id,sede_id,fecha_operativa,turno) "
   f"SELECT id,sede_id,fecha_operativa,turno FROM asignacion WHERE fecha_operativa='2026-12-10' AND tipo='TITULAR'", ("ok", None)),
  ("retén: despachar a una sede de OTRA zona rechazado", "cecom_app",
   f"INSERT INTO contingencia (tipo,relevo_id,sede_id,fecha_operativa,turno,agente_que_cubre_id,asignacion_reten_id,creado_por) "
   f"SELECT 'DESPACHO_RETEN', r.id, r.sede_id, r.fecha_operativa, r.turno, (SELECT id FROM agente WHERE dni='40000003'), {RET}, {U} "
   f"FROM relevo r WHERE r.fecha_operativa='2026-12-10' AND r.sede_id={S01}", ("error", "RETEN_INVALIDO")),
  ("retén: usar como retén a un titular rechazado", "cecom_app",
   f"INSERT INTO contingencia (tipo,relevo_id,sede_id,fecha_operativa,turno,agente_que_cubre_id,asignacion_reten_id,creado_por) "
   f"SELECT 'DESPACHO_RETEN', r.id, r.sede_id, r.fecha_operativa, r.turno, a.agente_id, a.id, {U} "
   f"FROM relevo r JOIN asignacion a ON a.id=r.asignacion_id WHERE r.fecha_operativa='2026-12-10' AND r.sede_id<>{S01}", ("error", "RETEN_INVALIDO")),
  ("retén: enviarlo sin despacharlo a la sede rechazado", "cecom_app",
   f"INSERT INTO envio_reten (relevo_id,asignacion_reten_id,agente_id,sede_id,enviado_por) SELECT {R05}, {RET}, {AG3}, sede_id, {U} FROM relevo WHERE id={R05}", ("error", "RETEN_INVALIDO")),
  ("retén: enviado (despachado a la sede, en camino)", "cecom_app",
   f"UPDATE asignacion SET estado='DESPACHADO', sede_despacho_id=(SELECT sede_id FROM relevo WHERE id={R05}) WHERE id={RET}; "
   f"INSERT INTO envio_reten (relevo_id,asignacion_reten_id,agente_id,sede_id,enviado_por) SELECT {R05}, {RET}, {AG3}, sede_id, {U} FROM relevo WHERE id={R05}", ("ok", None)),
  ("retén: segundo envío en camino al mismo puesto rechazado", "cecom_app",
   f"INSERT INTO envio_reten (relevo_id,asignacion_reten_id,agente_id,sede_id,enviado_por) SELECT {R05}, {RET}, {AG3}, sede_id, {U} FROM relevo WHERE id={R05}", ("error", "duplicate key")),
  ("retén: cubrir el puesto antes de que llegue rechazado", "cecom_app",
   f"INSERT INTO contingencia (tipo,relevo_id,sede_id,fecha_operativa,turno,agente_que_cubre_id,asignacion_reten_id,creado_por) "
   f"SELECT 'DESPACHO_RETEN', r.id, r.sede_id, r.fecha_operativa, r.turno, {AG3}, {RET}, {U} FROM relevo r WHERE r.id={R05}",
   ("error", "RETEN_SIN_LLEGADA")),
  ("cobertura: 'cubierto por retén' sin llegada rechazado", "cecom_app",
   f"UPDATE relevo SET estado='CUBIERTO_RETEN', validado_por={U}, validado_en=now() WHERE id={R05}", ("error", "COBERTURA_REQUERIDA")),
  ("retén: queda sin efecto con el puesto aún pendiente rechazado", "cecom_app",
   f"UPDATE envio_reten SET estado='SIN_EFECTO', cerrado_por={U} WHERE relevo_id={R05}", ("error", "ENVIO_INVALIDO")),
  ("retén: cambiar a quién se envió rechazado", "cecom_app",
   f"UPDATE envio_reten SET agente_id={AG2} WHERE relevo_id={R05}", ("error", "ENVIO_INMUTABLE")),
  ("retén: (preparación) su celular envía una ubicación", "cecom_app",
   f"INSERT INTO lectura_ubicacion (uuid, agente_id, latitud, longitud, precision_m, hora_celular) "
   f"VALUES ('33333333-3333-3333-3333-333333333333', {AG3}, -11.9400, -77.0600, 8, now())", ("ok", None)),
  ("retén: llegada fuera de la geocerca rechazada", "cecom_app",
   f"UPDATE envio_reten SET estado='LLEGO', llegada_distancia_m=500, llegada_lectura_id={LEC3}, cerrado_por={U} "
   f"WHERE relevo_id={R05}", ("error", "LLEGADA_INVALIDA")),
  ("retén: llegada con la ubicación de OTRO agente rechazada", "cecom_app",
   f"UPDATE envio_reten SET estado='LLEGO', llegada_distancia_m=10, cerrado_por={U}, "
   f"llegada_lectura_id=(SELECT id FROM lectura_ubicacion WHERE uuid='22222222-2222-2222-2222-222222222222') "
   f"WHERE relevo_id={R05}", ("error", "LLEGADA_INVALIDA")),
  ("retén: llega dentro de la geocerca", "cecom_app",
   f"UPDATE envio_reten SET estado='LLEGO', llegada_distancia_m=12.5, llegada_lectura_id={LEC3}, cerrado_por={U} "
   f"WHERE relevo_id={R05}", ("ok", None)),
  ("retén: la hora de llegada la pone la base", "cecom_app",
   f"SELECT (llegada_en > now() - interval '1 minute' AND cerrado_en IS NOT NULL)::text FROM envio_reten WHERE relevo_id={R05}",
   ("valor", "true")),
  ("retén: con la llegada, contingencia y puesto cubierto", "cecom_app",
   f"INSERT INTO contingencia (tipo,relevo_id,sede_id,fecha_operativa,turno,agente_que_cubre_id,asignacion_reten_id,creado_por) "
   f"SELECT 'DESPACHO_RETEN', r.id, r.sede_id, r.fecha_operativa, r.turno, {AG3}, {RET}, {U} FROM relevo r WHERE r.id={R05}; "
   f"UPDATE relevo SET estado='CUBIERTO_RETEN', validado_por={U}, validado_en=now(), distancia_m=12.5 WHERE id={R05}", ("ok", None)),
  ("retén: un envío terminado no cambia", "cecom_app",
   f"UPDATE envio_reten SET estado='CANCELADO', motivo_cierre='Cambio de opinión posterior' WHERE relevo_id={R05}",
   ("error", "ENVIO_CERRADO")),
  ("retén: la app no puede borrar un envío", "cecom_app", f"DELETE FROM envio_reten WHERE relevo_id={R05}", ("error", "permission denied")),
  ("retén: (preparación) otro retén y otro puesto pendiente en la zona Norte", "cecom_app",
   f"INSERT INTO agente (dni,nombres,apellidos,zona_id) VALUES ('40000005','Pedro','Reten',1), ('40000006','Eva','Titular',1); "
   f"INSERT INTO asignacion (agente_id,tipo,zona_id,fecha_operativa,turno,inicio,fin) "
   f"SELECT id,'RETEN',1,'2026-12-10','DIURNO','2026-12-10 12:00Z','2026-12-11 00:00Z' FROM agente WHERE dni='40000005'; "
   f"INSERT INTO asignacion (agente_id,tipo,sede_id,zona_id,fecha_operativa,turno,inicio,fin) "
   f"SELECT id,'TITULAR',(SELECT id FROM sede WHERE codigo='S07'),1,'2026-12-10','DIURNO','2026-12-10 12:00Z','2026-12-11 00:00Z' FROM agente WHERE dni='40000006'; "
   f"INSERT INTO relevo (asignacion_id,sede_id,fecha_operativa,turno) SELECT id,sede_id,fecha_operativa,turno FROM asignacion "
   f"WHERE agente_id=(SELECT id FROM agente WHERE dni='40000006'); "
   f"UPDATE asignacion SET estado='DESPACHADO', sede_despacho_id=(SELECT id FROM sede WHERE codigo='S07') WHERE id={RET5}; "
   f"INSERT INTO envio_reten (relevo_id,asignacion_reten_id,agente_id,sede_id,enviado_por) SELECT {R07}, {RET5}, (SELECT id FROM agente WHERE dni='40000005'), sede_id, {U} FROM relevo WHERE id={R07}", ("ok", None)),
  ("retén: cancelar el envío sin motivo rechazado", "cecom_app",
   f"UPDATE envio_reten SET estado='CANCELADO', cerrado_por={U} WHERE relevo_id={R07}", ("error", "envio_reten_cancelado_con_motivo")),
  ("retén: cancelar el envío con motivo", "cecom_app",
   f"UPDATE envio_reten SET estado='CANCELADO', cerrado_por={U}, motivo_cierre='El retén reporta que su moto se malogró' "
   f"WHERE relevo_id={R07}", ("ok", None)),
  ("retén: al cancelarse, vuelve a estar disponible en su zona", "cecom_app",
   f"SELECT estado || '/' || coalesce(sede_despacho_id::text, 'sin sede') FROM asignacion WHERE id={RET5}", ("valor", "PROGRAMADA/sin sede")),
  ("retén: el puesto sigue pendiente", "cecom_app", f"SELECT estado FROM relevo WHERE id={R07}", ("valor", "PENDIENTE")),
  ("contingencia: sede distinta a la del puesto rechazada", "cecom_app",
   f"INSERT INTO contingencia (tipo,relevo_id,sede_id,fecha_operativa,turno,agente_que_cubre_id,creado_por) "
   f"SELECT 'DOBLE_TURNO', r.id, (SELECT id FROM sede WHERE codigo='S09'), r.fecha_operativa, r.turno, {AG2}, {U} "
   f"FROM relevo r WHERE r.fecha_operativa='2026-12-10' AND r.sede_id={S01}", ("error", "CONTINGENCIA_INCOHERENTE")),
  ("doble turno: autorizado (4 h) en R10", "cecom_app",
   f"INSERT INTO asignacion (agente_id,tipo,sede_id,zona_id,fecha_operativa,turno,inicio,fin) "
   f"VALUES ({AG2},'TITULAR',{S01},3,'2026-12-09','NOCTURNO','2026-12-10 00:00Z','2026-12-10 12:00Z'); " +
   doble_autorizado(R10, AG2, 4), ("ok", None)),
  marcado(R10),
  ("horas extras: a un agente distinto del que cubrió, rechazado", "cecom_app",
   f"WITH c AS (INSERT INTO contingencia (tipo,relevo_id,sede_id,fecha_operativa,turno,agente_que_cubre_id,creado_por,solicitud_id) "
   f"SELECT 'DOBLE_TURNO', r.id, r.sede_id, r.fecha_operativa, r.turno, {AG2}, {U}, {autorizada(R10)} "
   f"FROM relevo r WHERE r.id={R10} RETURNING id) "
   f"INSERT INTO hora_extra (agente_id,fecha_operativa,turno,horas,contingencia_id,creado_por) "
   f"SELECT (SELECT id FROM agente WHERE dni='40000004'),'2026-12-10','DIURNO',4,id,{U} FROM c", ("error", "HORA_EXTRA_INCOHERENTE")),
  ("horas extras: por un despacho de retén (no es doble turno), rechazado", "cecom_app",
   f"INSERT INTO hora_extra (agente_id,fecha_operativa,turno,horas,contingencia_id,creado_por) "
   f"SELECT agente_que_cubre_id, fecha_operativa, turno, 4, id, {U} FROM contingencia WHERE tipo='DESPACHO_RETEN'",
   ("error", "HORA_EXTRA_INCOHERENTE")),
  ("matriz: quitarle un permiso al ADMIN rechazado", "cecom_app",
   "DELETE FROM rol_permiso WHERE rol_id=1 AND permiso_id=21", ("error", "MATRIZ_PROTEGIDA")),
  ("matriz: dar un permiso de consola al AGENTE rechazado", "cecom_app",
   "INSERT INTO rol_permiso VALUES (5,1,'TODO')", ("error", "MATRIZ_PROTEGIDA")),
  ("matriz: dar a PANTALLA algo más que el televisor rechazado", "cecom_app",
   "INSERT INTO rol_permiso VALUES (4,5,'TODO')", ("error", "MATRIZ_PROTEGIDA")),
  ("matriz: SUPERVISOR con alcance de todas las zonas rechazado", "cecom_app",
   "INSERT INTO rol_permiso VALUES (3,7,'TODO')", ("error", "MATRIZ_PROTEGIDA")),
  ("matriz: el ADMIN sí puede dar y quitar un permiso al OPERADOR", "cecom_app",
   "INSERT INTO rol_permiso VALUES (2,20,'TODO'); DELETE FROM rol_permiso WHERE rol_id=2 AND permiso_id=20", ("ok", None)),
  ("config: radio por defecto de 5000 m rechazado", "cecom_app",
   "UPDATE configuracion SET valor='5000' WHERE clave='geocerca.radio_defecto_m'", ("error", "CONFIG_INVALIDA")),
  ("config: texto donde va un número rechazado", "cecom_app",
   "UPDATE configuracion SET valor='diez' WHERE clave='pulso.tolerancia_min'", ("error", "CONFIG_INVALIDA")),
  ("config: hora 25:00 rechazada", "cecom_app",
   "UPDATE configuracion SET valor='25:00' WHERE clave='turno.diurno.inicio'", ("error", "CONFIG_INVALIDA")),
  ("config: ampliar el máximo permitido rechazado", "cecom_app",
   "UPDATE configuracion SET maximo=99999 WHERE clave='geocerca.radio_defecto_m'", ("error", "CONFIG_INVALIDA")),
  ("config: valor dentro del rango aceptado", "cecom_app",
   "UPDATE configuracion SET valor='100' WHERE clave='geocerca.radio_defecto_m'; "
   "UPDATE configuracion SET valor='80' WHERE clave='geocerca.radio_defecto_m'", ("ok", None)),
]

# --- F1.3 (V7): solicitudes, autorizaciones y coberturas ---
# Zona Norte (1): S05 COMAS, S07 LOS OLIVOS, S09 METRO UNI, S13 CM SINCHI ROCA, S26 CARABAYLLO.
# Zona Este (3): S01 ATE. Turno de prueba: diurno del 2026-12-20.
def sede(c): return f"(SELECT id FROM sede WHERE codigo='{c}')"
def ag(dni): return f"(SELECT id FROM agente WHERE dni='{dni}')"
def puesto(c, dni): return (f"(SELECT r.id FROM relevo r JOIN asignacion a ON a.id=r.asignacion_id "
                            f"WHERE r.sede_id={sede(c)} AND a.agente_id={ag(dni)} AND r.fecha_operativa='2026-12-20')")
def usr(u): return f"(SELECT id FROM usuario WHERE usuario='{u}')"
def tit(dni, c, zona, fecha='2026-12-20', turno='DIURNO', ini='2026-12-20 12:00Z', fin='2026-12-21 00:00Z'):
    return (f"INSERT INTO asignacion (agente_id,tipo,sede_id,zona_id,fecha_operativa,turno,inicio,fin) "
            f"VALUES ({ag(dni)},'TITULAR',{sede(c)},{zona},'{fecha}','{turno}','{ini}','{fin}'); ")
def sol(tipo, rel, dni, extra_cols="", extra_vals=""):
    return (f"INSERT INTO solicitud (tipo,relevo_id,sede_id,zona_id,fecha_operativa,turno,agente_id,solicitado_por{extra_cols}) "
            f"SELECT '{tipo}', r.id, r.sede_id, s.zona_id, r.fecha_operativa, r.turno, {ag(dni)}, {usr('op.prueba')}{extra_vals} "
            f"FROM relevo r JOIN sede s ON s.id=r.sede_id WHERE r.id={rel}")
P05 = puesto('S05', '40000010')
P13 = puesto('S13', '40000015')
SD = f"(SELECT id FROM solicitud WHERE relevo_id={P05} AND tipo='DOBLE_TURNO')"
SC = f"(SELECT id FROM solicitud WHERE relevo_id={P13} AND tipo='CAMBIO_SEDE')"
PRUEBAS += [
  ("F1.3 preparación: usuarios, agentes, puestos y validaciones", "cecom_app",
   f"INSERT INTO usuario (usuario,nombre,rol_id,hash_clave) VALUES ('op.prueba','Operador Prueba',2,'{ARGON}'); "
   f"INSERT INTO usuario (usuario,nombre,rol_id,zona_id,hash_clave) VALUES ('sup.sur','Supervisor Sur',3,2,'{ARGON}'); "
   "INSERT INTO agente (dni,nombres,apellidos,zona_id) VALUES "
   "('40000010','Titular','Comas',1),('40000011','Uno','Olivos',1),('40000012','Dos','Olivos',1),"
   "('40000013','Saliente','Comas',1),('40000014','Solo','MetroUni',1),('40000015','Titular','Sinchi',1),"
   "('40000016','Titular','Carabayllo',1),('40000017','Uno','Ate',3),('40000018','Dos','Ate',3); " +
   tit('40000010','S05',1) + tit('40000011','S07',1) + tit('40000012','S07',1) + tit('40000014','S09',1) +
   tit('40000015','S13',1) + tit('40000016','S26',1) + tit('40000017','S01',3) + tit('40000018','S01',3) +
   tit('40000013','S05',1,'2026-12-19','NOCTURNO','2026-12-20 00:00Z','2026-12-20 12:00Z') +
   "INSERT INTO relevo (asignacion_id,sede_id,fecha_operativa,turno) "
   "SELECT id,sede_id,fecha_operativa,turno FROM asignacion WHERE fecha_operativa='2026-12-20'; "
   f"UPDATE relevo SET estado='VALIDADO', validado_por={U}, validado_en=now() WHERE id IN "
   f"({puesto('S07','40000011')},{puesto('S07','40000012')},{puesto('S09','40000014')},{puesto('S01','40000017')},{puesto('S01','40000018')})",
   ("ok", None)),
  ("matriz: SUPERVISOR autoriza dobles turnos y cambios de sede de su zona, los pide y autoriza urgencias", "cecom_app",
   "SELECT string_agg(p.codigo, ',' ORDER BY p.codigo) FROM rol_permiso rp JOIN permiso p ON p.id=rp.permiso_id "
   "WHERE rp.rol_id=3 AND p.id BETWEEN 26 AND 29", ("valor", "AUTORIZACION_URGENTE,CAMBIO_SEDE_AUTORIZAR,CAMBIO_SEDE_SOLICITAR,DOBLE_TURNO_AUTORIZAR")),
  ("matriz: OPERADOR no autoriza nada", "cecom_app",
   "SELECT count(*) FROM rol_permiso rp JOIN permiso p ON p.id=rp.permiso_id WHERE rp.rol_id=2 "
   "AND p.codigo IN ('DOBLE_TURNO_AUTORIZAR','CAMBIO_SEDE_AUTORIZAR','AUTORIZACION_URGENTE')", ("valor", "0")),
  ("solicitud: no puede nacer ya autorizada", "cecom_app",
   sol('DOBLE_TURNO', P05, '40000013', ",horas,estado,resuelto_por,resuelto_en", f",6,'AUTORIZADA',{U},now()"),
   ("error", "SOLICITUD_INVALIDA")),
  ("doble turno: solo cubre quien trabajó en esa sede el turno anterior", "cecom_app",
   sol('DOBLE_TURNO', P05, '40000016', ",horas", ",6"), ("error", "DOBLE_TURNO_INVALIDO")),
  ("doble turno: sin horas rechazado", "cecom_app",
   sol('DOBLE_TURNO', P05, '40000013'), ("error", "solicitud_doble_con_horas")),
  ("doble turno: el saliente lo solicita el operador (pendiente)", "cecom_app",
   sol('DOBLE_TURNO', P05, '40000013', ",horas", ",6"), ("ok", None)),
  ("doble turno: la hora de la solicitud la pone la base", "cecom_app",
   f"SELECT (solicitado_en > now() - interval '1 minute')::text FROM solicitud WHERE id={SD}", ("valor", "true")),
  ("doble turno: segunda solicitud pendiente del mismo puesto rechazada", "cecom_app",
   sol('DOBLE_TURNO', P05, '40000013', ",horas", ",4"), ("error", "duplicate key")),
  ("doble turno: el operador no puede autorizar", "cecom_app",
   f"UPDATE solicitud SET estado='AUTORIZADA', resuelto_por={usr('op.prueba')} WHERE id={SD}", ("error", "AUTORIZACION_INVALIDA")),
  ("doble turno: el supervisor de otra zona no autoriza (sin urgencia)", "cecom_app",
   f"UPDATE solicitud SET estado='AUTORIZADA', resuelto_por={usr('sup.sur')} WHERE id={SD}", ("error", "AUTORIZACION_INVALIDA")),
  ("urgencia: antes de los 10 minutos rechazada", "cecom_app",
   f"UPDATE solicitud SET estado='AUTORIZADA', resuelto_por={usr('sup.sur')}, urgente=true, "
   f"motivo_resolucion='Supervisor Norte no contesta el teléfono' WHERE id={SD}", ("error", "AUTORIZACION_ANTICIPADA")),
  ("urgencia: (preparación) la solicitud lleva 15 minutos sin respuesta", "postgres",
   f"SET session_replication_role = replica; UPDATE solicitud SET solicitado_en = now() - interval '15 minutes' WHERE id={SD}",
   ("ok", None)),
  ("urgencia: el supervisor de la MISMA zona no usa la vía urgente", "cecom_app",
   f"UPDATE solicitud SET estado='AUTORIZADA', resuelto_por={usr('sup.norte')}, urgente=true, "
   f"motivo_resolucion='Probando la vía urgente sin serlo' WHERE id={SD}", ("error", "AUTORIZACION_INVALIDA")),
  ("urgencia: no sirve para rechazar", "cecom_app",
   f"UPDATE solicitud SET estado='RECHAZADA', resuelto_por={usr('sup.sur')}, urgente=true, "
   f"motivo_resolucion='Rechazo urgente que no corresponde' WHERE id={SD}", ("error", "AUTORIZACION_INVALIDA")),
  ("urgencia: sin motivo escrito rechazada", "cecom_app",
   f"UPDATE solicitud SET estado='AUTORIZADA', resuelto_por={usr('sup.sur')}, urgente=true WHERE id={SD}",
   ("error", "solicitud_urgente_con_motivo")),
  ("urgencia: supervisor de otra zona, tras la espera y con motivo, autoriza", "cecom_app",
   f"UPDATE solicitud SET estado='AUTORIZADA', resuelto_por={usr('sup.sur')}, urgente=true, "
   f"motivo_resolucion='Supervisor Norte no contesta el teléfono' WHERE id={SD}", ("ok", None)),
  ("solicitud: ya resuelta no cambia de decisión", "cecom_app",
   f"UPDATE solicitud SET estado='RECHAZADA' WHERE id={SD}", ("error", "SOLICITUD_RESUELTA")),
  ("solicitud: lo que se pidió no se modifica (horas)", "cecom_app",
   f"UPDATE solicitud SET horas=12 WHERE id={SD}", ("error", "SOLICITUD_INMUTABLE")),
  ("solicitud: la app no puede borrarla", "cecom_app", f"DELETE FROM solicitud WHERE id={SD}", ("error", "permission denied")),
  ("solicitud: ni el dueño puede borrarla", "cecom_owner", f"DELETE FROM solicitud WHERE id={SD}", ("error", "SOLO_AGREGAR")),
  ("cobertura: 'cubierto por doble turno' sin contingencia rechazado", "cecom_app",
   f"UPDATE relevo SET estado='CUBIERTO_DOBLE_TURNO', validado_por={U}, validado_en=now() WHERE id={P05}", ("error", "COBERTURA_REQUERIDA")),
  ("cobertura: 'cubierto por retén' sin despacho rechazado", "cecom_app",
   f"UPDATE relevo SET estado='CUBIERTO_RETEN', validado_por={U}, validado_en=now() WHERE id={P05}", ("error", "COBERTURA_REQUERIDA")),
  marcado(P05),
  ("doble turno marcado: contingencia, 6 h extras y puesto cubierto", "cecom_app",
   f"WITH c AS (INSERT INTO contingencia (tipo,relevo_id,sede_id,fecha_operativa,turno,agente_que_cubre_id,creado_por,solicitud_id) "
   f"SELECT 'DOBLE_TURNO', id, sede_id, fecha_operativa, turno, {ag('40000013')}, {U}, {SD} FROM relevo WHERE id={P05} RETURNING id) "
   f"INSERT INTO hora_extra (agente_id,fecha_operativa,turno,horas,contingencia_id,creado_por) "
   f"SELECT {ag('40000013')},'2026-12-20','DIURNO',6,id,{U} FROM c; "
   f"UPDATE relevo SET estado='CUBIERTO_DOBLE_TURNO', validado_por={U}, validado_en=now() WHERE id={P05}", ("ok", None)),
  ("contingencia: sobre un puesto ya cubierto rechazada", "cecom_app",
   f"INSERT INTO contingencia (tipo,relevo_id,sede_id,fecha_operativa,turno,agente_que_cubre_id,creado_por,solicitud_id) "
   f"SELECT 'DOBLE_TURNO', id, sede_id, fecha_operativa, turno, {ag('40000013')}, {U}, {SD} FROM relevo WHERE id={P05}",
   ("error", "CONTINGENCIA_INVALIDA")),
  ("solicitud: sobre un puesto ya cubierto rechazada", "cecom_app",
   sol('CAMBIO_SEDE', P05, '40000011', ",sede_origen_id,relevo_origen_id,motivo",
       f",{sede('S07')},{puesto('S07','40000011')},'Apoyo por puesto vacío en Comas'"), ("error", "SOLICITUD_INVALIDA")),
  ("cambio de sede: sin motivo rechazado", "cecom_app",
   sol('CAMBIO_SEDE', P13, '40000012', ",sede_origen_id,relevo_origen_id",
       f",{sede('S07')},{puesto('S07','40000012')}"), ("error", "solicitud_cambio_con_motivo")),
  ("cambio de sede: de una sede que se quedaría sola rechazado", "cecom_app",
   sol('CAMBIO_SEDE', P13, '40000014', ",sede_origen_id,relevo_origen_id,motivo",
       f",{sede('S09')},{puesto('S09','40000014')},'Apoyo por puesto vacío en Sinchi Roca'"), ("error", "ORIGEN_SIN_AGENTES")),
  ("cambio de sede: entre zonas rechazado (configuración por defecto)", "cecom_app",
   sol('CAMBIO_SEDE', P13, '40000017', ",sede_origen_id,relevo_origen_id,motivo",
       f",{sede('S01')},{puesto('S01','40000017')},'Apoyo desde otra zona de la ciudad'"), ("error", "CAMBIO_SEDE_INVALIDO")),
  ("cambio de sede: el agente debe salir de su propio puesto", "cecom_app",
   sol('CAMBIO_SEDE', P13, '40000012', ",sede_origen_id,relevo_origen_id,motivo",
       f",{sede('S07')},{puesto('S07','40000011')},'Apoyo por puesto vacío en Sinchi Roca'"), ("error", "CAMBIO_SEDE_INVALIDO")),
  ("cambio de sede: misma zona, origen con otro agente, solicitado", "cecom_app",
   sol('CAMBIO_SEDE', P13, '40000012', ",sede_origen_id,relevo_origen_id,motivo",
       f",{sede('S07')},{puesto('S07','40000012')},'Apoyo por puesto vacío en Sinchi Roca'"), ("ok", None)),
  ("cambio de sede: el último agente del origen ya no puede salir", "cecom_app",
   sol('CAMBIO_SEDE', puesto('S26','40000016'), '40000011', ",sede_origen_id,relevo_origen_id,motivo",
       f",{sede('S07')},{puesto('S07','40000011')},'Apoyo por puesto vacío en Carabayllo'"), ("error", "ORIGEN_SIN_AGENTES")),
  ("cambio de sede: el supervisor de OTRA zona no lo autoriza (sin urgencia)", "cecom_app",
   f"UPDATE solicitud SET estado='AUTORIZADA', resuelto_por={usr('sup.sur')} WHERE id={SC}", ("error", "AUTORIZACION_INVALIDA")),
  ("cambio de sede: el operador no lo autoriza", "cecom_app",
   f"UPDATE solicitud SET estado='AUTORIZADA', resuelto_por={usr('op.prueba')} WHERE id={SC}", ("error", "AUTORIZACION_INVALIDA")),
  ("cambio de sede: llegada antes de autorizar rechazada", "cecom_app",
   f"UPDATE solicitud SET llegada_en=now(), llegada_distancia_m=12.3 WHERE id={SC}", ("error", "LLEGADA_INVALIDA")),
  ("cambio de sede: otra persona no lo deja sin efecto mientras el puesto sigue pendiente", "cecom_app",
   f"UPDATE solicitud SET estado='SIN_EFECTO', resuelto_por={U} WHERE id={SC}", ("error", "SOLICITUD_INVALIDA")),
  ("cambio de sede: el supervisor de la zona autoriza (D84)", "cecom_app",
   f"UPDATE solicitud SET estado='AUTORIZADA', resuelto_por={usr('sup.norte')} WHERE id={SC}", ("ok", None)),
  ("cobertura: 'cubierto por cambio de sede' sin llegada rechazado", "cecom_app",
   f"UPDATE relevo SET estado='CUBIERTO_CAMBIO_SEDE', validado_por={U}, validado_en=now() WHERE id={P13}", ("error", "COBERTURA_REQUERIDA")),
  ("cambio de sede: se registra la llegada", "cecom_app",
   f"UPDATE solicitud SET llegada_en=now(), llegada_distancia_m=12.3 WHERE id={SC}", ("ok", None)),
  ("cambio de sede: la llegada no se registra dos veces", "cecom_app",
   f"UPDATE solicitud SET llegada_en=now(), llegada_distancia_m=40 WHERE id={SC}", ("error", "LLEGADA_INVALIDA")),
  ("cobertura: con llegada, el puesto queda cubierto por cambio de sede", "cecom_app",
   f"UPDATE relevo SET estado='CUBIERTO_CAMBIO_SEDE', validado_por={U}, validado_en=now(), distancia_m=12.3 WHERE id={P13}", ("ok", None)),
  ("respaldo: puede leer las solicitudes", "cecom_backup", "SELECT count(*) > 0 FROM solicitud", ("valor", "t")),
  ("respaldo: puede leer los envíos de retén", "cecom_backup", "SELECT count(*) > 0 FROM envio_reten", ("valor", "t")),
]

# --- Geocercas editables con historial (F1.4, D83) ---
def hist(c, lat, lon, radio, quien, tipo="EDICION", motivo="'Punto verificado en campo por el supervisor'", extra_c="", extra_v=""):
    """Registro de historial que parte de lo que la sede tiene AHORA (como hace el sistema)."""
    return (f"INSERT INTO sede_geocerca_historial (sede_id,latitud_antes,longitud_antes,radio_antes,latitud_nueva,"
            f"longitud_nueva,radio_nuevo,tipo,usuario_id,motivo{extra_c}) SELECT id,latitud,longitud,radio_m,{lat},{lon},{radio},"
            f"'{tipo}',{quien},{motivo}{extra_v} FROM sede WHERE codigo='{c}'")
def mover(c, lat, lon, radio):
    return f"UPDATE sede SET latitud={lat}, longitud={lon}, radio_m={radio}, version=version+1 WHERE codigo='{c}'"
S05P = "(SELECT latitud FROM sede WHERE codigo='S05')"

PRUEBAS += [
  ("geocerca: el administrador mueve el punto y el radio", "cecom_app",
   hist('S05', '-11.932100', '-77.047300', 120, U) + "; " + mover('S05', '-11.932100', '-77.047300', 120), ("ok", None)),
  ("geocerca: queda en el historial con quién, motivo y hora de la base", "cecom_app",
   "SELECT u.usuario || '/' || h.radio_antes || '>' || h.radio_nuevo || '/' || (h.hora > now() - interval '1 minute')::text "
   "FROM sede_geocerca_historial h JOIN usuario u ON u.id=h.usuario_id WHERE h.sede_id=(SELECT id FROM sede WHERE codigo='S05') "
   "ORDER BY h.id DESC LIMIT 1", ("valor", "admin.prueba/80>120/true")),
  ("geocerca: el supervisor ya NO edita geocercas, ni de otra zona", "cecom_app",
   hist('S01', '-12.026500', '-76.918200', 150, usr('sup.norte')) + "; " + mover('S01', '-12.026500', '-76.918200', 150),
   ("error", "GEOCERCA_SIN_PERMISO")),
  ("geocerca: el supervisor ya NO edita geocercas, ni de su zona (D134)", "cecom_app",
   hist('S05', '-11.932100', '-77.047300', 95, usr('sup.norte')) + "; " + mover('S05', '-11.932100', '-77.047300', 95),
   ("error", "GEOCERCA_SIN_PERMISO")),
  ("geocerca: el operador NO edita geocercas", "cecom_app",
   hist('S05', '-11.932100', '-77.047300', 90, usr('op.prueba')) + "; " + mover('S05', '-11.932100', '-77.047300', 90),
   ("error", "GEOCERCA_SIN_PERMISO")),
  ("geocerca: sin motivo rechazado", "cecom_app",
   hist('S05', '-11.932100', '-77.047300', 90, U, motivo="NULL") + "; " + mover('S05', '-11.932100', '-77.047300', 90),
   ("error", "sede_geocerca_historial_con_motivo")),
  ("geocerca: motivo de menos de 10 letras rechazado", "cecom_app",
   hist('S05', '-11.932100', '-77.047300', 90, U, motivo="'corto'") + "; " + mover('S05', '-11.932100', '-77.047300', 90),
   ("error", "sede_geocerca_historial_motivo_check")),
  ("geocerca: un 'antes' que no es lo que la sede tiene rechazado", "cecom_app",
   "INSERT INTO sede_geocerca_historial (sede_id,latitud_antes,longitud_antes,radio_antes,latitud_nueva,longitud_nueva,radio_nuevo,"
   f"tipo,usuario_id,motivo) SELECT id,latitud,longitud,80,latitud,longitud,90,'EDICION',{U},'Antes falso a propósito' "
   "FROM sede WHERE codigo='S05'", ("error", "HISTORIAL_INCOHERENTE")),
  ("geocerca: guardar sin cambiar nada rechazado", "cecom_app",
   hist('S05', '-11.932100', '-77.047300', 120, U), ("error", "GEOCERCA_SIN_CAMBIOS")),
  ("geocerca: un punto fuera de Lima rechazado", "cecom_app",
   hist('S05', '-13.500000', '-76.100000', 120, U) + "; " + mover('S05', '-13.500000', '-76.100000', 120),
   ("error", "GEOCERCA_FUERA_DE_LIMA")),
  ("geocerca: (preparación) el administrador la cambia otra vez", "cecom_app",
   hist('S05', '-11.932500', '-77.047000', 100, U, motivo="'Ajuste del punto a la puerta principal'") + "; "
   + mover('S05', '-11.932500', '-77.047000', 100), ("ok", None)),
  ("geocerca: volver a una versión anterior que no coincide rechazado", "cecom_app",
   hist('S05', '-11.932100', '-77.047300', 200, U, tipo="RESTAURACION", motivo="'Volver a la versión del supervisor'",
        extra_c=",restaura_a", extra_v=",(SELECT min(id) FROM sede_geocerca_historial WHERE sede_id=(SELECT id FROM sede WHERE codigo='S05'))"),
   ("error", "HISTORIAL_INCOHERENTE")),
  ("geocerca: una restauración sin decir a qué versión rechazada", "cecom_app",
   hist('S05', '-11.932100', '-77.047300', 120, U, tipo="RESTAURACION", motivo="'Volver a la versión del supervisor'"),
   ("error", "HISTORIAL_INCOHERENTE")),
  ("geocerca: volver a una versión anterior", "cecom_app",
   hist('S05', '-11.932100', '-77.047300', 120, U, tipo="RESTAURACION", motivo="'Volver a la versión del supervisor'",
        extra_c=",restaura_a", extra_v=",(SELECT min(id) FROM sede_geocerca_historial WHERE sede_id=(SELECT id FROM sede WHERE codigo='S05'))")
   + "; " + mover('S05', '-11.932100', '-77.047300', 120), ("ok", None)),
  ("geocerca: 'restaurar original' que no lleva al original rechazado", "cecom_app",
   hist('S05', '-11.932500', '-77.047000', 80, U, tipo="RESTAURAR_ORIGINAL", motivo="'Volver al punto de la importación'"),
   ("error", "HISTORIAL_INCOHERENTE")),
  ("geocerca: restaurar el punto original", "cecom_app",
   "INSERT INTO sede_geocerca_historial (sede_id,latitud_antes,longitud_antes,radio_antes,latitud_nueva,longitud_nueva,radio_nuevo,"
   f"tipo,usuario_id,motivo) SELECT id,latitud,longitud,radio_m,latitud_original,longitud_original,radio_original,'RESTAURAR_ORIGINAL',{U},"
   "'Volver al punto de la importación' FROM sede WHERE codigo='S05'; "
   "UPDATE sede SET latitud=latitud_original, longitud=longitud_original, radio_m=radio_original, version=version+1 WHERE codigo='S05'",
   ("ok", None)),
  ("geocerca: el historial de S05 tiene 4 cambios", "cecom_app",
   "SELECT count(*) FROM sede_geocerca_historial WHERE sede_id=(SELECT id FROM sede WHERE codigo='S05')", ("valor", "4")),
  ("geocerca: el punto original no se cambia", "cecom_app",
   "UPDATE sede SET latitud_original=-12.0 WHERE codigo='S05'", ("error", "SEDE_ORIGINAL_FIJA")),
  ("geocerca: el código de la sede no se cambia", "cecom_app",
   "UPDATE sede SET codigo='S99' WHERE codigo='S05'", ("error", "SEDE_ORIGINAL_FIJA")),
  ("geocerca: el historial no se modifica", "cecom_app",
   "UPDATE sede_geocerca_historial SET motivo='Otro motivo cualquiera'", ("error", "permission denied")),
  ("geocerca: ni el dueño borra el historial", "cecom_owner", "DELETE FROM sede_geocerca_historial", ("error", "SOLO_AGREGAR")),
]

# --- Sedes nuevas y bajas, y pines adicionales de geocerca (F1.4 segunda parte, V9) ---
def sede_nueva(codigo, nombre, quien, lat="-12.0700", lon="-77.0400", orig_lat=None, zona=4):
    return (f"INSERT INTO sede (codigo,nombre,zona_id,latitud,longitud,radio_m,latitud_original,longitud_original,radio_original,creado_por) "
            f"VALUES ('{codigo}','{nombre}',{zona},{lat},{lon},80,{orig_lat or lat},{lon},80,{quien})")
def pin(c, dlat, nombre, quien, radio=80, motivo="'Segunda puerta de la sede'"):
    return (f"INSERT INTO sede_punto (sede_id,nombre,latitud,longitud,radio_m,motivo,creado_por) "
            f"SELECT id,'{nombre}',latitud+({dlat}),longitud,{radio},{motivo},{quien} FROM sede WHERE codigo='{c}'")
def baja(c, quien, motivo="'El local se cerró definitivamente'"):
    return f"UPDATE sede SET activa=false, baja_por={quien}, baja_motivo={motivo} WHERE codigo='{c}'"
PIN16 = "(SELECT id FROM sede_punto WHERE nombre='Puerta 2' AND sede_id=(SELECT id FROM sede WHERE codigo='S16'))"

PRUEBAS += [
  ("matriz: solo el ADMIN crea y da de baja sedes", "cecom_app",
   "SELECT string_agg(r.codigo, ',') FROM rol_permiso rp JOIN rol r ON r.id=rp.rol_id JOIN permiso p ON p.id=rp.permiso_id "
   "WHERE p.codigo='SEDES_GESTIONAR'", ("valor", "ADMIN")),
  ("distancia: 0,001 grados de latitud son unos 111 m (igual que el servidor)", "cecom_app",
   "SELECT round(distancia_m(-12, -77, -12.001, -77))::text || '/' || round(distancia_m(-12.05, -77.03, -12.05, -77.03))::text",
   ("valor", "111/0")),
  ("sede nueva: la crea el administrador", "cecom_app", sede_nueva('S33', 'SEDE NUEVA DE PRUEBA', U), ("ok", None)),
  ("sede nueva: la hora de creación la pone la base", "cecom_app",
   "SELECT (creado_en > now() - interval '1 minute' AND activa)::text FROM sede WHERE codigo='S33'", ("valor", "true")),
  ("sede nueva: el operador no la crea", "cecom_app", sede_nueva('S34', 'SEDE DEL OPERADOR', usr('op.prueba')), ("error", "SEDE_SIN_PERMISO")),
  ("sede nueva: el supervisor no la crea", "cecom_app", sede_nueva('S34', 'SEDE DEL SUPERVISOR', usr('sup.norte'), zona=1), ("error", "SEDE_SIN_PERMISO")),
  ("sede nueva: fuera de Lima rechazada", "cecom_app", sede_nueva('S34', 'SEDE EN ICA', U, lat="-14.0700", lon="-75.7300"), ("error", "sede_en_lima")),
  ("sede nueva: mismo nombre que otra vigente rechazado", "cecom_app", sede_nueva('S34', 'sede nueva de prueba', U), ("error", "duplicate key")),
  ("sede nueva: el punto original es su primer punto", "cecom_app",
   sede_nueva('S34', 'SEDE CON ORIGINAL FALSO', U, orig_lat="-12.0800"), ("error", "SEDE_INVALIDA")),
  ("sede: quién la creó no se cambia", "cecom_app",
   f"UPDATE sede SET creado_por={usr('op.prueba')} WHERE codigo='S33'", ("error", "SEDE_INVALIDA")),
  ("baja de sede: (preparación) un agente programado en la sede nueva hasta mañana", "cecom_app",
   f"INSERT INTO asignacion (agente_id,tipo,sede_id,zona_id,fecha_operativa,turno,inicio,fin) "
   f"SELECT {AG2},'TITULAR',id,zona_id,'2030-01-01','DIURNO',now(),now() + interval '1 day' FROM sede WHERE codigo='S33'", ("ok", None)),
  ("baja de sede: con agentes programados rechazada", "cecom_app", baja('S33', U), ("error", "SEDE_CON_PUESTOS")),
  ("baja de sede: (preparación) se cancela esa programación", "cecom_app",
   f"UPDATE asignacion SET estado='CANCELADA' WHERE fecha_operativa='2030-01-01' AND agente_id={AG2}", ("ok", None)),
  ("baja de sede: el operador no la da de baja", "cecom_app", baja('S33', usr('op.prueba')), ("error", "SEDE_SIN_PERMISO")),
  ("baja de sede: sin motivo rechazada", "cecom_app", baja('S33', U, motivo="NULL"), ("error", "sede_baja_coherente")),
  ("baja de sede: el administrador la da de baja con motivo", "cecom_app", baja('S33', U), ("ok", None)),
  ("baja de sede: la hora la pone la base y la sede no se borra", "cecom_app",
   "SELECT (NOT activa AND baja_en > now() - interval '1 minute')::text FROM sede WHERE codigo='S33'", ("valor", "true")),
  ("baja de sede: la app no puede borrar una sede", "cecom_app", "DELETE FROM sede WHERE codigo='S33'", ("error", "permission denied")),
  ("baja de sede: no se programan agentes en una sede de baja", "cecom_app",
   f"INSERT INTO asignacion (agente_id,tipo,sede_id,zona_id,fecha_operativa,turno,inicio,fin) "
   f"SELECT {AG2},'TITULAR',id,zona_id,'2030-01-02','DIURNO',now(),now() + interval '1 day' FROM sede WHERE codigo='S33'", ("error", "SEDE_DE_BAJA")),
  ("baja de sede: una sede de baja no se modifica", "cecom_app",
   "UPDATE sede SET baja_motivo='Otro motivo escrito después' WHERE codigo='S33'", ("error", "SEDE_DE_BAJA")),
  ("baja de sede: no se le agregan pines", "cecom_app", pin('S33', '0.0005', 'Puerta 2', U), ("error", "SEDE_DE_BAJA")),
  ("baja de sede: su nombre queda libre para otra sede vigente", "cecom_app", sede_nueva('S34', 'SEDE NUEVA DE PRUEBA', U), ("ok", None)),
  ("baja de sede: no se reactiva si su nombre ya lo usa otra", "cecom_app",
   "UPDATE sede SET activa=true, baja_por=NULL, baja_en=NULL, baja_motivo=NULL WHERE codigo='S33'", ("error", "duplicate key")),
  ("baja de sede: se reactiva (tras dar de baja a la otra)", "cecom_app",
   baja('S34', U, motivo="'Sede creada solo para la prueba'") + "; "
   "UPDATE sede SET activa=true, baja_por=NULL, baja_en=NULL, baja_motivo=NULL WHERE codigo='S33'", ("ok", None)),
  ("pin: el administrador agrega un pin a 100 m del punto principal", "cecom_app", pin('S16', '0.0009', 'Puerta 2', U, radio=120), ("ok", None)),
  ("pin: la hora la pone la base", "cecom_app",
   f"SELECT (creado_en > now() - interval '1 minute' AND activo)::text FROM sede_punto WHERE id={PIN16}", ("valor", "true")),
  ("pin: el administrador agrega uno", "cecom_app", pin('S05', '0.0005', 'Emergencia', U), ("ok", None)),
  ("pin: el supervisor NO agrega pines en sedes de otra zona", "cecom_app", pin('S16', '0.0005', 'Puerta 3', usr('sup.norte')), ("error", "GEOCERCA_SIN_PERMISO")),
  ("pin: el operador NO agrega pines", "cecom_app", pin('S16', '0.0005', 'Puerta 3', usr('op.prueba')), ("error", "GEOCERCA_SIN_PERMISO")),
  ("pin: a 1 km del punto principal rechazado", "cecom_app", pin('S16', '0.0100', 'Puerta lejana', U), ("error", "PIN_LEJOS")),
  ("pin: sin motivo rechazado", "cecom_app", pin('S16', '0.0005', 'Puerta 3', U, motivo="NULL"), ("error", "motivo")),
  ("pin: motivo de menos de 10 letras rechazado", "cecom_app", pin('S16', '0.0005', 'Puerta 3', U, motivo="'corto'"), ("error", "sede_punto_motivo_check")),
  ("pin: radio 301 m rechazado", "cecom_app", pin('S16', '0.0005', 'Puerta 3', U, radio=301), ("error", "radio_m")),
  ("pin: mismo nombre en la misma sede rechazado", "cecom_app", pin('S16', '0.0004', 'puerta 2', U), ("error", "duplicate key")),
  ("pin: una sede admite 5 pines adicionales", "cecom_app",
   "; ".join(pin('S16', f'0.000{n}', f'Puerta {n + 1}', U) for n in (2, 3, 4, 5)), ("ok", None)),
  ("pin: el sexto rechazado", "cecom_app", pin('S16', '0.0006', 'Puerta 7', U), ("error", "PIN_TOPE")),
  ("pin: no se edita (mover) un pin", "cecom_app", f"UPDATE sede_punto SET latitud=latitud+0.0001 WHERE id={PIN16}", ("error", "PIN_INMUTABLE")),
  ("pin: no se le cambia el radio", "cecom_app", f"UPDATE sede_punto SET radio_m=300 WHERE id={PIN16}", ("error", "PIN_INMUTABLE")),
  ("pin: mover el punto principal lejos de sus pines rechazado", "cecom_app",
   hist('S16', 'latitud+0.02', 'longitud', 80, U) + "; UPDATE sede SET latitud=latitud+0.02, version=version+1 WHERE codigo='S16'",
   ("error", "PIN_LEJOS")),
  ("pin: eliminar sin motivo rechazado", "cecom_app",
   f"UPDATE sede_punto SET activo=false, baja_por={U} WHERE id={PIN16}", ("error", "sede_punto_baja_coherente")),
  ("pin: el operador no lo elimina", "cecom_app",
   f"UPDATE sede_punto SET activo=false, baja_por={usr('op.prueba')}, baja_motivo='Intento del operador' WHERE id={PIN16}",
   ("error", "GEOCERCA_SIN_PERMISO")),
  ("pin: el administrador lo elimina con motivo", "cecom_app",
   f"UPDATE sede_punto SET activo=false, baja_por={U}, baja_motivo='Esa puerta se clausuró' WHERE id={PIN16}", ("ok", None)),
  ("pin: eliminado no es borrado (queda con quién, cuándo y por qué)", "cecom_app",
   "SELECT count(*) FROM sede_punto WHERE nombre='Puerta 2' AND NOT activo AND baja_en > now() - interval '1 minute'", ("valor", "1")),
  ("pin: no se elimina dos veces", "cecom_app",
   "UPDATE sede_punto SET baja_motivo='Otro motivo posterior' WHERE nombre='Puerta 2' AND NOT activo", ("error", "PIN_ELIMINADO")),
  ("pin: tras eliminar uno, cabe otro con el mismo nombre", "cecom_app", pin('S16', '0.0007', 'Puerta 2', U), ("ok", None)),
  ("pin: la app no puede borrar pines", "cecom_app", "DELETE FROM sede_punto", ("error", "permission denied")),
  ("pin: ni el dueño los borra", "cecom_owner", "DELETE FROM sede_punto", ("error", "SOLO_AGREGAR")),
  ("respaldo: puede leer los pines", "cecom_backup", "SELECT count(*) > 0 FROM sede_punto", ("valor", "t")),
]

# --- Personal, supervisores, agentes por sede y feriados (F1.5 primera parte, V10) ---
def agente_nuevo(dni, quien, tipo="TITULAR", sede="'S05'", turno="'DIURNO'", zona=3):
    return (f"INSERT INTO agente (dni,nombres,apellidos,zona_id,tipo,sede_id,turno,creado_por) "
            f"VALUES ('{dni}','Persona','De Prueba',{zona},'{tipo}',(SELECT id FROM sede WHERE codigo={sede}),{turno},{quien})")
def sup_nuevo(dni, quien, zonas="'{1,3}'", descansos="'{7}'", turno="DIURNO"):
    return (f"INSERT INTO supervisor (dni,nombres,apellidos,celular,turno,zonas,descansos,creado_por) "
            f"VALUES ('{dni}','Sara','Supervisora','987654321','{turno}',{zonas},{descansos},{quien})")
A1 = "(SELECT id FROM agente WHERE dni='45000001')"

PRUEBAS += [
  ("matriz: solo el ADMIN administra el personal", "cecom_app",
   "SELECT string_agg(r.codigo, ',') FROM rol_permiso rp JOIN rol r ON r.id=rp.rol_id JOIN permiso p ON p.id=rp.permiso_id "
   "WHERE p.codigo='PERSONAL_GESTIONAR'", ("valor", "ADMIN")),
  ("agente: el administrador registra un titular con sede y turno", "cecom_app", agente_nuevo('45000001', U), ("ok", None)),
  ("agente: el titular queda en la zona de su sede (aunque se envíe otra)", "cecom_app",
   "SELECT a.zona_id = s.zona_id AND a.zona_id = 1 FROM agente a JOIN sede s ON s.id=a.sede_id WHERE a.dni='45000001'", ("valor", "t")),
  ("agente: el operador no registra agentes", "cecom_app", agente_nuevo('45000002', usr('op.prueba')), ("error", "PERSONAL_SIN_PERMISO")),
  ("agente: el supervisor no registra agentes", "cecom_app", agente_nuevo('45000002', usr('sup.norte')), ("error", "PERSONAL_SIN_PERMISO")),
  ("agente: con sede pero sin turno rechazado", "cecom_app", agente_nuevo('45000002', U, turno="NULL"), ("error", "agente_sede_con_turno")),
  ("agente: un descansero no tiene sede fija", "cecom_app", agente_nuevo('45000002', U, tipo="DESCANSERO"), ("error", "agente_descansero_sin_sede")),
  ("agente: descansero sin sede aceptado", "cecom_app",
   agente_nuevo('45000002', U, tipo="DESCANSERO", sede="NULL", turno="NULL"), ("ok", None)),
  ("agente: no se asigna a una sede dada de baja", "cecom_app", agente_nuevo('45000003', U, sede="'S34'"), ("error", "SEDE_DE_BAJA")),
  ("agente: DNI repetido rechazado", "cecom_app", agente_nuevo('45000001', U), ("error", "duplicate key")),
  ("agente: tipo desconocido rechazado", "cecom_app", agente_nuevo('45000003', U, tipo="RETEN"), ("error", "agente_tipo_check")),
  ("agente: quién lo registró no se cambia", "cecom_app",
   f"UPDATE agente SET creado_por={usr('op.prueba')} WHERE id={A1}", ("error", "AGENTE_INVALIDO")),
  ("agente: cambiarlo de sede lo cambia de zona", "cecom_app",
   f"UPDATE agente SET sede_id={S01}, turno='NOCTURNO' WHERE id={A1}; SELECT zona_id FROM agente WHERE id={A1}", ("valor", "3")),
  ("baja de agente: (preparación) tiene un turno programado hasta mañana", "cecom_app",
   f"INSERT INTO asignacion (agente_id,tipo,sede_id,zona_id,fecha_operativa,turno,inicio,fin) "
   f"VALUES ({A1},'TITULAR',{S01},3,'2030-02-01','DIURNO',now(),now() + interval '1 day')", ("ok", None)),
  ("baja de agente: con turnos programados rechazada", "cecom_app",
   f"UPDATE agente SET activo=false, baja_por={U}, baja_motivo='Renunció a la empresa' WHERE id={A1}", ("error", "AGENTE_CON_TURNOS")),
  ("baja de agente: (preparación) se cancela ese turno", "cecom_app",
   f"UPDATE asignacion SET estado='CANCELADA' WHERE agente_id={A1}", ("ok", None)),
  ("baja de agente: sin motivo rechazada", "cecom_app",
   f"UPDATE agente SET activo=false, baja_por={U} WHERE id={A1}", ("error", "PERSONAL_SIN_PERMISO")),
  ("baja de agente: el operador no da de baja", "cecom_app",
   f"UPDATE agente SET activo=false, baja_por={usr('op.prueba')}, baja_motivo='Intento del operador' WHERE id={A1}",
   ("error", "PERSONAL_SIN_PERMISO")),
  ("baja de agente: el administrador lo da de baja con motivo", "cecom_app",
   f"UPDATE agente SET activo=false, baja_por={U}, baja_motivo='Renunció a la empresa' WHERE id={A1}", ("ok", None)),
  ("baja de agente: la hora la pone la base y el agente no se borra", "cecom_app",
   f"SELECT (NOT activo AND baja_en > now() - interval '1 minute')::text FROM agente WHERE id={A1}", ("valor", "true")),
  ("baja de agente: la app no puede borrar agentes", "cecom_app", f"DELETE FROM agente WHERE id={A1}", ("error", "permission denied")),
  ("baja de agente: al reactivar se limpian los datos de la baja", "cecom_app",
   f"UPDATE agente SET activo=true WHERE id={A1}", ("error", "AGENTE_INVALIDO")),
  ("baja de agente: se reactiva", "cecom_app",
   f"UPDATE agente SET activo=true, baja_por=NULL, baja_en=NULL, baja_motivo=NULL WHERE id={A1}", ("ok", None)),
  ("agentes por sede: más de 50 en un turno rechazado", "cecom_app",
   f"UPDATE sede SET dot_diurno_sin_arma=51 WHERE id={S01}", ("error", "sede_dotacion_tope")),
  ("agentes por sede: 8 de día y 1 de noche aceptado", "cecom_app",
   f"UPDATE sede SET dot_diurno_con_arma=0, dot_diurno_sin_arma=8, dot_nocturno_con_arma=0, dot_nocturno_sin_arma=1 WHERE id={S01}", ("ok", None)),
  ("supervisor: el administrador lo registra con dos zonas y su descanso", "cecom_app", sup_nuevo('46000001', U), ("ok", None)),
  ("supervisor: la hora de registro la pone la base", "cecom_app",
   "SELECT (creado_en > now() - interval '1 minute' AND activo)::text || '/' || array_to_string(zonas, ',') FROM supervisor WHERE dni='46000001'",
   ("valor", "true/1,3")),
  ("supervisor: el operador no lo registra", "cecom_app", sup_nuevo('46000002', usr('op.prueba')), ("error", "PERSONAL_SIN_PERMISO")),
  ("supervisor: sin zonas rechazado", "cecom_app", sup_nuevo('46000002', U, zonas="'{}'"), ("error", "supervisor_zonas_check")),
  ("supervisor: una zona que no existe rechazada", "cecom_app", sup_nuevo('46000002', U, zonas="'{1,5}'"), ("error", "supervisor_zonas_check")),
  ("supervisor: un día de descanso que no existe rechazado", "cecom_app", sup_nuevo('46000002', U, descansos="'{8}'"), ("error", "supervisor_descansos_check")),
  ("supervisor: descansar los 7 días rechazado", "cecom_app", sup_nuevo('46000002', U, descansos="'{1,2,3,4,5,6,7}'"), ("error", "supervisor_descansos_check")),
  ("supervisor: DNI repetido entre vigentes rechazado", "cecom_app", sup_nuevo('46000001', U), ("error", "duplicate key")),
  ("supervisor: el de noche con las cuatro zonas", "cecom_app", sup_nuevo('46000002', U, zonas="'{1,2,3,4}'", descansos="'{}'", turno="NOCTURNO"), ("ok", None)),
  ("supervisor: todos sus datos se editan", "cecom_app",
   "UPDATE supervisor SET nombres='Sara Elena', apellidos='Quispe Rojas', celular=NULL, turno='NOCTURNO', zonas='{2}', descansos='{1,2}', "
   "dni='46000009', version=version+1 WHERE dni='46000001'", ("ok", None)),
  ("supervisor: quién lo registró no se cambia", "cecom_app",
   f"UPDATE supervisor SET creado_por={usr('op.prueba')} WHERE dni='46000009'", ("error", "SUPERVISOR_INVALIDO")),
  ("supervisor: baja sin motivo rechazada", "cecom_app",
   f"UPDATE supervisor SET activo=false, baja_por={U} WHERE dni='46000009'", ("error", "supervisor_baja_coherente")),
  ("supervisor: el operador no lo da de baja", "cecom_app",
   f"UPDATE supervisor SET activo=false, baja_por={usr('op.prueba')}, baja_motivo='Intento del operador' WHERE dni='46000009'",
   ("error", "PERSONAL_SIN_PERMISO")),
  ("supervisor: el administrador lo da de baja con motivo", "cecom_app",
   f"UPDATE supervisor SET activo=false, baja_por={U}, baja_motivo='Dejó de trabajar en SISOL' WHERE dni='46000009'", ("ok", None)),
  ("supervisor: tras la baja, su DNI puede registrarse otra vez", "cecom_app", sup_nuevo('46000009', U), ("ok", None)),
  ("supervisor: la app no puede borrarlo", "cecom_app", "DELETE FROM supervisor", ("error", "permission denied")),
  ("supervisor: ni el dueño lo borra", "cecom_owner", "DELETE FROM supervisor", ("error", "SOLO_AGREGAR")),
  ("feriados: vienen cargados los 19 nacionales (fin de 2026 y 2027)", "cecom_app",
   "SELECT count(*) || '/' || count(*) FILTER (WHERE fecha >= '2027-01-01') FROM feriado WHERE activo", ("valor", "19/16")),
  ("feriados: el administrador agrega uno", "cecom_app",
   f"INSERT INTO feriado (fecha, nombre, creado_por) VALUES ('2027-10-18', 'Señor de los Milagros (local)', {U})", ("ok", None)),
  ("feriados: una fecha que ya es feriado rechazada", "cecom_app",
   f"INSERT INTO feriado (fecha, nombre, creado_por) VALUES ('2027-12-25', 'Navidad otra vez', {U})", ("error", "duplicate key")),
  ("feriados: el operador no agrega", "cecom_app",
   f"INSERT INTO feriado (fecha, nombre, creado_por) VALUES ('2027-10-19', 'Feriado del operador', {usr('op.prueba')})",
   ("error", "PERSONAL_SIN_PERMISO")),
  ("feriados: la fecha no se cambia", "cecom_app",
   f"UPDATE feriado SET fecha='2027-10-20', actualizado_por={U} WHERE fecha='2027-10-18'", ("error", "FERIADO_INVALIDO")),
  ("feriados: cambiar el nombre sin decir quién rechazado", "cecom_app",
   "UPDATE feriado SET nombre='Otro nombre' WHERE fecha='2027-10-18'", ("error", "PERSONAL_SIN_PERMISO")),
  ("feriados: el administrador le cambia el nombre", "cecom_app",
   f"UPDATE feriado SET nombre='Señor de los Milagros', actualizado_por={U}, version=version+1 WHERE fecha='2027-10-18'", ("ok", None)),
  ("feriados: el administrador lo quita (no se borra)", "cecom_app",
   f"UPDATE feriado SET activo=false, actualizado_por={U}, version=version+1 WHERE fecha='2027-10-18'; "
   "SELECT count(*) FROM feriado WHERE fecha='2027-10-18' AND NOT activo AND actualizado_en IS NOT NULL", ("valor", "1")),
  ("feriados: quitado uno, la fecha puede agregarse de nuevo", "cecom_app",
   f"INSERT INTO feriado (fecha, nombre, creado_por) VALUES ('2027-10-18', 'Señor de los Milagros', {U})", ("ok", None)),
  ("feriados: la app no puede borrarlos", "cecom_app", "DELETE FROM feriado", ("error", "permission denied")),
  ("respaldo: puede leer supervisores y feriados", "cecom_backup",
   "SELECT (SELECT count(*) > 0 FROM supervisor) AND (SELECT count(*) > 0 FROM feriado)", ("valor", "t")),
]

# --- Programación semanal (F1.5 segunda parte, V11) ---
def turno_prog(dni, fecha, turno="DIURNO", sede="'S06'", zona=1, extra_c="", extra_v=""):
    ini = f"'{fecha} 12:00Z'" if turno == "DIURNO" else f"(DATE '{fecha}' + interval '1 day')"
    return (f"INSERT INTO asignacion (agente_id,tipo,sede_id,zona_id,fecha_operativa,turno,inicio,fin,creado_por{extra_c}) "
            f"VALUES ({ag(dni)},'TITULAR',(SELECT id FROM sede WHERE codigo={sede}),{zona},'{fecha}','{turno}',"
            f"{ini}, {ini}::timestamptz + interval '12 hours',{U}{extra_v})")
def libre(dni, fecha, tipo="DESCANSO", quien=U):
    return f"INSERT INTO dia_libre (agente_id,fecha,tipo,creado_por) VALUES ({ag(dni)},'{fecha}','{tipo}',{quien})"
ASIG = lambda dni, fecha: f"(SELECT max(id) FROM asignacion WHERE agente_id={ag(dni)} AND fecha_operativa='{fecha}')"

PRUEBAS += [
  ("programación: (preparación) dos agentes de prueba", "cecom_app",
   agente_nuevo('48000001', U, sede="'S06'") + "; " + agente_nuevo('48000002', U, tipo="DESCANSERO", sede="NULL", turno="NULL"), ("ok", None)),
  ("descansos del agente: se guardan sus días habituales", "cecom_app",
   f"UPDATE agente SET descansos='{{2,7}}' WHERE dni='48000001'; SELECT array_to_string(descansos, ',') FROM agente WHERE dni='48000001'", ("valor", "2,7")),
  ("descansos del agente: un día que no existe rechazado", "cecom_app",
   "UPDATE agente SET descansos='{8}' WHERE dni='48000001'", ("error", "agente_descansos_check")),
  ("descansos del agente: los 7 días rechazado", "cecom_app",
   "UPDATE agente SET descansos='{1,2,3,4,5,6,7}' WHERE dni='48000001'", ("error", "agente_descansos_check")),
  ("día libre: el administrador programa un descanso", "cecom_app", libre('48000001', '2031-06-03'), ("ok", None)),
  ("día libre: el operador no programa", "cecom_app", libre('48000001', '2031-06-04', quien=usr('op.prueba')), ("error", "PROGRAMACION_SIN_PERMISO")),
  ("día libre: el supervisor no programa", "cecom_app", libre('48000001', '2031-06-04', quien=usr('sup.norte')), ("error", "PROGRAMACION_SIN_PERMISO")),
  ("día libre: tipo desconocido rechazado", "cecom_app", libre('48000001', '2031-06-04', tipo="FALTA"), ("error", "dia_libre_tipo_check")),
  ("día libre: uno solo por persona y día", "cecom_app", libre('48000001', '2031-06-03', tipo="PERMISO"), ("error", "duplicate key")),
  ("día libre: «feriado» solo en un día de la lista de feriados", "cecom_app", libre('48000001', '2031-06-04', tipo="FERIADO"), ("error", "NO_ES_FERIADO")),
  ("día libre: feriado libre en Navidad de 2027 aceptado", "cecom_app", libre('48000001', '2027-12-25', tipo="FERIADO"), ("ok", None)),
  ("día libre: no se trabaja en un día libre", "cecom_app", turno_prog('48000001', '2031-06-03'), ("error", "DIA_LIBRE")),
  ("día libre: cambiar el tipo exige decir quién", "cecom_app",
   f"UPDATE dia_libre SET tipo='VACACIONES' WHERE agente_id={ag('48000001')} AND fecha='2031-06-03'", ("error", "PROGRAMACION_SIN_PERMISO")),
  ("día libre: el administrador cambia el tipo (descanso → descanso médico)", "cecom_app",
   f"UPDATE dia_libre SET tipo='DESCANSO_MEDICO', actualizado_por={U}, version=version+1 WHERE agente_id={ag('48000001')} AND fecha='2031-06-03'; "
   f"SELECT tipo || '/' || (actualizado_en IS NOT NULL) FROM dia_libre WHERE agente_id={ag('48000001')} AND fecha='2031-06-03'", ("valor", "DESCANSO_MEDICO/true")),
  ("día libre: la persona y la fecha no se cambian", "cecom_app",
   f"UPDATE dia_libre SET fecha='2031-06-09', actualizado_por={U} WHERE agente_id={ag('48000001')} AND fecha='2031-06-03'", ("error", "DIA_LIBRE_INVALIDO")),
  ("día libre: se quita (deja de estar vigente) y ese día ya se puede trabajar", "cecom_app",
   f"UPDATE dia_libre SET activo=false, actualizado_por={U}, version=version+1 WHERE agente_id={ag('48000001')} AND fecha='2031-06-03'; "
   + turno_prog('48000001', '2031-06-03'), ("ok", None)),
  ("día libre: con turno programado no se vuelve a marcar libre", "cecom_app",
   f"UPDATE dia_libre SET activo=true, actualizado_por={U} WHERE agente_id={ag('48000001')} AND fecha='2031-06-03'", ("error", "DIA_OCUPADO")),
  ("día libre: ni un día libre nuevo sobre un turno programado", "cecom_app",
   turno_prog('48000001', '2031-06-05') + "; " + libre('48000001', '2031-06-05'), ("error", "DIA_OCUPADO")),
  ("día libre: la app no puede borrarlo", "cecom_app", "DELETE FROM dia_libre", ("error", "permission denied")),
  ("día libre: ni el dueño lo borra", "cecom_owner", "DELETE FROM dia_libre", ("error", "SOLO_AGREGAR")),
  ("cobertura: el descansero cubre el puesto de un titular", "cecom_app",
   turno_prog('48000002', '2031-06-10', extra_c=",cubre_a", extra_v=f",{ag('48000001')}"), ("ok", None)),
  ("cobertura: nadie se cubre a sí mismo", "cecom_app",
   turno_prog('48000001', '2031-06-10', extra_c=",cubre_a", extra_v=f",{ag('48000001')}"), ("error", "asignacion_cubre_a_otro")),
  ("cambio de sede programado: el motivo tiene al menos 10 letras", "cecom_app",
   turno_prog('48000001', '2031-06-11', sede="'S07'", extra_c=",motivo", extra_v=",'corto'"), ("error", "asignacion_motivo_check")),
  ("cambio de sede programado: con motivo aceptado", "cecom_app",
   turno_prog('48000001', '2031-06-11', sede="'S07'", extra_c=",motivo", extra_v=",'Refuerzo por campaña de salud'"), ("ok", None)),
  ("programación: quitar un turno futuro (cancelarlo) aceptado", "cecom_app",
   f"UPDATE asignacion SET estado='CANCELADA', actualizado_por={U}, version=version+1 WHERE id={ASIG('48000001', '2031-06-11')}", ("ok", None)),
  ("programación: un turno quitado no se reactiva", "cecom_app",
   f"UPDATE asignacion SET estado='PROGRAMADA', actualizado_por={U} WHERE id={ASIG('48000001', '2031-06-11')}", ("error", "TURNO_CANCELADO")),
  ("programación: tras quitarlo, ese mismo día y turno se programa de nuevo (turno nuevo)", "cecom_app",
   turno_prog('48000001', '2031-06-11') + f"; SELECT count(*) || '/' || count(*) FILTER (WHERE estado <> 'CANCELADA') FROM asignacion "
   f"WHERE agente_id={ag('48000001')} AND fecha_operativa='2031-06-11'", ("valor", "2/1")),
  ("programación: dos turnos vigentes iguales de la misma persona rechazados", "cecom_app",
   turno_prog('48000001', '2031-06-11'), ("error", "duplicate key")),
  ("programación: (preparación) el turno del 03/06/2031 ya tiene su relevo validado", "cecom_app",
   f"INSERT INTO relevo (asignacion_id,sede_id,fecha_operativa,turno,estado,validado_por,validado_en,fase_al_validar) "
   f"SELECT id, sede_id, fecha_operativa, turno, 'VALIDADO', {U}, now(), 1 FROM asignacion WHERE id={ASIG('48000001', '2031-06-03')}", ("ok", None)),
  ("programación: un turno con relevo validado no se quita", "cecom_app",
   f"UPDATE asignacion SET estado='CANCELADA', actualizado_por={U} WHERE id={ASIG('48000001', '2031-06-03')}", ("error", "TURNO_CON_ACTIVIDAD")),
  ("programación: (preparación) puesto pendiente de otro día y luego quitado de la programación", "cecom_app",
   turno_prog('48000001', '2031-06-12') + "; "
   f"INSERT INTO relevo (asignacion_id,sede_id,fecha_operativa,turno) SELECT id, sede_id, fecha_operativa, turno FROM asignacion WHERE id={ASIG('48000001', '2031-06-12')}; "
   f"UPDATE asignacion SET estado='CANCELADA', actualizado_por={U} WHERE id={ASIG('48000001', '2031-06-12')}", ("ok", None)),
  ("programación: un puesto quitado de la programación no se valida", "cecom_app",
   f"UPDATE relevo SET estado='VALIDADO', validado_por={U}, validado_en=now(), fase_al_validar=1 "
   f"WHERE asignacion_id={ASIG('48000001', '2031-06-12')}", ("error", "PUESTO_CANCELADO")),
  ("programación: a un agente de baja no se le programa", "cecom_app",
   agente_nuevo('48000003', U, sede="'S06'") + "; "
   f"UPDATE agente SET activo=false, baja_por={U}, baja_motivo='Ya no trabaja en SISOL' WHERE dni='48000003'; "
   + turno_prog('48000003', '2031-06-13'), ("error", "AGENTE_DE_BAJA")),
  ("respaldo: puede leer los días libres", "cecom_backup", "SELECT count(*) > 0 FROM dia_libre", ("valor", "t")),
]

# --- Semana de los supervisores y servicios (F1.5 tercera parte, V12) ---
SUP = "(SELECT id FROM supervisor WHERE dni='46000002' AND activo)"
def sup_dia(fecha, trabaja, quien=U, sup=SUP):
    return f"INSERT INTO supervisor_dia (supervisor_id,fecha,trabaja,creado_por) VALUES ({sup},'{fecha}',{trabaja},{quien})"

PRUEBAS += [
  ("servicios: vienen 2 supervisores de día y 1 de noche", "cecom_app",
   "SELECT string_agg(valor, '/' ORDER BY clave) FROM configuracion WHERE clave LIKE 'servicios.supervisores_%'", ("valor", "2/1")),
  ("servicios: más de 20 supervisores requeridos rechazado", "cecom_app",
   "UPDATE configuracion SET valor='21' WHERE clave='servicios.supervisores_dia'", ("error", "CONFIG_INVALIDA")),
  ("servicios: el número requerido se cambia", "cecom_app",
   f"UPDATE configuracion SET valor='3', actualizado_por={U}, version=version+1 WHERE clave='servicios.supervisores_dia'; "
   f"UPDATE configuracion SET valor='2', actualizado_por={U}, version=version+1 WHERE clave='servicios.supervisores_dia'", ("ok", None)),
  ("semana de supervisores: el administrador anota que un día descansa", "cecom_app", sup_dia('2031-07-01', 'false'), ("ok", None)),
  ("semana de supervisores: el operador no anota", "cecom_app", sup_dia('2031-07-02', 'false', quien=usr('op.prueba')), ("error", "PROGRAMACION_SIN_PERMISO")),
  ("semana de supervisores: el supervisor no se programa a sí mismo", "cecom_app", sup_dia('2031-07-02', 'false', quien=usr('sup.norte')), ("error", "PROGRAMACION_SIN_PERMISO")),
  ("semana de supervisores: un registro por supervisor y día", "cecom_app", sup_dia('2031-07-01', 'true'), ("error", "duplicate key")),
  ("semana de supervisores: a uno que ya no está en la lista no se le programa", "cecom_app",
   sup_dia('2031-07-02', 'false', sup="(SELECT id FROM supervisor WHERE dni='46000009' AND NOT activo)"), ("error", "SUPERVISOR_DE_BAJA")),
  ("semana de supervisores: cambiarlo exige decir quién", "cecom_app",
   f"UPDATE supervisor_dia SET trabaja=true WHERE supervisor_id={SUP} AND fecha='2031-07-01'", ("error", "PROGRAMACION_SIN_PERMISO")),
  ("semana de supervisores: el administrador lo cambia a «trabaja»", "cecom_app",
   f"UPDATE supervisor_dia SET trabaja=true, actualizado_por={U}, version=version+1 WHERE supervisor_id={SUP} AND fecha='2031-07-01'; "
   f"SELECT trabaja || '/' || (actualizado_en IS NOT NULL) FROM supervisor_dia WHERE supervisor_id={SUP} AND fecha='2031-07-01'", ("valor", "true/true")),
  ("semana de supervisores: el supervisor y la fecha no se cambian", "cecom_app",
   f"UPDATE supervisor_dia SET fecha='2031-07-05', actualizado_por={U} WHERE supervisor_id={SUP} AND fecha='2031-07-01'", ("error", "SUPERVISOR_DIA_INVALIDO")),
  ("semana de supervisores: la app no puede borrarla", "cecom_app", "DELETE FROM supervisor_dia", ("error", "permission denied")),
  ("semana de supervisores: ni el dueño la borra", "cecom_owner", "DELETE FROM supervisor_dia", ("error", "SOLO_AGREGAR")),
  ("respaldo: puede leer la semana de los supervisores", "cecom_backup", "SELECT count(*) > 0 FROM supervisor_dia", ("valor", "t")),
]

# --- Tareo de asistencia (F1.6 primera parte, V13) ---
PRUEBAS += [
  ("tareo: lo ven el administrador, el operador y el supervisor", "cecom_app",
   "SELECT string_agg(r.codigo || ':' || rp.alcance, ',' ORDER BY r.id) FROM rol_permiso rp JOIN rol r ON r.id=rp.rol_id "
   "JOIN permiso p ON p.id=rp.permiso_id WHERE p.codigo='TAREO_VER'", ("valor", "ADMIN:TODO,OPERADOR:TODO,SUPERVISOR:ZONA")),
  ("tareo: solo el administrador lo corrige", "cecom_app",
   "SELECT string_agg(r.codigo, ',') FROM rol_permiso rp JOIN rol r ON r.id=rp.rol_id JOIN permiso p ON p.id=rp.permiso_id "
   "WHERE p.codigo='TAREO_CORREGIR'", ("valor", "ADMIN")),
  ("tareo: el televisor y el agente no lo ven", "cecom_app",
   "SELECT count(*) FROM rol_permiso rp JOIN permiso p ON p.id=rp.permiso_id WHERE p.codigo LIKE 'TAREO_%' AND rp.rol_id IN (4,5)", ("valor", "0")),
]

# --- Cobertura de puestos sin asignar (F1.6 segunda parte, V14) ---
def cob(dni, fecha, quien=None, sede="'S07'", zona=1, turno="DIURNO", motivo="'El titular renunció y falta un agente'", extra_c="", extra_v=""):
    quien = quien or usr('op.prueba')
    return (f"INSERT INTO cobertura (sede_id,zona_id,fecha_operativa,turno,agente_id,motivo,solicitado_por{extra_c}) "
            f"VALUES ((SELECT id FROM sede WHERE codigo={sede}),{zona},'{fecha}','{turno}',{ag(dni)},{motivo},{quien}{extra_v})")
COB = lambda dni, fecha: f"(SELECT max(id) FROM cobertura WHERE agente_id={ag(dni)} AND fecha_operativa='{fecha}')"
def matriz_de(codigo):
    return ("SELECT string_agg(r.codigo || ':' || rp.alcance, ',' ORDER BY r.id) FROM rol_permiso rp JOIN rol r ON r.id=rp.rol_id "
            f"JOIN permiso p ON p.id=rp.permiso_id WHERE p.codigo='{codigo}'")

PRUEBAS += [
  ("cobertura: la piden el administrador y el operador", "cecom_app", matriz_de('COBERTURA_SOLICITAR'), ("valor", "ADMIN:TODO,OPERADOR:TODO")),
  ("cobertura: la autorizan el administrador y el supervisor de la zona", "cecom_app", matriz_de('COBERTURA_AUTORIZAR'), ("valor", "ADMIN:TODO,SUPERVISOR:ZONA")),
  ("cobertura: (preparación) un segundo operador", "cecom_app",
   f"INSERT INTO usuario (usuario,nombre,rol_id,hash_clave) VALUES ('op.dos','Operador Dos',2,'{ARGON}')", ("ok", None)),
  ("cobertura: el operador registra la solicitud y la hora la pone la base", "cecom_app",
   cob('48000002', '2031-07-01', extra_c=",solicitado_en", extra_v=",'2020-01-01'") + "; "
   f"SELECT estado || '/' || (solicitado_en > now() - interval '1 minute') || '/' || version FROM cobertura WHERE id={COB('48000002', '2031-07-01')}",
   ("valor", "PENDIENTE/true/0")),
  ("cobertura: el supervisor no la pide", "cecom_app", cob('48000002', '2031-07-02', quien=usr('sup.norte')), ("error", "COBERTURA_SIN_PERMISO")),
  ("cobertura: sin motivo suficiente rechazada", "cecom_app", cob('48000002', '2031-07-02', motivo="'corto'"), ("error", "cobertura_motivo_check")),
  ("cobertura: la zona debe ser la de la sede", "cecom_app", cob('48000002', '2031-07-02', zona=2), ("error", "COBERTURA_INCOHERENTE")),
  ("cobertura: no nace autorizada", "cecom_app",
   cob('48000002', '2031-07-02', extra_c=",estado,resuelto_por", extra_v=f",'AUTORIZADA',{U}"), ("error", "COBERTURA_INVALIDA")),
  ("cobertura: una sola solicitud pendiente por agente y día", "cecom_app", cob('48000002', '2031-07-01', sede="'S06'", zona=4), ("error", "duplicate key")),
  ("cobertura: no la cubre quien ya tiene turno ese día", "cecom_app", cob('48000001', '2031-06-03'), ("error", "COBERTURA_INVALIDA")),
  ("cobertura: (preparación) un agente de permiso", "cecom_app", libre('48000001', '2031-07-02', tipo="PERMISO"), ("ok", None)),
  ("cobertura: no la cubre quien está de permiso", "cecom_app", cob('48000001', '2031-07-02'), ("error", "COBERTURA_INVALIDA")),
  ("cobertura: sí puede cubrir quien está en su día de descanso", "cecom_app",
   libre('48000001', '2031-07-03') + "; " + cob('48000001', '2031-07-03'), ("ok", None)),
  ("cobertura: el operador no la decide", "cecom_app",
   f"UPDATE cobertura SET estado='RECHAZADA', resuelto_por={usr('op.prueba')} WHERE id={COB('48000001', '2031-07-03')}", ("error", "AUTORIZACION_INVALIDA")),
  ("cobertura: el supervisor de otra zona no la decide", "cecom_app",
   f"UPDATE cobertura SET estado='RECHAZADA', resuelto_por={usr('sup.sur')} WHERE id={COB('48000001', '2031-07-03')}", ("error", "AUTORIZACION_INVALIDA")),
  ("cobertura: no se autoriza sin el turno programado", "cecom_app",
   f"UPDATE cobertura SET estado='AUTORIZADA', resuelto_por={usr('sup.norte')} WHERE id={COB('48000001', '2031-07-03')}", ("error", "COBERTURA_INCOHERENTE")),
  ("cobertura: el turno debe ser el de la solicitud (mismo agente, sede, día y turno)", "cecom_app",
   f"UPDATE cobertura SET estado='AUTORIZADA', resuelto_por={usr('sup.norte')}, asignacion_id={ASIG('48000001', '2031-06-03')} "
   f"WHERE id={COB('48000001', '2031-07-03')}", ("error", "COBERTURA_INCOHERENTE")),
  ("cobertura: el operador no deja sin efecto un descanso", "cecom_app",
   f"UPDATE dia_libre SET activo=false, actualizado_por={usr('op.prueba')}, version=version+1 WHERE agente_id={ag('48000001')} AND fecha='2031-07-03'",
   ("error", "PROGRAMACION_SIN_PERMISO")),
  ("cobertura: quien autoriza no cambia el tipo de un día libre", "cecom_app",
   f"UPDATE dia_libre SET tipo='VACACIONES', actualizado_por={usr('sup.norte')} WHERE agente_id={ag('48000001')} AND fecha='2031-07-03'",
   ("error", "PROGRAMACION_SIN_PERMISO")),
  ("cobertura: quien autoriza no deja sin efecto un permiso", "cecom_app",
   f"UPDATE dia_libre SET activo=false, actualizado_por={usr('sup.norte')}, version=version+1 WHERE agente_id={ag('48000001')} AND fecha='2031-07-02'",
   ("error", "PROGRAMACION_SIN_PERMISO")),
  ("cobertura: quien autoriza sí deja sin efecto el descanso de quien cubre", "cecom_app",
   f"UPDATE dia_libre SET activo=false, actualizado_por={usr('sup.norte')}, version=version+1 WHERE agente_id={ag('48000001')} AND fecha='2031-07-03'",
   ("ok", None)),
  ("cobertura: el supervisor de la zona autoriza y queda con su turno", "cecom_app",
   turno_prog('48000001', '2031-07-03', sede="'S07'") + "; "
   f"UPDATE cobertura SET estado='AUTORIZADA', resuelto_por={usr('sup.norte')}, asignacion_id={ASIG('48000001', '2031-07-03')}, resuelto_en='2020-01-01' "
   f"WHERE id={COB('48000001', '2031-07-03')}; "
   f"SELECT estado || '/' || version || '/' || (resuelto_en > now() - interval '1 minute') FROM cobertura WHERE id={COB('48000001', '2031-07-03')}",
   ("valor", "AUTORIZADA/1/true")),
  ("cobertura: una solicitud resuelta ya no se cambia", "cecom_app",
   f"UPDATE cobertura SET estado='RECHAZADA', resuelto_por={U} WHERE id={COB('48000001', '2031-07-03')}", ("error", "COBERTURA_RESUELTA")),
  ("cobertura: de una solicitud solo cambia su decisión", "cecom_app",
   f"UPDATE cobertura SET estado='RECHAZADA', resuelto_por={U}, agente_id={ag('48000001')} WHERE id={COB('48000002', '2031-07-01')}", ("error", "COBERTURA_INVALIDA")),
  ("cobertura: otra persona no la retira", "cecom_app",
   f"UPDATE cobertura SET estado='SIN_EFECTO', resuelto_por={usr('op.dos')} WHERE id={COB('48000002', '2031-07-01')}", ("error", "AUTORIZACION_INVALIDA")),
  ("cobertura: el administrador la rechaza con motivo", "cecom_app",
   f"UPDATE cobertura SET estado='RECHAZADA', resuelto_por={U}, motivo_resolucion='Ese puesto se cubrirá mañana' WHERE id={COB('48000002', '2031-07-01')}; "
   f"SELECT estado FROM cobertura WHERE id={COB('48000002', '2031-07-01')}", ("valor", "RECHAZADA")),
  ("cobertura: rechazada la anterior, se puede volver a pedir y quien la pidió la retira", "cecom_app",
   cob('48000002', '2031-07-01') + "; "
   f"UPDATE cobertura SET estado='SIN_EFECTO', resuelto_por={usr('op.prueba')} WHERE id={COB('48000002', '2031-07-01')}; "
   f"SELECT estado FROM cobertura WHERE id={COB('48000002', '2031-07-01')}", ("valor", "SIN_EFECTO")),
  # Doble turno para cubrir un puesto sin asignar (V15, D121)
  ("cobertura en doble turno: no puede quien no trabajó el turno anterior", "cecom_app",
   cob('48000002', '2031-07-08', turno="NOCTURNO", extra_c=",horas", extra_v=",12"), ("error", "COBERTURA_INVALIDA")),
  ("cobertura en doble turno: (preparación) trabajó de día en S06 y su relevo quedó validado", "cecom_app",
   turno_prog('48000002', '2031-07-08') + "; "
   "INSERT INTO relevo (asignacion_id,sede_id,fecha_operativa,turno,estado,validado_por,validado_en,fase_al_validar) "
   f"SELECT id, sede_id, fecha_operativa, turno, 'VALIDADO', {U}, now(), 1 FROM asignacion WHERE id={ASIG('48000002', '2031-07-08')}", ("ok", None)),
  ("cobertura en doble turno: sin horas, quien ya trabajó ese día no cubre", "cecom_app",
   cob('48000002', '2031-07-08', turno="NOCTURNO"), ("error", "COBERTURA_INVALIDA")),
  ("cobertura en doble turno: horas fuera de 1 a 12 rechazadas", "cecom_app",
   cob('48000002', '2031-07-08', turno="NOCTURNO", extra_c=",horas", extra_v=",13"), ("error", "cobertura_horas_check")),
  ("cobertura en doble turno: no cubre el mismo turno en que ya tiene puesto", "cecom_app",
   cob('48000002', '2031-07-08', extra_c=",horas", extra_v=",12"), ("error", "COBERTURA_INVALIDA")),
  ("cobertura en doble turno: quien sale del turno de día apoya de noche en otra sede", "cecom_app",
   cob('48000002', '2031-07-08', turno="NOCTURNO", extra_c=",horas", extra_v=",8") + "; "
   f"SELECT horas || '/' || estado FROM cobertura WHERE id={COB('48000002', '2031-07-08')}", ("valor", "8/PENDIENTE")),
  ("cobertura en doble turno: las horas no se cambian al decidir", "cecom_app",
   f"UPDATE cobertura SET estado='RECHAZADA', resuelto_por={U}, horas=12 WHERE id={COB('48000002', '2031-07-08')}", ("error", "COBERTURA_INVALIDA")),
  ("cobertura en doble turno: se autoriza con su turno de noche en la otra sede", "cecom_app",
   turno_prog('48000002', '2031-07-08', turno="NOCTURNO", sede="'S07'") + "; "
   f"UPDATE cobertura SET estado='AUTORIZADA', resuelto_por={usr('sup.norte')}, "
   f"asignacion_id=(SELECT id FROM asignacion WHERE agente_id={ag('48000002')} AND fecha_operativa='2031-07-08' AND turno='NOCTURNO') "
   f"WHERE id={COB('48000002', '2031-07-08')}; SELECT estado FROM cobertura WHERE id={COB('48000002', '2031-07-08')}", ("valor", "AUTORIZADA")),
  ("cobertura: no se borra", "cecom_app", "DELETE FROM cobertura", ("error", "permission denied")),
  ("cobertura: el respaldo la lee pero no la cambia", "cecom_backup",
   "UPDATE cobertura SET motivo_resolucion='Cambio hecho desde el respaldo'", ("error", "read-only")),
]

# --- Correcciones del tareo (F1.6 tercera parte, V16) ---
def corr(dni, fecha, estado, quien=U, extra_c="", extra_v="", motivo="'Firmó el cuaderno de la sede ese día'"):
    return (f"INSERT INTO tareo_correccion (agente_id,fecha,estado,antes,motivo,creado_por{extra_c}) "
            f"VALUES ({ag(dni)},'{fecha}','{estado}','Falta',{motivo},{quien}{extra_v})")
PRUEBAS += [
  ("corrección del tareo: el administrador corrige un día pasado y la hora la pone la base", "cecom_app",
   corr('48000001', '2025-03-04', 'DESCANSO', extra_c=",creado_en", extra_v=",'2020-01-01'") + "; "
   f"SELECT estado || '/' || (creado_en > now() - interval '1 minute') FROM tareo_correccion WHERE agente_id={ag('48000001')} AND fecha='2025-03-04'",
   ("valor", "DESCANSO/true")),
  ("corrección del tareo: el operador no corrige", "cecom_app", corr('48000001', '2025-03-05', 'FALTA', quien=usr('op.prueba')), ("error", "TAREO_SIN_PERMISO")),
  ("corrección del tareo: el supervisor no corrige", "cecom_app", corr('48000001', '2025-03-05', 'FALTA', quien=usr('sup.norte')), ("error", "TAREO_SIN_PERMISO")),
  ("corrección del tareo: sin motivo suficiente rechazada", "cecom_app", corr('48000001', '2025-03-05', 'FALTA', motivo="'corto'"), ("error", "tareo_correccion_motivo_check")),
  ("corrección del tareo: estado desconocido rechazado", "cecom_app", corr('48000001', '2025-03-05', 'PREMIADO'), ("error", "tareo_correccion_estado_check")),
  ("corrección del tareo: «trabajó» exige sede y turno", "cecom_app", corr('48000001', '2025-03-05', 'TRABAJADO'), ("error", "tareo_correccion_trabajado_completo")),
  ("corrección del tareo: «trabajó» con sede y turno aceptada", "cecom_app",
   corr('48000001', '2025-03-05', 'TRABAJADO', extra_c=",sede_id,turno", extra_v=",(SELECT id FROM sede WHERE codigo='S06'),'DIURNO'"), ("ok", None)),
  ("corrección del tareo: una falta no lleva sede", "cecom_app",
   corr('48000001', '2025-03-06', 'FALTA', extra_c=",sede_id,turno", extra_v=",(SELECT id FROM sede WHERE codigo='S06'),'DIURNO'"), ("error", "tareo_correccion_trabajado_completo")),
  ("corrección del tareo: el día de hoy no se corrige", "cecom_app",
   corr('48000001', '2025-03-06', 'FALTA').replace("'2025-03-06'", "(now() AT TIME ZONE 'America/Lima')::date"), ("error", "TAREO_DIA_ABIERTO")),
  ("corrección del tareo: «feriado libre» solo en un feriado", "cecom_app", corr('48000001', '2025-03-06', 'FERIADO_LIBRE'), ("error", "NO_ES_FERIADO")),
  ("corrección del tareo: una corrección no se cambia", "cecom_app",
   "UPDATE tareo_correccion SET estado='FALTA'", ("error", "permission denied")),
  ("corrección del tareo: una corrección no se borra", "cecom_app", "DELETE FROM tareo_correccion", ("error", "permission denied")),
  ("corrección del tareo: ni el dueño de la base la cambia (solo agregar)", "postgres",
   "UPDATE tareo_correccion SET estado='FALTA'", ("error", "SOLO_AGREGAR")),
  ("corrección del tareo: el historial conserva todas (vale la última)", "cecom_app",
   corr('48000001', '2025-03-04', 'ORIGINAL') + "; "
   f"SELECT count(*) || '/' || (array_agg(estado ORDER BY id DESC))[1] FROM tareo_correccion WHERE agente_id={ag('48000001')} AND fecha='2025-03-04'",
   ("valor", "2/ORIGINAL")),
]

# --- Borrado de ubicaciones vencidas (V24, regla 8, hallazgo 49) ---
# Una lectura de hace 100 días enlazada desde las SIETE tablas que pueden apuntar a una lectura.
# Los enlaces se ponen como superusuario con los disparadores en pausa (solo para armar el caso);
# el borrado lo hace la aplicación, con todos los candados encendidos.
LV = "(SELECT id FROM lectura_ubicacion WHERE uuid='99999999-9999-9999-9999-999999999999')"
SOL_CS = "(SELECT min(id) FROM solicitud WHERE tipo='CAMBIO_SEDE' AND llegada_en IS NOT NULL)"
ENV_LL = "(SELECT min(id) FROM envio_reten WHERE estado='LLEGO')"
EXC = "(SELECT min(id) FROM excepcion_relevo)"
PRUEBAS += [
  ("vencidas: (preparación) lectura de hace 100 días", "cecom_app",
   f"INSERT INTO lectura_ubicacion (uuid,agente_id,latitud,longitud,precision_m,hora_celular,hora_recepcion) "
   f"VALUES ('99999999-9999-9999-9999-999999999999',{AG3},-11.94,-77.06,8,now()-interval '100 days',now()-interval '100 days')", ("ok", None)),
  ("vencidas: (preparación) aviso del agente enlazado a esa lectura", "cecom_app",
   f"INSERT INTO novedad (uuid,agente_id,tipo,texto,lectura_id,hora_celular) "
   f"VALUES ('99999999-0000-0000-0000-000000000001',{AG3},'EMERGENCIA','Aviso de prueba',{LV},now())", ("ok", None)),
  ("vencidas: (preparación) relevo, pulso, excepción, estado, cambio de sede y retén enlazados", "postgres",
   f"BEGIN; SET LOCAL session_replication_role = replica; "
   f"UPDATE relevo SET lectura_id={LV} WHERE id={R05}; "
   f"INSERT INTO pulso (uuid,agente_id,sede_id,fecha_operativa,turno,ronda,hora_celular,lectura_id,aceptado) "
   f"VALUES ('99999999-0000-0000-0000-000000000002',{AG3},{S01},'2026-12-10','DIURNO','10:00',now(),{LV},true); "
   f"UPDATE excepcion_relevo SET lectura_id={LV} WHERE id={EXC}; "
   f"INSERT INTO estado_agente_actual (agente_id,ultima_lectura_id) VALUES ({AG3},{LV}) "
   f"  ON CONFLICT (agente_id) DO UPDATE SET ultima_lectura_id=EXCLUDED.ultima_lectura_id; "
   f"UPDATE solicitud SET llegada_lectura_id={LV} WHERE id={SOL_CS}; "
   f"UPDATE envio_reten SET llegada_lectura_id={LV} WHERE id={ENV_LL}; COMMIT;", ("ok", None)),
  ("vencidas: la lectura quedó enlazada desde las 7 tablas", "cecom_app",
   f"SELECT (SELECT count(*) FROM relevo WHERE lectura_id={LV}) + (SELECT count(*) FROM pulso WHERE lectura_id={LV})"
   f" + (SELECT count(*) FROM excepcion_relevo WHERE lectura_id={LV}) + (SELECT count(*) FROM novedad WHERE lectura_id={LV})"
   f" + (SELECT count(*) FROM estado_agente_actual WHERE ultima_lectura_id={LV})"
   f" + (SELECT count(*) FROM solicitud WHERE llegada_lectura_id={LV}) + (SELECT count(*) FROM envio_reten WHERE llegada_lectura_id={LV})",
   ("valor", "7")),
  ("vencidas: la aplicación borra la lectura vencida aunque esté enlazada", "cecom_app",
   "DELETE FROM lectura_ubicacion WHERE id IN (SELECT id FROM lectura_ubicacion WHERE hora_recepcion < now() - interval '90 days 1 hour')",
   ("ok", None)),
  ("vencidas: ya no existe", "cecom_app",
   "SELECT count(*) FROM lectura_ubicacion WHERE uuid='99999999-9999-9999-9999-999999999999'", ("valor", "0")),
  ("vencidas: relevo, envío del retén y cambio de sede conservan estado y distancia", "cecom_app",
   f"SELECT r.estado||'/'||coalesce(r.lectura_id::text,'sin')||'|'||e.estado||'/'||e.llegada_distancia_m||'/'||coalesce(e.llegada_lectura_id::text,'sin')"
   f"||'|'||s.estado||'/'||(s.llegada_en IS NOT NULL)::text||'/'||coalesce(s.llegada_lectura_id::text,'sin')"
   f" FROM relevo r, envio_reten e, solicitud s WHERE r.id={R05} AND e.id={ENV_LL} AND s.id={SOL_CS}",
   ("valor", "CUBIERTO_RETEN/sin|LLEGO/12.5/sin|AUTORIZADA/true/sin")),
  ("vencidas: pulso, aviso, excepción y estado siguen, sin el enlace", "cecom_app",
   "SELECT (SELECT count(*) FROM pulso WHERE uuid='99999999-0000-0000-0000-000000000002' AND aceptado AND lectura_id IS NULL)"
   "||'/'||(SELECT count(*) FROM novedad WHERE uuid='99999999-0000-0000-0000-000000000001' AND texto='Aviso de prueba' AND lectura_id IS NULL)"
   f"||'/'||(SELECT count(*) FROM excepcion_relevo WHERE id={EXC} AND lectura_id IS NULL AND motivo IS NOT NULL)"
   f"||'/'||(SELECT count(*) FROM estado_agente_actual WHERE agente_id={AG3} AND ultima_lectura_id IS NULL)",
   ("valor", "1/1/1/1")),
  ("vencidas: la aplicación no puede bajar el plazo de 90 días", "cecom_app",
   "UPDATE configuracion SET valor='30' WHERE clave='datos.retencion_ubicacion_dias'", ("error", "CONFIG_INVALIDA")),
  ("vencidas: el plazo sí se puede alargar", "cecom_app",
   "UPDATE configuracion SET valor='120' WHERE clave='datos.retencion_ubicacion_dias'; "
   "UPDATE configuracion SET valor='90' WHERE clave='datos.retencion_ubicacion_dias'", ("ok", None)),
  ("vencidas: (preparación) lectura de hace 30 días y plazo forzado a 1 día por un superusuario", "postgres",
   f"INSERT INTO lectura_ubicacion (uuid,agente_id,latitud,longitud,precision_m,hora_celular,hora_recepcion) "
   f"VALUES ('99999999-9999-9999-9999-000000000030',{AG3},-11.94,-77.06,8,now()-interval '30 days',now()-interval '30 days'); "
   f"BEGIN; SET LOCAL session_replication_role = replica; "
   f"UPDATE configuracion SET valor='1' WHERE clave='datos.retencion_ubicacion_dias'; COMMIT;", ("ok", None)),
  ("vencidas: aun con el plazo en 1, la base no deja borrar antes de 90 días", "cecom_app",
   "DELETE FROM lectura_ubicacion WHERE uuid='99999999-9999-9999-9999-000000000030'", ("error", "RETENCION_VIGENTE")),
  ("vencidas: (limpieza) plazo de vuelta a 90", "postgres",
   "BEGIN; SET LOCAL session_replication_role = replica; "
   "UPDATE configuracion SET valor='90' WHERE clave='datos.retencion_ubicacion_dias'; COMMIT;", ("ok", None)),
  ("vencidas: el mínimo de la configuración es 90", "cecom_app",
   "SELECT minimo::int||'/'||valor FROM configuracion WHERE clave='datos.retencion_ubicacion_dias'", ("valor", "90/90")),
]

# --- Ingreso de la app del agente (V25, F2.1) ---
AGA = "(SELECT id FROM agente WHERE dni='48500001')"
AGB = "(SELECT id FROM agente WHERE dni='48500002')"
COD = f"(SELECT max(id) FROM app_activacion WHERE agente_id={AGA})"
H1 = "decode(repeat('11',32),'hex')"
H2 = "decode(repeat('22',32),'hex')"
def codigo_app(agente, autor=U, vence="now() + interval '1 hour'", huella=None):
    return (f"INSERT INTO app_activacion (agente_id,huella_codigo,creado_por,vence_en) "
            f"VALUES ({agente},'{huella or ARGON}',{autor},{vence})")
def celular_app(agente, codigo, huella, modelo='Redmi Note 12'):
    return (f"INSERT INTO app_dispositivo (agente_id,activacion_id,huella,modelo,android,app_version) "
            f"VALUES ({agente},{codigo},{huella},'{modelo}','13','0.1.0')")
PRUEBAS += [
  ("app: (preparación) dos agentes ficticios", "cecom_app",
   "INSERT INTO agente (dni,nombres,apellidos,zona_id) VALUES ('48500001','Eva','App',1), ('48500002','Leo','App',1)", ("ok", None)),
  ("app: el código vale 24 horas y el celular vence a los 60 días sin conexión (D172)", "cecom_app",
   "SELECT string_agg(valor, '/' ORDER BY clave) FROM configuracion "
   "WHERE clave IN ('app.codigo_vigencia_min', 'app.sesion_inactividad_dias')", ("valor", "1440/60")),
  ("app: el texto 0.1 del aviso de ubicación es el vigente", "cecom_app",
   "SELECT count(*) FROM texto_consentimiento WHERE version='0.1' AND vigente_desde <= now()", ("valor", "1")),
  ("app: el código lo genera solo quien gestiona el personal", "cecom_app",
   codigo_app(AGA, autor=usr('sup.norte')), ("error", "PERSONAL_SIN_PERMISO")),
  ("app: del código solo se guarda una huella Argon2id", "cecom_app",
   codigo_app(AGA, huella='K7PM4XQ9'), ("error", "app_activacion_huella_codigo_check")),
  ("app: un código no vale más de 3 días", "cecom_app",
   codigo_app(AGA, vence="now() + interval '4 days'"), ("error", "app_activacion_vigencia")),
  ("app: código generado", "cecom_app", codigo_app(AGA), ("ok", None)),
  ("app: un solo código abierto por agente", "cecom_app", codigo_app(AGA), ("error", "app_activacion_abierta_uq")),
  ("app: la aplicación no borra códigos", "cecom_app", "DELETE FROM app_activacion", ("error", "permission denied")),
  ("app: ni el dueño de la base borra códigos", "cecom_owner", "DELETE FROM app_activacion", ("error", "SOLO_AGREGAR")),
  ("app: la aplicación no cambia la huella de un código", "cecom_app",
   f"UPDATE app_activacion SET huella_codigo='{ARGON}x' WHERE id={COD}", ("error", "permission denied")),
  ("app: ni el dueño cambia a quién pertenece un código", "cecom_owner",
   f"UPDATE app_activacion SET agente_id={AGB} WHERE id={COD}", ("error", "CODIGO_INMUTABLE")),
  ("app: un celular no se registra con un código sin usar", "cecom_app",
   celular_app(AGA, COD, H1), ("error", "ACTIVACION_REQUERIDA")),
  ("app: los intentos fallidos suman de uno en uno", "cecom_app",
   f"UPDATE app_activacion SET intentos = intentos + 2 WHERE id={COD}", ("error", "CODIGO_INVALIDO")),
  ("app: cuatro intentos fallidos no anulan el código", "cecom_app",
   "; ".join([f"UPDATE app_activacion SET intentos = intentos + 1 WHERE id={COD}"] * 4)
   + f"; SELECT intentos || '/' || (anulado_en IS NULL)::text FROM app_activacion WHERE id={COD}", ("valor", "4/true")),
  ("app: el quinto intento lo anula (lo decide la base)", "cecom_app",
   f"UPDATE app_activacion SET intentos = intentos + 1 WHERE id={COD} RETURNING anulado_motivo", ("valor", "INTENTOS")),
  ("app: un código anulado ya no se usa", "cecom_app",
   f"UPDATE app_activacion SET usado_en = now() WHERE id={COD}", ("error", "CODIGO_CERRADO")),
  ("app: (preparación) código nuevo, usado", "cecom_app",
   codigo_app(AGA) + f"; UPDATE app_activacion SET usado_en = now() - interval '5 days' WHERE id={COD}", ("ok", None)),
  ("app: la hora de uso la pone la base", "cecom_app",
   f"SELECT (usado_en > now() - interval '1 minute')::text FROM app_activacion WHERE id={COD}", ("valor", "true")),
  ("app: un celular no se registra con el código de OTRO agente", "cecom_app",
   celular_app(AGB, COD, H1), ("error", "ACTIVACION_REQUERIDA")),
  ("app: la huella del secreto mide 32 bytes", "cecom_app",
   celular_app(AGA, COD, "decode('1111','hex')"), ("error", "app_dispositivo_huella_check")),
  ("app: celular registrado", "cecom_app", celular_app(AGA, COD, H1), ("ok", None)),
  ("app: un código registra un solo celular", "cecom_app", celular_app(AGA, COD, H2, 'Otro'), ("error", "duplicate key")),
  ("app: ni el dueño cambia de quién es un celular", "cecom_owner",
   f"UPDATE app_dispositivo SET agente_id={AGB} WHERE agente_id={AGA}", ("error", "CELULAR_INMUTABLE")),
  ("app: la aplicación no cambia la huella del secreto", "cecom_app",
   f"UPDATE app_dispositivo SET huella={H2} WHERE agente_id={AGA}", ("error", "permission denied")),
  ("app: bloquear exige un usuario con permiso", "cecom_app",
   f"UPDATE app_dispositivo SET revocado_en=now(), revocado_motivo='BLOQUEO', revocado_por={usr('sup.norte')} WHERE agente_id={AGA}",
   ("error", "PERSONAL_SIN_PERMISO")),
  ("app: el último contacto no retrocede", "cecom_app",
   f"UPDATE app_dispositivo SET ultimo_contacto = now() - interval '1 day' WHERE agente_id={AGA}", ("error", "CELULAR_INVALIDO")),
  ("app: la aplicación no borra celulares", "cecom_app", "DELETE FROM app_dispositivo", ("error", "permission denied")),
  ("app: el respaldo lee los celulares", "cecom_backup", "SELECT count(*) FROM app_dispositivo", ("valor", "1")),
  ("app: el respaldo no los cambia", "cecom_backup",
   "UPDATE app_dispositivo SET ultimo_contacto = now()", ("error", "read-only transaction")),
  ("app: (preparación) un código pendiente para otro celular", "cecom_app", codigo_app(AGA), ("ok", None)),
  ("app: dar de baja al agente revoca su celular y anula su código, en la misma operación", "cecom_app",
   f"UPDATE agente SET activo=false, baja_motivo='Prueba de baja con la app activa', baja_por={U} WHERE dni='48500001'; "
   f"SELECT (SELECT revocado_motivo FROM app_dispositivo WHERE agente_id={AGA}) || '/' || "
   f"(SELECT anulado_motivo FROM app_activacion WHERE id={COD})", ("valor", "BAJA/BAJA")),
  ("app: un celular revocado no vuelve a estar registrado", "cecom_owner",
   f"UPDATE app_dispositivo SET revocado_en=NULL, revocado_motivo=NULL WHERE agente_id={AGA}", ("error", "CELULAR_REVOCADO")),
  ("app: no se genera un código para un agente dado de baja", "cecom_app", codigo_app(AGA), ("error", "AGENTE_DE_BAJA")),
  ("app: se anota un intento de activación", "cecom_app",
   "INSERT INTO app_intento (ip, resultado) VALUES ('10.0.0.9', 'FALLO')", ("ok", None)),
  ("app: los intentos no se cambian (ni el dueño)", "cecom_owner",
   "UPDATE app_intento SET resultado='EXITO'", ("error", "SOLO_AGREGAR")),
  # Desde V30 la aplicación borra solo los intentos de más de 90 días (retención, hallazgo 124).
  ("app: la aplicación no borra intentos recientes", "cecom_app", "DELETE FROM app_intento", ("error", "RETENCION_VIGENTE")),
]

# --- Ubicación desde la app y llegada validada por el sistema (V26, F2.2) ---
AGL = "(SELECT id FROM agente WHERE dni='48600001')"
AGM = "(SELECT id FROM agente WHERE dni='48600002')"
PL = (f"(SELECT r.id FROM relevo r JOIN asignacion a ON a.id=r.asignacion_id "
      f"WHERE a.agente_id={AGL} AND r.fecha_operativa='2026-12-22')")
CEL = f"(SELECT id FROM app_dispositivo WHERE agente_id={AGL} AND revocado_en IS NULL)"
def lect_app(uuid, agente=AGL, extra_c="", extra_v="", toma="now() - interval '1 minute'", estado="EN_PUESTO",
             disp=CEL, origen="APP", lat="-12.128500", lon="-76.864200"):
    return (f"INSERT INTO lectura_ubicacion (uuid,agente_id,latitud,longitud,precision_m,hora_celular,hora_toma,"
            f"edad_envio_ms,secuencia,proveedor,dispositivo_id,distancia_m,estado,origen{extra_c}) "
            f"VALUES ('{uuid}',{agente},{lat},{lon},8,{toma},{toma},60000,1,'gps',{disp},3,'{estado}','{origen}'{extra_v})")
def lect(uuid): return f"(SELECT id FROM lectura_ubicacion WHERE uuid='{uuid}')"
def auto(uuid, extra=""):
    return (f"UPDATE relevo SET estado='VALIDADO', validado_por_sistema=true, lectura_id={lect(uuid)}, "
            f"distancia_m=3, validado_en=now(){extra} WHERE id={PL}")
PRUEBAS += [
  ("llegada: (preparación) agente con turno en S30, su puesto y su celular registrado", "cecom_app",
   "INSERT INTO agente (dni,nombres,apellidos,zona_id) VALUES ('48600001','Rita','Llega',2), ('48600002','Otto','Llega',2); " +
   tit('48600001','S30',2,'2026-12-22','DIURNO','2026-12-22 12:00Z','2026-12-23 00:00Z') +
   f"INSERT INTO relevo (asignacion_id,sede_id,fecha_operativa,turno) SELECT id,sede_id,fecha_operativa,turno "
   f"FROM asignacion WHERE agente_id={AGL}; " + codigo_app(AGL) + f"; UPDATE app_activacion SET usado_en=now() WHERE agente_id={AGL}; " +
   celular_app(AGL, f"(SELECT max(id) FROM app_activacion WHERE agente_id={AGL})", "decode(repeat('33',32),'hex')") + "; " +
   codigo_app(AGM) + f"; UPDATE app_activacion SET usado_en=now() WHERE agente_id={AGM}; " +
   celular_app(AGM, f"(SELECT max(id) FROM app_activacion WHERE agente_id={AGM})", "decode(repeat('44',32),'hex')"),
   ("ok", None)),
  ("llegada: la app envía la ubicación cada 120 s por defecto (30 a 240)", "cecom_app",
   "SELECT valor||'/'||minimo||'/'||maximo FROM configuracion WHERE clave='gps.intervalo_envio_seg'", ("valor", "120/30/240")),
  ("llegada: se guardan lecturas de la app con su celular", "cecom_app",
   lect_app('a2600000-0000-0000-0000-000000000001') + "; " +
   lect_app('a2600000-0000-0000-0000-000000000002', extra_c=",simulada", extra_v=",true") + "; " +
   lect_app('a2600000-0000-0000-0000-000000000003', toma="now() - interval '10 minutes'") + "; " +
   lect_app('a2600000-0000-0000-0000-000000000004', agente=AGM,
            disp=f"(SELECT id FROM app_dispositivo WHERE agente_id={AGM})") + "; " +
   lect_app('a2600000-0000-0000-0000-000000000005', estado="EN_TRANSITO") + "; " +
   lect_app('a2600000-0000-0000-0000-000000000006', extra_c=",baja_confianza", extra_v=",true") + "; " +
   lect_app('a2600000-0000-0000-0000-000000000007', extra_c=",tardia", extra_v=",true") + "; " +
   lect_app('a2600000-0000-0000-0000-000000000008', disp="NULL") + "; " +
   lect_app('a2600000-0000-0000-0000-000000000009', disp="NULL", origen="SIMULADOR"),
   ("ok", None)),
  ("llegada: una lectura del simulador no puede decir que vino de un celular", "cecom_app",
   lect_app('a2600000-0000-0000-0000-000000000010', origen="SIMULADOR"), ("error", "lectura_celular_solo_de_la_app")),
  ("llegada: la hora de la toma no puede ser posterior a la recepción", "cecom_app",
   lect_app('a2600000-0000-0000-0000-000000000011', toma="now() + interval '1 minute'"), ("error", "lectura_hora_toma_coherente")),
  ("llegada: el sistema no valida sin lectura", "cecom_app",
   f"UPDATE relevo SET estado='VALIDADO', validado_por_sistema=true, validado_en=now() WHERE id={PL}", ("error", "VALIDACION_SISTEMA")),
  ("llegada: el sistema no valida con una ubicación simulada", "cecom_app",
   auto('a2600000-0000-0000-0000-000000000002'), ("error", "VALIDACION_SISTEMA")),
  ("llegada: el sistema no valida con una lectura de hace 10 minutos (D177: decide el operador)", "cecom_app",
   auto('a2600000-0000-0000-0000-000000000003'), ("error", "VALIDACION_SISTEMA")),
  ("llegada: el sistema no valida con la lectura de OTRO agente", "cecom_app",
   auto('a2600000-0000-0000-0000-000000000004'), ("error", "VALIDACION_SISTEMA")),
  ("llegada: el sistema no valida si la lectura está en tránsito", "cecom_app",
   auto('a2600000-0000-0000-0000-000000000005'), ("error", "VALIDACION_SISTEMA")),
  ("llegada: el sistema no valida con GPS de baja precisión", "cecom_app",
   auto('a2600000-0000-0000-0000-000000000006'), ("error", "VALIDACION_SISTEMA")),
  ("llegada: el sistema no valida con una lectura que llegó tarde", "cecom_app",
   auto('a2600000-0000-0000-0000-000000000007'), ("error", "VALIDACION_SISTEMA")),
  ("llegada: el sistema no valida con una lectura sin celular registrado", "cecom_app",
   auto('a2600000-0000-0000-0000-000000000008'), ("error", "VALIDACION_SISTEMA")),
  ("llegada: el sistema no valida con una lectura del simulador", "cecom_app",
   auto('a2600000-0000-0000-0000-000000000009'), ("error", "VALIDACION_SISTEMA")),
  ("llegada: el sistema no valida si la distancia supera la geocerca", "cecom_app",
   auto('a2600000-0000-0000-0000-000000000001').replace("distancia_m=3", "distancia_m=81"), ("error", "VALIDACION_SISTEMA")),
  ("llegada: el sistema no firma como una persona", "cecom_app",
   auto('a2600000-0000-0000-0000-000000000001', f", validado_por={U}"), ("error", "relevo_validado_completo")),
  ("llegada: el sistema solo valida, no marca coberturas", "cecom_app",
   auto('a2600000-0000-0000-0000-000000000001').replace("'VALIDADO'", "'CUBIERTO_RETEN'"), ("error", "COBERTURA_REQUERIDA")),
  ("llegada: el sistema no se marca al crear un puesto", "cecom_app",
   f"INSERT INTO relevo (asignacion_id,sede_id,fecha_operativa,turno,validado_por_sistema) "
   f"SELECT a.id,a.sede_id,'2026-12-22','DIURNO',true FROM asignacion a WHERE a.agente_id={AGL}", ("error", "VALIDACION_SISTEMA")),
  ("llegada: con una lectura válida de su celular, el sistema valida el puesto", "cecom_app",
   auto('a2600000-0000-0000-0000-000000000001'), ("ok", None)),
  ("llegada: queda sin persona, marcado por el sistema y con la hora del servidor", "cecom_app",
   f"SELECT estado||'/'||(validado_por IS NULL)||'/'||validado_por_sistema||'/'||(validado_en > now() - interval '1 minute') "
   f"FROM relevo WHERE id={PL}", ("valor", "VALIDADO/true/true/true")),
  ("llegada: lo validado por el sistema no se cambia (ni el dueño)", "cecom_owner",
   f"UPDATE relevo SET lectura_id={lect('a2600000-0000-0000-0000-000000000005')} WHERE id={PL}", ("error", "VALIDACION_SISTEMA")),
  ("llegada: nadie lo convierte en validado por una persona", "cecom_owner",
   f"UPDATE relevo SET validado_por_sistema=false, validado_por={U} WHERE id={PL}", ("error", "VALIDACION_SISTEMA")),
]

# --- Llegada del retén y del cambio de sede por el sistema, estado del celular y equipos (V27) ---
def ag27(dni): return f"(SELECT id FROM agente WHERE dni='{dni}')"
def puesto27(dni): return (f"(SELECT r.id FROM relevo r JOIN asignacion a ON a.id=r.asignacion_id "
                           f"WHERE a.agente_id={ag27(dni)} AND r.fecha_operativa='2026-12-23')")
def cel27(dni): return f"(SELECT id FROM app_dispositivo WHERE agente_id={ag27(dni)} AND revocado_en IS NULL)"
def tit27(dni, c): return tit(dni, c, 2, '2026-12-23', 'DIURNO', '2026-12-23 12:00Z', '2026-12-24 00:00Z')
def app27(dni, huella):
    return (codigo_app(ag27(dni)) + f"; UPDATE app_activacion SET usado_en=now() WHERE agente_id={ag27(dni)}; "
            + celular_app(ag27(dni), f"(SELECT max(id) FROM app_activacion WHERE agente_id={ag27(dni)})", huella) + "; ")
def lect27(uuid, dni, c, extra_c="", extra_v="", estado="EN_PUESTO"):
    return (f"INSERT INTO lectura_ubicacion (uuid,agente_id,latitud,longitud,precision_m,hora_celular,hora_toma,"
            f"edad_envio_ms,secuencia,proveedor,dispositivo_id,distancia_m,estado,origen{extra_c}) "
            f"SELECT '{uuid}',{ag27(dni)},latitud,longitud,8,now() - interval '1 minute',now() - interval '1 minute',"
            f"60000,1,'gps',{cel27(dni)},3,'{estado}','APP'{extra_v} FROM sede WHERE codigo='{c}'")
ENV27 = f"(SELECT id FROM envio_reten WHERE relevo_id={puesto27('48700001')})"
RET27 = f"(SELECT id FROM asignacion WHERE agente_id={ag27('48700002')} AND tipo='RETEN')"
SOL27 = f"(SELECT id FROM solicitud WHERE relevo_id={puesto27('48700007')} AND tipo='CAMBIO_SEDE')"
def llega_reten(uuid, extra=""):
    return (f"UPDATE envio_reten SET estado='LLEGO', llegada_distancia_m=3, llegada_lectura_id={lect(uuid)}, "
            f"cerrado_por_sistema=true{extra} WHERE id={ENV27}")
def cont_sistema(tipo="DESPACHO_RETEN", autor="NULL", sistema="true"):
    return (f"INSERT INTO contingencia (tipo,relevo_id,sede_id,fecha_operativa,turno,agente_que_cubre_id,asignacion_reten_id,"
            f"creado_por,creado_por_sistema) SELECT '{tipo}', r.id, r.sede_id, r.fecha_operativa, r.turno, {ag27('48700002')}, "
            f"{RET27}, {autor}, {sistema} FROM relevo r WHERE r.id={puesto27('48700001')}")
def equipos(uuid, dni, relevo, recibidos, arma="false", arma_rec="'{}'", extra_c="", extra_v="", disp=None):
    return (f"INSERT INTO relevo_equipos (uuid,relevo_id,agente_id,sede_id,dispositivo_id,recibidos,arma,arma_recibidos,"
            f"hora_celular{extra_c}) SELECT '{uuid}', r.id, {ag27(dni) if dni[0]=='4' else dni}, r.sede_id, "
            f"{disp or cel27(dni)}, {recibidos}, {arma}, {arma_rec}, now(){extra_v} FROM relevo r WHERE r.id={relevo}")
PRUEBAS += [
  ("coberturas (V27): (preparación) titular y retén en S31, cambio de sede de S10 a S11, celulares", "cecom_app",
   "INSERT INTO agente (dni,nombres,apellidos,zona_id) VALUES ('48700001','Tito','Titular',2), ('48700002','Rene','Reten',2),"
   " ('48700005','Olga','Origen',2), ('48700006','Omar','Origen',2), ('48700007','Dora','Destino',2); "
   + tit27('48700001','S31') + tit27('48700005','S10') + tit27('48700006','S10') + tit27('48700007','S11') +
   "INSERT INTO relevo (asignacion_id,sede_id,fecha_operativa,turno) SELECT id,sede_id,fecha_operativa,turno "
   "FROM asignacion WHERE fecha_operativa='2026-12-23' AND tipo='TITULAR'; "
   f"UPDATE relevo SET estado='VALIDADO', validado_por={U}, validado_en=now() WHERE id IN ({puesto27('48700005')},{puesto27('48700006')}); "
   "INSERT INTO asignacion (agente_id,tipo,zona_id,fecha_operativa,turno,inicio,fin) "
   f"VALUES ({ag27('48700002')},'RETEN',2,'2026-12-23','DIURNO','2026-12-23 12:00Z','2026-12-24 00:00Z'); "
   f"UPDATE asignacion SET estado='DESPACHADO', sede_despacho_id={sede('S31')} WHERE id={RET27}; "
   f"INSERT INTO envio_reten (relevo_id,asignacion_reten_id,agente_id,sede_id,enviado_por) "
   f"SELECT r.id, {RET27}, {ag27('48700002')}, r.sede_id, {U} FROM relevo r WHERE r.id={puesto27('48700001')}; "
   + app27('48700002', "decode(repeat('55',32),'hex')") + app27('48700005', "decode(repeat('66',32),'hex')"),
   ("ok", None)),
  ("coberturas (V27): (preparación) lecturas de la app del retén en S31", "cecom_app",
   lect27('b2700000-0000-0000-0000-000000000001', '48700002', 'S31') + "; " +
   lect27('b2700000-0000-0000-0000-000000000002', '48700002', 'S31', ",simulada", ",true"), ("ok", None)),
  ("retén por sistema: con una ubicación simulada no llega", "cecom_app",
   llega_reten('b2700000-0000-0000-0000-000000000002'), ("error", "VALIDACION_SISTEMA")),
  ("retén por sistema: el sistema no firma como una persona", "cecom_app",
   llega_reten('b2700000-0000-0000-0000-000000000001', f", cerrado_por={U}"), ("error", "solo registra la llegada")),
  ("retén por sistema: el sistema no cancela envíos", "cecom_app",
   f"UPDATE envio_reten SET estado='CANCELADO', motivo_cierre='Cancelado por el sistema', cerrado_por_sistema=true WHERE id={ENV27}",
   ("error", "solo registra la llegada")),
  ("retén por sistema: la contingencia no se registra antes de la llegada", "cecom_app",
   cont_sistema(), ("error", "RETEN_SIN_LLEGADA")),
  ("retén por sistema: con una lectura válida de su app, el sistema registra la llegada", "cecom_app",
   llega_reten('b2700000-0000-0000-0000-000000000001'), ("ok", None)),
  ("retén por sistema: la contingencia lleva autor o sistema, no ambos", "cecom_app",
   cont_sistema(autor=U), ("error", "contingencia_autor")),
  ("retén por sistema: el sistema no registra dobles turnos", "cecom_app",
   cont_sistema(tipo="DOBLE_TURNO"), ("error", "DOBLE_TURNO_SIN_AUTORIZACION")),
  ("retén por sistema: el sistema registra la contingencia del retén que llegó", "cecom_app",
   cont_sistema(), ("ok", None)),
  ("retén por sistema: no cubre el puesto con otra lectura que la de su llegada", "cecom_app",
   f"UPDATE relevo SET estado='CUBIERTO_RETEN', validado_por_sistema=true, lectura_id={lect('b2700000-0000-0000-0000-000000000002')}, "
   f"distancia_m=3 WHERE id={puesto27('48700001')}", ("error", "VALIDACION_SISTEMA")),
  ("retén por sistema: el puesto queda cubierto por el retén, sin persona", "cecom_app",
   f"UPDATE relevo SET estado='CUBIERTO_RETEN', validado_por_sistema=true, lectura_id={lect('b2700000-0000-0000-0000-000000000001')}, "
   f"distancia_m=3 WHERE id={puesto27('48700001')}; "
   f"SELECT r.estado||'/'||(r.validado_por IS NULL)||'/'||e.cerrado_por_sistema||'/'||(e.cerrado_por IS NULL) "
   f"FROM relevo r JOIN envio_reten e ON e.relevo_id=r.id WHERE r.id={puesto27('48700001')}",
   ("valor", "CUBIERTO_RETEN/true/true/true")),
  ("cambio de sede por sistema: (preparación) pedido, autorizado y lecturas de su app en S11", "cecom_app",
   sol('CAMBIO_SEDE', puesto27('48700007'), '48700005', ",sede_origen_id,relevo_origen_id,motivo",
       f",{sede('S10')},{puesto27('48700005')},'Apoyo por puesto vacío en la sede de destino'") + "; " +
   f"UPDATE solicitud SET estado='AUTORIZADA', resuelto_por={usr('sup.sur')} WHERE id={SOL27}; " +
   lect27('b2700000-0000-0000-0000-000000000003', '48700005', 'S11') + "; " +
   lect27('b2700000-0000-0000-0000-000000000004', '48700005', 'S11', estado="EN_TRANSITO"), ("ok", None)),
  ("cambio de sede por sistema: sin la llegada registrada no cubre el puesto", "cecom_app",
   f"UPDATE relevo SET estado='CUBIERTO_CAMBIO_SEDE', validado_por_sistema=true, lectura_id={lect('b2700000-0000-0000-0000-000000000003')}, "
   f"distancia_m=4 WHERE id={puesto27('48700007')}", ("error", "COBERTURA_REQUERIDA")),
  ("cambio de sede por sistema: con una lectura en tránsito no cubre el puesto", "cecom_app",
   f"UPDATE solicitud SET llegada_en=now(), llegada_distancia_m=4, llegada_lectura_id={lect('b2700000-0000-0000-0000-000000000004')} WHERE id={SOL27}; "
   f"UPDATE relevo SET estado='CUBIERTO_CAMBIO_SEDE', validado_por_sistema=true, lectura_id={lect('b2700000-0000-0000-0000-000000000004')}, "
   f"distancia_m=4 WHERE id={puesto27('48700007')}", ("error", "VALIDACION_SISTEMA")),
  ("cambio de sede por sistema: con su lectura válida, el puesto queda cubierto sin persona", "cecom_app",
   f"UPDATE solicitud SET llegada_en=now(), llegada_distancia_m=4, llegada_lectura_id={lect('b2700000-0000-0000-0000-000000000003')} WHERE id={SOL27}; "
   f"UPDATE relevo SET estado='CUBIERTO_CAMBIO_SEDE', validado_por_sistema=true, lectura_id={lect('b2700000-0000-0000-0000-000000000003')}, "
   f"distancia_m=4 WHERE id={puesto27('48700007')}; "
   f"SELECT estado||'/'||(validado_por IS NULL)||'/'||validado_por_sistema FROM relevo WHERE id={puesto27('48700007')}",
   ("valor", "CUBIERTO_CAMBIO_SEDE/true/true")),
  ("sistema: no marca otras coberturas ni excepciones", "cecom_app",
   f"UPDATE relevo SET estado='VALIDADO_CON_EXCEPCION', validado_por_sistema=true, distancia_m=3 WHERE id={puesto27('48700006')}",
   ("error", "EXCEPCION_REQUERIDA")),
  ("celular: la app anota su estado (GPS, permiso, ahorro de batería)", "cecom_app",
   f"UPDATE app_dispositivo SET gps_activo=true, permiso_ubicacion='PRECISA', ahorro_bateria=false, estado_en=now() WHERE id={cel27('48700002')}",
   ("ok", None)),
  ("celular: un permiso desconocido se rechaza", "cecom_app",
   f"UPDATE app_dispositivo SET permiso_ubicacion='TOTAL' WHERE id={cel27('48700002')}", ("error", "permiso_ubicacion")),
  ("equipos: los registra solo quien llegó al puesto", "cecom_app",
   equipos('c2700000-0000-0000-0000-000000000001', '48700005', puesto27('48700001'), "ARRAY['RADIO']"), ("error", "EQUIPOS_SIN_LLEGADA")),
  ("equipos: un equipo desconocido se rechaza", "cecom_app",
   equipos('c2700000-0000-0000-0000-000000000002', '48700002', puesto27('48700001'), "ARRAY['RADIO','TELEVISOR']"),
   ("error", "relevo_equipos_recibidos_check")),
  ("equipos: sin arma no hay accesorios del arma", "cecom_app",
   equipos('c2700000-0000-0000-0000-000000000003', '48700002', puesto27('48700001'), "ARRAY['RADIO']", "false", "ARRAY['FUNDA']"),
   ("error", "relevo_equipos_arma")),
  ("equipos: desde el celular de otro agente se rechaza", "cecom_app",
   equipos('c2700000-0000-0000-0000-000000000004', '48700002', puesto27('48700001'), "ARRAY['RADIO']", disp=cel27('48700005')),
   ("error", "EQUIPOS_INVALIDO")),
  ("equipos: el retén que llegó los registra; lo no marcado es faltante (lo calcula la base)", "cecom_app",
   equipos('c2700000-0000-0000-0000-000000000005', '48700002', puesto27('48700001'), "ARRAY['CELULAR','RADIO','CUADERNO']",
           "true", "ARRAY['MUNICION']", ",faltantes", ",'{}'") + "; "
   "SELECT array_to_string(faltantes, ',') FROM relevo_equipos WHERE uuid='c2700000-0000-0000-0000-000000000005'",
   ("valor", "LINTERNA,GARRET,CORREA,FUNDA")),
  ("equipos: el agente del cambio de sede que llegó también los registra (todo recibido, sin arma)", "cecom_app",
   equipos('c2700000-0000-0000-0000-000000000006', '48700005', puesto27('48700007'),
           "ARRAY['CELULAR','LINTERNA','RADIO','CUADERNO','GARRET']", extra_c=",comentario", extra_v=",'Todo conforme'") + "; "
   "SELECT cardinality(faltantes) FROM relevo_equipos WHERE uuid='c2700000-0000-0000-0000-000000000006'",
   ("valor", "0")),
  ("equipos: el registro no se cambia (ni el dueño)", "cecom_owner",
   "UPDATE relevo_equipos SET faltantes='{}' WHERE uuid='c2700000-0000-0000-0000-000000000005'", ("error", "SOLO_AGREGAR")),
  ("equipos: la aplicación no borra registros", "cecom_app",
   "DELETE FROM relevo_equipos", ("error", "permission denied")),
  ("equipos: el respaldo los puede leer", "cecom_backup", "SELECT count(*) FROM relevo_equipos", ("valor", "2")),
]

# --- Reportes desde la app (V28, F2.3) ---
def pulso28(uuid, ronda, aceptado, motivo, edad):
    return ("INSERT INTO pulso (uuid,agente_id,sede_id,fecha_operativa,turno,ronda,hora_celular,aceptado,"
            f"motivo_rechazo,edad_envio_ms,origen) VALUES ('{uuid}',{AG1},{S01},'2026-12-03','NOCTURNO','{ronda}',"
            f"now(),{aceptado},{motivo},{edad},'APP')")

PRUEBAS += [
  ("reportes (V28): uno hecho a tiempo sin señal que llegó tarde se guarda para el operador", "cecom_app",
   pulso28('28000000-0000-0000-0000-000000000001', '05:00', 'false', "'LLEGO_TARDE'", '720000') + "; "
   "SELECT motivo_rechazo||' '||edad_envio_ms FROM pulso WHERE uuid='28000000-0000-0000-0000-000000000001'",
   ("valor", "LLEGO_TARDE 720000")),
  ("reportes (V28): «llegó tarde» nunca cuenta como aceptado", "cecom_app",
   pulso28('28000000-0000-0000-0000-000000000002', '05:00', 'true', "'LLEGO_TARDE'", '1000'),
   ("error", "pulso_motivo_coherente")),
  ("reportes (V28): un motivo desconocido se rechaza", "cecom_app",
   pulso28('28000000-0000-0000-0000-000000000003', '05:00', 'false', "'TARDISIMO'", '1000'),
   ("error", "pulso_motivo_rechazo_check")),
  ("reportes (V28): la demora no puede ser negativa", "cecom_app",
   pulso28('28000000-0000-0000-0000-000000000004', '05:00', 'false', "'LLEGO_TARDE'", '-1'),
   ("error", "pulso_edad_envio_ms_check")),
  ("reportes (V28): ni de más de un día", "cecom_app",
   pulso28('28000000-0000-0000-0000-000000000005', '05:00', 'false', "'LLEGO_TARDE'", '86400001'),
   ("error", "pulso_edad_envio_ms_check")),
  ("reportes (V28): sin demora conocida (celular reiniciado) también se guarda", "cecom_app",
   pulso28('28000000-0000-0000-0000-000000000006', '05:00', 'false', "'FUERA_DE_VENTANA'", 'NULL'), ("ok", None)),
]

# --- Ocurrencias y emergencia desde la app (V29, F2.4) ---
def subida29(uuid, orden, imagen="'\\xffd8ffd9'::bytea", bytes_="4"):
    return ("INSERT INTO ocurrencia_foto_subida (agente_id,uuid,orden,imagen,bytes,ancho,alto) "
            f"VALUES ({AG1},'{uuid}',{orden},{imagen},{bytes_},10,10)")

EMERG29 = ("INSERT INTO novedad (uuid,agente_id,sede_id,tipo,texto,hora_celular) "
           f"VALUES ('29000000-0000-0000-0000-0000000000e1',{AG1},{S01},'EMERGENCIA','Prueba V29',now())")
NOV29 = "(SELECT id FROM novedad WHERE uuid='29000000-0000-0000-0000-0000000000e1')"
def ubic29(lat="-12.05", recepcion="now()"):
    return ("INSERT INTO emergencia_ubicacion (novedad_id,latitud,longitud,precision_m,hora_toma,"
            f"hora_recepcion,proveedor,en_turno) VALUES ({NOV29},{lat},-77.03,9.5,now(),{recepcion},'fused',false)")

PRUEBAS += [
  ("ocurrencias (V29): una foto subida espera con su agente y su orden", "cecom_app",
   subida29('29000000-0000-0000-0000-000000000001', 1) + "; "
   "SELECT count(*) FROM ocurrencia_foto_subida WHERE uuid='29000000-0000-0000-0000-000000000001'", ("valor", "1")),
  ("ocurrencias (V29): una ocurrencia no lleva dos fotos con el mismo orden", "cecom_app",
   subida29('29000000-0000-0000-0000-000000000001', 1), ("error", "ocurrencia_foto_subida_unica")),
  ("ocurrencias (V29): el tamaño anotado debe ser el de la imagen", "cecom_app",
   subida29('29000000-0000-0000-0000-000000000002', 1, bytes_="5"), ("error", "ocurrencia_foto_subida_tamano")),
  ("ocurrencias (V29): como máximo la foto 5", "cecom_app",
   subida29('29000000-0000-0000-0000-000000000002', 6), ("error", "ocurrencia_foto_subida_orden_check")),
  ("ocurrencias (V29): la app borra las fotos que juntó o que vencieron", "cecom_app",
   "DELETE FROM ocurrencia_foto_subida WHERE uuid='29000000-0000-0000-0000-000000000001'", ("ok", None)),
  ("emergencia (V29): la ubicación de una emergencia se guarda aparte", "cecom_app",
   EMERG29 + "; " + ubic29() + "; SELECT count(*) FROM emergencia_ubicacion WHERE novedad_id=" + NOV29, ("valor", "1")),
  ("emergencia (V29): la app no cambia la ubicación de una emergencia", "cecom_app",
   "UPDATE emergencia_ubicacion SET latitud = -12.1", ("error", "permission denied")),
  ("emergencia (V29): nadie la cambia, ni el dueño de la base (regla 2)", "cecom_owner",
   "UPDATE emergencia_ubicacion SET latitud = -12.1", ("error", "SOLO_AGREGAR")),
  ("emergencia (V29): no se borra antes de su plazo de retención", "cecom_app",
   "DELETE FROM emergencia_ubicacion", ("error", "RETENCION_VIGENTE")),
  ("emergencia (V29): una de más de 90 días sí se borra", "cecom_app",
   ubic29(recepcion="now() - interval '100 days'") + "; DELETE FROM emergencia_ubicacion "
   "WHERE hora_recepcion < now() - interval '95 days'; SELECT count(*) FROM emergencia_ubicacion", ("valor", "1")),
  ("emergencia (V29): una latitud imposible se rechaza", "cecom_app",
   ubic29(lat="-95"), ("error", "emergencia_ubicacion_latitud_check")),
  ("emergencia (V29): el respaldo lee las ubicaciones de emergencia y las fotos subidas", "cecom_backup",
   "SELECT count(*) FROM emergencia_ubicacion, ocurrencia_foto_subida", ("ok", None)),
  ("configuración (V29): el teléfono de la central empieza vacío", "cecom_app",
   "SELECT tipo||'|'||valor||'|' FROM configuracion WHERE clave='app.telefono_central'", ("valor", "TEXTO||")),
  # --- Revisión de seguridad de la F2 (V30): retención de los intentos de activación ---
  ("activación (V30): la app no cambia un intento", "cecom_app",
   "INSERT INTO app_intento (ip, resultado) VALUES ('10.30.0.1','FALLO'); UPDATE app_intento SET resultado='EXITO'",
   ("error", "permission denied")),
  ("activación (V30): nadie cambia un intento, ni el dueño de la base", "cecom_owner",
   "INSERT INTO app_intento (ip, resultado) VALUES ('10.30.0.2','FALLO'); UPDATE app_intento SET resultado='EXITO'",
   ("error", "SOLO_AGREGAR")),
  ("activación (V30): un intento reciente no se borra (sirve para el tope por conexión)", "cecom_app",
   "INSERT INTO app_intento (ip, resultado) VALUES ('10.30.0.3','FALLO'); DELETE FROM app_intento",
   ("error", "RETENCION_VIGENTE")),
  ("activación (V30): uno de más de 90 días sí se borra (guarda una IP)", "cecom_app",
   "INSERT INTO app_intento (ip, resultado, hora) VALUES ('10.30.0.4','FALLO', now() - interval '100 days'); "
   "DELETE FROM app_intento WHERE hora < now() - interval '95 days'; "
   "SELECT count(*) FROM app_intento WHERE hora < now() - interval '95 days'", ("valor", "0")),
]

# --- Revisión integral del 17/12 (V39) ---
# Hallazgo 152: la lectura de una llegada validada por el sistema también se borra a los 90 días.
# Se usa el puesto PL validado por el sistema en la sección de V26.
LPL = lect('a2600000-0000-0000-0000-000000000001')
PRUEBAS += [
  ("revisión 17/12: mientras la lectura exista, la aplicación no quita la prueba de una llegada del sistema", "cecom_app",
   f"UPDATE relevo SET lectura_id=NULL WHERE id={PL}", ("error", "VALIDACION_SISTEMA")),
  ("revisión 17/12: ni el dueño de la base la quita mientras la lectura exista", "cecom_owner",
   f"UPDATE relevo SET lectura_id=NULL WHERE id={PL}", ("error", "VALIDACION_SISTEMA")),
  ("revisión 17/12: (preparación) la lectura de esa llegada cumple 100 días", "postgres",
   "BEGIN; SET LOCAL session_replication_role = replica; "
   "UPDATE lectura_ubicacion SET hora_celular=now()-interval '100 days 1 minute', "
   "hora_toma=now()-interval '100 days 1 minute', hora_recepcion=now()-interval '100 days' "
   "WHERE uuid='a2600000-0000-0000-0000-000000000001'; COMMIT;", ("ok", None)),
  ("revisión 17/12: el borrado de 90 días ya no se traba con una llegada validada por el sistema", "cecom_app",
   "DELETE FROM lectura_ubicacion WHERE id IN (SELECT id FROM lectura_ubicacion "
   "WHERE hora_recepcion < now() - interval '90 days 1 hour' ORDER BY id LIMIT 5000)", ("ok", None)),
  ("revisión 17/12: la lectura vencida ya no existe", "cecom_app",
   "SELECT count(*) FROM lectura_ubicacion WHERE uuid='a2600000-0000-0000-0000-000000000001'", ("valor", "0")),
  ("revisión 17/12: el puesto sigue validado por el sistema, con su hora y su distancia, sin el enlace", "cecom_app",
   f"SELECT estado||'/'||validado_por_sistema||'/'||(distancia_m=3)||'/'||(validado_en IS NOT NULL)||'/'||coalesce(lectura_id::text,'sin') "
   f"FROM relevo WHERE id={PL}", ("valor", "VALIDADO/true/true/true/sin")),
  ("revisión 17/12: sin el enlace, nadie le pone otra lectura", "cecom_app",
   f"UPDATE relevo SET lectura_id={lect('a2600000-0000-0000-0000-000000000005')} WHERE id={PL}", ("error", "VALIDACION_SISTEMA")),
  # Hallazgo 158: el texto del aviso que aceptaron los agentes no lo cambia la aplicación.
  ("revisión 17/12: la aplicación no cambia el texto del aviso", "cecom_app",
   "UPDATE texto_consentimiento SET texto='Otro texto' WHERE version='0.1'", ("error", "permission denied")),
  ("revisión 17/12: la aplicación no agrega versiones del aviso", "cecom_app",
   "INSERT INTO texto_consentimiento (version, texto) VALUES ('9.9','Texto de prueba')",
   ("error", "permission denied")),
  ("revisión 17/12: la aplicación sigue leyendo el aviso vigente", "cecom_app",
   "SELECT count(*) FROM texto_consentimiento WHERE version='0.1'", ("valor", "1")),
]

# --- La llegada desde una hora antes (V40, D265) ---
# El turno diurno del 04/08/2031 en S17 lo dejan dos (01 y 02) y un tercero (05) sigue en el
# nocturno. Al nocturno llega 03 a las 18:05 y 05 a las 18:52; 04 todavía no llega. 06 llega a
# las 18:10, pero a otra sede (S10), adonde también va 01.
def asig40(dni, turno='NOCTURNO'):
    return f"(SELECT id FROM asignacion WHERE agente_id={ag(dni)} AND fecha_operativa='2031-08-04' AND turno='{turno}')"
def puesto40(dni, turno='NOCTURNO'):
    return f"(SELECT id FROM relevo WHERE asignacion_id={asig40(dni, turno)})"
def llego40(dni, turno, hora):
    return f"UPDATE relevo SET estado='VALIDADO', validado_por={U}, validado_en='{hora}' WHERE id={puesto40(dni, turno)}; "
def salida40(sale, entra, quien, llego='e.validado_en', salio='2031-08-04 23:55Z'):
    return (f"INSERT INTO salida_por_relevo (saliente_id,entrante_id,agente_id,sede_id,fecha_operativa,turno,relevo_llego_en,salida_en) "
            f"SELECT s.id, e.id, {ag(quien)}, s.sede_id, s.fecha_operativa, s.turno, {llego}, '{salio}' "
            f"FROM relevo s, relevo e WHERE s.id={sale} AND e.id={entra}")
NOCHE40 = ('2031-08-04', 'NOCTURNO', '2031-08-05 00:00Z', '2031-08-05 12:00Z')
DIA40 = ('2031-08-04', 'DIURNO', '2031-08-04 12:00Z', '2031-08-05 00:00Z')
PRUEBAS += [
  ("relevo temprano: (preparación) quién sale y quién llega", "cecom_app",
   "INSERT INTO agente (dni,nombres,apellidos,zona_id) VALUES ('49000001','Uno','Sale',2),('49000002','Dos','Sale',2),"
   "('49000003','Uno','Entra',2),('49000004','Falta','Entra',2),('49000005','Sigue','Doble',2),('49000006','Otra','Sede',2); " +
   tit('49000001', 'S17', 2, *DIA40) + tit('49000002', 'S17', 2, *DIA40) + tit('49000005', 'S17', 2, *DIA40) +
   tit('49000003', 'S17', 2, *NOCHE40) + tit('49000004', 'S17', 2, *NOCHE40) + tit('49000005', 'S17', 2, *NOCHE40) +
   tit('49000006', 'S10', 2, *NOCHE40) + tit('49000001', 'S10', 2, *NOCHE40) +
   "INSERT INTO relevo (asignacion_id,sede_id,fecha_operativa,turno) "
   "SELECT id,sede_id,fecha_operativa,turno FROM asignacion WHERE fecha_operativa='2031-08-04'; " +
   llego40('49000001', 'DIURNO', '2031-08-04 12:00Z') + llego40('49000002', 'DIURNO', '2031-08-04 12:01Z') +
   llego40('49000005', 'DIURNO', '2031-08-04 12:02Z') + llego40('49000003', 'NOCTURNO', '2031-08-04 23:05Z') +
   llego40('49000005', 'NOCTURNO', '2031-08-04 23:52Z') + llego40('49000006', 'NOCTURNO', '2031-08-04 23:10Z'),
   ("ok", None)),
  ("relevo temprano: un puesto lo ocupa su titular", "cecom_app",
   f"SELECT (ocupante_del_puesto({puesto40('49000001', 'DIURNO')}) = {ag('49000001')})::text", ("valor", "true")),
  ("relevo temprano: el cubierto, quien lo cubrió (retén, doble turno o cambio de sede)", "cecom_app",
   f"SELECT (ocupante_del_puesto({R05}) = {AG3})||'/'||(ocupante_del_puesto({P05}) = {ag('40000013')})||'/'||"
   f"(ocupante_del_puesto({P13}) = {ag('40000012')})", ("valor", "true/true/true")),
  ("relevo temprano: el de quien se fue a cubrir otra sede no lo ocupa nadie", "cecom_app",
   f"SELECT coalesce(ocupante_del_puesto({puesto('S07', '40000012')})::text, 'nadie')", ("valor", "nadie")),
  ("relevo temprano: cuándo llegó cada uno a su turno (también el retén y el del cambio de sede)", "cecom_app",
   f"SELECT (llegada_a_su_turno({asig40('49000003')}) = '2031-08-04 23:05Z')||'/'||"
   f"coalesce(llegada_a_su_turno({asig40('49000004')})::text, 'no llega')||'/'||"
   f"(llegada_a_su_turno({RET}) = (SELECT llegada_en FROM envio_reten WHERE relevo_id={R05} AND estado='LLEGO'))||'/'||"
   f"(llegada_a_su_turno((SELECT asignacion_id FROM relevo WHERE id={puesto('S07', '40000012')})) IS NOT NULL)",
   ("valor", "true/no llega/true/true")),
  ("relevo temprano: las ubicaciones cuentan desde una hora antes del turno", "cecom_app",
   f"SELECT (ubicaciones_desde({asig40('49000004')}) = '2031-08-04 23:00Z')::text", ("valor", "true")),
  ("relevo temprano: a quien viene del turno anterior, desde 10 minutos antes o desde que llegó (hallazgo 105)", "cecom_app",
   f"SELECT (ubicaciones_desde({asig40('49000001')}) = '2031-08-04 23:50Z')||'/'||"
   f"(ubicaciones_desde({asig40('49000005')}) = '2031-08-04 23:47Z')", ("valor", "true/true")),
  ("relevo temprano: quien todavía no llega no libera a nadie", "cecom_app",
   salida40(puesto40('49000001', 'DIURNO'), puesto40('49000004'), '49000001', "'2031-08-04 23:05Z'"), ("error", "SALIDA_INCOHERENTE")),
  ("relevo temprano: una llegada a otra sede no libera", "cecom_app",
   salida40(puesto40('49000001', 'DIURNO'), puesto40('49000006'), '49000001'), ("error", "SALIDA_INCOHERENTE")),
  ("relevo temprano: solo vale el turno que sigue", "cecom_app",
   salida40(puesto40('49000003'), puesto40('49000001', 'DIURNO'), '49000003'), ("error", "SALIDA_INCOHERENTE")),
  ("relevo temprano: nadie se releva a sí mismo", "cecom_app",
   salida40(puesto40('49000005', 'DIURNO'), puesto40('49000005'), '49000005'), ("error", "SALIDA_INCOHERENTE")),
  ("relevo temprano: solo sale quien ocupaba ese puesto", "cecom_app",
   salida40(puesto40('49000001', 'DIURNO'), puesto40('49000003'), '49000002'), ("error", "SALIDA_INCOHERENTE")),
  ("relevo temprano: la hora de la llegada es la registrada", "cecom_app",
   salida40(puesto40('49000001', 'DIURNO'), puesto40('49000003'), '49000001', "'2031-08-04 23:00Z'"), ("error", "SALIDA_INCOHERENTE")),
  ("relevo temprano: nadie queda libre antes de que llegue su relevo", "cecom_app",
   salida40(puesto40('49000001', 'DIURNO'), puesto40('49000003'), '49000001', salio='2031-08-04 23:04Z'),
   ("error", "salida_por_relevo_despues_de_llegar")),
  ("relevo temprano: el primero que sale queda libre", "cecom_app",
   salida40(puesto40('49000001', 'DIURNO'), puesto40('49000003'), '49000001', salio='2031-08-04 23:20Z'), ("ok", None)),
  ("relevo temprano: esa llegada no libera a un segundo", "cecom_app",
   salida40(puesto40('49000002', 'DIURNO'), puesto40('49000003'), '49000002'), ("error", "duplicate key")),
  ("relevo temprano: quien ya salió no gasta otra llegada", "cecom_app",
   salida40(puesto40('49000001', 'DIURNO'), puesto40('49000005'), '49000001'), ("error", "duplicate key")),
  ("relevo temprano: la segunda llegada sí libera al segundo", "cecom_app",
   salida40(puesto40('49000002', 'DIURNO'), puesto40('49000005'), '49000002'), ("ok", None)),
  ("relevo temprano: la app no cambia quién salió", "cecom_app",
   "UPDATE salida_por_relevo SET salida_en = now()", ("error", "permission denied")),
  ("relevo temprano: la app no borra una salida", "cecom_app", "DELETE FROM salida_por_relevo", ("error", "permission denied")),
  ("relevo temprano: ni el dueño de la base la cambia", "cecom_owner",
   "UPDATE salida_por_relevo SET hora = now()", ("error", "SOLO_AGREGAR")),
  ("relevo temprano: ni el dueño de la base la borra", "cecom_owner", "DELETE FROM salida_por_relevo", ("error", "SOLO_AGREGAR")),
  ("relevo temprano: el respaldo la lee", "cecom_backup", "SELECT count(*) FROM salida_por_relevo", ("valor", "2")),
  ("relevo temprano: las funciones nuevas son solo de la aplicación", "cecom_app",
   "SELECT string_agg(has_function_privilege('cecom_backup', f, 'EXECUTE')::text, '/') FROM unnest(ARRAY["
   "'ocupante_del_puesto(bigint)','llegada_a_su_turno(bigint)','ubicaciones_desde(bigint)']) f", ("valor", "false/false/false")),

  # --- V41 · lecturas «fuera» seguidas también en el tiempo (hallazgo 221) ---
  ("fuera seguidas: la ventana es de 15 minutos por defecto (5 a 120)", "cecom_app",
   "SELECT valor||'/'||minimo||'/'||maximo||'/'||tipo FROM configuracion WHERE clave='gps.fuera_ventana_min'",
   ("valor", "15/5/120/ENTERO")),
  ("fuera seguidas: la ventana no baja de 5 minutos", "cecom_app",
   "UPDATE configuracion SET valor='4' WHERE clave='gps.fuera_ventana_min'", ("error", "CONFIG_INVALIDA")),
  ("fuera seguidas: la ventana no pasa de 120 minutos", "cecom_app",
   "UPDATE configuracion SET valor='121' WHERE clave='gps.fuera_ventana_min'", ("error", "CONFIG_INVALIDA")),
  ("fuera seguidas: quien no tiene lecturas fuera no tiene hora", "cecom_app",
   "SELECT count(*) FROM estado_agente_actual WHERE fuera_ultima_en IS NOT NULL", ("valor", "0")),
  ("fuera seguidas: la aplicación guarda la hora real de la última lectura fuera", "cecom_app",
   f"INSERT INTO estado_agente_actual (agente_id, lecturas_fuera_consecutivas, fuera_ultima_en) "
   f"VALUES ({AG1}, 1, '2031-08-04 23:00Z') ON CONFLICT (agente_id) DO UPDATE SET "
   f"lecturas_fuera_consecutivas = 1, fuera_ultima_en = EXCLUDED.fuera_ultima_en", ("ok", None)),
  ("fuera seguidas: el respaldo lee esa hora", "cecom_backup",
   f"SELECT lecturas_fuera_consecutivas||'/'||(fuera_ultima_en = '2031-08-04 23:00Z') "
   f"FROM estado_agente_actual WHERE agente_id={AG1}", ("valor", "1/true")),
]

# --- El doble turno se marca (V42, D273) ---
# Turno diurno del 04/08/2025 en S17, que ya pasó: faltan los titulares 11, 12 y 13. Del nocturno
# anterior salen 01, 02 y 03. El 03, además, cubre unas horas un puesto sin asignar (D121).
NOCHE42 = ('2025-08-03', 'NOCTURNO', '2025-08-04 00:00Z', '2025-08-04 12:00Z')
DIA42 = ('2025-08-04', 'DIURNO', '2025-08-04 12:00Z', '2025-08-05 00:00Z')
def asig42(dni, turno='DIURNO'):
    return f"(SELECT max(id) FROM asignacion WHERE agente_id={ag(dni)} AND fecha_operativa IN ('2025-08-03','2025-08-04') AND turno='{turno}')"
def puesto42(dni, turno='DIURNO'):
    return f"(SELECT id FROM relevo WHERE asignacion_id={asig42(dni, turno)})"
def doble42(rel, dni):
    return f"(SELECT max(id) FROM solicitud WHERE relevo_id={rel} AND agente_id={ag(dni)} AND tipo='DOBLE_TURNO')"
def u42(n): return f"d4200000-0000-0000-0000-{n:012d}"
def marca42(sol_, uuid):
    lectura = lect(uuid) if uuid else "NULL"
    return f"UPDATE solicitud SET llegada_en=now(), llegada_distancia_m=3, llegada_lectura_id={lectura} WHERE id={sol_}"
def contingencia42(rel, dni):
    return (f"INSERT INTO contingencia (tipo,relevo_id,sede_id,fecha_operativa,turno,agente_que_cubre_id,creado_por,solicitud_id,bitacora_id) "
            f"SELECT 'DOBLE_TURNO', r.id, r.sede_id, r.fecha_operativa, r.turno, {ag(dni)}, {U}, s.id, s.bitacora_id "
            f"FROM relevo r, solicitud s WHERE r.id={rel} AND s.id={doble42(rel, dni)}")
def horas42(rel, dni):
    return (f"INSERT INTO hora_extra (agente_id,fecha_operativa,turno,horas,contingencia_id,creado_por) "
            f"SELECT s.agente_id, s.fecha_operativa, s.turno, s.horas, c.id, {U} FROM solicitud s JOIN contingencia c ON c.solicitud_id=s.id "
            f"WHERE s.id={doble42(rel, dni)}")
def cierra42(rel, uuid):
    return (f"UPDATE relevo SET estado='CUBIERTO_DOBLE_TURNO', validado_por_sistema=true, lectura_id={lect(uuid)}, distancia_m=3, "
            f"validado_en=now() WHERE id={rel}")
def reabre42(rel):
    return (f"UPDATE relevo SET estado='PENDIENTE', lectura_id=NULL, distancia_m=NULL, fase_al_validar=NULL, validado_por=NULL, "
            f"validado_en=NULL, validado_por_sistema=false, version=version+1 WHERE id={rel}")
def registro42(sol_):
    """La bitácora de la autorización y su número en la solicitud."""
    return (bit("{}") + f"; UPDATE solicitud SET bitacora_id=(SELECT max(id) FROM bitacora) WHERE id={sol_}")
def cobertura42(dni, horas, quien=U):
    return (f"INSERT INTO cobertura (sede_id,zona_id,fecha_operativa,turno,agente_id,motivo,horas,solicitado_por) "
            f"VALUES ({sede('S17')},2,'2025-08-04','DIURNO',{ag(dni)},'Falta un agente ese día',{horas},{quien})")
PA42, PB42, PC42 = puesto42('49330011'), puesto42('49330012'), puesto42('49330013')
D1 = doble42(PA42, '49330001')
TERMINA42 = f"UPDATE asignacion SET termino_en=fin, version=version+1 WHERE id={asig42('49330003')}"
QUEDAN42 = f"agentes_que_quedan({sede('S17')}, '2025-08-04', 'DIURNO', 0)"
PRUEBAS += [
  ("doble marcado: (preparación) quién sale, quién falta y sus celulares", "cecom_app",
   "INSERT INTO agente (dni,nombres,apellidos,zona_id) VALUES ('49330001','Uno','Dobla',2),('49330002','Dos','Dobla',2),"
   "('49330003','Tres','Dobla',2),('49330011','Uno','Falta',2),('49330012','Dos','Falta',2); " +
   tit('49330001', 'S17', 2, *NOCHE42) + tit('49330002', 'S17', 2, *NOCHE42) + tit('49330003', 'S17', 2, *NOCHE42) +
   tit('49330011', 'S17', 2, *DIA42) + tit('49330012', 'S17', 2, *DIA42) +
   "INSERT INTO relevo (asignacion_id,sede_id,fecha_operativa,turno) "
   "SELECT id,sede_id,fecha_operativa,turno FROM asignacion WHERE fecha_operativa IN ('2025-08-03','2025-08-04'); " +
   f"UPDATE relevo SET estado='VALIDADO', validado_por={U}, validado_en=now() WHERE id={puesto42('49330003', 'NOCTURNO')}; " +
   app27('49330001', "decode(repeat('a1',32),'hex')") + app27('49330002', "decode(repeat('a2',32),'hex')"), ("ok", None)),
  ("doble marcado: (preparación) una ubicación de antes de que lo autoricen", "cecom_app",
   lect27(u42(1), '49330001', 'S17'), ("ok", None)),
  ("doble marcado: se autoriza y el puesto sigue pendiente", "cecom_app",
   doble_autorizado(PA42, ag('49330001'), 4) + f"SELECT estado FROM relevo WHERE id={PA42}", ("valor", "PENDIENTE")),
  ("doble marcado: las horas cuentan desde que empezó el turno (D115)", "cecom_app",
   f"SELECT coalesce(cuenta_desde::text, 'inicio del turno') FROM solicitud WHERE id={D1}", ("valor", "inicio del turno")),
  ("doble marcado: se anota el registro de la autorización", "cecom_app", registro42(D1), ("ok", None)),
  ("doble marcado: ese registro no se cambia por otro", "cecom_app", registro42(D1), ("error", "SOLICITUD_INMUTABLE")),
  ("doble marcado: (preparación) ubicaciones fuera, simulada, de otro y buena", "cecom_app",
   lect27(u42(2), '49330001', 'S17', estado="FUERA_RANGO") + "; " +
   lect27(u42(3), '49330001', 'S17', extra_c=",simulada", extra_v=",true") + "; " +
   lect27(u42(4), '49330002', 'S17') + "; " + lect27(u42(5), '49330001', 'S17') + "; " +
   lect27(u42(6), '49330001', 'S17'), ("ok", None)),
  ("doble marcado: sin ubicación no se marca", "cecom_app", marca42(D1, None), ("error", "DOBLE_TURNO_SIN_MARCA")),
  ("doble marcado: desde fuera de la sede no se marca", "cecom_app", marca42(D1, u42(2)), ("error", "DOBLE_TURNO_SIN_MARCA")),
  ("doble marcado: con una ubicación simulada no se marca", "cecom_app", marca42(D1, u42(3)), ("error", "DOBLE_TURNO_SIN_MARCA")),
  ("doble marcado: nadie marca por él", "cecom_app", marca42(D1, u42(4)), ("error", "DOBLE_TURNO_SIN_MARCA")),
  ("doble marcado: con una ubicación de antes de la autorización no se marca", "cecom_app",
   marca42(D1, u42(1)), ("error", "DOBLE_TURNO_SIN_MARCA")),
  ("doble marcado: sin marcar no hay contingencia", "cecom_app",
   contingencia42(PA42, '49330001'), ("error", "DOBLE_TURNO_SIN_LLEGADA")),
  ("doble marcado: sin marcar no se anota ningún fin", "cecom_app",
   f"UPDATE solicitud SET termino_en=now() WHERE id={D1}", ("error", "DOBLE_TURNO_INVALIDO")),
  ("doble marcado: dentro de la sede, con su celular, se marca", "cecom_app", marca42(D1, u42(5)), ("ok", None)),
  ("doble marcado: se marca una sola vez", "cecom_app", marca42(D1, u42(6)), ("error", "LLEGADA_INVALIDA")),
  ("doble marcado: recién ahí nacen la contingencia y las horas extras", "cecom_app",
   contingencia42(PA42, '49330001') + "; " + horas42(PA42, '49330001'), ("ok", None)),
  ("doble marcado: una autorización no da dos contingencias", "cecom_app",
   contingencia42(PA42, '49330001'), ("error", "duplicate key")),
  ("doble marcado: ni se paga dos veces", "cecom_app", horas42(PA42, '49330001'), ("error", "duplicate key")),
  ("doble marcado: el sistema no cierra el puesto con otra ubicación", "cecom_app",
   cierra42(PA42, u42(6)), ("error", "VALIDACION_SISTEMA")),
  ("doble marcado: el sistema cierra el puesto con la ubicación que lo probó", "cecom_app", cierra42(PA42, u42(5)), ("ok", None)),
  ("doble marcado: ya marcado no queda sin efecto", "cecom_app",
   f"UPDATE solicitud SET estado='SIN_EFECTO' WHERE id={D1}", ("error", "SOLICITUD_RESUELTA")),
  ("doble marcado: el puesto no se reabre sin anotar que terminó", "cecom_app", reabre42(PA42), ("error", "RELEVO_NO_RETROCEDE")),
  ("doble marcado: el fin no se anota en el futuro", "cecom_app",
   f"UPDATE solicitud SET termino_en=now()+interval '1 minute' WHERE id={D1}", ("error", "DOBLE_TURNO_INVALIDO")),
  ("doble marcado: (preparación) la ubicación con la que marcó cumple 100 días", "postgres",
   "BEGIN; SET LOCAL session_replication_role = replica; "
   "UPDATE lectura_ubicacion SET hora_celular=now()-interval '100 days 1 minute', "
   "hora_toma=now()-interval '100 days 1 minute', hora_recepcion=now()-interval '100 days' "
   f"WHERE uuid='{u42(5)}'; COMMIT;", ("ok", None)),
  ("doble marcado: el borrado de 90 días no se traba y todo lo demás se conserva", "cecom_app",
   "DELETE FROM lectura_ubicacion WHERE id IN (SELECT id FROM lectura_ubicacion "
   "WHERE hora_recepcion < now() - interval '90 days 1 hour' ORDER BY id LIMIT 5000); "
   f"SELECT r.estado||'/'||coalesce(r.lectura_id::text,'sin')||'|'||(s.llegada_en IS NOT NULL)||'/'||coalesce(s.llegada_lectura_id::text,'sin') "
   f"FROM relevo r, solicitud s WHERE r.id={PA42} AND s.id={D1}", ("valor", "CUBIERTO_DOBLE_TURNO/sin|true/sin")),
  ("doble marcado: al terminar sus horas se anota el fin y el puesto vuelve a pendiente", "cecom_app",
   f"UPDATE solicitud SET termino_en=now() WHERE id={D1}; " + reabre42(PA42), ("ok", None)),
  ("doble marcado: el fin se anota una sola vez", "cecom_app",
   f"UPDATE solicitud SET termino_en=now() WHERE id={D1}", ("error", "DOBLE_TURNO_INVALIDO")),
  ("doble marcado: no vuelve a cubierto con la contingencia que ya terminó", "cecom_app",
   f"UPDATE relevo SET estado='CUBIERTO_DOBLE_TURNO', validado_por={U}, validado_en=now() WHERE id={PA42}", ("error", "COBERTURA_REQUERIDA")),
  ("doble marcado: lo cubre otra vez la misma persona, y sus horas cuentan desde que se pide", "cecom_app",
   doble_autorizado(PA42, ag('49330001'), 3) +
   f"SELECT (cuenta_desde >= date_trunc('minute', solicitado_en))::text FROM solicitud WHERE id={D1}", ("valor", "true")),
  ("doble marcado: (preparación) marca otra vez", "cecom_app",
   lect27(u42(7), '49330001', 'S17') + "; " + marca42(D1, u42(7)) + "; " + contingencia42(PA42, '49330001') + "; " +
   horas42(PA42, '49330001') + "; " + cierra42(PA42, u42(7)), ("ok", None)),
  ("doble marcado: suma las horas de los dos tramos", "cecom_app",
   f"SELECT sum(horas)||'/'||count(*) FROM hora_extra WHERE agente_id={ag('49330001')}", ("valor", "7/2")),
  # Quien ya dobló en ese turno no cobra dos veces las mismas horas en otro puesto.
  ("doble en otro puesto: (preparación) falta otro titular y el 01 termina su segundo tramo", "cecom_app",
   "INSERT INTO agente (dni,nombres,apellidos,zona_id) VALUES ('49330013','Tres','Falta',2); " + tit('49330013', 'S17', 2, *DIA42) +
   f"INSERT INTO relevo (asignacion_id,sede_id,fecha_operativa,turno) SELECT id,sede_id,fecha_operativa,turno FROM asignacion WHERE id={asig42('49330013')}; "
   f"UPDATE solicitud SET termino_en=now() WHERE id={D1}; " + reabre42(PA42), ("ok", None)),
  ("doble en otro puesto: sus horas cuentan desde que se pide, aunque nadie lo hubiera cubierto", "cecom_app",
   doble_autorizado(PC42, ag('49330001'), 3) +
   f"SELECT (cuenta_desde >= date_trunc('minute', solicitado_en))::text FROM solicitud WHERE id={doble42(PC42, '49330001')}", ("valor", "true")),
  ("doble en otro puesto: para quien no dobló antes cuentan desde que empezó el turno", "cecom_app",
   f"UPDATE solicitud SET estado='SIN_EFECTO', version=version+1 WHERE id={doble42(PC42, '49330001')}; " +
   doble_autorizado(PC42, ag('49330003'), 3) +
   f"SELECT coalesce(cuenta_desde::text, 'inicio del turno') FROM solicitud WHERE id={doble42(PC42, '49330003')}; "
   f"UPDATE solicitud SET estado='SIN_EFECTO', version=version+1 WHERE id={doble42(PC42, '49330003')}", ("valor", "inicio del turno")),
  # Autorizado y sin marcar: el puesto se cubre con otro.
  ("doble sin marcar: (preparación) el 02 queda autorizado en otro puesto", "cecom_app",
   doble_autorizado(PB42, ag('49330002'), 12) + registro42(doble42(PB42, '49330002')), ("ok", None)),
  ("doble sin marcar: un puesto no tiene dos autorizaciones en curso", "cecom_app",
   doble_autorizado(PB42, ag('49330003'), 12), ("error", "duplicate key")),
  ("doble sin marcar: nadie cambia quién lo autorizó al dejarlo sin efecto", "cecom_app",
   f"UPDATE solicitud SET estado='SIN_EFECTO', resuelto_por=NULL WHERE id={doble42(PB42, '49330002')}", ("error", "SOLICITUD_RESUELTA")),
  ("doble sin marcar: queda sin efecto y conserva quién y cuándo lo autorizó", "cecom_app",
   f"UPDATE solicitud SET estado='SIN_EFECTO', version=version+1 WHERE id={doble42(PB42, '49330002')}; "
   f"SELECT estado||'/'||(resuelto_por={U})||'/'||(resuelto_en IS NOT NULL) FROM solicitud WHERE id={doble42(PB42, '49330002')}",
   ("valor", "SIN_EFECTO/true/true")),
  ("doble sin marcar: sin efecto ya no se marca", "cecom_app",
   lect27(u42(8), '49330002', 'S17') + "; " + marca42(doble42(PB42, '49330002'), u42(8)), ("error", "LLEGADA_INVALIDA")),
  ("doble sin marcar: el puesto acepta otra autorización", "cecom_app", doble_autorizado(PB42, ag('49330002'), 6), ("ok", None)),
  ("doble sin marcar: no se marca un puesto que ya se cubrió", "cecom_app",
   f"UPDATE relevo SET estado='VALIDADO', validado_por={U}, validado_en=now() WHERE id={PB42}; " +
   lect27(u42(9), '49330002', 'S17') + "; " + marca42(doble42(PB42, '49330002'), u42(9)), ("error", "DOBLE_TURNO_SIN_MARCA")),
  # La cobertura en doble turno (D121) también termina a su hora.
  ("cobertura por horas: (preparación) el 03 cubre 4 horas y nadie marcó todavía", "cecom_app",
   cobertura42('49330003', 4) + "; " +
   tit('49330003', 'S17', 2, '2025-08-04', 'DIURNO', '2025-08-04 12:00Z', '2025-08-04 16:00Z') +
   f"UPDATE cobertura SET estado='AUTORIZADA', resuelto_por={U}, asignacion_id={asig42('49330003')} WHERE agente_id={ag('49330003')}; "
   f"INSERT INTO relevo (asignacion_id,sede_id,fecha_operativa,turno) SELECT id,sede_id,fecha_operativa,turno FROM asignacion WHERE id={asig42('49330003')}",
   ("ok", None)),
  ("cobertura por horas: sin marcar no termina", "cecom_app", TERMINA42, ("error", "TERMINO_INVALIDO")),
  ("cobertura por horas: solo termina a su hora", "cecom_app",
   f"UPDATE relevo SET estado='VALIDADO', validado_por={U}, validado_en=now() WHERE id={puesto42('49330003')}; " +
   TERMINA42.replace("termino_en=fin", "termino_en=now()"), ("error", "TERMINO_INVALIDO")),
  ("cobertura por horas: mientras no termina, no cubre otro puesto", "cecom_app",
   f"UPDATE relevo SET estado='VALIDADO', validado_por={U}, validado_en=now() WHERE id={puesto42('49330003')}; " +
   cobertura42('49330003', 3), ("error", "COBERTURA_INVALIDA")),
  ("cobertura por horas: marcada y pasada su hora, termina; ya no cuenta como agente que se queda", "cecom_app",
   f"UPDATE relevo SET estado='VALIDADO', validado_por={U}, validado_en=now() WHERE id={puesto42('49330003')}; "
   f"WITH antes AS (SELECT {QUEDAN42} AS n) SELECT n FROM antes; {TERMINA42}; SELECT {QUEDAN42}", ("valor", "1\n0")),
  ("cobertura por horas: su puesto sigue validado (no se pierde historia)", "cecom_app",
   f"SELECT estado FROM relevo WHERE id={puesto42('49330003')}", ("valor", "VALIDADO")),
  ("cobertura por horas: termina una sola vez", "cecom_app",
   f"UPDATE asignacion SET termino_en=NULL WHERE id={asig42('49330003')}", ("error", "TERMINO_INVALIDO")),
  ("cobertura por horas: la misma persona puede cubrir otra vez en ese turno", "cecom_app", cobertura42('49330003', 3), ("ok", None)),
  ("cobertura por horas: si después dobla en su sede, esas horas también cuentan desde que se pide", "cecom_app",
   doble_autorizado(PC42, ag('49330003'), 3) +
   f"SELECT (cuenta_desde >= date_trunc('minute', solicitado_en))::text FROM solicitud WHERE id={doble42(PC42, '49330003')}", ("valor", "true")),
  # Quien no la marcó no viene de trabajar: su ingreso de esa noche se mira desde una hora antes.
  ("cobertura por horas: (preparación) el 04 cubre las 12 horas, no las marca y esa noche trabaja", "cecom_app",
   "INSERT INTO agente (dni,nombres,apellidos,zona_id) VALUES ('49330004','Cuatro','Dobla',2); " + tit('49330004', 'S17', 2, *NOCHE42) +
   f"INSERT INTO relevo (asignacion_id,sede_id,fecha_operativa,turno) SELECT id,sede_id,fecha_operativa,turno FROM asignacion WHERE id={asig42('49330004', 'NOCTURNO')}; "
   f"UPDATE relevo SET estado='VALIDADO', validado_por={U}, validado_en=now() WHERE id={puesto42('49330004', 'NOCTURNO')}; " +
   cobertura42('49330004', 12) + "; " + tit('49330004', 'S17', 2, *DIA42) +
   f"UPDATE cobertura SET estado='AUTORIZADA', resuelto_por={U}, asignacion_id={asig42('49330004')} WHERE agente_id={ag('49330004')}; "
   f"INSERT INTO relevo (asignacion_id,sede_id,fecha_operativa,turno) SELECT id,sede_id,fecha_operativa,turno FROM asignacion WHERE id={asig42('49330004')}; " +
   tit('49330004', 'S17', 2, '2025-08-04', 'NOCTURNO', '2025-08-05 00:00Z', '2025-08-05 12:00Z'), ("ok", None)),
  ("cobertura por horas: sin marcar, las ubicaciones de su propio turno cuentan desde una hora antes", "cecom_app",
   f"SELECT (ubicaciones_desde({asig42('49330004', 'NOCTURNO')}) = '2025-08-04 23:00Z')::text", ("valor", "true")),
  ("cobertura por horas: ya marcada, desde 10 minutos antes, porque viene de trabajar", "cecom_app",
   f"UPDATE relevo SET estado='VALIDADO', validado_por={U}, validado_en=now() WHERE id={puesto42('49330004')}; "
   f"SELECT (ubicaciones_desde({asig42('49330004', 'NOCTURNO')}) = '2025-08-04 23:50Z')::text", ("valor", "true")),
  ("cobertura por horas: un turno normal no termina antes", "cecom_app",
   f"UPDATE asignacion SET termino_en=fin WHERE id={asig42('49330003', 'NOCTURNO')}", ("error", "TERMINO_INVALIDO")),
  ("cobertura por horas: un turno no nace terminado", "cecom_app",
   "INSERT INTO asignacion (agente_id,tipo,sede_id,zona_id,fecha_operativa,turno,inicio,fin,termino_en) "
   f"VALUES ({ag('49330001')},'TITULAR',{sede('S17')},2,'2025-08-04','DIURNO','2025-08-04 12:00Z','2025-08-05 00:00Z','2025-08-04 16:00Z')",
   ("error", "TERMINO_INVALIDO")),
  ("doble marcado: las funciones nuevas son solo de la aplicación", "cecom_app",
   "SELECT string_agg(has_function_privilege('cecom_backup', f, 'EXECUTE')::text, '/') FROM unnest(ARRAY["
   "'doble_turno_terminado(bigint)','asignacion_termino_reglas()']) f", ("valor", "false/false")),
]

# --- Agentes sin celular: su ingreso lo registra una persona (V43, D274) ---
# El turno diurno de AYER en S17 ya terminó (se registra hasta 2 días después). 01 y 02 no tienen
# celular; 03 tiene la app. Lo que tiene que estar en curso (horas extras y fuerza mayor) usa un turno
# «de hoy» cuyas horas se cuentan desde ahora. 04 salió del nocturno y dobla en el puesto de 05.
import datetime as _dt
AHORA43 = _dt.datetime.now(_dt.timezone.utc)
HOY43 = (AHORA43 - _dt.timedelta(hours=5)).date()          # fecha de Lima
AYER43, ANTES43, MANANA43 = (HOY43 + _dt.timedelta(days=n) for n in (-1, -2, 1))
def en43(horas): return (AHORA43 + _dt.timedelta(hours=horas)).strftime('%Y-%m-%d %H:%M:%SZ')
def ayer43(hora_utc): return f"{AYER43} {hora_utc}Z"
DIA43 = (AYER43, 'DIURNO', ayer43('12:00'), f'{HOY43} 00:00Z')
NOCHE43 = (AYER43, 'NOCTURNO', f'{HOY43} 00:00Z', f'{HOY43} 12:00Z')
def hoy43(desde, hasta): return (HOY43, 'DIURNO', en43(desde), en43(hasta))
OP43 = usr('op.prueba')
def relevos43(): return ("INSERT INTO relevo (asignacion_id,sede_id,fecha_operativa,turno) SELECT x.id,x.sede_id,x.fecha_operativa,x.turno "
    "FROM asignacion x JOIN agente g ON g.id=x.agente_id WHERE g.dni LIKE '4934%' ON CONFLICT (asignacion_id) DO NOTHING; ")
def gente43(*n): return ("INSERT INTO agente (dni,nombres,apellidos,zona_id) VALUES " +
    ",".join(f"('493400{x:02d}','N{x:02d}','Sincel',2)" for x in n) + "; ")
def cobertura43(dni, horas, desde, hasta):
    """Una cobertura por horas (D121) ya autorizada, en la sede donde acaba de trabajar."""
    return (f"INSERT INTO cobertura (sede_id,zona_id,fecha_operativa,turno,agente_id,motivo,horas,solicitado_por) "
            f"VALUES ({sede('S17')},2,'{HOY43}','DIURNO',{ag(dni)},'Falta un agente ese día',{horas},{OP43}); " +
            tit(dni, 'S17', 2, *hoy43(desde, hasta)) + relevos43() +
            f"UPDATE cobertura SET estado='AUTORIZADA', resuelto_por={U}, asignacion_id={asig43(dni)} WHERE agente_id={ag(dni)}; ")
def fuerza43(dni, a='S10'):
    r = puesto43(dni)
    return ("INSERT INTO cambio_fuerza_mayor (relevo_id,asignacion_id,agente_id,fecha_operativa,turno,sede_origen_id,sede_destino_id,estado_antes,"
            "validado_en_antes,validado_por_antes,validado_por_sistema_antes,motivo,autorizado_por) "
            f"SELECT r.id,r.asignacion_id,{ag(dni)},r.fecha_operativa,r.turno,r.sede_id,{sede(a)},r.estado,r.validado_en,r.validado_por,false,'Falta gente en esa sede',{U} FROM relevo r WHERE r.id={r}; "
            f"UPDATE asignacion SET sede_id={sede(a)}, version=version+1 WHERE id={asig43(dni)}; "
            f"UPDATE relevo SET sede_id={sede(a)}, estado='PENDIENTE', lectura_id=NULL, distancia_m=NULL, fase_al_validar=NULL, validado_por=NULL, validado_en=NULL, version=version+1 WHERE id={r}; ")
def asig43(dni, turno='DIURNO'):
    return f"(SELECT max(id) FROM asignacion WHERE agente_id={ag(dni)} AND turno='{turno}')"
def puesto43(dni, turno='DIURNO'): return f"(SELECT id FROM relevo WHERE asignacion_id={asig43(dni, turno)})"
def marca43(dni, quien=U, motivo="'Se lo robaron el lunes'"):
    return f"INSERT INTO agente_sin_celular (agente_id,motivo,puesta_por) VALUES ({ag(dni)},{motivo},{quien})"
def quita43(dni, quien=U):
    return f"UPDATE agente_sin_celular SET hasta=now(), quitada_por={quien} WHERE agente_id={ag(dni)} AND hasta IS NULL"
def mano43(dni, hora, quien=OP43, accion='REGISTRO', corrige='NULL', motivo="'Lo vi llegar a la puerta'", rel=None, sol_='NULL'):
    h = 'NULL' if hora is None else f"'{hora}'"
    return (f"INSERT INTO ingreso_a_mano (relevo_id,agente_id,solicitud_id,accion,corrige_a,llego_en,motivo,registrado_por) "
            f"VALUES ({rel or puesto43(dni)},{ag(dni)},{sol_},'{accion}',{corrige},{h},{motivo},{quien})")
def vigente43(dni): return f"(SELECT ingreso_a_mano_id FROM relevo WHERE id={puesto43(dni)})"
ULTIMO43 = "(SELECT max(id) FROM ingreso_a_mano)"
def valida43(dni, extra=""):
    """El puesto pasa a decir lo mismo que el último ingreso a mano."""
    return (f"UPDATE relevo SET estado='VALIDADO', ingreso_a_mano_id=m.id, validado_en=m.llego_en, validado_por=m.registrado_por, "
            f"version=relevo.version+1{extra} FROM ingreso_a_mano m WHERE relevo.id={puesto43(dni)} AND m.id={ULTIMO43}")
def pendiente43(dni):
    return (f"UPDATE relevo SET estado='PENDIENTE', validado_en=NULL, validado_por=NULL, fase_al_validar=NULL, "
            f"version=version+1 WHERE id={puesto43(dni)}")
def como43(dni, y="''"):
    return (f"SELECT estado||'/'||coalesce(to_char(validado_en AT TIME ZONE 'America/Lima','HH24:MI'),'-')||'/'||"
            f"(ingreso_a_mano_id IS NOT NULL)||{y} FROM relevo WHERE id={puesto43(dni)}")
P1, P2, P3, P5 = puesto43('49340001'), puesto43('49340002'), puesto43('49340003'), puesto43('49340005')
D43 = f"(SELECT max(id) FROM solicitud WHERE relevo_id={P5} AND agente_id={ag('49340004')} AND tipo='DOBLE_TURNO')"
CS43 = f"(SELECT max(id) FROM solicitud WHERE relevo_id={P2} AND tipo='CAMBIO_SEDE')"
def suelta43(extra=""): return f"UPDATE solicitud SET estado='SIN_EFECTO', version=version+1{extra} WHERE id={CS43}"
def llega43(ingreso, extra=""):
    return f"UPDATE solicitud SET llegada_en=now(), ingreso_a_mano_id={ingreso}, version=version+1{extra} WHERE id={D43}"
PRUEBAS += [
  ("sin celular: (preparación) agentes y puestos", "cecom_app",
   gente43(1, 2, 3, 4, 5) + tit('49340004', 'S17', 2, *NOCHE43) + tit('49340005', 'S17', 2, *hoy43(-1, 11)) +
   "".join(tit(d, 'S17', 2, *DIA43) for d in ('49340001', '49340002', '49340003')) + relevos43() +
   app27('49340003', "decode(repeat('a5',32),'hex')"), ("ok", None)),
  # La marca.
  ("sin celular: el operador no pone la marca", "cecom_app", marca43('49340001', OP43), ("error", "SIN_CELULAR_SIN_PERMISO")),
  ("sin celular: la marca lleva motivo", "cecom_app", marca43('49340001', motivo="'robo'"), ("error", "agente_sin_celular_motivo_check")),
  ("sin celular: sin la marca no se registra el ingreso a mano", "cecom_app",
   mano43('49340001', ayer43('11:58')), ("error", "INGRESO_A_MANO_CON_CELULAR")),
  ("sin celular: el administrador la pone, con la hora de la base", "cecom_app",
   f"INSERT INTO agente_sin_celular (agente_id,motivo,puesta_por,desde) VALUES ({ag('49340001')},'Se lo robaron el lunes',{U},'2020-01-01'); "
   f"SELECT (desde > now() - interval '1 minute')::text||'/'||sin_celular({ag('49340001')}) FROM agente_sin_celular WHERE agente_id={ag('49340001')}",
   ("valor", "true/true")),
  ("sin celular: no se pone dos veces", "cecom_app", marca43('49340001'), ("error", "duplicate key")),
  ("sin celular: el motivo ya escrito no se cambia", "cecom_app",
   f"UPDATE agente_sin_celular SET motivo='Otro motivo distinto' WHERE agente_id={ag('49340001')}", ("error", "permission denied")),
  ("sin celular: la marca no se borra", "cecom_app", "DELETE FROM agente_sin_celular", ("error", "permission denied")),
  ("sin celular: ni el dueño de la base cambia su motivo", "cecom_owner",
   f"UPDATE agente_sin_celular SET motivo='Otro motivo distinto', hasta=now(), quitada_por={U} WHERE agente_id={ag('49340001')}", ("error", "SIN_CELULAR_INVALIDO")),
  ("sin celular: ni el dueño de la base la borra", "cecom_owner", "DELETE FROM agente_sin_celular", ("error", "SOLO_AGREGAR")),
  ("sin celular: el operador no la quita", "cecom_app", quita43('49340001', OP43), ("error", "SIN_CELULAR_SIN_PERMISO")),
  ("sin celular: no se quita sola si el agente no activó su app", "cecom_app", quita43('49340001', 'NULL'), ("error", "SIN_CELULAR_SIN_PERMISO")),
  ("sin celular: con la app activa la marca no vale para registrarlo a mano", "cecom_app",
   marca43('49340003') + "; " + mano43('49340003', ayer43('11:58')), ("error", "INGRESO_A_MANO_CON_CELULAR")),
  ("sin celular: al activar su app se quita sola", "cecom_app",
   marca43('49340003') + "; " + quita43('49340003', 'NULL') + "; "
   f"SELECT (hasta IS NOT NULL)::text||'/'||(quitada_por IS NULL) FROM agente_sin_celular WHERE agente_id={ag('49340003')}", ("valor", "true/true")),
  ("sin celular: una marca quitada no se vuelve a tocar", "cecom_app",
   f"UPDATE agente_sin_celular SET hasta=NULL, quitada_por=NULL WHERE agente_id={ag('49340003')}", ("error", "SIN_CELULAR_INVALIDO")),
  # Registrar.
  ("a mano: el supervisor no registra ingresos", "cecom_app",
   mano43('49340001', ayer43('11:58'), usr('sup.sur')), ("error", "INGRESO_A_MANO_SIN_PERMISO")),
  ("a mano: sin motivo no", "cecom_app", mano43('49340001', ayer43('11:58'), motivo="'llegó'"), ("error", "ingreso_a_mano_motivo_check")),
  ("a mano: hora futura no", "cecom_app", mano43('49340001', '2099-09-10 11:58Z'), ("error", "INGRESO_A_MANO_HORA")),
  ("a mano: más de una hora antes del turno no (05:59)", "cecom_app", mano43('49340001', ayer43('10:59')), ("error", "INGRESO_A_MANO_HORA")),
  ("a mano: después del fin del turno no (19:00)", "cecom_app", mano43('49340001', f'{HOY43} 00:00Z'), ("error", "INGRESO_A_MANO_HORA")),
  ("a mano: el puesto de otro no", "cecom_app", mano43('49340001', ayer43('11:58'), rel=P2), ("error", "no es de ese agente")),
  ("a mano: el puesto no se valida con una hora distinta de la escrita", "cecom_app",
   mano43('49340001', ayer43('11:58')) + "; " + valida43('49340001').replace("validado_en=m.llego_en", "validado_en=now()"), ("error", "RELEVO_A_MANO")),
  ("a mano: no se le pone una distancia", "cecom_app",
   mano43('49340001', ayer43('11:58')) + "; " + valida43('49340001', ", distancia_m=0"), ("error", "relevo_a_mano_sin_ubicacion")),
  ("a mano: una hora antes exacta (06:00) sí; queda validado con la hora escrita y la del registro", "cecom_app",
   mano43('49340001', ayer43('11:00')) + "; " + valida43('49340001') + "; " + como43('49340001',
   f"'/'||(SELECT registrado_en > now() - interval '1 minute' FROM ingreso_a_mano WHERE id={vigente43('49340001')})"), ("valor", "VALIDADO/06:00/true/true")),
  ("a mano: después no se le agrega una ubicación", "cecom_app", f"UPDATE relevo SET distancia_m=3 WHERE id={P1}", ("error", "relevo_a_mano_sin_ubicacion")),
  ("a mano: la señal «a mano» no se le quita", "cecom_app", f"UPDATE relevo SET ingreso_a_mano_id=NULL WHERE id={P1}", ("error", "RELEVO_A_MANO")),
  ("a mano: cuenta como agente que se queda en la sede", "cecom_app",
   f"SELECT agentes_que_quedan({sede('S17')}, '{AYER43}', 'DIURNO', 0) - agentes_que_quedan({sede('S17')}, '{AYER43}', 'DIURNO', {P1})", ("valor", "1")),
  ("a mano: no se registra dos veces", "cecom_app", mano43('49340001', ayer43('12:05')), ("error", "ya está validado o cubierto")),
  # Corregir y anular.
  ("a mano: la hora no se cambia sin un registro de corrección", "cecom_app",
   f"UPDATE relevo SET validado_en='{ayer43('12:20')}' WHERE id={P1}", ("error", "RELEVO_A_MANO")),
  ("a mano: no se anula sin su registro", "cecom_app", pendiente43('49340001'), ("error", "RELEVO_NO_RETROCEDE")),
  ("a mano: se corrige la hora y el registro anterior queda", "cecom_app",
   mano43('49340001', ayer43('12:20'), accion='CORRECCION', corrige=vigente43('49340001'), motivo="'Me equivoqué: llegó 07:20'") + "; " +
   valida43('49340001') + "; " + como43('49340001', f"'/'||(SELECT count(*) FROM ingreso_a_mano WHERE relevo_id={P1})"), ("valor", "VALIDADO/07:20/true/2")),
  ("a mano: no se corrige un registro que ya se corrigió", "cecom_app",
   mano43('49340001', ayer43('12:30'), accion='CORRECCION', corrige=f"(SELECT min(id) FROM ingreso_a_mano WHERE relevo_id={P1})"), ("error", "solo se corrige el ingreso a mano vigente")),
  ("a mano: un registro no se modifica ni con el dueño de la base", "cecom_owner",
   "UPDATE ingreso_a_mano SET motivo='Otro motivo distinto'", ("error", "SOLO_AGREGAR")),
  ("a mano: un registro no se borra", "cecom_app", "DELETE FROM ingreso_a_mano", ("error", "permission denied")),
  ("a mano: se puede corregir aunque ya se le haya quitado la marca", "cecom_app",
   quita43('49340001') + "; " + mano43('49340001', ayer43('12:10'), accion='CORRECCION', corrige=vigente43('49340001')) + "; " +
   valida43('49340001') + "; " + como43('49340001'), ("valor", "VALIDADO/07:10/true")),
  ("a mano: se anula con su registro y el puesto vuelve a pendiente", "cecom_app",
   mano43('49340001', None, accion='ANULACION', corrige=vigente43('49340001'), motivo="'Era otra persona, no él'") + "; " +
   pendiente43('49340001') + "; " + como43('49340001', f"'/'||(SELECT count(*) FROM ingreso_a_mano WHERE relevo_id={P1})"), ("valor", "PENDIENTE/-/false/4")),
  ("a mano: anulado y sin la marca, ya no se registra a mano", "cecom_app",
   mano43('49340001', ayer43('12:15')), ("error", "INGRESO_A_MANO_CON_CELULAR")),
  ("a mano: anulado y con la marca otra vez, sí", "cecom_app",
   marca43('49340001') + "; " + mano43('49340001', ayer43('12:15')) + "; " + valida43('49340001') + "; " + como43('49340001'), ("valor", "VALIDADO/07:15/true")),
  ("a mano: un registro viejo sin usar no valida el puesto después", "cecom_app",
   marca43('49340002') + "; " + mano43('49340002', ayer43('12:01')), ("ok", None)),
  ("a mano: ...en otra operación se rechaza", "cecom_app", valida43('49340002'), ("error", "RELEVO_A_MANO")),
  ("a mano: el ingreso normal de otro no se vuelve «a mano»", "cecom_app",
   f"UPDATE relevo SET estado='VALIDADO', validado_por={U}, validado_en=now() WHERE id={P3}; "
   f"UPDATE relevo SET ingreso_a_mano_id={ULTIMO43} WHERE id={P3}", ("error", "RELEVO_A_MANO")),
  ("a mano: un ingreso normal validado sigue sin volver a pendiente (D31)", "cecom_app",
   f"UPDATE relevo SET estado='VALIDADO', validado_por={U}, validado_en=now() WHERE id={P3}; " + pendiente43('49340003'), ("error", "RELEVO_NO_RETROCEDE")),
  ("a mano: no se anula si salió por un cambio de sede", "cecom_app",
   mano43('49340002', ayer43('12:01')) + "; " + valida43('49340002') + "; " + gente43(6) + tit('49340006', 'S10', 2, *DIA43) + relevos43() +
   sol('CAMBIO_SEDE', puesto43('49340006'), '49340002', ",sede_origen_id,relevo_origen_id,motivo", f",{sede('S17')},{P2},'Falta gente en esa sede'") + "; " +
   mano43('49340002', None, accion='ANULACION', corrige=vigente43('49340002')), ("error", "INGRESO_A_MANO_CON_CAMBIO")),
  # Alguien venía a cubrir ese puesto por un cambio de sede y al titular se lo registró a mano.
  ("a mano: (preparación) el 20 viene por un cambio de sede ya autorizado y al 02 se le registra el ingreso", "cecom_app",
   gente43(20, 21) + tit('49340020', 'S10', 2, *DIA43) + tit('49340021', 'S10', 2, *DIA43) + relevos43() +
   "".join(f"UPDATE relevo SET estado='VALIDADO', validado_por={U}, validado_en='{ayer43('12:00')}' WHERE id={puesto43(d)}; " for d in ('49340020', '49340021')) +
   sol('CAMBIO_SEDE', P2, '49340020', ",sede_origen_id,relevo_origen_id,motivo", f",{sede('S10')},{puesto43('49340020')},'Falta gente en esa sede'") + "; " +
   f"UPDATE solicitud SET estado='AUTORIZADA', resuelto_por={U} WHERE id={CS43}; " +
   mano43('49340002', ayer43('12:01')) + "; " + valida43('49340002'), ("ok", None)),
  ("a mano: ese cambio ya autorizado no queda sin efecto mientras no se anule el ingreso", "cecom_app", suelta43(), ("error", "SOLICITUD_RESUELTA")),
  ("a mano: al anularlo solo cambia que queda sin efecto, no quién lo autorizó", "cecom_app",
   mano43('49340002', None, accion='ANULACION', corrige=vigente43('49340002')) + "; " + suelta43(f", resuelto_por={OP43}"), ("error", "SOLICITUD_RESUELTA")),
  ("a mano: anulado el ingreso, el cambio queda sin efecto, no vuelve a valer y el puesto queda libre para otro", "cecom_app",
   mano43('49340002', None, accion='ANULACION', corrige=vigente43('49340002')) + "; " + suelta43() + "; " + pendiente43('49340002') + "; "
   f"SELECT r.estado||'/'||s.estado||'/'||cambio_vigente(s)||'/'||(s.resuelto_por={U})||'/'||agentes_que_quedan({sede('S10')}, '{AYER43}', 'DIURNO', {puesto43('49340021')}) "
   f"FROM relevo r JOIN solicitud s ON s.id={CS43} WHERE r.id={P2}", ("valor", "PENDIENTE/SIN_EFECTO/false/true/1")),
  # Fuerza mayor (D226): vuelve a pendiente y se registra otra vez en la sede nueva.
  ("a mano: fuerza mayor lo acepta, lo deja pendiente en la sede nueva y guarda su primera llegada", "cecom_app",
   gente43(10, 11) + tit('49340010', 'S17', 2, *hoy43(-2, 10)) + tit('49340011', 'S17', 2, *hoy43(-2, 10)) + relevos43() +
   marca43('49340010') + "; " + marca43('49340011') + "; " + mano43('49340010', en43(-1.9)) + "; " + valida43('49340010') + "; " + fuerza43('49340010') +
   f"SELECT s.codigo||'/'||r.estado||'/'||(r.ingreso_a_mano_id IS NULL)||'/'||(c.validado_en_antes='{en43(-1.9)}') FROM relevo r JOIN sede s ON s.id=r.sede_id "
   f"JOIN cambio_fuerza_mayor c ON c.relevo_id=r.id WHERE r.id={puesto43('49340010')}", ("valor", "S10/PENDIENTE/true/true")),
  ("a mano: a la sede nueva no pudo llegar antes de que lo cambiaran", "cecom_app", mano43('49340010', en43(-1)), ("error", "INGRESO_A_MANO_HORA")),
  ("a mano: el ingreso de antes del cambio por fuerza mayor ya no se corrige", "cecom_app",
   mano43('49340010', en43(-1.8), accion='CORRECCION', corrige=f"(SELECT max(id) FROM ingreso_a_mano WHERE relevo_id={puesto43('49340010')})"), ("error", "solo se corrige el ingreso a mano vigente")),
  ("a mano: en la sede nueva se registra con su hora", "cecom_app",
   mano43('49340010', None).replace("NULL,'Lo", "date_trunc('minute',now()),'Lo") + "; " + valida43('49340010') + f"; SELECT estado FROM relevo WHERE id={puesto43('49340010')}", ("valor", "VALIDADO")),
  ("a mano: si lo cambiaron ANTES de llegar, vale la hora real aunque el cambio se haya anotado después", "cecom_app",
   fuerza43('49340011') + mano43('49340011', en43(-1.5)) + "; " + valida43('49340011') + f"; SELECT estado FROM relevo WHERE id={puesto43('49340011')}", ("valor", "VALIDADO")),
  # Con el turno ya terminado: el operador hasta 2 días después; el administrador, siempre.
  ("a mano: (preparación) un turno de hace meses", "cecom_app",
   gente43(12) + tit('49340012', 'S17', 2, '2025-09-10', 'DIURNO', '2025-09-10 12:00Z', '2025-09-11 00:00Z') + relevos43() + marca43('49340012'), ("ok", None)),
  ("a mano: pasados 2 días el operador ya no registra", "cecom_app", mano43('49340012', '2025-09-10 11:58Z'), ("error", "INGRESO_A_MANO_TARDE")),
  ("a mano: ...el administrador sí", "cecom_app",
   mano43('49340012', '2025-09-10 11:58Z', U) + "; " + valida43('49340012') + "; " + como43('49340012'), ("valor", "VALIDADO/06:58/true")),
  ("a mano: ...ni lo corrige el operador", "cecom_app",
   mano43('49340012', '2025-09-10 12:10Z', accion='CORRECCION', corrige=vigente43('49340012')), ("error", "INGRESO_A_MANO_TARDE")),
  ("a mano: ...y el administrador lo anula", "cecom_app",
   mano43('49340012', None, U, accion='ANULACION', corrige=vigente43('49340012')) + "; " + pendiente43('49340012') + "; " + como43('49340012'), ("valor", "PENDIENTE/-/false")),
  ("sin celular: (preparación) el 13 tuvo la marca ayer y hoy ya tiene su app", "cecom_app",
   gente43(13) + tit('49340013', 'S17', 2, *DIA43) + relevos43() + app27('49340013', "decode(repeat('a6',32),'hex')"), ("ok", None)),
  ("sin celular: ...(preparación) su marca", "postgres",
   f"SET session_replication_role = replica; INSERT INTO agente_sin_celular (agente_id,motivo,puesta_por,desde,hasta) "
   f"VALUES ({ag('49340013')},'Se lo robaron el lunes',{U},'{ANTES43} 12:00Z',now() - interval '1 minute')", ("ok", None)),
  ("a mano: el turno terminado en que no tenía celular se registra aunque hoy ya tenga su app", "cecom_app",
   mano43('49340013', ayer43('12:03')) + "; " + valida43('49340013') + "; " + como43('49340013'), ("valor", "VALIDADO/07:03/true")),
  ("a mano: ...el turno en curso no", "cecom_app",
   tit('49340013', 'S17', 2, *hoy43(-1, 11)) + relevos43() + mano43('49340013', en43(-0.5)), ("error", "INGRESO_A_MANO_CON_CELULAR")),
  # Cobertura por horas (D121): son horas extras, se registran solo mientras duran.
  ("horas a mano: (preparación) tres coberturas de 4 h: una por empezar, una que pasó y una en curso", "cecom_app",
   gente43(7, 8, 9) + "".join(tit(d, 'S17', 2, *NOCHE43) for d in ('49340007', '49340008', '49340009')) + relevos43() +
   "".join(f"UPDATE relevo SET estado='VALIDADO', validado_por={U}, validado_en='{HOY43} 00:01Z' WHERE id={puesto43(d, 'NOCTURNO')}; " for d in ('49340007', '49340008', '49340009')) +
   cobertura43('49340007', 4, 0.8, 4.8) + cobertura43('49340008', 4, -5, -1) + cobertura43('49340009', 4, -1, 3) +
   "; ".join(marca43(d) for d in ('49340007', '49340008', '49340009')), ("ok", None)),
  ("horas a mano: antes de que empiecen no (estar ahí no dice que se queda)", "cecom_app", mano43('49340007', en43(-0.1)), ("error", "INGRESO_A_MANO_HORAS")),
  ("horas a mano: cuando ya pasaron tampoco", "cecom_app", mano43('49340008', en43(-5)), ("error", "INGRESO_A_MANO_HORAS")),
  ("horas a mano: mientras duran sí", "cecom_app",
   mano43('49340009', en43(-1)) + "; " + valida43('49340009') + f"; SELECT estado FROM relevo WHERE id={puesto43('49340009')}", ("valor", "VALIDADO")),
  ("horas a mano: (preparación) pasan sus horas", "postgres",
   f"SET session_replication_role = replica; UPDATE asignacion SET inicio='{en43(-5)}', fin='{en43(-1)}' WHERE id={asig43('49340009')}", ("ok", None)),
  ("horas a mano: el sistema la da por terminada", "cecom_app", f"UPDATE asignacion SET termino_en=fin WHERE id={asig43('49340009')}", ("ok", None)),
  ("horas a mano: terminada todavía se anula, y deja de estar cubierta (el tareo ya no suma esas horas)", "cecom_app",
   mano43('49340009', None, accion='ANULACION', corrige=vigente43('49340009'), motivo="'No se quedó: se fue a las 07:00'") + "; " +
   pendiente43('49340009') + "; " + como43('49340009'), ("valor", "PENDIENTE/-/false")),
  ("horas a mano: anulada y terminada, ya no se registra otra vez", "cecom_app", mano43('49340009', en43(-4)), ("error", "ya no está en la programación")),
  # El doble turno autorizado de quien no tiene celular.
  ("doble a mano: (preparación) el 04 queda autorizado y todavía no tiene la marca", "cecom_app",
   doble_autorizado(P5, ag('49340004'), 4) + registro42(D43), ("ok", None)),
  ("doble a mano: sin la marca no", "cecom_app", mano43('49340004', None, rel=P5, sol_=D43).replace("NULL,'Lo", "now(),'Lo"), ("error", "INGRESO_A_MANO_CON_CELULAR")),
  ("doble a mano: (preparación) la marca", "cecom_app", marca43('49340004'), ("ok", None)),
  ("doble a mano: no se registra como si el puesto fuera suyo", "cecom_app", mano43('49340004', en43(-0.1), rel=P5), ("error", "no es de ese agente")),
  ("doble a mano: si anularon la autorización, no", "cecom_app",
   bit("{}", ",anula_a,motivo_anulacion", f",(SELECT bitacora_id FROM solicitud WHERE id={D43}),'Se autorizó por error'") + "; " +
   mano43('49340004', en43(-0.1), rel=P5, sol_=D43), ("error", "no tiene un doble turno autorizado y sin marcar")),
  ("doble a mano: el de mañana no se registra hoy", "cecom_app",
   gente43(14, 15) + tit('49340014', 'S17', 2, HOY43, 'NOCTURNO', f'{MANANA43} 00:00Z', f'{MANANA43} 12:00Z') +
   tit('49340015', 'S17', 2, MANANA43, 'DIURNO', f'{MANANA43} 12:00Z', f'{MANANA43 + _dt.timedelta(days=1)} 00:00Z') + relevos43() + marca43('49340014') + "; " +
   doble_autorizado(puesto43('49340015'), ag('49340014'), 12) +
   mano43('49340014', en43(0), rel=puesto43('49340015'), sol_=f"(SELECT max(id) FROM solicitud WHERE agente_id={ag('49340014')})"), ("error", "INGRESO_A_MANO_HORAS")),
  ("doble a mano: uno cuyas horas ya pasaron tampoco", "cecom_app",
   gente43(16, 17) + tit('49340016', 'S17', 2, *NOCHE43) + tit('49340017', 'S17', 2, *hoy43(-5, 7)) + relevos43() + marca43('49340016') + "; " +
   doble_autorizado(puesto43('49340017'), ag('49340016'), 4) +
   mano43('49340016', en43(0), rel=puesto43('49340017'), sol_=f"(SELECT max(id) FROM solicitud WHERE agente_id={ag('49340016')})"), ("error", "INGRESO_A_MANO_HORAS")),
  ("doble a mano: sin su registro sigue haciendo falta la ubicación", "cecom_app", marca42(D43, None), ("error", "DOBLE_TURNO_SIN_MARCA")),
  ("doble a mano: con el registro de otra persona no", "cecom_app", llega43(ULTIMO43), ("error", "DOBLE_TURNO_SIN_MARCA")),
  ("doble a mano: no se le inventa una distancia", "cecom_app",
   mano43('49340004', en43(-0.1), rel=P5, sol_=D43) + "; " + llega43(ULTIMO43, ", llegada_distancia_m=0"), ("error", "solicitud_llegada_coherente")),
  ("doble a mano: se registra, cubre el puesto y entran sus horas", "cecom_app",
   mano43('49340004', en43(-0.1), rel=P5, sol_=D43) + "; " + llega43(ULTIMO43) + "; " +
   contingencia42(P5, '49340004').replace(doble42(P5, '49340004'), D43) + "; " + horas42(P5, '49340004') + "; "
   f"UPDATE relevo SET estado='CUBIERTO_DOBLE_TURNO', validado_por={OP43}, validado_en=now(), version=version+1 WHERE id={P5}; "
   f"SELECT r.estado||'/'||(s.llegada_distancia_m IS NULL)||'/'||(SELECT sum(horas) FROM hora_extra WHERE agente_id={ag('49340004')})||'/'||(m.llego_en=m.registrado_en) "
   f"FROM relevo r JOIN solicitud s ON s.id={D43} JOIN ingreso_a_mano m ON m.id=s.ingreso_a_mano_id WHERE r.id={P5}", ("valor", "CUBIERTO_DOBLE_TURNO/true/4/true")),
  ("doble a mano: se registra una sola vez", "cecom_app", llega43("NULL"), ("error", "LLEGADA_INVALIDA")),
  ("doble a mano: al terminar sus horas el puesto vuelve a pendiente, como siempre", "cecom_app",
   f"UPDATE solicitud SET termino_en=now(), version=version+1 WHERE id={D43}; " + reabre42(P5) + f"; SELECT estado FROM relevo WHERE id={P5}", ("valor", "PENDIENTE")),
  # Cambio de sede y retén siguen exigiendo la ubicación.
  ("sin celular: un cambio de sede no se marca a mano", "postgres",
   f"UPDATE solicitud SET ingreso_a_mano_id=(SELECT min(id) FROM ingreso_a_mano) WHERE id=(SELECT max(id) FROM solicitud WHERE tipo='CAMBIO_SEDE' AND estado='AUTORIZADA')", ("error", "LLEGADA_INVALIDA")),
  ("sin celular: el respaldo lee las dos tablas", "cecom_backup",
   "SELECT (SELECT count(*) > 0 FROM agente_sin_celular)::text||'/'||(SELECT count(*) > 0 FROM ingreso_a_mano)", ("valor", "true/true")),
  ("sin celular: las funciones nuevas son solo de la aplicación", "cecom_app",
   "SELECT string_agg(has_function_privilege('cecom_backup', f, 'EXECUTE')::text, '/') FROM unnest(ARRAY["
   "'sin_celular(bigint)','estuvo_sin_celular(bigint,timestamptz,timestamptz)','agente_sin_celular_reglas()','ingreso_a_mano_reglas()',"
   "'relevo_a_mano()']) f", ("valor", "false/false/false/false/false")),
]

# --- Turnos y fecha operativa (hora de Lima, UTC-5) ---
for ts, esperado, nombre in [
    ("2026-12-03 06:59:59-05", "2026-12-02 NOCTURNO", "06:59:59 pertenece al nocturno del día anterior"),
    ("2026-12-03 07:00:00-05", "2026-12-03 DIURNO",   "07:00 en punto inicia el diurno"),
    ("2026-12-03 18:59:59-05", "2026-12-03 DIURNO",   "18:59:59 sigue en diurno"),
    ("2026-12-03 19:00:00-05", "2026-12-03 NOCTURNO", "19:00 en punto inicia el nocturno"),
    ("2026-12-04 00:30:00-05", "2026-12-03 NOCTURNO", "00:30 cruza la medianoche: nocturno del día anterior"),
    ("2027-01-01 03:00:00-05", "2026-12-31 NOCTURNO", "cambio de año"),
    ("2026-12-04 05:00:00Z",   "2026-12-03 NOCTURNO", "entrada en UTC (00:00 Lima) es nocturno del día anterior"),
]:
    PRUEBAS.append((f"turno: {nombre}", "cecom_app",
                    f"SELECT fecha_operativa||' '||turno FROM turno_de('{ts}'::timestamptz)", ("valor", esperado)))

def ejecutar(nombre, rol, sql, esperado):
    rc, out, err = psql(rol, sql)
    tipo, val = esperado
    if tipo == "ok":
        return rc == 0, err
    if tipo == "error":
        return rc != 0 and val.lower() in err.lower(), (err or "no falló")
    return rc == 0 and out == val, f"obtuvo {out!r} {err}"

def prueba_concurrencia():
    """Dos sesiones escriben 150 registros cada una a la vez: la cadena debe quedar íntegra."""
    sql = ";".join([bit('{"c":1}')] * 150)
    hilos = [threading.Thread(target=psql, args=("cecom_app", sql)) for _ in range(2)]
    antes = int(psql("cecom_app", "SELECT count(*) FROM bitacora")[1])
    for h in hilos: h.start()
    for h in hilos: h.join()
    despues = int(psql("cecom_app", "SELECT count(*) FROM bitacora")[1])
    cadena = psql("cecom_app", "SELECT coalesce(bitacora_verificar_cadena()::text,'INTEGRA')")[1]
    return despues - antes == 300 and cadena == "INTEGRA", f"insertados={despues-antes} cadena={cadena}"

def prueba_alteracion():
    """Un superusuario apaga las protecciones y altera un registro: la verificación debe detectarlo."""
    victima = psql("cecom_app", "SELECT id FROM bitacora ORDER BY id OFFSET 1 LIMIT 1")[1]
    psql("postgres", "ALTER TABLE bitacora DISABLE TRIGGER bitacora_sin_update_delete;"
                     f"UPDATE bitacora SET detalle='{{\"nota\":\"alterado\"}}' WHERE id={victima};"
                     "ALTER TABLE bitacora ENABLE TRIGGER bitacora_sin_update_delete;")
    roto = psql("cecom_app", "SELECT bitacora_verificar_cadena()")[1]
    return roto == victima, f"esperado {victima}, detectado {roto!r}"

def prueba_borrado_final():
    """Un superusuario borra el ÚLTIMO registro: la verificación debe detectarlo (-1 o id roto)."""
    psql("postgres", "ALTER TABLE bitacora DISABLE TRIGGER bitacora_sin_update_delete;"
                     "DELETE FROM bitacora WHERE id=(SELECT max(id) FROM bitacora);"
                     "ALTER TABLE bitacora ENABLE TRIGGER bitacora_sin_update_delete;")
    r = psql("cecom_app", "SELECT bitacora_verificar_cadena()")[1]
    return r not in ("", None), f"resultado {r!r}"

def main():
    rc, _, err = psql("cecom_owner", FIX)
    if rc != 0:
        print("FALLÓ LA PREPARACIÓN:", err); sys.exit(2)
    total = ok = 0
    fallas = []
    for nombre, rol, sql, esperado in PRUEBAS:
        total += 1
        bien, info = ejecutar(nombre, rol, sql, esperado)
        ok += bien
        print(("PASA  " if bien else "FALLA ") + nombre)
        if not bien: fallas.append((nombre, info))
    for nombre, fn in [("concurrencia: 2 sesiones × 150 registros, cadena íntegra", prueba_concurrencia),
                       ("manipulación: alterar un registro se detecta", prueba_alteracion),
                       ("manipulación: borrar el último registro se detecta", prueba_borrado_final)]:
        total += 1
        bien, info = fn()
        ok += bien
        print(("PASA  " if bien else "FALLA ") + nombre)
        if not bien: fallas.append((nombre, info))
    print(f"\nRESULTADO BD: ejecutadas={total} pasaron={ok} fallaron={total-ok} saltadas=0")
    for n, i in fallas: print(f"  - {n}: {i[:300]}")
    sys.exit(0 if ok == total else 1)

main()
