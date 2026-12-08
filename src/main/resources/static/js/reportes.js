'use strict';
/* Reportes periódicos de los agentes y sus alarmas (fase F1.7, D61). La consola solo muestra: las
   rondas, quién cumplió y qué alarmas hay las decide el SERVIDOR con su hora. Todo texto entra con
   textContent (CECOM.nodo). */
const REPORTES = (function () {
  const N = CECOM.nodo;
  const ZONAS = { NORTE: 'Norte', SUR: 'Sur', ESTE: 'Este', CENTRO: 'Centro' };
  const TURNOS = { DIURNO: 'día', NOCTURNO: 'noche' };
  const CELDAS = { CUMPLIDA: ['✔', 'chip-activo', 'Se reportó'], EN_CURSO: ['…', 'chip-pendiente', 'Ronda abierta: todavía puede reportarse'],
    OMITIDA: ['✘', 'chip-bloqueado', 'No se reportó a tiempo'], NO_INICIADA: ['·', 'chip-baja', 'Todavía no toca'], NO_TOCA: ['—', 'chip-baja', 'No le toca: no estaba en servicio a esa hora'] };

  let ctx = null;
  let datos = null;
  let visible = false;
  let atendiendo = null;   // id de la alarma cuyo formulario está abierto
  let configurando = false;
  let reloj = null;
  let filtroZona = '';

  function porId(id) { return document.getElementById(id); }
  function puede(p) { const yo = ctx.yo(); return !!yo && yo.permisos.indexOf(p) >= 0; }
  function avisar(texto, clase) { ctx.avisar('rep-aviso', texto, clase); }
  function mensaje(r, porDefecto) { return (r.datos && r.datos.mensaje) || porDefecto; }
  function boton(texto, alClic, clase) { return N('button', { type: 'button', clase: clase || 'boton-2', texto: texto, alClic: alClic }); }

  /* El número de alarmas sin atender va en la pestaña, para verlo desde cualquier pantalla. */
  function marcarPestana(n) {
    const b = document.querySelector('#menu button[data-vista="reportes"]');
    if (!b) { return; }
    b.textContent = n > 0 ? 'Reportes (' + n + ')' : 'Reportes';
    b.classList.toggle('con-alarma', n > 0);
  }

  async function contar() {
    if (!ctx || !ctx.yo() || !puede('PULSO_VER')) { return; }
    const r = await ctx.pedir('GET', '/api/v1/reportes/alarmas/cuenta');
    if (r.bien) { marcarPestana(r.datos.sinAtender); }
  }

  async function cargar() {
    const r = await ctx.pedir('GET', '/api/v1/reportes');
    if (!r.bien) { avisar(mensaje(r, 'No se pudieron leer los reportes.'), 'aviso-error'); return false; }
    datos = r.datos;
    marcarPestana(datos.resumen.alarmasSinAtender);
    return true;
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
    const cuerpo = N('tbody', {});
    for (const a of sin.concat(con)) {
      const accion = N('td', {});
      if (a.atendida) {
        accion.appendChild(N('div', { texto: 'Atendida por ' + (a.atendidaPor || '—') + ' a las ' + a.atendidaHora }));
        accion.appendChild(N('div', { clase: 'nota', texto: a.nota || '' }));
      } else if (datos.puedoAtender) {
        if (atendiendo === a.id) { accion.appendChild(formularioAtender(a)); }
        else { accion.appendChild(boton('Atender…', function () { atendiendo = a.id; pintar(); }, 'boton')); }
      } else {
        accion.appendChild(N('span', { clase: 'nota', texto: 'La atiende el operador.' }));
      }
      cuerpo.appendChild(N('tr', {}, [
        N('td', {}, [N('span', { clase: 'chip ' + (a.atendida ? 'chip-baja' : 'chip-bloqueado'), texto: a.atendida ? 'Atendida' : 'Sin atender' })]),
        N('td', { texto: a.ronda }), N('td', {}, [N('strong', { texto: a.agente })]), N('td', { texto: a.sede + ' (' + (ZONAS[a.zona] || a.zona) + ')' }),
        N('td', { texto: a.atendida ? '' : 'hace ' + a.minutos + ' min' }), accion
      ]));
    }
    c.appendChild(N('div', { clase: 'rollo' }, [N('table', {}, [
      N('thead', {}, [N('tr', {}, ['Estado', 'Ronda', 'Agente', 'Sede', 'Desde', 'Qué se hizo'].map(function (t) { return N('th', { texto: t }); }))]), cuerpo])]));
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
      N('p', { clase: 'nota', texto: 'Las rondas se cuentan desde el inicio del turno (07:00 y 19:00). El cambio vale desde que lo guardas y queda en la bitácora.' }),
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
    for (const k of ['CUMPLIDA', 'EN_CURSO', 'OMITIDA', 'NO_INICIADA', 'NO_TOCA']) {
      l.appendChild(N('span', { clase: 'chip ' + CELDAS[k][1], texto: CELDAS[k][0] })); l.appendChild(document.createTextNode(' ' + CELDAS[k][2] + '   '));
    }
    c.appendChild(l);
  }

  function pintar() {
    const c = porId('rep-cuerpo');
    CECOM.vaciar(c);
    if (!datos) { return; }
    const r = datos.resumen;
    const abierta = datos.rondas.find(function (x) { return x.estado === 'EN_CURSO'; });
    c.appendChild(N('p', {}, [N('strong', { texto: 'Turno de ' + (TURNOS[datos.turno] || datos.turno) + ' del ' + datos.fecha.split('-').reverse().join('/') + '. ' }),
      abierta ? 'Ronda de las ' + abierta.hora + ' abierta: los agentes tienen ' + datos.tolerancia + ' minutos para reportarse.'
        : (datos.proxima ? 'Próxima ronda: ' + datos.proxima + '.' : 'Ya no quedan rondas en este turno.')]));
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
      else { c.appendChild(N('div', { clase: 'fila' }, [boton('Cambiar los minutos…', function () { configurando = true; atendiendo = null; pintar(); })])); }
    }
    pintarAlarmas(c);
    pintarTabla(c);
  }

  async function refrescar() {
    // Con un formulario abierto no se repinta: se perdería lo que la persona está escribiendo.
    if (!visible) { await contar(); return; }
    if (atendiendo !== null || configurando) { await contar(); return; }
    if (await cargar()) { pintar(); }
  }

  async function mostrar(vista) {
    visible = vista === 'reportes';
    if (!visible) { return; }
    atendiendo = null;
    configurando = false;
    avisar('');
    if (await cargar()) { pintar(); }
  }

  function iniciar(contexto) {
    ctx = contexto;
    if (reloj === null) { reloj = window.setInterval(function () { refrescar().catch(function () { /* sin sesión */ }); }, 30000); }
  }

  return { iniciar: iniciar, mostrar: mostrar, contar: contar };
})();
