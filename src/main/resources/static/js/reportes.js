'use strict';
/* Reportes periódicos de los agentes y sus alarmas (fase F1.7, D61). La consola solo muestra: las
   rondas, quién cumplió y qué alarmas hay las decide el SERVIDOR con su hora. Todo texto entra con
   textContent (CECOM.nodo). */
const REPORTES = (function () {
  const N = CECOM.nodo;
  const ZONAS = { NORTE: 'Norte', SUR: 'Sur', ESTE: 'Este', CENTRO: 'Centro' };
  const TURNOS = { DIURNO: 'día', NOCTURNO: 'noche' };
  const CELDAS = { CUMPLIDA: ['✔', 'chip-activo', 'Se reportó'], EN_CURSO: ['…', 'chip-pendiente', 'Ronda abierta: todavía puede reportarse'],
    OMITIDA: ['✘', 'chip-bloqueado', 'No se reportó a tiempo'],
    TARDIO: ['⏱', 'chip-pendiente', 'Lo hizo a tiempo sin señal y llegó tarde: lo decide quien atiende la alarma'], NO_INICIADA: ['·', 'chip-baja', 'Todavía no toca'], NO_TOCA: ['—', 'chip-baja', 'No le toca: no estaba en servicio a esa hora'],
    SIN_CELULAR: ['Sin cel.', 'chip-baja', 'No tiene celular: no se le pide el reporte'] };

  let ctx = null;
  let datos = null;
  let asis = null;         // confirmación de asistencia del próximo turno
  let fuera = null;        // agentes fuera de su puesto (D227), sin señal (D249) o con GPS falso (D247)
  let atendiendoFuera = null;
  let atendiendoAsis = null;
  let verTodos = false;     // la lista completa del próximo turno está desplegada
  let configurandoAsis = false;
  let visible = false;
  let atendiendo = null;   // id de la alarma cuyo formulario está abierto
  let configurando = false;
  let cambiandoActivo = false;   // D243: confirmación para activar o desactivar los reportes
  let reloj = null;
  let filtroZona = '';
  /* D216: varias alarmas o alertas marcadas se atienden con una sola nota. */
  const marcadas = new Set();      // ids de alarmas por reporte omitido
  const marcadasAsis = new Set();  // ids de alertas de asistencia
  const marcadasFuera = new Set(); // ids de alertas «salió de su puesto»
  let notaVarias = null;           // 'REP', 'ASIS' o 'FUERA' mientras se escribe la nota común

  /* Casilla de una fila: queda marcada aunque la tabla se vuelva a pintar. */
  function casilla(conjunto, id, etiqueta) {
    const x = N('input', { type: 'checkbox', 'aria-label': etiqueta });
    x.checked = conjunto.has(id);
    x.addEventListener('change', function () { if (x.checked) { conjunto.add(id); } else { conjunto.delete(id); } pintar(); });
    return x;
  }

  /* Barra para atender las marcadas: «Marcar todas», «Quitar marcas» y la nota común. */
  function barraVarias(tipo, conjunto, pendientes, ruta, palabra) {
    const vivos = new Set(pendientes.map(function (a) { return a.id; }));
    for (const id of Array.from(conjunto)) { if (!vivos.has(id)) { conjunto.delete(id); } }
    const caja = N('div', { clase: 'formulario' });
    const n = conjunto.size;
    caja.appendChild(N('div', { clase: 'acciones' }, [
      boton('Marcar todas (' + pendientes.length + ')', function () { pendientes.forEach(function (a) { conjunto.add(a.id); }); pintar(); }),
      boton('Quitar marcas', function () { conjunto.clear(); notaVarias = null; pintar(); }),
      n && notaVarias !== tipo ? boton('Atender las ' + n + ' marcadas…', function () { notaVarias = tipo; atendiendo = null; atendiendoAsis = null; atendiendoFuera = null; pintar(); }, 'boton') : null
    ].filter(Boolean)));
    if (n && notaVarias === tipo) {
      const nota = N('textarea', { rows: '2', maxlength: '300', 'aria-label': 'Qué se hizo' });
      const error = N('p', { clase: 'aviso-error', role: 'alert', hidden: true });
      const f = N('form', { clase: 'formulario', novalidate: '' }, [
        N('label', { clase: 'campo campo-ancho' }, ['Una sola nota para las ' + n + ' ' + palabra + ' marcadas (queda en la bitácora de cada una)', nota]),
        N('div', { clase: 'acciones' }, [N('button', { type: 'submit', clase: 'boton', texto: 'Marcar las ' + n + ' como atendidas' }), boton('Cancelar', function () { notaVarias = null; pintar(); })]),
        error
      ]);
      f.addEventListener('submit', async function (e) {
        e.preventDefault();
        const r = await ctx.pedir('POST', ruta, { ids: Array.from(conjunto), nota: nota.value });
        if (!r.bien) { error.textContent = mensaje(r, 'No se pudieron atender.'); error.hidden = false; return; }
        conjunto.clear();
        notaVarias = null;
        avisar(mensaje(r, 'Atendidas.'), 'aviso-bien');
        if (await cargar()) { pintar(); }
      });
      caja.appendChild(f);
    }
    return caja;
  }

  function porId(id) { return document.getElementById(id); }
  function puede(p) { const yo = ctx.yo(); return !!yo && yo.permisos.indexOf(p) >= 0; }
  function avisar(texto, clase) { ctx.avisar('rep-aviso', texto, clase); }
  function mensaje(r, porDefecto) { return (r.datos && r.datos.mensaje) || porDefecto; }
  function boton(texto, alClic, clase) { return N('button', { type: 'button', clase: clase || 'boton-2', texto: texto, alClic: alClic }); }

  /* El número de alarmas sin atender va en la pestaña, para verlo desde cualquier pantalla. */
  function marcarPestana(n) {
    const b = document.querySelector('#menu button[data-vista="reportes"]');
    if (!b) { return; }
    b.textContent = n > 0 ? 'Reportes y alertas (' + n + ')' : 'Reportes y alertas';
    b.classList.toggle('con-alarma', n > 0);
  }

  async function contar() {
    if (!ctx || !ctx.yo() || !puede('PULSO_VER')) { return; }
    const r = await ctx.pedir('GET', '/api/v1/reportes/alarmas/cuenta');
    if (r.bien) { marcarPestana(r.datos.sinAtender); avisarUbicacion(r.datos.ubicacion); }
  }

  /* D250: mientras haya alguien fuera de su puesto, sin señal o con GPS falso sin atender, un
     pitido corto en cada actualización (cada medio minuto), se esté en la pantalla que se esté. */
  let avisoCuenta = 0;      // cuántas había en el último aviso
  let avisoHora = 0;        // cuándo sonó el último
  function avisarUbicacion(n) {
    const ahora = Date.now();
    // Suena enseguida si hay una nueva; si no, como mucho una vez cada medio minuto.
    if (n > 0 && (n > avisoCuenta || ahora - avisoHora >= 25000)) {
      // Si no pudo sonar (sonido todavía bloqueado, o suena una emergencia), se intenta en la próxima.
      if (!EMERGENCIA.aviso()) { return; }
      avisoHora = ahora;
    }
    avisoCuenta = n;
  }

  async function cargar() {
    const r = await ctx.pedir('GET', '/api/v1/reportes');
    if (!r.bien) { avisar(mensaje(r, 'No se pudieron leer los reportes.'), 'aviso-error'); return false; }
    datos = r.datos;
    await EMERGENCIA.cargar();
    const a = await ctx.pedir('GET', '/api/v1/asistencia');
    if (!a.bien) { avisar(mensaje(a, 'No se pudo leer la confirmación de asistencia.'), 'aviso-error'); return false; }
    asis = a.datos;
    const f = await ctx.pedir('GET', '/api/v1/fuera-de-puesto');
    if (!f.bien) { avisar(mensaje(f, 'No se pudieron leer las alertas de agentes fuera de su puesto.'), 'aviso-error'); return false; }
    fuera = f.datos;
    marcarPestana(datos.resumen.alarmasSinAtender + asis.resumen.alertasSinAtender + fuera.sinAtender);
    avisarUbicacion(fuera.sinAtender);
    return true;
  }

  /* ---------- Agentes que salieron de su puesto durante el turno (D227) o con ubicación simulada (D247) ---------- */
  function esSimulada(a) { return a.tipo === 'UBICACION_SIMULADA'; }
  function esSinSenal(a) { return a.tipo === 'SIN_UBICACION'; }
  const ESTADOS_FUERA = { SIN_ATENDER: ['Sin atender', 'chip-bloqueado'], ATENDIDA: ['Atendida', 'chip-baja'], VOLVIO: ['Volvió solo', 'chip-activo'] };

  function formularioAtenderFuera(a) {
    const nota = N('textarea', { rows: '2', maxlength: '300', 'aria-label': 'Qué se hizo' });
    const error = N('p', { clase: 'aviso-error', role: 'alert', hidden: true });
    const f = N('form', { clase: 'formulario', novalidate: '' }, [
      N('label', { clase: 'campo campo-ancho' }, [esSimulada(a) ? 'Qué se hizo (por ejemplo: «Se le llamó: tenía una app de GPS falso y la quitó»)' : esSinSenal(a) ? 'Qué se hizo (por ejemplo: «Se le llamó: tenía el celular sin datos, ya lo arregló»)' : 'Qué se hizo (por ejemplo: «Se le llamó: fue a comprar agua, ya regresa»)', nota]),
      N('div', { clase: 'acciones' }, [N('button', { type: 'submit', clase: 'boton', texto: 'Marcar como atendida' }), boton('Cancelar', function () { atendiendoFuera = null; pintar(); })]),
      error
    ]);
    f.addEventListener('submit', async function (e) {
      e.preventDefault();
      const r = await ctx.pedir('POST', '/api/v1/fuera-de-puesto/alertas/' + a.id + '/atender', { nota: nota.value });
      if (!r.bien) { error.textContent = mensaje(r, 'No se pudo atender la alerta.'); error.hidden = false; return; }
      atendiendoFuera = null;
      avisar(mensaje(r, 'Alerta atendida.'), 'aviso-bien');
      if (await cargar()) { pintar(); }
    });
    return f;
  }

  function pintarFuera(c) {
    c.appendChild(N('h3', { texto: 'Agentes fuera de su puesto, sin señal o con ubicación simulada' }));
    c.appendChild(N('p', { clase: 'nota', texto: 'Salta cuando un agente que ya estuvo en su puesto queda fuera de la geocerca de su sede, con seguridad, en ' + fuera.lecturasParaAlertar + ' ubicaciones seguidas del GPS (el doble si el celular solo tiene la ubicación aproximada de Wi-Fi o antenas). Si vuelve, la alerta se cierra sola.' }));
    c.appendChild(N('p', { clase: 'nota', texto: 'También salta si un agente en servicio deja de enviar su ubicación durante ' + fuera.minutosSinSenal + ' minutos (sin señal: el celular cerró la app, tiene el GPS apagado o se quedó sin datos); se cierra sola cuando vuelve a llegar. Y si el celular envía una ubicación simulada (una app de «GPS falso»): esa no se cierra sola, queda hasta que alguien la atienda.' }));
    c.appendChild(N('p', { clase: 'nota', texto: 'Mientras haya alguna sin atender, la consola da un pitido cada medio minuto, en cualquier pantalla.' + (EMERGENCIA.sonidoBloqueado() ? ' El sonido está apagado en este navegador: pulsa en cualquier parte de la pantalla para activarlo.' : '') }));
    if (!fuera.alertas.length) { c.appendChild(N('p', { clase: 'nota', texto: 'En este turno nadie salió de su puesto, se quedó sin señal ni envió una ubicación simulada.' })); return; }
    const pend = fuera.alertas.filter(function (a) { return a.estado === 'SIN_ATENDER' && a.puedoAtender; });
    const falsas = fuera.alertas.filter(function (a) { return a.estado === 'SIN_ATENDER' && esSimulada(a); }).length;
    const mudos = fuera.alertas.filter(function (a) { return a.estado === 'SIN_ATENDER' && esSinSenal(a); }).length;
    const salidas = fuera.sinAtender - falsas - mudos;
    if (salidas > 0) {
      c.appendChild(N('p', { clase: 'aviso-error', texto: salidas === 1 ? 'Hay 1 agente fuera de su puesto: llámalo o llama a su sede.' : 'Hay ' + salidas + ' agentes fuera de su puesto: llámalos o llama a sus sedes.' }));
    }
    if (mudos > 0) {
      c.appendChild(N('p', { clase: 'aviso-error', texto: mudos === 1 ? 'Hay 1 agente sin señal: su celular dejó de enviar la ubicación. Llámalo o llama a su sede.' : 'Hay ' + mudos + ' agentes sin señal: sus celulares dejaron de enviar la ubicación. Llámalos o llama a sus sedes.' }));
    }
    if (falsas > 0) {
      c.appendChild(N('p', { clase: 'aviso-error', texto: falsas === 1 ? 'Hay 1 celular enviando una ubicación simulada (GPS falso): no se sabe dónde está ese agente. Llámalo o llama a su sede.' : 'Hay ' + falsas + ' celulares enviando una ubicación simulada (GPS falso): no se sabe dónde están esos agentes. Llámalos o llama a sus sedes.' }));
    }
    const conCasillas = pend.length > 1;
    if (conCasillas) { c.appendChild(barraVarias('FUERA', marcadasFuera, pend, '/api/v1/fuera-de-puesto/alertas/atender-varias', 'alertas')); }
    const cuerpo = N('tbody', {});
    for (const a of fuera.alertas) {
      const e = ESTADOS_FUERA[a.estado] || [a.estado, 'chip-baja'];
      const accion = N('td', {});
      if (a.estado === 'ATENDIDA') {
        accion.appendChild(N('div', { texto: 'Atendida por ' + (a.atendidaPor || '—') + ' a las ' + a.atendidaHora }));
        accion.appendChild(N('div', { clase: 'nota', texto: a.nota || '' }));
      } else if (a.estado === 'VOLVIO') {
        accion.appendChild(N('span', { clase: 'nota', texto: esSinSenal(a) ? 'Su celular volvió a enviar la ubicación antes de que se atendiera.' : 'Volvió a su puesto antes de que se atendiera.' }));
      } else if (a.puedoAtender) {
        if (atendiendoFuera === a.id) { accion.appendChild(formularioAtenderFuera(a)); }
        else { accion.appendChild(boton('Atender…', function () { atendiendoFuera = a.id; notaVarias = null; pintar(); }, 'boton')); }
      } else {
        accion.appendChild(N('span', { clase: 'nota', texto: 'No tienes permiso para atenderla.' }));
      }
      const marca = N('td', {}, conCasillas && a.estado === 'SIN_ATENDER' && a.puedoAtender ? [casilla(marcadasFuera, a.id, 'Marcar la alerta de ' + a.agente)] : []);
      cuerpo.appendChild(N('tr', {}, (conCasillas ? [marca] : []).concat([
        N('td', {}, [N('span', { clase: 'chip ' + e[1], texto: e[0] })]),
        N('td', {}, [N('strong', { texto: a.agente })].concat(esSimulada(a) ? [N('div', {}, [N('span', { clase: 'chip chip-bloqueado', texto: 'GPS falso' })])] : esSinSenal(a) ? [N('div', {}, [N('span', { clase: 'chip chip-pendiente', texto: 'Sin señal' })])] : [])),
        N('td', { texto: (a.sede || '—') + ' (' + (ZONAS[a.zona] || a.zona || '—') + ')' }),
        N('td', { texto: a.desde + (a.estado === 'SIN_ATENDER' ? ' (hace ' + a.minutos + ' min)' : '') }),
        N('td', { texto: esSimulada(a) ? 'No aplica' : a.volvio ? (esSinSenal(a) ? 'Sí, la señal volvió a las ' : 'Sí, a las ') + a.volvio : 'Todavía no' }),
        N('td', { texto: a.detalle || '' }), accion
      ])));
    }
    c.appendChild(N('div', { clase: 'rollo' }, [N('table', {}, [
      N('thead', {}, [N('tr', {}, (conCasillas ? ['✓'] : []).concat(['Estado', 'Agente', 'Sede', 'Desde', '¿Volvió?', 'Detalle', 'Qué se hizo']).map(function (t) { return N('th', { texto: t }); }))]), cuerpo])]));
  }

  /* ---------- Confirmación de asistencia del próximo turno (D62, D63) ---------- */
  const TIPOS_ALERTA = { SIN_CONFIRMAR: 'No confirmó', NO_ASISTIRA: 'Avisó que no irá' };
  const ESTADOS_ALERTA = { SIN_ATENDER: ['Sin atender', 'chip-bloqueado'], ATENDIDA: ['Atendida', 'chip-baja'], RESUELTA: ['Ya no aplica', 'chip-baja'] };
  const PERSONAS = { CONFIRMO: ['Confirmó', 'chip-activo'], NO_IRA: ['No irá', 'chip-bloqueado'], SIN_RESPONDER: ['Sin responder', 'chip-pendiente'], SIN_CELULAR: ['No tiene celular', 'chip-baja'] };

  function formularioAtenderAsis(a) {
    const nota = N('textarea', { rows: '2', maxlength: '300', 'aria-label': 'Qué se hizo' });
    const error = N('p', { clase: 'aviso-error', role: 'alert', hidden: true });
    const f = N('form', { clase: 'formulario', novalidate: '' }, [
      N('label', { clase: 'campo campo-ancho' }, ['Qué se hizo (por ejemplo: «Se le llamó: confirma que viene» o «Se pidió un retén»)', nota]),
      N('div', { clase: 'acciones' }, [N('button', { type: 'submit', clase: 'boton', texto: 'Marcar como atendida' }), boton('Cancelar', function () { atendiendoAsis = null; pintar(); })]),
      error
    ]);
    f.addEventListener('submit', async function (e) {
      e.preventDefault();
      const r = await ctx.pedir('POST', '/api/v1/asistencia/alertas/' + a.id + '/atender', { nota: nota.value });
      if (!r.bien) { error.textContent = mensaje(r, 'No se pudo atender la alerta.'); error.hidden = false; return; }
      atendiendoAsis = null;
      avisar(mensaje(r, 'Alerta atendida.'), 'aviso-bien');
      if (await cargar()) { pintar(); }
    });
    return f;
  }

  function formularioConfigAsis() {
    const numero = function (valor, min, max) { return N('input', { type: 'number', min: String(min), max: String(max), step: '1', value: String(valor), required: '' }); };
    const confirmar = numero(asis.confirmarAntes, 30, 720);
    const alerta = numero(asis.alertaAntes, 10, 690);
    const error = N('p', { clase: 'aviso-error', role: 'alert', hidden: true });
    const f = N('form', { clase: 'formulario', novalidate: '' }, [
      N('div', { clase: 'fila' }, [
        N('label', { clase: 'campo campo-corto' }, ['La confirmación se abre (minutos antes del turno)', confirmar]),
        N('label', { clase: 'campo campo-corto' }, ['La alerta salta (minutos antes del turno)', alerta])
      ]),
      N('p', { clase: 'nota', texto: 'Por defecto: 120 minutos (2 horas) y 50 minutos. El cambio vale desde que lo guardas y queda en la bitácora.' }),
      N('div', { clase: 'acciones' }, [N('button', { type: 'submit', clase: 'boton', texto: 'Guardar' }), boton('Cancelar', function () { configurandoAsis = false; pintar(); })]),
      error
    ]);
    f.addEventListener('submit', async function (e) {
      e.preventDefault();
      const entero = function (x) { return x.value === '' ? null : Number(x.value); };
      const r = await ctx.pedir('POST', '/api/v1/asistencia/configuracion', { confirmar: entero(confirmar), alerta: entero(alerta) });
      if (!r.bien) { error.textContent = mensaje(r, 'No se pudo guardar.'); error.hidden = false; return; }
      configurandoAsis = false;
      avisar(mensaje(r, 'Guardado.'), 'aviso-bien');
      if (await cargar()) { pintar(); }
    });
    return f;
  }

  function pintarAsistencia(c) {
    const r = asis.resumen;
    c.appendChild(N('h3', { texto: 'Confirmación de asistencia del próximo turno' }));
    c.appendChild(N('p', {}, [N('strong', { texto: 'Turno de ' + (TURNOS[asis.turno] || asis.turno) + ' del ' + asis.fecha.split('-').reverse().join('/') + ' (empieza a las ' + asis.inicio + '). ' }),
      asis.abierta ? 'Los agentes ya pueden confirmar. A las ' + asis.alertaA + ' salta la alerta de quien no haya respondido.'
        : 'Los agentes podrán confirmar desde las ' + asis.abreA + '. A las ' + asis.alertaA + ' salta la alerta de quien no haya respondido.']));
    c.appendChild(N('div', { clase: 'resumen' }, [
      N('span', { clase: 'cuenta', texto: 'Programados: ' + r.programados }),
      N('span', { clase: 'cuenta', texto: 'Confirmaron: ' + r.confirmaron }),
      N('span', { clase: 'cuenta' + (r.noIran ? ' cuenta-alarma' : ''), texto: 'Avisaron que no irán: ' + r.noIran }),
      N('span', { clase: 'cuenta', texto: 'Sin responder: ' + r.sinResponder }),
      r.sinCelular ? N('span', { clase: 'cuenta', texto: 'No tienen celular: ' + r.sinCelular }) : null,
      N('span', { clase: 'cuenta' + (r.alertasSinAtender ? ' cuenta-alarma' : ''), texto: 'Alertas sin atender: ' + r.alertasSinAtender })
    ]));
    if (asis.puedoConfigurar) {
      if (configurandoAsis) { c.appendChild(formularioConfigAsis()); }
      else { c.appendChild(N('div', { clase: 'fila' }, [boton('Cambiar los tiempos…', function () { configurandoAsis = true; atendiendoAsis = null; atendiendo = null; configurando = false; pintar(); })])); }
    }
    if (!asis.alertas.length) { c.appendChild(N('p', { clase: 'nota', texto: 'No hay alertas de asistencia para el próximo turno.' })); }
    else {
      const pendAsis = asis.alertas.filter(function (a) { return a.estado === 'SIN_ATENDER' && a.puedoAtender; });
      const conCasillas = pendAsis.length > 1;
      if (conCasillas) { c.appendChild(barraVarias('ASIS', marcadasAsis, pendAsis, '/api/v1/asistencia/alertas/atender-varias', 'alertas')); }
      const cuerpo = N('tbody', {});
      for (const a of asis.alertas) {
        const e = ESTADOS_ALERTA[a.estado] || [a.estado, 'chip-baja'];
        const accion = N('td', {});
        if (a.estado === 'ATENDIDA') {
          accion.appendChild(N('div', { texto: 'Atendida por ' + (a.atendidaPor || '—') + ' a las ' + a.atendidaHora }));
          accion.appendChild(N('div', { clase: 'nota', texto: a.nota || '' }));
        } else if (a.estado === 'RESUELTA') {
          accion.appendChild(N('span', { clase: 'nota', texto: 'El agente respondió después.' }));
        } else if (a.puedoAtender) {
          if (atendiendoAsis === a.id) { accion.appendChild(formularioAtenderAsis(a)); }
          else { accion.appendChild(boton('Atender…', function () { atendiendoAsis = a.id; notaVarias = null; pintar(); }, 'boton')); }
        } else {
          accion.appendChild(N('span', { clase: 'nota', texto: 'No tienes permiso para atenderla.' }));
        }
        const marca = N('td', {}, conCasillas && a.estado === 'SIN_ATENDER' && a.puedoAtender ? [casilla(marcadasAsis, a.id, 'Marcar la alerta de ' + a.agente)] : []);
        cuerpo.appendChild(N('tr', {}, (conCasillas ? [marca] : []).concat([
          N('td', {}, [N('span', { clase: 'chip ' + e[1], texto: e[0] })]),
          N('td', { texto: TIPOS_ALERTA[a.tipo] || a.tipo }), N('td', {}, [N('strong', { texto: a.agente })]),
          N('td', { texto: a.puesto + ' (' + (ZONAS[a.zona] || a.zona || '—') + ')' }),
          N('td', { texto: a.detalle || '' }), N('td', { texto: a.estado === 'SIN_ATENDER' ? 'hace ' + a.minutos + ' min' : '' }), accion
        ])));
      }
      c.appendChild(N('div', { clase: 'rollo' }, [N('table', {}, [
        N('thead', {}, [N('tr', {}, (conCasillas ? ['✓'] : []).concat(['Estado', 'Alerta', 'Agente', 'Puesto', 'Motivo del agente', 'Desde', 'Qué se hizo']).map(function (t) { return N('th', { texto: t }); }))]), cuerpo])]));
    }
    const detalle = N('details', { clase: 'ayuda' }, [N('summary', { texto: 'Ver a todos los programados del próximo turno (' + r.programados + ')' })]);
    detalle.open = verTodos;
    detalle.addEventListener('toggle', function () { verTodos = detalle.open; });
    const cuerpo2 = N('tbody', {});
    for (const g of asis.grupos) {
      if (filtroZona && g.zona !== filtroZona) { continue; }
      cuerpo2.appendChild(N('tr', { clase: 'fila-sede' }, [N('td', { colspan: '3' }, [N('strong', { texto: g.puesto }), ' (' + (ZONAS[g.zona] || g.zona) + ')'])]));
      for (const x of g.personas) {
        const d = PERSONAS[x.estado] || [x.estado, 'chip-baja'];
        cuerpo2.appendChild(N('tr', {}, [N('td', { texto: x.agente }), N('td', {}, [N('span', { clase: 'chip ' + d[1], texto: d[0] + (x.hora ? ' ' + x.hora : '') })]), N('td', { texto: x.motivo || '' })]));
      }
    }
    if (!asis.grupos.length) { cuerpo2.appendChild(N('tr', {}, [N('td', { colspan: '3', texto: 'Todavía no hay nadie programado en el próximo turno.' })])); }
    detalle.appendChild(N('div', { clase: 'rollo' }, [N('table', {}, [N('thead', {}, [N('tr', {}, ['Agente', 'Respuesta', 'Motivo'].map(function (t) { return N('th', { texto: t }); }))]), cuerpo2])]));
    c.appendChild(detalle);
  }

  function formularioAtender(a) {
    const nota = N('textarea', { rows: '2', maxlength: '300', 'aria-label': 'Qué pasó con el agente' });
    const error = N('p', { clase: 'aviso-error', role: 'alert', hidden: true });
    const f = N('form', { clase: 'formulario', novalidate: '' }, [
      N('label', { clase: 'campo campo-ancho' }, ['Qué pasó (por ejemplo: «Se le llamó y contestó, está en su puesto»)', nota]),
      N('div', { clase: 'acciones' }, [N('button', { type: 'submit', clase: 'boton', texto: 'Marcar como atendida' }), boton('Cancelar', function () { atendiendo = null; pintar(); })]),
      error
    ]);
    f.addEventListener('submit', async function (e) {
      e.preventDefault();
      const r = await ctx.pedir('POST', '/api/v1/reportes/alarmas/' + a.id + '/atender', { nota: nota.value });
      if (!r.bien) { error.textContent = mensaje(r, 'No se pudo atender la alarma.'); error.hidden = false; return; }
      atendiendo = null;
      avisar(mensaje(r, 'Alarma atendida.'), 'aviso-bien');
      if (await cargar()) { pintar(); }
    });
    return f;
  }

  function pintarAlarmas(c) {
    const sin = datos.alarmas.filter(function (a) { return !a.atendida; });
    const con = datos.alarmas.filter(function (a) { return a.atendida; });
    c.appendChild(N('h3', { texto: 'Alarmas por reporte omitido' }));
    if (!datos.alarmas.length) { c.appendChild(N('p', { clase: 'nota', texto: 'No hay alarmas en este turno.' })); return; }
    if (sin.length) {
      c.appendChild(N('p', { clase: 'aviso-error', texto: sin.length === 1 ? 'Hay 1 alarma sin atender: llama al agente o a su sede.' : 'Hay ' + sin.length + ' alarmas sin atender: llama a los agentes o a sus sedes.' }));
    }
    const conCasillas = datos.puedoAtender && sin.length > 1;
    if (conCasillas) { c.appendChild(barraVarias('REP', marcadas, sin, '/api/v1/reportes/alarmas/atender-varias', 'alarmas')); }
    const cuerpo = N('tbody', {});
    for (const a of sin.concat(con)) {
      const accion = N('td', {});
      if (a.atendida) {
        accion.appendChild(N('div', { texto: 'Atendida por ' + (a.atendidaPor || '—') + ' a las ' + a.atendidaHora }));
        accion.appendChild(N('div', { clase: 'nota', texto: a.nota || '' }));
      } else if (datos.puedoAtender) {
        if (atendiendo === a.id) { accion.appendChild(formularioAtender(a)); }
        else { accion.appendChild(boton('Atender…', function () { atendiendo = a.id; notaVarias = null; pintar(); }, 'boton')); }
      } else {
        accion.appendChild(N('span', { clase: 'nota', texto: 'No tienes permiso para atenderla.' }));
      }
      const marca = N('td', {}, conCasillas && !a.atendida ? [casilla(marcadas, a.id, 'Marcar la alarma de ' + a.agente)] : []);
      cuerpo.appendChild(N('tr', {}, (conCasillas ? [marca] : []).concat([
        N('td', {}, [N('span', { clase: 'chip ' + (a.atendida ? 'chip-baja' : 'chip-bloqueado'), texto: a.atendida ? 'Atendida' : 'Sin atender' })]),
        N('td', { texto: a.ronda }),
        N('td', {}, [N('strong', { texto: a.agente })].concat(a.tardio ? [N('div', { clase: 'nota', texto: 'Reporte tardío: ' + a.tardio + '.' })] : [])),
        N('td', { texto: a.sede + ' (' + (ZONAS[a.zona] || a.zona) + ')' }),
        N('td', { texto: a.atendida ? '' : 'hace ' + a.minutos + ' min' }), accion
      ])));
    }
    c.appendChild(N('div', { clase: 'rollo' }, [N('table', {}, [
      N('thead', {}, [N('tr', {}, (conCasillas ? ['✓'] : []).concat(['Estado', 'Ronda', 'Agente', 'Sede', 'Desde', 'Qué se hizo']).map(function (t) { return N('th', { texto: t }); }))]), cuerpo])]));
  }

  function formularioConfig() {
    const numero = function (valor, min, max) { return N('input', { type: 'number', min: String(min), max: String(max), step: '1', value: String(valor), required: '' }); };
    const dia = numero(datos.intervaloDia, 30, 360);
    const noche = numero(datos.intervaloNoche, 30, 360);
    const espera = numero(datos.tolerancia, 1, 60);
    const error = N('p', { clase: 'aviso-error', role: 'alert', hidden: true });
    const f = N('form', { clase: 'formulario', novalidate: '' }, [
      N('div', { clase: 'fila' }, [
        N('label', { clase: 'campo campo-corto' }, ['Minutos entre reportes, de día', dia]),
        N('label', { clase: 'campo campo-corto' }, ['Minutos entre reportes, de noche', noche]),
        N('label', { clase: 'campo campo-corto' }, ['Minutos de espera antes de la alarma', espera])
      ]),
      N('p', { clase: 'nota', texto: 'Las rondas se cuentan desde el inicio del turno (' + CECOM.horario.dia + ' y ' + CECOM.horario.noche + '). El cambio vale desde que lo guardas y queda en la bitácora.' }),
      N('div', { clase: 'acciones' }, [N('button', { type: 'submit', clase: 'boton', texto: 'Guardar' }), boton('Cancelar', function () { configurando = false; pintar(); })]),
      error
    ]);
    f.addEventListener('submit', async function (e) {
      e.preventDefault();
      const entero = function (x) { return x.value === '' ? null : Number(x.value); };
      const r = await ctx.pedir('POST', '/api/v1/reportes/configuracion', { dia: entero(dia), noche: entero(noche), tolerancia: entero(espera) });
      if (!r.bien) { error.textContent = mensaje(r, 'No se pudo guardar.'); error.hidden = false; return; }
      configurando = false;
      avisar(mensaje(r, 'Guardado.'), 'aviso-bien');
      if (await cargar()) { pintar(); }
    });
    return f;
  }

  /* D243: activar o desactivar los reportes de ronda en todo el sistema (solo el administrador). */
  function formularioActivo() {
    const activar = !datos.activos;
    const error = N('p', { clase: 'aviso-error', role: 'alert', hidden: true });
    const listo = N('button', { type: 'button', clase: 'boton', texto: activar ? 'Sí, activar los reportes' : 'Sí, desactivar los reportes' });
    listo.addEventListener('click', async function () {
      if (listo.disabled) { return; }
      listo.disabled = true;
      let r;
      try {
        r = await ctx.pedir('POST', '/api/v1/reportes/activar', { activo: activar });
      } catch (e) {
        // Hallazgo 174: sin red el botón no se queda apagado para siempre y se avisa.
        if (!(e && e.message === 'sin sesion')) { error.textContent = 'Sin conexión con el servidor: no se sabe si se guardó. Actualiza la pantalla antes de repetirlo.'; error.hidden = false; }
        return;
      } finally {
        listo.disabled = false;
      }
      if (!r.bien) { error.textContent = mensaje(r, 'No se pudo guardar.'); error.hidden = false; return; }
      cambiandoActivo = false;
      avisar(mensaje(r, 'Guardado.'), 'aviso-bien');
      if (await cargar()) { pintar(); }
    });
    return N('div', { clase: 'formulario' }, [
      N('p', { texto: activar
        ? 'Al activarlos, los celulares vuelven a pedir el reporte y vuelve la alarma si alguien no se reporta. Cuentan las rondas que empiezan desde ahora: las de antes no dan alarma.'
        : 'Al desactivarlos, los celulares dejan de pedir el reporte (la próxima vez que se conecten) y no salta la alarma de reporte omitido, de día ni de noche. Las alarmas que ya estaban siguen para atender. La confirmación de asistencia y las emergencias siguen funcionando.' }),
      N('p', { clase: 'nota', texto: 'Queda en la bitácora con tu nombre y la hora.' }),
      N('div', { clase: 'acciones' }, [listo, boton('Cancelar', function () { cambiandoActivo = false; pintar(); })]),
      error
    ]);
  }

  function pintarTabla(c) {
    c.appendChild(N('h3', { texto: 'Reportes de este turno, por sede' }));
    if (!datos.rondas.length) { c.appendChild(N('p', { clase: 'nota', texto: 'Con los minutos guardados, este turno no tiene rondas.' })); return; }
    const sedes = datos.sedes.filter(function (s) { return !filtroZona || s.zona === filtroZona; });
    const zona = N('select', { 'aria-label': 'Zona' }, [['', 'Todas las zonas']].concat(Object.keys(ZONAS).map(function (z) { return [z, ZONAS[z]]; })).map(function (o) {
      const op = N('option', { value: o[0], texto: o[1] }); if (o[0] === filtroZona) { op.selected = true; } return op; }));
    zona.addEventListener('change', function () { filtroZona = zona.value; pintar(); });
    c.appendChild(N('div', { clase: 'fila' }, [N('label', { clase: 'campo campo-corto' }, ['Zona', zona])]));
    if (!datos.sedes.length) { c.appendChild(N('p', { clase: 'nota', texto: 'Todavía no hay agentes en servicio en este turno: aparecen aquí cuando se valida su relevo.' })); return; }
    const cab = N('tr', {}, [N('th', { texto: 'Sede y agente' })].concat(datos.rondas.map(function (r) {
      return N('th', { texto: r.hora + (r.estado === 'EN_CURSO' ? ' (abierta)' : '') }); })));
    const cuerpo = N('tbody', {});
    for (const s of sedes) {
      cuerpo.appendChild(N('tr', { clase: 'fila-sede' }, [N('td', { colspan: String(datos.rondas.length + 1) }, [N('strong', { texto: s.codigo + ' · ' + s.nombre }), ' (' + (ZONAS[s.zona] || s.zona) + ')'])]));
      for (const a of s.agentes) {
        cuerpo.appendChild(N('tr', {}, [N('td', { texto: a.agente })].concat(a.rondas.map(function (x) {
          const d = CELDAS[x.estado] || [x.estado, 'chip-baja', x.estado];
          return N('td', {}, [N('span', { clase: 'chip ' + d[1], title: d[2], texto: d[0] + (x.hora ? ' ' + x.hora : '') })]);
        }))));
      }
    }
    if (!sedes.length) { cuerpo.appendChild(N('tr', {}, [N('td', { colspan: String(datos.rondas.length + 1), texto: 'No hay agentes en servicio en esa zona.' })])); }
    c.appendChild(N('div', { clase: 'rollo' }, [N('table', {}, [N('thead', {}, [cab]), cuerpo])]));
    const l = N('p', { clase: 'nota leyenda' });
    for (const k of ['CUMPLIDA', 'EN_CURSO', 'OMITIDA', 'TARDIO', 'NO_INICIADA', 'NO_TOCA', 'SIN_CELULAR']) {
      l.appendChild(N('span', { clase: 'chip ' + CELDAS[k][1], texto: CELDAS[k][0] })); l.appendChild(document.createTextNode(' ' + CELDAS[k][2] + '   '));
    }
    c.appendChild(l);
  }

  function pintar() {
    const c = porId('rep-cuerpo');
    CECOM.vaciar(c);
    if (!datos) { return; }
    const r = datos.resumen;
    const abierta = datos.activos && datos.rondas.find(function (x) { return x.estado === 'EN_CURSO'; });
    if (!datos.activos) {
      c.appendChild(N('p', { clase: 'aviso-error', role: 'status' }, [N('strong', { texto: 'Reportes de ronda DESACTIVADOS. ' }),
        'Los celulares no piden reportarse y no salta la alarma de reporte omitido, de día ni de noche. La confirmación de asistencia y las emergencias siguen funcionando.']));
    }
    c.appendChild(N('p', {}, [N('strong', { texto: 'Turno de ' + (TURNOS[datos.turno] || datos.turno) + ' del ' + datos.fecha.split('-').reverse().join('/') + '. ' }),
      !datos.activos ? 'Sin rondas mientras los reportes estén desactivados.'
        : abierta ? 'Ronda de las ' + abierta.hora + ' abierta: los agentes tienen ' + datos.tolerancia + ' minutos para reportarse.'
          : (datos.proxima ? 'Próxima ronda: ' + datos.proxima + '.' : 'Ya no quedan rondas en este turno.'),
      datos.activos && datos.activosDesde ? ' Reportes activados a las ' + datos.activosDesde + ': las rondas de antes no cuentan.' : '']));
    c.appendChild(N('div', { clase: 'resumen' }, [
      N('span', { clase: 'cuenta', texto: 'Agentes en servicio: ' + r.enServicio }),
      N('span', { clase: 'cuenta', texto: 'Reportes cumplidos: ' + r.cumplidos }),
      N('span', { clase: 'cuenta', texto: 'Por llegar (ronda abierta): ' + r.enCurso }),
      N('span', { clase: 'cuenta', texto: 'Omitidos: ' + r.omitidos }),
      N('span', { clase: 'cuenta' + (r.alarmasSinAtender ? ' cuenta-alarma' : ''), texto: 'Alarmas sin atender: ' + r.alarmasSinAtender })
    ]));
    c.appendChild(N('p', { clase: 'nota', texto: 'Reportes cada ' + datos.intervaloDia + ' minutos de día y cada ' + datos.intervaloNoche + ' de noche. Rondas de este turno: ' + (datos.rondas.map(function (x) { return x.hora; }).join(', ') || 'ninguna') + '. La alarma salta a los ' + datos.tolerancia + ' minutos sin reporte.' }));
    if (datos.puedoConfigurar) {
      if (configurando) { c.appendChild(formularioConfig()); }
      else if (cambiandoActivo) { c.appendChild(formularioActivo()); }
      else {
        c.appendChild(N('div', { clase: 'fila' }, [
          boton('Cambiar los minutos…', function () { configurando = true; cambiandoActivo = false; atendiendo = null; pintar(); }),
          boton(datos.activos ? 'Desactivar los reportes…' : 'Activar los reportes…', function () { cambiandoActivo = true; configurando = false; atendiendo = null; pintar(); }, datos.activos ? 'boton-2' : 'boton')
        ]));
      }
    }
    EMERGENCIA.historia(c);
    if (fuera) { pintarFuera(c); }
    pintarAlarmas(c);
    pintarTabla(c);
    if (asis) { pintarAsistencia(c); }
  }

  async function refrescar() {
    // Con un formulario abierto no se repinta: se perdería lo que la persona está escribiendo.
    if (!visible) { await contar(); return; }
    if (atendiendo !== null || configurando || cambiandoActivo || atendiendoAsis !== null || configurandoAsis || atendiendoFuera !== null || notaVarias !== null) { await contar(); return; }
    if (await cargar()) { pintar(); }
  }

  async function mostrar(vista) {
    visible = vista === 'reportes';
    if (!visible) { return; }
    atendiendo = null;
    configurando = false;
    cambiandoActivo = false;
    atendiendoAsis = null;
    configurandoAsis = false;
    atendiendoFuera = null;
    notaVarias = null;
    avisar('');
    if (await cargar()) { pintar(); }
  }

  function iniciar(contexto) {
    ctx = contexto;
    if (reloj === null) { reloj = window.setInterval(function () { refrescar().catch(function () { /* sin sesión */ }); }, 30000); }
    // D250: el navegador deja sonar recién cuando la persona pulsa algo. Con el primer clic se
    // revisa enseguida: si ya había alertas de ubicación sin atender, el pitido no espera al ciclo.
    document.addEventListener('click', function primerClic() {
      document.removeEventListener('click', primerClic);
      window.setTimeout(function () { contar().catch(function () { /* sin sesión */ }); }, 600);
    });
  }

  return { iniciar: iniciar, mostrar: mostrar, contar: contar };
})();
