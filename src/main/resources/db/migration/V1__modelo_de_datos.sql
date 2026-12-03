-- =====================================================================
-- V1 · Modelo de datos de la Fase 1 (CECOM SISOL)
-- Todas las horas se guardan en UTC (timestamptz). La hora de Lima se
-- calcula al mostrar. "fecha_operativa": el turno nocturno del día D
-- va de D 19:00 a D+1 07:00 (hora de Lima).
-- =====================================================================

CREATE EXTENSION IF NOT EXISTS pgcrypto;

-- ---------- Acceso y permisos ----------
CREATE TABLE zona (
    id      smallint PRIMARY KEY,
    codigo  text NOT NULL UNIQUE CHECK (codigo IN ('NORTE','SUR','ESTE','CENTRO')),
    nombre  text NOT NULL
);

CREATE TABLE rol (
    id      smallint PRIMARY KEY,
    codigo  text NOT NULL UNIQUE CHECK (codigo IN ('ADMIN','OPERADOR','SUPERVISOR','PANTALLA','AGENTE'))
);

CREATE TABLE permiso (
    id          smallint PRIMARY KEY,
    codigo      text NOT NULL UNIQUE CHECK (codigo ~ '^[A-Z_]{3,40}$'),
    descripcion text NOT NULL
);

-- alcance TODO = todas las zonas; ZONA = solo la zona del usuario.
CREATE TABLE rol_permiso (
    rol_id      smallint NOT NULL REFERENCES rol(id),
    permiso_id  smallint NOT NULL REFERENCES permiso(id),
    alcance     text NOT NULL CHECK (alcance IN ('TODO','ZONA')),
    PRIMARY KEY (rol_id, permiso_id)
);

