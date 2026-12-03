-- =====================================================================
-- V4 · Datos base: zonas, roles, permisos, matriz rol × permiso,
-- configuración y texto de consentimiento (borrador legal).
-- NO crea usuarios: el primer ADMIN se crea al arrancar, desde variables
-- de entorno, con cambio obligatorio de clave.
-- =====================================================================

INSERT INTO zona (id, codigo, nombre) VALUES
  (1,'NORTE','Zona Norte'), (2,'SUR','Zona Sur'), (3,'ESTE','Zona Este'), (4,'CENTRO','Zona Centro');

INSERT INTO rol (id, codigo) VALUES
  (1,'ADMIN'), (2,'OPERADOR'), (3,'SUPERVISOR'), (4,'PANTALLA'), (5,'AGENTE');

INSERT INTO permiso (id, codigo, descripcion) VALUES
  ( 1,'CONSOLA_VER',            'Entrar a la consola'),
  ( 2,'SEDES_VER',              'Ver sedes, relevos e indicadores'),
  ( 3,'MAPA_VER',               'Ver el mapa'),
  ( 4,'TELEMETRIA_VER',         'Ver ubicación, distancia, precisión y batería de agentes'),
  ( 5,'DATOS_PERSONALES_VER',   'Ver DNI y celular de agentes'),
  ( 6,'BITACORA_VER',           'Ver bitácora'),
  ( 7,'BITACORA_ESCRIBIR',      'Escribir notas en bitácora'),
  ( 8,'BITACORA_ANULAR',        'Anular un registro (crea uno nuevo con motivo)'),
  ( 9,'RELEVO_VALIDAR',         'Validar relevos'),
  (10,'RELEVO_EXCEPCION',       'Validar relevo fuera de geocerca con motivo'),
  (11,'CONTINGENCIA_REGISTRAR', 'Registrar doble turno'),
  (12,'HORAS_EXTRA_REGISTRAR',  'Registrar horas extras'),
  (13,'RETEN_DESPACHAR',        'Despachar retén'),
  (14,'ALERTA_SILENCIAR',       'Silenciar alarma (queda en bitácora)'),
  (15,'PULSO_VER',              'Ver pulso nocturno'),
  (16,'PING_GLOBAL',            'Solicitar ubicación a las apps'),
  (17,'PARTE_VER',              'Ver y copiar el parte diario'),
  (18,'EXPORTAR',               'Exportar a Excel (sin usuarios)'),
  (19,'EXPORTAR_USUARIOS',      'Exportar usuarios (sin contraseñas)'),
  (20,'GEOCERCA_EDITAR',        'Editar pin, coordenadas y radio de geocerca'),
  (21,'USUARIOS_GESTIONAR',     'Crear, bloquear, reactivar, dar de baja y restablecer claves'),
  (22,'ASIGNACIONES_EDITAR',    'Editar asignaciones y retenes'),
  (23,'CONFIG_EDITAR',          'Editar configuración y matriz de permisos'),
  (24,'IMPORTAR',               'Importar sedes y agentes desde Excel'),
  (25,'TV_VER',                 'Ver el modo televisor');

-- ADMIN: todo, todas las zonas.
INSERT INTO rol_permiso SELECT 1, id, 'TODO' FROM permiso;

-- OPERADOR (por confirmar con el usuario; configurable).
INSERT INTO rol_permiso SELECT 2, id, 'TODO' FROM permiso WHERE codigo IN
 ('CONSOLA_VER','SEDES_VER','MAPA_VER','TELEMETRIA_VER','DATOS_PERSONALES_VER','BITACORA_VER',
  'BITACORA_ESCRIBIR','RELEVO_VALIDAR','RELEVO_EXCEPCION','CONTINGENCIA_REGISTRAR',
  'HORAS_EXTRA_REGISTRAR','RETEN_DESPACHAR','ALERTA_SILENCIAR','PULSO_VER','PING_GLOBAL',
  'PARTE_VER','EXPORTAR','TV_VER');

