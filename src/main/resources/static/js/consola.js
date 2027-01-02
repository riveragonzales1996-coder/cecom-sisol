'use strict';
(function () {
  const N = CECOM.nodo;
  const ROLES = { ADMIN: 'Administrador', OPERADOR: 'Operador', SUPERVISOR: 'Supervisor', PANTALLA: 'Pantalla (televisor)' };
  const ZONAS = { NORTE: 'Norte', SUR: 'Sur', ESTE: 'Este', CENTRO: 'Centro' };
  const VISTAS = ['inicio', 'relevos', 'reportes', 'ocurrencias', 'mapa', 'programacion', 'tareo', 'solicitudes', 'parte', 'bitacora', 'simulador', 'usuarios', 'configuracion', 'clave'];
  let yo = null;
  let vistaActual = null;
  let conSimulador = false;

  function porId(id) { return document.getElementById(id); }

  /* Texto normal de «Mi clave» (el de la página), para restaurarlo tras dejar la clave temporal. */
  const TEXTO_CLAVE = porId('clave-motivo').textContent;

  function irAlIngreso() { if (typeof SEMANA !== 'undefined') { SEMANA.olvidar(); } window.location.replace('/ingreso.html'); }

  /* Hallazgo 282: si el servidor no contesta, una franja fija lo dice arriba de todas las pantallas,
     con la hora (de esta PC) del primer fallo. Antes la consola seguía mostrando lo viejo sin avisar. */
  function marcarConexion(hay) {
    const franja = porId('aviso-conexion');
    if (hay) { franja.hidden = true; franja.textContent = ''; return; }
    if (!franja.hidden) { return; } // ya está puesta: se conserva la hora del primer fallo
    const hora = new Date().toLocaleTimeString('es-PE', { timeZone: 'America/Lima', hour: '2-digit', minute: '2-digit', hourCycle: 'h23' });
    franja.textContent = 'Sin conexión con el servidor desde las ' + hora + '. Lo que ves puede estar desactualizado.';
    franja.hidden = false;
  }

  /* Toda llamada pasa por aquí: si la sesión venció o fue cerrada, se vuelve al ingreso. */
  async function pedir(metodo, ruta, cuerpo) {
    let r;
    try {
      r = await CECOM.api(metodo, ruta, cuerpo);
    } catch (e) {
      marcarConexion(false);
      throw e; // el mismo error: cada pantalla sigue haciendo lo suyo (hallazgo 174)
    }
    if (r.estado === 401) { irAlIngreso(); throw new Error('sin sesion'); }
    // 502, 503 y 504: contesta la puerta de entrada (Caddy), pero el sistema está caído. Cualquier
    // respuesta del sistema por debajo de 500 (también un «no») prueba que hay conexión.
    if (r.estado === 502 || r.estado === 503 || r.estado === 504) { marcarConexion(false); }
    else if (r.estado < 500) { marcarConexion(true); }
    return r;
  }

  function avisar(id, texto, clase) {
    const e = porId(id);
    e.textContent = texto || '';
    e.className = clase || 'aviso';
    e.hidden = !texto;
  }

  function mostrar(vista) {
    vistaActual = vista;
    for (const v of VISTAS) { porId('vista-' + v).hidden = v !== vista; }
    for (const b of porId('menu').querySelectorAll('button')) {
      b.setAttribute('aria-pressed', b.dataset.vista === vista ? 'true' : 'false');
    }
    avisar('aviso-general', '');
    // Cada cambio de pestaña consulta al servidor: si la sesión se cerró (por ejemplo, el
    // administrador bloqueó a esta persona), la pantalla vuelve al ingreso en ese mismo clic.
    cargarTurno();
    if (vista === 'usuarios') { cargarUsuarios(); }
    OPERACION.mostrar(vista);
    MAPA.mostrar(vista);
    PROGRAMACION.mostrar(vista).catch(function () { /* sin sesión: ya se redirigió */ });
    TAREO.mostrar(vista);
    REPORTES.mostrar(vista).catch(function () { /* sin sesión: ya se redirigió */ });
    OCURRENCIAS.mostrar(vista).catch(function () { /* sin sesión: ya se redirigió */ });
    CONFIGURACION.mostrar(vista).catch(function () { /* sin sesión: ya se redirigió */ });
    PARTE.mostrar(vista).catch(function () { /* sin sesión: ya se redirigió */ });
    MURO.mostrar(vista).catch(function () { /* sin sesión: ya se redirigió */ });
  }

  function armarMenu() {
    const menu = porId('menu');
    CECOM.vaciar(menu);
    const p = function (x) { return yo.permisos.indexOf(x) >= 0; };
    const opciones = [['inicio', 'Inicio', true], ['relevos', 'Sedes y relevos', p('SEDES_VER')], ['reportes', 'Reportes y alertas', p('PULSO_VER')], ['ocurrencias', 'Ocurrencias', p('PULSO_VER')], ['mapa', 'Mapa', p('MAPA_VER')], ['programacion', 'Programación', p('PERSONAL_GESTIONAR') || p('PROGRAMACION_VER')], ['tareo', 'Tareo', p('TAREO_VER')], ['solicitudes', 'Solicitudes', p('SEDES_VER')],
      ['parte', 'Parte diario', p('PARTE_VER')], ['bitacora', 'Bitácora', p('BITACORA_VER')], ['simulador', 'Simulador', conSimulador], ['usuarios', 'Usuarios', p('USUARIOS_GESTIONAR')], ['configuracion', 'Configuración', p('CONFIG_EDITAR')], ['clave', 'Mi clave', true]];
    for (const o of opciones) {
      if (!o[2]) { continue; }
      menu.appendChild(N('button', { type: 'button', clase: 'boton-2', 'data-vista': o[0], 'aria-pressed': 'false', texto: o[1], alClic: function () { mostrar(o[0]); } }));
    }
  }

  async function cargarTurno() {
    try {
      const r = await pedir('GET', '/api/v1/hora');
      if (r.bien && r.datos) {
        const hora = new Date(r.datos.ahora).toLocaleTimeString('es-PE', { timeZone: 'America/Lima', hour: '2-digit', minute: '2-digit' });
        porId('turno').textContent = 'Hora del servidor (Lima): ' + hora + ' · Turno: ' + r.datos.turno.toLowerCase() + ' · ' + r.datos.fechaOperativa.split('-').reverse().join('/');
      }
    } catch (e) { /* ya se redirigió al ingreso o no hay red: se reintenta en el próximo ciclo */ }
    revisarDisco().catch(function () { /* se reintenta en el próximo ciclo */ });
  }

  // D240: el administrador ve un aviso cuando el disco del servidor se va llenando.
  async function revisarDisco() {
    const caja = porId('aviso-disco');
    if (!yo || yo.permisos.indexOf('CONFIG_EDITAR') < 0) { caja.hidden = true; return; }
    const r = await pedir('GET', '/api/v1/sistema/disco');
    if (!r.bien || !r.datos || (r.datos.nivel !== 'AVISO' && r.datos.nivel !== 'URGENTE')) { caja.hidden = true; return; }
    caja.textContent = (r.datos.nivel === 'URGENTE' ? 'URGENTE: el disco del servidor está casi lleno (' : 'El disco del servidor se está llenando (')
      + r.datos.ocupado + ' % ocupado, quedan ' + r.datos.libreGb + ' GB de ' + r.datos.totalGb + '). Con el disco lleno el sistema se detiene: hay que ampliar el disco o liberar espacio.';
    caja.hidden = false;
  }

  // ------------------------------------------------------------ mi clave
  async function guardarClave(evento) {
    evento.preventDefault();
    const actual = porId('clave-actual').value;
    const nueva = porId('clave-nueva').value;
    const repetida = porId('clave-repetida').value;
    if (nueva !== repetida) { avisar('clave-aviso', 'La clave nueva y su repetición no coinciden.', 'aviso-error'); return; }
    const r = await pedir('POST', '/api/v1/sesion/clave', { actual: actual, nueva: nueva });
    porId('form-clave').reset();
    if (!r.bien) { avisar('clave-aviso', (r.datos && r.datos.mensaje) || 'No se pudo cambiar la clave.', 'aviso-error'); return; }
    avisar('clave-aviso', 'Clave cambiada. Úsala desde tu próximo ingreso.', 'aviso-bien');
    if (yo.debeCambiarClave) {
      try {
        await iniciar();
      } catch (e) {
        // Se cortó la red justo ahora: la clave ya cambió; el menú aparece solo al volver (hallazgo 282).
        if (!(e && e.message === 'sin sesion')) { window.setTimeout(arrancar, 10000); }
        return;
      }
      avisar('clave-aviso', '');
      avisar('aviso-general', 'Clave cambiada. Ya puedes usar el sistema.', 'aviso-bien');
    }
  }

  // ------------------------------------------------------------ usuarios
  function chipEstado(u) {
    if (u.estado === 'BAJA') { return N('span', { clase: 'chip chip-baja', texto: 'De baja' }); }
    if (u.estado === 'BLOQUEADO') { return N('span', { clase: 'chip chip-bloqueado', texto: 'Bloqueado' }); }
    if (u.bloqueadoPorIntentos) { return N('span', { clase: 'chip chip-bloqueado', texto: 'Bloqueado por intentos' }); }
    if (u.debeCambiarClave) { return N('span', { clase: 'chip chip-pendiente', texto: 'Clave temporal pendiente' }); }
    return N('span', { clase: 'chip chip-activo', texto: 'Activo' });
  }

  async function accion(ruta, pregunta) {
    if (pregunta && !window.confirm(pregunta)) { return; }
    const r = await pedir('POST', ruta);
    if (!r.bien) { avisar('usuarios-aviso', (r.datos && r.datos.mensaje) || 'No se pudo completar la acción.', 'aviso-error'); return; }
    if (r.datos && r.datos.claveTemporal) { mostrarClave(r.datos); }
    else { avisar('usuarios-aviso', (r.datos && r.datos.mensaje) || 'Hecho.', 'aviso-bien'); }
    await cargarUsuarios();
  }

  function mostrarClave(d) {
    const caja = porId('clave-entregada');
    CECOM.vaciar(caja);
    caja.appendChild(N('strong', { texto: 'Clave temporal de ' + d.usuario + ' (se muestra solo esta vez):' }));
    caja.appendChild(N('code', { texto: d.claveTemporal }));
    caja.appendChild(N('span', { texto: 'Vence en ' + d.venceEnMinutos + ' minutos. Entrégasela en persona o por teléfono; deberá cambiarla al ingresar.' }));
    caja.appendChild(N('button', { type: 'button', clase: 'boton-2', texto: 'Ya la entregué: ocultar', alClic: function () { CECOM.vaciar(caja); caja.hidden = true; } }));
    caja.hidden = false;
    avisar('usuarios-aviso', '');
  }

  function selector(valores, elegido) {
    const s = N('select', {});
    for (const k of Object.keys(valores)) {
      const o = N('option', { value: k, texto: valores[k] });
      if (k === elegido) { o.selected = true; }
      s.appendChild(o);
    }
    return s;
  }

  /* D217: un supervisor puede tener varias zonas (el de noche, las cuatro). La primera marcada, en
     el orden Norte, Sur, Este, Centro, queda como principal. */
  function zonasMarcadas(caja) {
    return Array.from(caja.querySelectorAll('input[type=checkbox]')).filter(function (x) { return x.checked; }).map(function (x) { return x.value; });
  }
  function cuerpoZonas(lista) { return { zona: lista.length ? lista[0] : null, otrasZonas: lista.slice(1) }; }
  function casillasZonas(elegidas, etiqueta) {
    const caja = N('span', { clase: 'zonas', role: 'group', 'aria-label': etiqueta });
    for (const k of Object.keys(ZONAS)) {
      const x = N('input', { type: 'checkbox', value: k });
      x.checked = elegidas.indexOf(k) >= 0;
      caja.appendChild(N('label', {}, [x, ' ' + ZONAS[k]]));
    }
    return caja;
  }
  function textoZonas(u) {
    const todas = (u.zona ? [u.zona] : []).concat(u.otrasZonas || []);
    if (!todas.length) { return '—'; }
    if (todas.length === 4) { return 'Las cuatro'; }
    return todas.map(function (z) { return ZONAS[z] || z; }).join(', ');
  }

  function filaUsuario(u) {
    const acciones = N('div', { clase: 'acciones' });
    const esYo = u.usuario === yo.usuario;
    if (u.estado !== 'BAJA') {
      if (u.estado === 'BLOQUEADO' || u.bloqueadoPorIntentos) {
        acciones.appendChild(N('button', { type: 'button', clase: 'boton-2', texto: 'Desbloquear', alClic: function () { accion('/api/v1/usuarios/' + u.id + '/desbloquear'); } }));
      }
      if (u.estado === 'ACTIVO' && !esYo) {
        acciones.appendChild(N('button', { type: 'button', clase: 'boton-2', texto: 'Bloquear', alClic: function () { accion('/api/v1/usuarios/' + u.id + '/bloquear', '¿Bloquear a ' + u.usuario + '? Sus sesiones se cierran ahora.'); } }));
      }
      acciones.appendChild(N('button', { type: 'button', clase: 'boton-2', texto: 'Clave temporal', alClic: function () { accion('/api/v1/usuarios/' + u.id + '/clave-temporal', '¿Crear una clave temporal para ' + u.usuario + '? La clave que tiene ahora dejará de servir.'); } }));
      if (!esYo) {
        const rol = selector(ROLES, u.rol);
        const zona = casillasZonas((u.zona ? [u.zona] : ['NORTE']).concat(u.otrasZonas || []), 'Zonas de ' + u.usuario);
        zona.hidden = u.rol !== 'SUPERVISOR';
        rol.setAttribute('aria-label', 'Rol de ' + u.usuario);
        rol.addEventListener('change', function () { zona.hidden = rol.value !== 'SUPERVISOR'; });
        acciones.appendChild(rol);
        acciones.appendChild(zona);
        acciones.appendChild(N('button', { type: 'button', clase: 'boton-2', texto: 'Guardar rol', alClic: async function () {
          const z = rol.value === 'SUPERVISOR' ? cuerpoZonas(zonasMarcadas(zona)) : { zona: null, otrasZonas: [] };
          const r = await pedir('PUT', '/api/v1/usuarios/' + u.id + '/rol', { rol: rol.value, zona: z.zona, otrasZonas: z.otrasZonas });
          avisar('usuarios-aviso', (r.datos && r.datos.mensaje) || (r.bien ? 'Hecho.' : 'No se pudo cambiar el rol.'), r.bien ? 'aviso-bien' : 'aviso-error');
          await cargarUsuarios();
        } }));
        acciones.appendChild(N('button', { type: 'button', clase: 'boton-2 boton-peligro', texto: 'Dar de baja', alClic: function () { accion('/api/v1/usuarios/' + u.id + '/baja', '¿Dar de baja a ' + u.usuario + '? Ya no podrá ingresar. Su historial se conserva.'); } }));
      }
    }
    return N('tr', {}, [
      N('td', {}, [N('strong', { texto: u.usuario })]),
      N('td', { texto: u.nombre }),
      N('td', { texto: ROLES[u.rol] || u.rol }),
      N('td', { texto: textoZonas(u) }),
      N('td', {}, [chipEstado(u)]),
      N('td', { texto: u.ultimoIngreso || 'Nunca' }),
      N('td', {}, [acciones])
    ]);
  }

  async function cargarUsuarios() {
    const r = await pedir('GET', '/api/v1/usuarios');
    const cuerpo = porId('usuarios-filas');
    CECOM.vaciar(cuerpo);
    if (!r.bien) { avisar('usuarios-aviso', 'No se pudo leer la lista de usuarios.', 'aviso-error'); return; }
    for (const u of r.datos) { cuerpo.appendChild(filaUsuario(u)); }
  }

  async function crearUsuario(evento) {
    evento.preventDefault();
    const rol = porId('nuevo-rol').value;
    const z = rol === 'SUPERVISOR' ? cuerpoZonas(zonasMarcadas(porId('nuevo-zonas'))) : { zona: null, otrasZonas: [] };
    const r = await pedir('POST', '/api/v1/usuarios', {
      usuario: porId('nuevo-usuario').value.trim().toLowerCase(),
      nombre: porId('nuevo-nombre').value.trim(),
      rol: rol,
      zona: z.zona,
      otrasZonas: z.otrasZonas
    });
    if (!r.bien) { avisar('usuarios-aviso', (r.datos && r.datos.mensaje) || 'No se pudo crear el usuario.', 'aviso-error'); return; }
    porId('form-usuario').reset();
    porId('nuevo-zona-campo').hidden = true;
    mostrarClave(r.datos);
    await cargarUsuarios();
  }

  // ------------------------------------------------------------ arranque
  async function iniciar() {
    const r = await pedir('GET', '/api/v1/sesion/yo');
    // Con el sistema caído o reiniciando no se sabe si hay sesión: se reintenta (arrancar), no se
    // manda al ingreso a quien ya había entrado.
    if (r.estado >= 500) { throw new Error('servidor no disponible'); }
    if (!r.bien) { irAlIngreso(); return; }
    yo = r.datos;
    // D219: horario de los turnos vigente hoy, para los textos de todas las pantallas.
    const h = await pedir('GET', '/api/v1/horario-turnos');
    if (h.bien) { CECOM.horario.dia = h.datos.dia; CECOM.horario.noche = h.datos.noche; }
    // Hallazgo 172: el supervisor con varias zonas (D217) ve todas.
    const zonas = yo.zonas && yo.zonas.length > 1
      ? ' · Zonas ' + yo.zonas.map(function (z) { return ZONAS[z] || z; }).join(', ')
      : (yo.zona ? ' · Zona ' + ZONAS[yo.zona] : '');
    porId('quien').textContent = yo.usuario + ' · ' + (ROLES[yo.rol] || yo.rol) + zonas;
    porId('saludo').textContent = 'Hola, ' + yo.nombre + '. Entraste como ' + (ROLES[yo.rol] || yo.rol) + '.';
    if (yo.debeCambiarClave) {
      // Con clave temporal no se puede usar nada más hasta cambiarla.
      CECOM.vaciar(porId('menu'));
      for (const v of VISTAS) { porId('vista-' + v).hidden = v !== 'clave'; }
      porId('clave-motivo').textContent = 'Entraste con una clave temporal. Antes de continuar debes elegir tu propia clave: al menos 12 caracteres. Una frase larga que recuerdes es mejor que una clave corta y complicada.';
      porId('turno').textContent = 'Cambia tu clave para continuar';
      return;
    }
    // Ya no tiene clave temporal: el texto de «Mi clave» vuelve a ser el de siempre.
    porId('clave-motivo').textContent = TEXTO_CLAVE;
    // El simulador solo existe en la PC de pruebas: si el servidor no lo tiene, la pestaña no aparece.
    conSimulador = false;
    if (yo.permisos.indexOf('ASIGNACIONES_EDITAR') >= 0) {
      const s = await pedir('GET', '/api/v1/simulador/estado');
      conSimulador = s.bien;
    }
    armarMenu();
    revisarDisco().catch(function () { /* se reintenta en el próximo ciclo */ });
    REPORTES.contar().catch(function () { /* sin sesión */ });
    EMERGENCIA.cargar().catch(function () { /* sin sesión */ });
    OCURRENCIAS.contar().catch(function () { /* sin sesión */ });
    // D231: quien ve el muro entra a Inicio (lo que mandan los agentes); si no, a Sedes y relevos.
    const inicial = yo.permisos.indexOf('PULSO_VER') >= 0 || yo.permisos.indexOf('SEDES_VER') < 0 ? 'inicio' : 'relevos';
    mostrar(!vistaActual || vistaActual === 'clave' ? inicial : vistaActual);
  }

  /* Hallazgo 173: solo se va a la pantalla de ingreso si el servidor de verdad cerró la sesión. Si
     no (sin red o servidor reiniciando), la sesión sigue abierta en esta PC y hay que decirlo. */
  porId('salir').addEventListener('click', async function () {
    const b = porId('salir');
    // «Editar su semana» con días sin guardar: se pregunta (D288). Si semana.js no cargó, «Salir» funciona igual (D289).
    if (b.disabled || (typeof SEMANA !== 'undefined' && !SEMANA.puedeCerrar())) { return; }
    b.disabled = true;
    let cerrada = false;
    try {
      const r = await CECOM.api('POST', '/api/v1/sesion/salir');
      cerrada = r.bien || r.estado === 401;
    } catch (e) {
      cerrada = false;
    } finally {
      b.disabled = false;
    }
    if (cerrada) { irAlIngreso(); return; }
    avisar('aviso-general', 'No se pudo cerrar la sesión: revisa la conexión y vuelve a pulsar «Salir». Mientras tanto, tu sesión sigue abierta en esta computadora.', 'aviso-error');
  });
  OPERACION.iniciar({ pedir: pedir, avisar: avisar, yo: function () { return yo; } });
  MAPA.iniciar({ pedir: pedir, avisar: avisar, yo: function () { return yo; } });
  PROGRAMACION.iniciar({ pedir: pedir, avisar: avisar, yo: function () { return yo; } });
  TAREO.iniciar({ pedir: pedir, avisar: avisar, yo: function () { return yo; } });
  COBERTURA.iniciar({ pedir: pedir, avisar: avisar, yo: function () { return yo; } });
  REPORTES.iniciar({ pedir: pedir, avisar: avisar, yo: function () { return yo; } });
  EMERGENCIA.iniciar({
    pedir: pedir, avisar: avisar, yo: function () { return yo; },
    verEnMapa: function (lat, lon, precision, texto) { MAPA.verEmergencia(lat, lon, precision, texto); mostrar('mapa'); }
  });
  OCURRENCIAS.iniciar({ pedir: pedir, avisar: avisar, yo: function () { return yo; } });
  CONFIGURACION.iniciar({ pedir: pedir, avisar: avisar, yo: function () { return yo; } });
  PARTE.iniciar({ pedir: pedir, avisar: avisar, yo: function () { return yo; } });
  MURO.iniciar({ pedir: pedir, avisar: avisar, yo: function () { return yo; } });
  porId('form-clave').addEventListener('submit', guardarClave);
  porId('form-usuario').addEventListener('submit', crearUsuario);
  porId('nuevo-rol').addEventListener('change', function () { porId('nuevo-zona-campo').hidden = porId('nuevo-rol').value !== 'SUPERVISOR'; });
  window.setInterval(function () { if (yo && !yo.debeCambiarClave) { cargarTurno(); } }, 60000);
  /* Hallazgo 282: si la red falla justo al abrir la consola, se reintenta sola cada 10 segundos.
     Antes quedaba sin menú (y ahora con la franja puesta) hasta recargar la página a mano. */
  function arrancar() {
    iniciar().catch(function (e) {
      if (e && e.message === 'sin sesion') { return; } // ya se redirigió al ingreso
      window.setTimeout(arrancar, 10000);
    });
  }
  arrancar();
})();
