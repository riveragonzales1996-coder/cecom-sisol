'use strict';
/* Programación semanal (fase F1.5, segunda parte): la semana de cada persona y los descanseros que
   cubren los puestos libres. La usa la pantalla «Programación» (programacion.js). Todo texto entra
   con textContent (CECOM.nodo). El SERVIDOR decide: el tope de cada sede, que nadie tenga dos
   turnos el mismo día ni trabaje en su día libre, y que no se cambie un turno que ya empezó. */
const SEMANA = (function () {
  const N = CECOM.nodo;
  const ZONAS = { NORTE: 'Norte', SUR: 'Sur', ESTE: 'Este', CENTRO: 'Centro' };
  const DIAS = ['Lun', 'Mar', 'Mié', 'Jue', 'Vie', 'Sáb', 'Dom'];
  const DIAS_LARGOS = ['Lunes', 'Martes', 'Miércoles', 'Jueves', 'Viernes', 'Sábado', 'Domingo'];
  /* tipo → [letra, nombre, clase] */
  const TIPOS = {
    DIURNO: ['D', 'Turno de día', 'dia-d'], NOCTURNO: ['N', 'Turno de noche', 'dia-n'],
    RETEN_DIURNO: ['RD', 'Retén de día', 'dia-reten'], RETEN_NOCTURNO: ['RN', 'Retén de noche', 'dia-reten'],
    DESCANSO: ['X', 'Descanso', 'dia-libre'], PERMISO: ['P', 'Permiso', 'dia-libre'], DESCANSO_MEDICO: ['M', 'Descanso médico', 'dia-libre'], PERMISO_O_MEDICO: ['P/M', 'Permiso o descanso médico', 'dia-libre'],
    VACACIONES: ['V', 'Vacaciones', 'dia-libre'], FERIADO: ['F', 'Feriado libre', 'dia-libre']
  };
  const TURNOS = { DIURNO: 'Día', NOCTURNO: 'Noche' };

  let ctx = null;
  let avisar = null;
  let repintar = null;       // función de programacion.js que vuelve a pintar la sección actual
  let lunes = null;          // lunes (AAAA-MM-DD) de la semana que se muestra; null = la actual
  let datos = null;          // la semana que envió el servidor
  let vista = '';            // id de la sede elegida, o 'DESC' (descanseros)
  let abierto = null;        // { agenteId, i }: día que se está cambiando
  let armar = false;         // formulario «Programar la semana» abierto
  let ausencia = null;       // formulario de ausencia de varios días abierto: { agenteId, tipo, desde } (D277)
  let quedaron = null;       // puestos que dejó libres la última ausencia: [{ fecha, puesto }]
  let dia = null;            // día (AAAA-MM-DD) elegido en «Descanseros»
  let delDia = null;         // puestos libres y descanseros disponibles de ese día
  let ocupado = false;

  function mensaje(r, porDefecto) { return (r.datos && r.datos.mensaje) || porDefecto; }
  function boton(texto, alClic, clase) { return N('button', { type: 'button', clase: clase || 'boton-2', texto: texto, alClic: alClic }); }
  function linea(texto, clase) { return N('p', { clase: clase || 'nota', texto: texto }); }
  function campo(etiqueta, control, clase) { return N('label', { clase: 'campo' + (clase ? ' ' + clase : '') }, [etiqueta, control]); }
  function selector(opciones, elegido, etiqueta) {
    const s = N('select', { 'aria-label': etiqueta });
    for (const o of opciones) { s.appendChild(N('option', { value: o[0], texto: o[1] })); }
    s.value = elegido === null || elegido === undefined ? '' : String(elegido);
    return s;
  }
  function partes(iso) { return iso.split('-'); }
  function comoFecha(iso) { const p = partes(iso); return new Date(Number(p[0]), Number(p[1]) - 1, Number(p[2]), 12); }
  function comoIso(d) { return d.getFullYear() + '-' + String(d.getMonth() + 1).padStart(2, '0') + '-' + String(d.getDate()).padStart(2, '0'); }
  function mas(iso, n) { const d = comoFecha(iso); d.setDate(d.getDate() + n); return comoIso(d); }
  function corta(iso) { const p = partes(iso); return p[2] + '/' + p[1]; }
  function larga(iso) { const p = partes(iso); return p[2] + '/' + p[1] + '/' + p[0]; }
  /* ¿Quien mira puede cambiar la programación? El supervisor solo la ve (D136); el servidor decide igual. */
  function edita() { const yo = ctx.yo(); return !!yo && yo.permisos.indexOf('ASIGNACIONES_EDITAR') >= 0; }
  function sedeDe(id) { return datos.sedes.find(function (s) { return s.id === id; }); }

  async function cargarSemana() {
    const r = await ctx.pedir('GET', '/api/v1/programacion/semana' + (lunes ? '?desde=' + encodeURIComponent(lunes) : ''));
    if (!r.bien) { avisar(mensaje(r, 'No se pudo cargar la semana.'), 'aviso-error'); datos = null; return false; }
    datos = r.datos;
    lunes = datos.lunes;
    return true;
  }

  async function cargarDia() {
    const r = await ctx.pedir('GET', '/api/v1/programacion/descanseros?fecha=' + encodeURIComponent(dia));
    if (!r.bien) { avisar(mensaje(r, 'No se pudo cargar ese día.'), 'aviso-error'); delDia = null; return false; }
    delDia = r.datos;
    return true;
  }

  /* Envía un cambio y vuelve a pintar. Si no se pudo, el motivo se repite junto al botón. */
  async function enviar(ruta, cuerpo, porDefecto, parrafo, alHacerlo) {
    if (ocupado) { return; }
    ocupado = true;
    try {
      const r = await ctx.pedir('POST', ruta, cuerpo);
      if (!r.bien) {
        const m = mensaje(r, porDefecto);
        avisar(m, 'aviso-error');
        if (parrafo) { parrafo.textContent = m; parrafo.hidden = false; }
        return;
      }
      cerrarFormularios();
      if (alHacerlo) { alHacerlo(r.datos); }
      await repintar();
      avisar(mensaje(r, 'Hecho.'), 'aviso-bien');
    } finally { ocupado = false; }
  }

  /* Solo hay un formulario abierto a la vez; la lista de puestos libres se va con el siguiente paso. */
  function cerrarFormularios() { abierto = null; armar = false; ausencia = null; quedaron = null; }
  function irASemana(n) { lunes = n === 0 ? null : mas(lunes, n * 7); dia = null; cerrarFormularios(); avisar(''); repintar(); }
  function mostrarFormulario() { repintar().then(function () { const x = document.getElementById('sem-form'); if (x) { x.scrollIntoView({ behavior: 'smooth', block: 'nearest' }); } }); }

  function navegacion() {
    return N('div', { clase: 'fila' }, [
      boton('◀ Semana anterior', function () { irASemana(-1); }),
      N('strong', { clase: 'semana-titulo', texto: 'Semana del ' + corta(datos.lunes) + ' al ' + larga(datos.domingo) }),
      boton('Semana siguiente ▶', function () { irASemana(1); }),
      boton('Semana actual', function () { irASemana(0); })
    ]);
  }

  // ==================================================================== la semana
  function textoCelda(c, enSede) {
    if (!c.tipo) { return '—'; }
    const t = TIPOS[c.tipo] || [c.tipo, c.tipo, 'dia-libre'];
    let x = t[0];
    if ((c.tipo === 'DIURNO' || c.tipo === 'NOCTURNO') && c.sede && (enSede === null || c.sedeId !== enSede)) {
      x = t[0] + ' · ' + c.sede.split(' · ')[0];
    }
    // D251: dos turnos el mismo día (doble turno autorizado): se ven los dos.
    return c.ademas ? x + ' + ' + c.ademas : x;
  }

  function tituloCelda(c) {
    if (!c.tipo) { return 'Sin programar'; }
    const t = TIPOS[c.tipo] || [c.tipo, c.tipo];
    let x = t[1];
    if (c.sede) { x += ' en ' + c.sede; }
    if (c.feriadoTrabajado) { x += ' · feriado trabajado (paga doble)'; }
    if (c.cubreANombre) { x += ' · cubre a ' + c.cubreANombre; }
    if (c.motivo) { x += ' · motivo: ' + c.motivo; }
    if (c.ademasTitulo) { x += ' · además, el mismo día: ' + c.ademasTitulo; }
    return x;
  }

  function claseCelda(c) {
    if (!c.tipo) { return 'dia-vacio'; }
    if (c.feriadoTrabajado) { return 'dia-feriado'; }
    if (c.otraSede) { return 'dia-otra'; }
    return (TIPOS[c.tipo] || ['', '', 'dia-libre'])[2];
  }

  function celda(f, i, enSede) {
    const c = f.dias[i];
    const atributos = { clase: 'celda ' + claseCelda(c), texto: textoCelda(c, enSede), title: tituloCelda(c), 'aria-label': f.nombre + ', ' + DIAS_LARGOS[i] + ': ' + tituloCelda(c) };
    if (!c.editable) { return N('span', atributos); }
    atributos.type = 'button';
    atributos.alClic = function () { cerrarFormularios(); abierto = { agenteId: f.id, i: i }; avisar(''); mostrarFormulario(); };
    return N('button', atributos);
  }

  function formularioDia() {
    const f = datos.filas.find(function (x) { return x.id === abierto.agenteId; });
    if (!f) { return null; }
    const c = f.dias[abierto.i];
    const d = datos.dias[abierto.i];
    const opciones = [['DIURNO', 'Turno de día (' + CECOM.tramo('DIURNO') + ')'], ['NOCTURNO', 'Turno de noche (' + CECOM.tramo('NOCTURNO') + ')'], ['RETEN_DIURNO', 'Retén de día (de su zona, sin sede)'], ['RETEN_NOCTURNO', 'Retén de noche (de su zona, sin sede)'],
      ['DESCANSO', 'Descanso'], ['PERMISO', 'Permiso'], ['DESCANSO_MEDICO', 'Descanso médico'], ['VACACIONES', 'Vacaciones']];
    if (d.feriado) { opciones.push(['FERIADO', 'Feriado libre (no trabaja)']); }
    opciones.push(['SIN_PROGRAMAR', 'Sin programar (quitar lo que tenga)']);
    const tipo = selector(opciones, c.tipo || (f.turno || 'DIURNO'), 'Ese día tendrá');
    const sedes = datos.sedes.map(function (s) { return [String(s.id), s.codigo + ' · ' + s.nombre + ' (' + ZONAS[s.zona] + ')']; });
    const propia = f.tipo === 'TITULAR' && f.sedeId ? f.sedeId : null;
    const sede = selector(sedes, c.sedeId || propia || (vista && vista !== 'DESC' ? vista : sedes.length ? sedes[0][0] : ''), 'Sede donde trabaja ese día');
    const motivo = N('input', { type: 'text', maxlength: '300', autocomplete: 'off', value: c.motivo || '' });
    const cSede = campo('Sede donde trabaja ese día', sede);
    const cMotivo = campo('Motivo del cambio de sede (mínimo 10 letras)', motivo, 'campo-ancho');
    const varios = boton('¿Son varios días seguidos? Ponlos de una vez…', function () { abrirAusencia(f.id, tipo.value, d.fecha); });
    const error = N('p', { clase: 'aviso-error', role: 'alert', hidden: true });
    function segunTipo() {
      const trabaja = tipo.value === 'DIURNO' || tipo.value === 'NOCTURNO';
      cSede.hidden = !trabaja;
      cMotivo.hidden = !(trabaja && propia !== null && Number(sede.value) !== propia);
      varios.hidden = !esAusencia(tipo.value);
    }
    tipo.addEventListener('change', segunTipo);
    sede.addEventListener('change', segunTipo);
    segunTipo();
    const forma = N('form', { clase: 'formulario', id: 'sem-form', novalidate: true });
    forma.appendChild(N('h3', { texto: f.nombre + ' · ' + DIAS_LARGOS[abierto.i] + ' ' + larga(d.fecha) + (d.feriado ? ' · Feriado: ' + d.feriado : '') }));
    forma.appendChild(N('div', { clase: 'fila fila-completa' }, [campo('Ese día tendrá', tipo), cSede, cMotivo, varios]));
    if (d.feriado) { forma.appendChild(N('p', { clase: 'nota fila-completa', texto: 'Es feriado: si trabaja, se le paga doble (lo calculará el tareo).' })); }
    forma.appendChild(error);
    forma.appendChild(N('div', { clase: 'acciones' }, [N('button', { type: 'submit', clase: 'boton', texto: 'Guardar' }), boton('Cancelar', function () { abierto = null; avisar(''); repintar(); })]));
    forma.addEventListener('submit', function (e) {
      e.preventDefault();
      const trabaja = tipo.value === 'DIURNO' || tipo.value === 'NOCTURNO';
      enviar('/api/v1/programacion/dia', { agenteId: f.id, fecha: d.fecha, tipo: tipo.value, sedeId: trabaja && sede.value ? Number(sede.value) : null, motivo: trabaja && !cMotivo.hidden ? motivo.value : null },
        'No se pudo guardar ese día.', error);
    });
    return forma;
  }

  // ==================================================================== ausencia de varios días (D277)
  const AUSENCIAS = [['VACACIONES', 'Vacaciones'], ['DESCANSO_MEDICO', 'Descanso médico'], ['PERMISO', 'Permiso']];
  function esAusencia(t) { return AUSENCIAS.some(function (a) { return a[0] === t; }); }
  function abrirAusencia(agenteId, tipo, desde) {
    cerrarFormularios();
    ausencia = { agenteId: agenteId, tipo: tipo, desde: desde };
    avisar('');
    mostrarFormulario();
  }

  function formularioAusencia() {
    const personas = datos.filas.map(function (f) {
      const s = f.sedeId ? sedeDe(f.sedeId) : null;
      return [String(f.id), f.nombre + (s ? ' (' + s.codigo + ' · ' + s.nombre + ')' : f.tipo === 'DESCANSERO' ? ' (descansero)' : '')];
    });
    const quien = selector([['', 'Elige a la persona…']].concat(personas), ausencia.agenteId, 'Persona que se ausenta');
    const tipo = selector(AUSENCIAS, ausencia.tipo || 'VACACIONES', 'Motivo de la ausencia');
    const desde = N('input', { type: 'date', min: datos.hoy, max: datos.ultimoDia, value: ausencia.desde || '' });
    const hasta = N('input', { type: 'date', min: datos.hoy, max: datos.ultimoDia, value: '' });
    const cuenta = N('p', { clase: 'nota fila-completa', role: 'status' });
    const error = N('p', { clase: 'aviso-error', role: 'alert', hidden: true });
    function contar() {
      if (desde.value) { hasta.min = desde.value; }
      const n = desde.value && hasta.value ? Math.round((comoFecha(hasta.value) - comoFecha(desde.value)) / 86400000) + 1 : 0;
      cuenta.textContent = n > 0 ? 'Son ' + (n === 1 ? '1 día' : n + ' días') + ', del ' + larga(desde.value) + ' al ' + larga(hasta.value) + '.' : (desde.value && hasta.value ? '«Hasta» no puede ser antes que «Desde».' : 'Elige desde qué día y hasta qué día, los dos incluidos.');
    }
    desde.addEventListener('input', contar);
    hasta.addEventListener('input', contar);
    contar();
    const forma = N('form', { clase: 'formulario', id: 'sem-form', novalidate: true });
    forma.appendChild(N('h3', { texto: 'Ausencia de varios días' }));
    forma.appendChild(N('p', { clase: 'nota fila-completa', texto: 'Se marcan todos los días del rango, también sus días de descanso. Los turnos que tenía esos días se quitan y sus puestos quedan libres. Se puede hasta el ' + larga(datos.ultimoDia) + '.' }));
    forma.appendChild(N('div', { clase: 'fila fila-completa' }, [campo('Persona', quien), campo('Motivo', tipo, 'campo-medio'), campo('Desde', desde, 'campo-corto'), campo('Hasta (incluido)', hasta, 'campo-corto')]));
    forma.appendChild(cuenta);
    forma.appendChild(error);
    forma.appendChild(N('div', { clase: 'acciones' }, [N('button', { type: 'submit', clase: 'boton', texto: 'Guardar ausencia' }), boton('Cancelar', function () { cerrarFormularios(); avisar(''); repintar(); })]));
    forma.addEventListener('submit', function (e) {
      e.preventDefault();
      enviar('/api/v1/programacion/ausencia', { agenteId: quien.value ? Number(quien.value) : null, tipo: tipo.value, desde: desde.value, hasta: hasta.value },
        'No se pudo guardar la ausencia.', error, function (hecho) { quedaron = hecho && hecho.libres && hecho.libres.length ? hecho.libres : null; });
    });
    return forma;
  }

  /* Los puestos que dejó libres la ausencia que se acaba de guardar. */
  function listaQuedaron() {
    const lista = N('ul', { clase: 'lista-dias' });
    for (const q of quedaron) {
      const f = comoFecha(q.fecha);
      lista.appendChild(N('li', { texto: DIAS[(f.getDay() + 6) % 7] + ' ' + larga(q.fecha) + ' · ' + q.puesto }));
    }
    return N('div', { clase: 'aviso', id: 'sem-quedaron' }, [N('strong', { texto: 'Puestos que quedan libres por esa ausencia' }), lista,
      N('div', { clase: 'acciones' }, [boton('Cerrar lista', function () { quedaron = null; repintar(); })])]);
  }

  function formularioArmar() {
    const conFeriado = datos.dias.filter(function (d) { return d.feriado; });
    const forma = N('form', { clase: 'formulario', id: 'sem-form', novalidate: true });
    forma.appendChild(N('h3', { texto: 'Programar la semana del ' + corta(datos.lunes) + ' al ' + larga(datos.domingo) }));
    forma.appendChild(N('p', { clase: 'nota fila-completa', texto: 'El sistema llena, en TODAS las sedes, los días que todavía están sin programar: cada titular trabaja en su sede y turno habituales y descansa en sus días de descanso; los descanseros solo reciben su descanso y quedan disponibles para cubrir puestos. Lo que ya programaste a mano no se toca.' }));
    const modo = selector([['TRABAJAN', 'Todos trabajan (después marcas a quién le toca libre)'], ['LIBRES', 'Todos quedan libres (después marcas quién trabaja)']], 'TRABAJAN', 'En los feriados');
    if (conFeriado.length) {
      forma.appendChild(N('div', { clase: 'fila fila-completa' }, [campo('Esta semana tiene feriado (' + conFeriado.map(function (d) { return corta(d.fecha) + ' ' + d.feriado; }).join(', ') + '). Ese día:', modo)]));
    }
    const error = N('p', { clase: 'aviso-error', role: 'alert', hidden: true });
    forma.appendChild(error);
    forma.appendChild(N('div', { clase: 'acciones' }, [N('button', { type: 'submit', clase: 'boton', texto: 'Programar la semana' }), boton('Cancelar', function () { cerrarFormularios(); repintar(); })]));
    forma.addEventListener('submit', function (e) { e.preventDefault(); enviar('/api/v1/programacion/semana/armar', { desde: datos.lunes, feriados: modo.value }, 'No se pudo programar la semana.', error); });
    return forma;
  }

  function cabecera(primera) {
    const celdas = [N('th', { texto: primera })];
    datos.dias.forEach(function (d, i) {
      const th = N('th', { clase: d.fecha === datos.hoy ? 'hoy' : '' }, [DIAS[i] + ' ' + corta(d.fecha) + (d.fecha === datos.hoy ? ' (hoy)' : '')]);
      if (d.feriado) { th.appendChild(N('div', { clase: 'feriado-marca', texto: '★ ' + d.feriado })); }
      celdas.push(th);
    });
    return N('thead', {}, [N('tr', {}, celdas)]);
  }

  function tablaSemana(filas, enSede) {
    const cuerpo = N('tbody', {});
    if (!filas.length) { cuerpo.appendChild(N('tr', {}, [N('td', { colspan: '8', texto: enSede === null ? 'No hay descanseros vigentes. Regístralos en «Personal».' : 'Esta sede no tiene titulares ni nadie programado esta semana.' })])); }
    for (const f of filas) {
      const quien = [N('strong', { texto: f.nombre })];
      const detalle = f.tipo === 'DESCANSERO' ? 'Descansero · zona ' + (ZONAS[f.zona] || f.zona) : (enSede !== null && f.sedeId !== enSede ? 'De otra sede' : 'Titular · ' + (TURNOS[f.turno] || 'sin turno'));
      quien.push(N('div', { clase: 'nota', texto: detalle }));
      const tr = N('tr', {}, [N('td', {}, quien)]);
      for (let i = 0; i < 7; i++) { tr.appendChild(N('td', { clase: 'celda-td' }, [celda(f, i, enSede)])); }
      cuerpo.appendChild(tr);
    }
    const pie = [];
    if (enSede !== null) {
      const s = sedeDe(enSede);
      if (s) {
        for (const t of [['Programados de día', s.programadosDiurno, s.diurno], ['Programados de noche', s.programadosNocturno, s.nocturno]]) {
          const tr = N('tr', { clase: 'fila-pie' }, [N('td', { texto: t[0] + ' (pide ' + t[2] + ')' })]);
          t[1].forEach(function (n) {
            const clase = n === t[2] ? 'chip-activo' : (n < t[2] ? 'chip-pendiente' : 'chip-bloqueado');
            tr.appendChild(N('td', { clase: 'celda-td' }, [N('span', { clase: 'chip ' + clase, texto: n + ' de ' + t[2] })]));
          });
          pie.push(tr);
        }
      }
    }
    return N('div', { clase: 'rollo' }, [N('table', { clase: 'tabla-semana' }, [cabecera(enSede === null ? 'Descansero' : 'Agente'), cuerpo, N('tfoot', {}, pie)])]);
  }

  function leyenda() {
    const l = N('p', { clase: 'nota leyenda' });
    const piezas = [['dia-d', 'D', 'día'], ['dia-n', 'N', 'noche'], ['dia-reten', 'RD / RN', 'retén'], ['dia-otra', 'D · S07', 'trabaja en otra sede'], ['dia-d', 'D + N · S07', 'dos turnos el mismo día'], ['dia-feriado', 'D', 'feriado trabajado (paga doble)'],
      edita() ? ['dia-libre', 'X P M V F', 'descanso, permiso, descanso médico, vacaciones, feriado libre'] : ['dia-libre', 'X P/M V F', 'descanso, permiso o descanso médico, vacaciones, feriado libre'],
      ['dia-vacio', '—', 'sin programar']];
    for (const p of piezas) { l.appendChild(N('span', { clase: 'celda ' + p[0], texto: p[1] })); l.appendChild(document.createTextNode(' ' + p[2] + ' ')); }
    return l;
  }

  async function pintarSemana(c) {
    if (!(await cargarSemana())) { return; }
    if (vista === '' && datos.sedes.length) { vista = datos.sedes[0].id; }
    if (vista !== 'DESC' && !sedeDe(vista) && datos.sedes.length) { vista = datos.sedes[0].id; }
    c.appendChild(linea(edita()
      ? 'Aquí decides qué hace cada persona cada día. De esta programación sale el tablero de «Sedes y relevos»: quien no esté programado no aparece ahí. Pulsa un día para cambiarlo. Los días pasados y los turnos que ya empezaron no se cambian.'
      : 'Aquí ves qué tiene programado cada persona cada día, en todas las sedes. Es solo para mirar: la programación la cambia el administrador.'));
    c.appendChild(navegacion());
    const opciones = datos.sedes.map(function (s) { return [String(s.id), s.codigo + ' · ' + s.nombre + ' (' + ZONAS[s.zona] + ')']; });
    opciones.push(['DESC', 'Descanseros (todos)']);
    const ver = selector(opciones, vista, 'Ver');
    ver.addEventListener('change', function () { vista = ver.value === 'DESC' ? 'DESC' : Number(ver.value); abierto = null; quedaron = null; repintar(); });
    c.appendChild(N('div', { clase: 'fila' }, [campo('Ver la semana de', ver)].concat(edita() ? [boton('Programar la semana automáticamente…', function () { cerrarFormularios(); armar = true; avisar(''); repintar(); }, 'boton'),
      boton('Vacaciones, descanso médico o permiso…', function () { abrirAusencia(null, 'VACACIONES', null); })] : [])));
    if (datos.sinProgramar > 0) {
      c.appendChild(linea('En esta semana hay ' + datos.sinProgramar + ' días de titulares sin programar (contando todas las sedes).' + (edita() ? ' «Programar la semana automáticamente…» los llena; si ya lo hiciste, son los que no entraron porque su sede ya tiene todos los agentes que pide.' : ''), 'aviso'));
    }
    if (!edita()) { cerrarFormularios(); }
    if (quedaron) { c.appendChild(listaQuedaron()); }
    if (armar) { c.appendChild(formularioArmar()); }
    else if (ausencia) { c.appendChild(formularioAusencia()); }
    else if (abierto) { const f = formularioDia(); if (f) { c.appendChild(f); } }
    const enSede = vista === 'DESC' ? null : vista;
    const filas = datos.filas.filter(function (f) {
      if (enSede === null) { return f.tipo === 'DESCANSERO'; }
      return f.sedeId === enSede || f.dias.some(function (d) { return d.sedeId === enSede; });
    });
    c.appendChild(tablaSemana(filas, enSede));
    c.appendChild(leyenda());
  }

  // ==================================================================== descanseros
  function filaPuesto(p) {
    const quien = p.titular ? [N('strong', { texto: p.titular }), N('div', { clase: 'nota', texto: p.ausencia })] : [N('span', { clase: 'nota', texto: p.ausencia })];
    let cubre;
    let accion = null;
    if (p.cubreId) {
      cubre = N('span', { clase: 'chip chip-activo', texto: p.cubre || 'Cubierto' });
      if (p.puedeQuitar) {
        accion = boton('Quitar', function () { enviar('/api/v1/programacion/dia', { agenteId: p.cubreId, fecha: delDia.fecha, tipo: 'SIN_PROGRAMAR' }, 'No se pudo quitar.'); });
      }
    } else {
      cubre = N('span', { clase: 'chip chip-pendiente', texto: 'Sin cubrir' });
      if (!edita()) { accion = null; }
      else if (!p.editable) { accion = N('span', { clase: 'nota', texto: 'Ese turno ya terminó.' }); }
      else if (!delDia.disponibles.length) { accion = N('span', { clase: 'nota', texto: 'No queda ningún descansero disponible este día.' }); }
      else {
        const deLaZona = delDia.disponibles.filter(function (d) { return d.zona === p.zona; });
        const otros = delDia.disponibles.filter(function (d) { return d.zona !== p.zona; });
        const opciones = [['', 'Elegir descansero…']].concat(deLaZona.concat(otros).map(function (d) { return [String(d.id), d.nombre + ' (zona ' + (ZONAS[d.zona] || d.zona) + ')']; }));
        const sel = selector(opciones, '', 'Descansero que cubre ' + p.sede + ' de ' + TURNOS[p.turno]);
        sel.addEventListener('change', function () {
          if (!sel.value) { return; }
          enviar('/api/v1/programacion/dia', { agenteId: Number(sel.value), fecha: delDia.fecha, tipo: p.turno, sedeId: p.sedeId, cubreA: p.titularId }, 'No se pudo asignar.');
        });
        accion = N('div', { clase: 'acciones' }, [sel]);
      }
    }
    return N('tr', {}, [N('td', { texto: p.sede }), N('td', { texto: TURNOS[p.turno] }), N('td', {}, quien), N('td', {}, [cubre]), N('td', {}, [accion])]);
  }

  async function pintarDescanseros(c) {
    if (!(await cargarSemana())) { return; }
    if (!dia || dia < datos.lunes || dia > datos.domingo) { dia = datos.hoy >= datos.lunes && datos.hoy <= datos.domingo ? datos.hoy : datos.lunes; }
    if (!(await cargarDia())) { return; }
    if (edita()) {
      c.appendChild(N('div', { clase: 'ayuda' }, [
        N('strong', { texto: 'Cómo se programa a los descanseros, en 3 pasos' }),
        N('ol', {}, [
          N('li', { texto: 'Elige el día. Verás los puestos que quedan libres: los de los titulares que no trabajan ese día (descanso, permiso, descanso médico, vacaciones o feriado) y las plazas que no tienen titular.' }),
          N('li', { texto: 'En cada puesto libre, elige al descansero que lo cubre. Solo salen los que están disponibles ese día; primero, los de la zona.' }),
          N('li', { texto: 'Abajo ves la semana de cada descansero, para que nadie quede sin día libre ni con dos puestos el mismo día.' })
        ])
      ]));
    } else {
      c.appendChild(linea('Aquí ves, día por día, los puestos que quedan libres y qué descansero los cubre. Es solo para mirar.'));
    }
    c.appendChild(navegacion());
    const dias = N('div', { clase: 'sub-menu' });
    datos.dias.forEach(function (d, i) {
      dias.appendChild(N('button', { type: 'button', clase: 'boton-2', 'aria-pressed': d.fecha === dia ? 'true' : 'false', texto: DIAS[i] + ' ' + corta(d.fecha) + (d.feriado ? ' ★' : ''),
        alClic: function () { dia = d.fecha; avisar(''); repintar(); } }));
    });
    c.appendChild(dias);
    const i = datos.dias.findIndex(function (d) { return d.fecha === dia; });
    c.appendChild(N('div', { clase: 'fila' }, [
      N('strong', { clase: 'semana-titulo', texto: DIAS_LARGOS[i] + ' ' + larga(dia) + (delDia.feriado ? ' (feriado: ' + delDia.feriado + ')' : '') + ': ' + delDia.libres + ' sin cubrir · ' + delDia.cubiertos + ' cubiertos · ' + delDia.disponibles.length + ' descanseros disponibles' })
    ].concat(edita() ? [boton('Repartir a los disponibles automáticamente', function () { enviar('/api/v1/programacion/descanseros/repartir', { fecha: dia }, 'No se pudo repartir.'); })] : [])));
    if (delDia.sinProgramar > 0) {
      c.appendChild(linea('Ese día hay ' + delDia.sinProgramar + ' titulares todavía sin programar: no cuentan como puestos libres.' + (edita() ? ' Primero programa la semana en «Semana».' : ''), 'aviso'));
    }
    const cuerpo = N('tbody', {});
    if (!delDia.puestos.length) { cuerpo.appendChild(N('tr', {}, [N('td', { colspan: '5', texto: 'Ese día no queda ningún puesto libre.' })])); }
    for (const p of delDia.puestos) { cuerpo.appendChild(filaPuesto(p)); }
    c.appendChild(N('div', { clase: 'rollo' }, [N('table', {}, [
      N('thead', {}, [N('tr', {}, ['Sede', 'Turno', 'Puesto que queda libre', '¿Quién lo cubre?', ''].map(function (t) { return N('th', { texto: t }); }))]),
      cuerpo
    ])]));
    c.appendChild(N('h3', { texto: 'La semana de cada descansero' }));
    if (quedaron) { c.appendChild(listaQuedaron()); }
    if (ausencia) { c.appendChild(formularioAusencia()); }
    else if (abierto) { const f = formularioDia(); if (f) { c.appendChild(f); } }
    c.appendChild(tablaSemana(datos.filas.filter(function (f) { return f.tipo === 'DESCANSERO'; }), null));
    c.appendChild(leyenda());
  }

  // ==================================================================== supervisores
  /* La semana de los supervisores (D59): cada día, trabaja o descansa. Se pinta debajo de la lista
     de supervisores. Si no se anota nada, vale el descanso habitual de cada uno. */
  async function pintarSupervisores(c) {
    const r = await ctx.pedir('GET', '/api/v1/programacion/supervisores' + (lunes ? '?desde=' + encodeURIComponent(lunes) : ''));
    if (!r.bien) { c.appendChild(linea(mensaje(r, 'No se pudo cargar la semana de los supervisores.'), 'aviso-error')); return; }
    const s = r.datos;
    datos = { lunes: s.lunes, domingo: s.domingo, hoy: s.hoy, dias: s.dias, sedes: [], filas: [] };
    lunes = s.lunes;
    c.appendChild(N('h3', { texto: 'La semana de los supervisores' }));
    c.appendChild(linea('Los supervisores también rotan y descansan. Pulsa un día para pasar de «Trabaja» a «Descansa» (o al revés): lo que no cambies sigue su descanso habitual. Los días con borde ámbar son cambios respecto de lo habitual. El panel «Servicios del turno» de «Sedes y relevos» cuenta solo a los que trabajan ese día.'));
    c.appendChild(navegacion());
    const dia = N('input', { type: 'number', min: '0', max: '20', step: '1', value: String(s.requeridosDia), clase: 'numero', 'aria-label': 'Supervisores requeridos de día' });
    const noche = N('input', { type: 'number', min: '0', max: '20', step: '1', value: String(s.requeridosNoche), clase: 'numero', 'aria-label': 'Supervisores requeridos de noche' });
    if (s.puedoCambiarRequeridos) {
      const guardar = boton('Guardar', function () { enviar('/api/v1/programacion/supervisores/requeridos', { dia: dia.value === '' ? null : Number(dia.value), noche: noche.value === '' ? null : Number(noche.value) }, 'No se pudo guardar.'); });
      guardar.disabled = true;
      const cambio = function () { guardar.disabled = Number(dia.value) === s.requeridosDia && Number(noche.value) === s.requeridosNoche; };
      dia.addEventListener('input', cambio);
      noche.addEventListener('input', cambio);
      c.appendChild(N('div', { clase: 'fila' }, [campo('Supervisores que se requieren de día', dia, 'campo-corto'), campo('Y de noche', noche, 'campo-corto'), guardar]));
    }
    const cuerpo = N('tbody', {});
    if (!s.filas.length) { cuerpo.appendChild(N('tr', {}, [N('td', { colspan: '8', texto: 'Todavía no hay supervisores en la lista.' })])); }
    for (const f of s.filas) {
      const tr = N('tr', {}, [N('td', {}, [N('strong', { texto: f.nombre }), N('div', { clase: 'nota', texto: TURNOS[f.turno] + ' · ' + f.zonas.map(function (z) { return ZONAS[z] || z; }).join(', ') })])]);
      f.dias.forEach(function (d, i) {
        const atributos = { clase: 'celda ' + (d.trabaja ? 'sup-trabaja' : 'sup-descansa') + (d.cambiado ? ' sup-cambiado' : ''), texto: d.trabaja ? 'Trabaja' : 'Descansa',
          'aria-label': f.nombre + ', ' + DIAS_LARGOS[i] + ': ' + (d.trabaja ? 'trabaja' : 'descansa') + (d.cambiado ? ' (cambio respecto de lo habitual)' : '') };
        let nodo;
        if (d.editable) {
          atributos.type = 'button';
          atributos.alClic = function () { enviar('/api/v1/programacion/supervisores/dia', { supervisorId: f.id, fecha: s.dias[i].fecha, trabaja: !d.trabaja }, 'No se pudo cambiar ese día.'); };
          nodo = N('button', atributos);
        } else { nodo = N('span', atributos); }
        tr.appendChild(N('td', { clase: 'celda-td' }, [nodo]));
      });
      cuerpo.appendChild(tr);
    }
    const pie = [];
    for (const t of [['En servicio de día', s.enServicioDia, s.requeridosDia], ['En servicio de noche', s.enServicioNoche, s.requeridosNoche]]) {
      const tr = N('tr', { clase: 'fila-pie' }, [N('td', { texto: t[0] + ' (se requieren ' + t[2] + ')' })]);
      t[1].forEach(function (n) {
        const clase = n === t[2] ? 'chip-activo' : (n < t[2] ? 'chip-pendiente' : 'chip-bloqueado');
        tr.appendChild(N('td', { clase: 'celda-td' }, [N('span', { clase: 'chip ' + clase, texto: n + ' de ' + t[2] })]));
      });
      pie.push(tr);
    }
    c.appendChild(N('div', { clase: 'rollo' }, [N('table', { clase: 'tabla-semana' }, [cabecera('Supervisor'), cuerpo, N('tfoot', {}, pie)])]));
  }

  function reiniciar() { cerrarFormularios(); }
  function iniciar(contexto, avisarProg, repintarProg) { ctx = contexto; avisar = avisarProg; repintar = repintarProg; }

  return { iniciar: iniciar, pintarSemana: pintarSemana, pintarDescanseros: pintarDescanseros, pintarSupervisores: pintarSupervisores, reiniciar: reiniciar };
})();