CREATE TABLE usuario (
    id                   bigserial PRIMARY KEY,
    usuario              text NOT NULL CHECK (usuario ~ '^[a-z0-9._-]{3,40}$'),
    dni                  char(8) CHECK (dni ~ '^[0-9]{8}$'),
    nombre               text NOT NULL CHECK (length(nombre) BETWEEN 3 AND 120),
    celular              text CHECK (celular ~ '^9[0-9]{8}$'),
    rol_id               smallint NOT NULL REFERENCES rol(id),
    zona_id              smallint REFERENCES zona(id),
    estado               text NOT NULL DEFAULT 'ACTIVO' CHECK (estado IN ('ACTIVO','BLOQUEADO','BAJA')),
    hash_clave           text NOT NULL CHECK (hash_clave LIKE '$argon2id$%'),
    debe_cambiar_clave   boolean NOT NULL DEFAULT true,
    clave_temporal_vence timestamptz,
    intentos_fallidos    smallint NOT NULL DEFAULT 0 CHECK (intentos_fallidos >= 0),
    bloqueado_hasta      timestamptz,
    creado_en            timestamptz NOT NULL DEFAULT now(),
    actualizado_en       timestamptz NOT NULL DEFAULT now(),
    baja_en              timestamptz,
    version              integer NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX usuario_usuario_uq ON usuario (lower(usuario));
CREATE UNIQUE INDEX usuario_dni_uq ON usuario (dni) WHERE dni IS NOT NULL;

CREATE TABLE ingreso_historial (
    id                 bigserial PRIMARY KEY,
    usuario_id         bigint REFERENCES usuario(id),
    usuario_intentado  text NOT NULL CHECK (length(usuario_intentado) <= 60),
    ip                 inet,
    agente_navegador   text CHECK (length(agente_navegador) <= 300),
    resultado          text NOT NULL CHECK (resultado IN
                         ('EXITO','CLAVE_INCORRECTA','USUARIO_INEXISTENTE','BLOQUEADO','BAJA','LIMITE_FRECUENCIA','CIERRE','VENCIMIENTO')),
    hora               timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ingreso_historial_hora_ix ON ingreso_historial (hora);

-- Sesiones (Spring Session JDBC). Bloquear un usuario borra sus sesiones.
CREATE TABLE spring_session (
    primary_id            char(36) NOT NULL,
    session_id            char(36) NOT NULL,
    creation_time         bigint NOT NULL,
    last_access_time      bigint NOT NULL,
    max_inactive_interval integer NOT NULL,
    expiry_time           bigint NOT NULL,
    principal_name        varchar(100),
    CONSTRAINT spring_session_pk PRIMARY KEY (primary_id)
);
CREATE UNIQUE INDEX spring_session_ix1 ON spring_session (session_id);
CREATE INDEX spring_session_ix2 ON spring_session (expiry_time);
CREATE INDEX spring_session_ix3 ON spring_session (principal_name);
CREATE TABLE spring_session_attributes (
    session_primary_id char(36) NOT NULL,
    attribute_name     varchar(200) NOT NULL,
    attribute_bytes    bytea NOT NULL,
    CONSTRAINT spring_session_attributes_pk PRIMARY KEY (session_primary_id, attribute_name),
    CONSTRAINT spring_session_attributes_fk FOREIGN KEY (session_primary_id)
        REFERENCES spring_session(primary_id) ON DELETE CASCADE
);

-- ---------- Catálogo ----------
CREATE TABLE sede (
    id                     smallserial PRIMARY KEY,
    codigo                 text NOT NULL UNIQUE CHECK (codigo ~ '^S[0-9]{2,3}$'),
    nombre                 text NOT NULL CHECK (length(nombre) BETWEEN 2 AND 80),
    zona_id                smallint NOT NULL REFERENCES zona(id),
    direccion              text CHECK (length(direccion) <= 200),
    telefono               text CHECK (length(telefono) <= 30),
    -- Límites amplios de Perú; el servidor valida además Lima.
    latitud                numeric(9,6) NOT NULL CHECK (latitud BETWEEN -18.5 AND 0),
    longitud               numeric(9,6) NOT NULL CHECK (longitud BETWEEN -81.5 AND -68),
    radio_m                smallint NOT NULL DEFAULT 80 CHECK (radio_m BETWEEN 40 AND 300),
    latitud_original       numeric(9,6) NOT NULL,
    longitud_original      numeric(9,6) NOT NULL,
    radio_original         smallint NOT NULL DEFAULT 80 CHECK (radio_original BETWEEN 40 AND 300),
    dot_diurno_con_arma    smallint NOT NULL DEFAULT 0 CHECK (dot_diurno_con_arma >= 0),
    dot_diurno_sin_arma    smallint NOT NULL DEFAULT 0 CHECK (dot_diurno_sin_arma >= 0),
    dot_nocturno_con_arma  smallint NOT NULL DEFAULT 0 CHECK (dot_nocturno_con_arma >= 0),
    dot_nocturno_sin_arma  smallint NOT NULL DEFAULT 0 CHECK (dot_nocturno_sin_arma >= 0),
    verificado_en_campo    boolean NOT NULL DEFAULT false,
    activa                 boolean NOT NULL DEFAULT true,
    version                integer NOT NULL DEFAULT 0
);

-- Historial de geocerca: solo se agrega (ver V3).
CREATE TABLE sede_geocerca_historial (
    id              bigserial PRIMARY KEY,
    sede_id         smallint NOT NULL REFERENCES sede(id),
    latitud_antes   numeric(9,6) NOT NULL,
    longitud_antes  numeric(9,6) NOT NULL,
    radio_antes     smallint NOT NULL,
    latitud_nueva   numeric(9,6) NOT NULL,
    longitud_nueva  numeric(9,6) NOT NULL,
    radio_nuevo     smallint NOT NULL CHECK (radio_nuevo BETWEEN 40 AND 300),
    tipo            text NOT NULL CHECK (tipo IN ('EDICION','RESTAURAR_ORIGINAL','IMPORTACION')),
    usuario_id      bigint NOT NULL REFERENCES usuario(id),
    hora            timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE agente (
    id          bigserial PRIMARY KEY,
    dni         char(8) NOT NULL UNIQUE CHECK (dni ~ '^[0-9]{8}$'),
    nombres     text NOT NULL CHECK (length(nombres) BETWEEN 2 AND 80),
    apellidos   text NOT NULL CHECK (length(apellidos) BETWEEN 2 AND 80),
    celular     text CHECK (celular ~ '^9[0-9]{8}$'),
    zona_id     smallint NOT NULL REFERENCES zona(id),
    con_arma    boolean NOT NULL DEFAULT false,
    activo      boolean NOT NULL DEFAULT true,
    usuario_id  bigint UNIQUE REFERENCES usuario(id),
    creado_en   timestamptz NOT NULL DEFAULT now(),
    baja_en     timestamptz,
    version     integer NOT NULL DEFAULT 0
);

-- Asignación por turno. Un retén es una asignación de tipo RETEN de una zona (sin sede).
CREATE TABLE asignacion (
    id               bigserial PRIMARY KEY,
    agente_id        bigint NOT NULL REFERENCES agente(id),
    tipo             text NOT NULL CHECK (tipo IN ('TITULAR','RETEN')),
    sede_id          smallint REFERENCES sede(id),
    zona_id          smallint NOT NULL REFERENCES zona(id),
    fecha_operativa  date NOT NULL,
    turno            text NOT NULL CHECK (turno IN ('DIURNO','NOCTURNO')),
    inicio           timestamptz NOT NULL,
    fin              timestamptz NOT NULL,
    estado           text NOT NULL DEFAULT 'PROGRAMADA' CHECK (estado IN ('PROGRAMADA','DESPACHADO','CANCELADA')),
    sede_despacho_id smallint REFERENCES sede(id),
    creado_por       bigint REFERENCES usuario(id),
    creado_en        timestamptz NOT NULL DEFAULT now(),
    version          integer NOT NULL DEFAULT 0,
    CONSTRAINT asignacion_titular_con_sede CHECK ((tipo = 'TITULAR') = (sede_id IS NOT NULL)),
    CONSTRAINT asignacion_fin_despues      CHECK (fin > inicio),
    CONSTRAINT asignacion_unica UNIQUE (agente_id, fecha_operativa, turno)
);
CREATE INDEX asignacion_sede_turno_ix ON asignacion (sede_id, fecha_operativa, turno);
CREATE INDEX asignacion_reten_ix ON asignacion (zona_id, fecha_operativa, turno) WHERE tipo = 'RETEN';

-- ---------- Ubicación ----------
CREATE TABLE lectura_ubicacion (
    id              bigserial PRIMARY KEY,
    uuid            uuid NOT NULL UNIQUE,              -- evita duplicar reintentos
    agente_id       bigint NOT NULL REFERENCES agente(id),
    asignacion_id   bigint REFERENCES asignacion(id),
    latitud         numeric(9,6) NOT NULL CHECK (latitud BETWEEN -90 AND 90),
    longitud        numeric(9,6) NOT NULL CHECK (longitud BETWEEN -180 AND 180),
    precision_m     numeric(7,1) NOT NULL CHECK (precision_m >= 0),
    bateria         smallint CHECK (bateria BETWEEN 0 AND 100),
    hora_celular    timestamptz NOT NULL,
    hora_recepcion  timestamptz NOT NULL DEFAULT now(),
    distancia_m     numeric(9,1),
    estado          text CHECK (estado IN ('EN_PUESTO','EN_TRANSITO','FUERA_RANGO')),
    baja_confianza  boolean NOT NULL DEFAULT false,
    salto_imposible boolean NOT NULL DEFAULT false,
    hora_futura     boolean NOT NULL DEFAULT false,
    tardia          boolean NOT NULL DEFAULT false,
    origen          text NOT NULL DEFAULT 'APP' CHECK (origen IN ('APP','SIMULADOR'))
);
CREATE INDEX lectura_agente_hora_ix ON lectura_ubicacion (agente_id, hora_celular DESC);
CREATE INDEX lectura_recepcion_ix ON lectura_ubicacion (hora_recepcion);

-- Resumen vivo por agente (lo lee la consola y el televisor).
CREATE TABLE estado_agente_actual (
    agente_id                    bigint PRIMARY KEY REFERENCES agente(id),
    ultima_lectura_id            bigint REFERENCES lectura_ubicacion(id) ON DELETE SET NULL,
    hora_ultima_lectura          timestamptz,
    estado_gps                   text NOT NULL DEFAULT 'SIN_SENAL'
                                 CHECK (estado_gps IN ('EN_PUESTO','EN_TRANSITO','FUERA_RANGO','SIN_SENAL')),
    distancia_m                  numeric(9,1),
    precision_m                  numeric(7,1),
    bateria                      smallint,
    lecturas_fuera_consecutivas  smallint NOT NULL DEFAULT 0,
    actualizado_en               timestamptz NOT NULL DEFAULT now()
);

-- ---------- Relevo ----------
-- Un relevo por puesto (asignación titular). La sede está "cubierta"
-- cuando todos sus puestos del turno están validados o cubiertos.
CREATE TABLE relevo (
    id               bigserial PRIMARY KEY,
    asignacion_id    bigint NOT NULL UNIQUE REFERENCES asignacion(id),
    sede_id          smallint NOT NULL REFERENCES sede(id),
    fecha_operativa  date NOT NULL,
    turno            text NOT NULL CHECK (turno IN ('DIURNO','NOCTURNO')),
    estado           text NOT NULL DEFAULT 'PENDIENTE' CHECK (estado IN
                       ('PENDIENTE','VALIDADO','VALIDADO_CON_EXCEPCION','CUBIERTO_DOBLE_TURNO','CUBIERTO_RETEN')),
    lectura_id       bigint REFERENCES lectura_ubicacion(id) ON DELETE SET NULL,
    distancia_m      numeric(9,1),
    fase_al_validar  smallint CHECK (fase_al_validar BETWEEN 1 AND 3),
    validado_por     bigint REFERENCES usuario(id),
    validado_en      timestamptz,
    version          integer NOT NULL DEFAULT 0,
    CONSTRAINT relevo_validado_completo CHECK
      (estado = 'PENDIENTE' OR (validado_por IS NOT NULL AND validado_en IS NOT NULL))
);
CREATE INDEX relevo_sede_turno_ix ON relevo (sede_id, fecha_operativa, turno);

CREATE TABLE excepcion_relevo (
    id           bigserial PRIMARY KEY,
    relevo_id    bigint NOT NULL UNIQUE REFERENCES relevo(id),
    motivo       text NOT NULL CHECK (length(btrim(motivo)) BETWEEN 10 AND 500),
    operador_id  bigint NOT NULL REFERENCES usuario(id),
    distancia_m  numeric(9,1),
    lectura_id   bigint REFERENCES lectura_ubicacion(id) ON DELETE SET NULL,
    hora         timestamptz NOT NULL DEFAULT now()
);

-- ---------- Contingencias y horas extras ----------
CREATE TABLE contingencia (
    id                     bigserial PRIMARY KEY,
    tipo                   text NOT NULL CHECK (tipo IN ('DOBLE_TURNO','DESPACHO_RETEN')),
    relevo_id              bigint NOT NULL UNIQUE REFERENCES relevo(id),  -- un puesto, una contingencia
    sede_id                smallint NOT NULL REFERENCES sede(id),
    fecha_operativa        date NOT NULL,
    turno                  text NOT NULL CHECK (turno IN ('DIURNO','NOCTURNO')),
    agente_que_cubre_id    bigint NOT NULL REFERENCES agente(id),
    asignacion_reten_id    bigint REFERENCES asignacion(id),
    detalle                text CHECK (length(detalle) <= 500),
    creado_por             bigint NOT NULL REFERENCES usuario(id),
    hora                   timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT contingencia_reten_coherente CHECK ((tipo = 'DESPACHO_RETEN') = (asignacion_reten_id IS NOT NULL))
);

CREATE TABLE hora_extra (
    id               bigserial PRIMARY KEY,
    agente_id        bigint NOT NULL REFERENCES agente(id),
    fecha_operativa  date NOT NULL,
    turno            text NOT NULL CHECK (turno IN ('DIURNO','NOCTURNO')),
    horas            smallint NOT NULL CHECK (horas BETWEEN 1 AND 12),
    contingencia_id  bigint NOT NULL UNIQUE REFERENCES contingencia(id),
    creado_por       bigint NOT NULL REFERENCES usuario(id),
    hora             timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT hora_extra_unica UNIQUE (agente_id, fecha_operativa, turno)
);

-- ---------- Pulso nocturno ----------
CREATE TABLE pulso (
    id               bigserial PRIMARY KEY,
    uuid             uuid NOT NULL UNIQUE,
    agente_id        bigint NOT NULL REFERENCES agente(id),
    sede_id          smallint NOT NULL REFERENCES sede(id),
    fecha_operativa  date NOT NULL,
    ronda            time NOT NULL CHECK (ronda IN ('00:00','02:30','05:00')),
    hora_celular     timestamptz NOT NULL,
    hora_recepcion   timestamptz NOT NULL DEFAULT now(),
    lectura_id       bigint REFERENCES lectura_ubicacion(id) ON DELETE SET NULL,
    aceptado         boolean NOT NULL,
    motivo_rechazo   text CHECK (motivo_rechazo IN
                       ('FUERA_GEOCERCA','LECTURA_ANTIGUA','BAJA_PRECISION','SIN_LECTURA','FUERA_DE_VENTANA','SIN_ASIGNACION')),
    CONSTRAINT pulso_motivo_coherente CHECK (aceptado = (motivo_rechazo IS NULL))
);
CREATE UNIQUE INDEX pulso_aceptado_uq ON pulso (agente_id, fecha_operativa, ronda) WHERE aceptado;

-- ---------- Alertas y novedades ----------
CREATE TABLE alerta (
    id              bigserial PRIMARY KEY,
    tipo            text NOT NULL CHECK (tipo IN ('SEDE_SIN_RELEVO','FUERA_GEOCERCA','PULSO_OMITIDO','EMERGENCIA')),
    clave_unica     text NOT NULL UNIQUE,   -- ej. SEDE_SIN_RELEVO:S01:2026-12-03:DIURNO (evita duplicados)
    sede_id         smallint REFERENCES sede(id),
    agente_id       bigint REFERENCES agente(id),
    fecha_operativa date,
    turno           text CHECK (turno IN ('DIURNO','NOCTURNO')),
    inicio          timestamptz NOT NULL DEFAULT now(),
    fin             timestamptz,
    silenciada_por  bigint REFERENCES usuario(id),
    silenciada_en   timestamptz,
    CONSTRAINT alerta_silencio_completo CHECK ((silenciada_por IS NULL) = (silenciada_en IS NULL))
);
CREATE INDEX alerta_activas_ix ON alerta (inicio) WHERE fin IS NULL;

CREATE TABLE novedad (
    id              bigserial PRIMARY KEY,
    uuid            uuid NOT NULL UNIQUE,
    agente_id       bigint NOT NULL REFERENCES agente(id),
    sede_id         smallint REFERENCES sede(id),
    tipo            text NOT NULL CHECK (tipo IN ('NOVEDAD','EMERGENCIA')),
    texto           text NOT NULL CHECK (length(texto) BETWEEN 1 AND 1000),
    lectura_id      bigint REFERENCES lectura_ubicacion(id) ON DELETE SET NULL,
    hora_celular    timestamptz NOT NULL,
    hora_recepcion  timestamptz NOT NULL DEFAULT now()
);

-- ---------- Datos personales (Ley 29733) ----------
CREATE TABLE texto_consentimiento (
    version        text PRIMARY KEY CHECK (version ~ '^[0-9]+\.[0-9]+$'),
    texto          text NOT NULL,
    borrador_legal boolean NOT NULL DEFAULT true,
    vigente_desde  timestamptz
);

CREATE TABLE consentimiento (
    id          bigserial PRIMARY KEY,
    agente_id   bigint NOT NULL REFERENCES agente(id),
    version     text NOT NULL REFERENCES texto_consentimiento(version),
    aceptado    boolean NOT NULL,
    canal       text NOT NULL CHECK (canal IN ('APP','PAPEL')),
    hora        timestamptz NOT NULL DEFAULT now(),
    registrado_por bigint REFERENCES usuario(id)
);
CREATE INDEX consentimiento_agente_ix ON consentimiento (agente_id, hora DESC);

CREATE TABLE acceso_ubicacion_log (
    id         bigserial PRIMARY KEY,
    usuario_id bigint NOT NULL REFERENCES usuario(id),
    recurso    text NOT NULL CHECK (length(recurso) <= 80),  -- ej. MAPA, TELEMETRIA, EXPORT_UBICACIONES
    agente_id  bigint REFERENCES agente(id),
    sede_id    smallint REFERENCES sede(id),
    zona_id    smallint REFERENCES zona(id),
    hora       timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX acceso_ubicacion_hora_ix ON acceso_ubicacion_log (hora);

-- ---------- Configuración, integración e importación ----------
CREATE TABLE configuracion (
    clave          text PRIMARY KEY CHECK (clave ~ '^[a-z0-9_.]{3,60}$'),
    valor          text NOT NULL,
    tipo           text NOT NULL CHECK (tipo IN ('ENTERO','DECIMAL','TEXTO','HORA')),
    minimo         numeric,
    maximo         numeric,
    descripcion    text NOT NULL,
    actualizado_por bigint REFERENCES usuario(id),
    actualizado_en timestamptz NOT NULL DEFAULT now(),
    version        integer NOT NULL DEFAULT 0
);

-- Tabla de salida (outbox) hacia n8n: se envía con firma HMAC y reintentos.
CREATE TABLE evento_salida (
    id              uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tipo            text NOT NULL CHECK (tipo IN
                      ('SEDE_SIN_RELEVO','AGENTE_FUERA_GEOCERCA','PULSO_OMITIDO','EMERGENCIA','PARTE_LISTO','RETEN_DESPACHADO')),
    payload         jsonb NOT NULL,
    creado_en       timestamptz NOT NULL DEFAULT now(),
    intentos        smallint NOT NULL DEFAULT 0,
    proximo_intento timestamptz NOT NULL DEFAULT now(),
    enviado_en      timestamptz,
    ultimo_error    text CHECK (length(ultimo_error) <= 500)
);
CREATE INDEX evento_pendiente_ix ON evento_salida (proximo_intento) WHERE enviado_en IS NULL;

CREATE TABLE importacion (
    id              bigserial PRIMARY KEY,
    tipo            text NOT NULL CHECK (tipo IN ('SEDES','AGENTES','ASIGNACIONES')),
    archivo_nombre  text NOT NULL CHECK (length(archivo_nombre) <= 120),
    archivo_sha256  char(64) NOT NULL,
    usuario_id      bigint NOT NULL REFERENCES usuario(id),
    filas_total     integer NOT NULL CHECK (filas_total BETWEEN 0 AND 500),
    filas_ok        integer NOT NULL,
    filas_error     integer NOT NULL,
    errores         jsonb NOT NULL DEFAULT '[]'::jsonb,
    estado          text NOT NULL DEFAULT 'VISTA_PREVIA' CHECK (estado IN ('VISTA_PREVIA','CONFIRMADA','DESCARTADA')),
    creado_en       timestamptz NOT NULL DEFAULT now()
);