-- SUPERVISOR: solo lectura y solo su zona.
INSERT INTO rol_permiso SELECT 3, id, 'ZONA' FROM permiso WHERE codigo IN
 ('CONSOLA_VER','SEDES_VER','MAPA_VER','TELEMETRIA_VER','DATOS_PERSONALES_VER','BITACORA_VER',
  'PULSO_VER','PARTE_VER','EXPORTAR');

-- PANTALLA: solo el televisor. Sin DNI, sin celulares, sin exportar.
INSERT INTO rol_permiso SELECT 4, id, 'TODO' FROM permiso WHERE codigo IN ('TV_VER');

-- AGENTE: ningún permiso de consola (usará la app en la Fase 2).

INSERT INTO configuracion (clave, valor, tipo, minimo, maximo, descripcion) VALUES
  ('turno.diurno.inicio',          '07:00', 'HORA',    NULL, NULL, 'Inicio del turno diurno (hora de Lima)'),
  ('turno.nocturno.inicio',        '19:00', 'HORA',    NULL, NULL, 'Inicio del turno nocturno (hora de Lima)'),
  ('geocerca.radio_defecto_m',     '80',    'ENTERO',  40,   300,  'Radio por defecto de la geocerca'),
  ('gps.factor_transito',          '3',     'DECIMAL', 1.5,  10,   'En tránsito hasta este múltiplo del radio'),
  ('gps.sin_senal_min',            '5',     'ENTERO',  1,    60,   'Minutos sin lectura para SIN_SEÑAL'),
  ('gps.precision_max_m',          '50',    'ENTERO',  5,    500,  'Lecturas peores son de baja confianza'),
  ('gps.lecturas_fuera_alerta',    '2',     'ENTERO',  1,    10,   'Lecturas fuera consecutivas antes de alertar'),
  ('gps.velocidad_max_kmh',        '200',   'ENTERO',  20,   1000, 'Velocidad que marca salto imposible'),
  ('gps.hora_futura_max_min',      '2',     'ENTERO',  0,    30,   'Tolerancia de hora futura del celular'),
  ('gps.lectura_tardia_min',       '5',     'ENTERO',  1,    120,  'Lectura que llega con este retraso se marca tardía'),
  ('pulso.tolerancia_min',         '10',    'ENTERO',  1,    60,   'Minutos sin pulso antes de alarma'),
  ('pulso.lectura_max_edad_min',   '3',     'ENTERO',  1,    30,   'Edad máxima de la lectura que respalda un pulso'),
  ('seguridad.intentos_bloqueo',   '5',     'ENTERO',  3,    10,   'Intentos fallidos antes de bloquear'),
  ('seguridad.bloqueo_min',        '15',    'ENTERO',  1,    1440, 'Minutos de bloqueo'),
  ('seguridad.inactividad_min',    '15',    'ENTERO',  5,    120,  'Cierre de sesión por inactividad (consola)'),
  ('seguridad.clave_temporal_min', '60',    'ENTERO',  10,   1440, 'Vigencia de la clave temporal'),
  ('datos.retencion_ubicacion_dias','90',   'ENTERO',  1,    3650, 'Días que se guardan las lecturas de ubicación');

INSERT INTO texto_consentimiento (version, texto, borrador_legal) VALUES
 ('0.1',
  'BORRADOR PARA REVISIÓN LEGAL. SISOL registrará la ubicación de su celular solo durante su turno asignado, '
  || 'con la finalidad de verificar su presencia en el puesto y su seguridad. Los datos se guardan 90 días y '
  || 'solo los ve personal autorizado. Puede ejercer sus derechos de acceso, rectificación, cancelación y '
  || 'oposición (Ley 29733) ante [ÁREA RESPONSABLE – COMPLETAR]. [TEXTO A VALIDAR POR ABOGADO].',
  true);
