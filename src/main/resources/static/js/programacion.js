'use strict';
/* Pantalla «Programación» (fase F1.5, primera parte): personal (titulares y descanseros), agentes
   que pide cada sede por turno, lista de supervisores y feriados. Solo la ve el administrador.
   Todo texto entra con textContent (CECOM.nodo). El SERVIDOR valida y decide: esta pantalla solo
   ayuda a llenar los datos. Nada se borra: se da de baja o se quita, y queda en la bitácora. */
const PROGRAMACION = (function () {
  const N = CECOM.nodo;
  const ZONAS = { NORTE: 'Norte', SUR: 'Sur', ESTE: 'Este', CENTRO: 'Centro' };
  const TURNOS = { DIURNO: 'Día', NOCTURNO: 'Noche' };
  const TIPOS = { TITULAR: 'Titular', DESCANSERO: 'Descansero' };
  const DIAS = ['Lunes', 'Martes', 'Miércoles', 'Jueves', 'Viernes', 'Sábado', 'Domingo'];
  const SECCIONES = [['semana', 'Semana'], ['descanseros', 'Descanseros'], ['personal', 'Personal'], ['sedes', 'Agentes por sede'], ['supervisores', 'Supervisores'], ['feriados', 'Feriados']];

  let ctx = null;
  let datos = null;            // { agentes, sedes, supervisores, feriados, dotacionMax }
  let seccion = 'semana';
  let pintura = 0;             // número de la última vez que se pintó (descarta pinturas atrasadas)
  let abierto = null;          // formulario abierto: { tipo: 'agente' | 'bajaAgente' | 'supervisor' | 'bajaSupervisor', id }
  let ocupado = false;         // hay un envío en curso (evita el doble clic)
  let app = {};                // estado de la app de cada agente (por id), fase F2.1
  let codigoApp = null;        // código recién generado: { agenteId, codigo, vence }. Se muestra una sola vez.
  const filtro = { texto: '', zona: '', tipo: '', bajas: false, sinCelular: false, zonaSedes: '' };

  function porId(id) { return document.getElementById(id); }
  /* El resultado se muestra arriba Y se trae a la vista, para que nadie se quede sin saber qué pasó. */
  function avisar(texto, clase) {
    ctx.avisar('prog-aviso', texto, clase);
    if (texto) { porId('prog-aviso').scrollIntoView({ behavior: 'smooth', block: 'nearest' }); }
  }
  function mensaje(r, porDefecto) { return (r.datos && r.datos.mensaje) || porDefecto; }
  function boton(texto, alClic, clase) { return N('button', { type: 'button', clase: clase || 'boton-2', texto: texto, alClic: alClic }); }
  function linea(texto, clase) { return N('p', { clase: clase || 'nota', texto: texto }); }
  function campo(etiqueta, control, clase) { return N('label', { clase: 'campo' + (clase ? ' ' + clase : '') }, [etiqueta, control]); }
  function persona(x) { return x.apellidos + ', ' + x.nombres; }

  function selector(opciones, elegido, etiqueta) {
    const s = N('select', { 'aria-label': etiqueta });
    for (const o of opciones) { s.appendChild(N('option', { value: o[0], texto: o[1] })); }
    s.value = elegido === null || elegido === undefined ? '' : String(elegido);
    return s;
  }
  function casilla(texto, marcada) {
    const c = N('input', { type: 'checkbox' });
    c.checked = !!marcada;
    return { control: c, nodo: N('label', { clase: 'campo casilla' }, [c, texto]) };
  }

  async function cargar() {
    const r = await ctx.pedir('GET', '/api/v1/personal');
    if (!r.bien) { avisar(mensaje(r, 'No se pudieron cargar los datos del personal.'), 'aviso-error'); return false; }
    datos = r.datos;
    if (!(await cargarApp())) { app = {}; }
    return true;
  }

  /* El estado de la app cambia desde el celular del agente (activa, responde el aviso, sale), sin
     que nadie toque la consola: por eso se vuelve a leer al abrir el panel «App…» de un agente. */
  async function cargarApp() {
    const a = await ctx.pedir('GET', '/api/v1/personal/app');
    if (!a.bien) { return false; }
    app = {};
    for (const e of a.datos) { app[e.agenteId] = e; }
    return true;
  }

  /* Envía un cambio. Si no se pudo, el motivo se repite junto al botón (parrafo), no solo arriba. */
  async function enviar(ruta, cuerpo, porDefecto, parrafo) {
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
      abierto = null;
      codigoApp = null;
      await cargar();
      pintar();
      avisar(mensaje(r, 'Hecho.'), 'aviso-bien');
    } finally { ocupado = false; }
  }

  function parrafoError() { return N('p', { clase: 'aviso-error', role: 'alert', hidden: true }); }
  function cerrarFormulario() { abierto = null; codigoApp = null; avisar(''); pintar(); }
  function abrir(tipo, id) { abierto = { tipo: tipo, id: id }; codigoApp = null; avisar(''); pintar(); porId('prog-form').scrollIntoView({ behavior: 'smooth', block: 'nearest' }); }

  function formularioMotivo(texto, etiqueta, ruta) {
    const f = N('form', { clase: 'formulario', novalidate: true });
    const motivo = N('textarea', { maxlength: '500', rows: '2', 'aria-label': 'Motivo' });
    const error = parrafoError();
    f.appendChild(N('label', { clase: 'campo campo-ancho' }, [texto + ' Motivo (mínimo 10 letras):', motivo]));
    f.appendChild(error);
    f.appendChild(N('div', { clase: 'acciones' }, [N('button', { type: 'submit', clase: 'boton', texto: etiqueta }), boton('Cancelar', cerrarFormulario)]));
    f.addEventListener('submit', function (e) { e.preventDefault(); enviar(ruta, { motivo: motivo.value }, 'No se pudo completar.', error); });
    return f;
  }

  // ==================================================================== PERSONAL
  const DOCUMENTOS = { DNI: 'DNI', CE: 'Carnet de extranjería' };
  function docDe(a) { return a.documento === 'CE' ? 'carnet de extranjería' : 'DNI'; }
  function puestoDe(a) { return a.sede ? a.sede + ' · ' + TURNOS[a.turno] : 'Sin sede fija'; }

  function formularioAgente(a) {
    const f = N('form', { clase: 'formulario', novalidate: true });
    const apellidos = N('input', { type: 'text', maxlength: '80', autocomplete: 'off', value: a ? a.apellidos : '' });
    const nombres = N('input', { type: 'text', maxlength: '80', autocomplete: 'off', value: a ? a.nombres : '' });
    // D252: el agente tiene DNI o, si es extranjero, carnet de extranjería.
    const documento = selector(Object.keys(DOCUMENTOS).map(function (d) { return [d, DOCUMENTOS[d]]; }), a ? a.documento : 'DNI', 'Documento');
    const dni = N('input', { type: 'text', inputmode: 'numeric', maxlength: '8', autocomplete: 'off', value: a ? a.dni : '' });
    const tituloNumero = document.createTextNode('');
    const cNumero = N('label', { clase: 'campo campo-medio' }, [tituloNumero, dni]);
    function segunDocumento() {
      const carnet = documento.value === 'CE';
      tituloNumero.textContent = carnet ? 'Carnet (9 a 12 números)' : 'DNI (8 números)';
      dni.setAttribute('maxlength', carnet ? '12' : '8');
    }
    documento.addEventListener('change', segunDocumento);
    segunDocumento();
    const celular = N('input', { type: 'text', inputmode: 'numeric', maxlength: '11', autocomplete: 'off', value: a && a.celular ? a.celular : '' });
    const tipo = selector([['TITULAR', 'Titular (tiene sede y turno fijos)'], ['DESCANSERO', 'Descansero (cubre descansos, sin sede fija)']], a ? a.tipo : 'TITULAR', 'Tipo de agente');
    const sedes = [['', 'Elige la sede…']].concat(datos.sedes.map(function (s) { return [String(s.id), s.codigo + ' · ' + s.nombre + ' (' + ZONAS[s.zona] + ')']; }));
    const sede = selector(sedes, a && a.sedeId ? a.sedeId : '', 'Sede habitual');
    const turno = selector([['DIURNO', 'Día (' + CECOM.tramo('DIURNO') + ')'], ['NOCTURNO', 'Noche (' + CECOM.tramo('NOCTURNO') + ')']], a && a.turno ? a.turno : 'DIURNO', 'Turno habitual');
    const zona = selector(Object.keys(ZONAS).map(function (z) { return [z, ZONAS[z]]; }), a ? a.zona : 'NORTE', 'Zona del descansero');
    const arma = casilla('Porta arma (dato informativo)', a && a.conArma);
    const dias = DIAS.map(function (d, i) { const c = casilla(d, a && a.descansos.indexOf(i + 1) >= 0); c.valor = i + 1; return c; });
    const cSede = campo('Sede habitual', sede);
    const cTurno = campo('Turno habitual', turno, 'campo-corto');
    const cZona = campo('Zona donde cubre descansos', zona, 'campo-corto');
    const error = parrafoError();
    function segunTipo() {
      const titular = tipo.value === 'TITULAR';
      cSede.hidden = !titular; cTurno.hidden = !titular; cZona.hidden = titular;
    }
    tipo.addEventListener('change', segunTipo);
    segunTipo();
    f.appendChild(N('h3', { texto: a ? 'Cambiar datos de ' + persona(a) : 'Nuevo agente' }));
    f.appendChild(N('div', { clase: 'fila fila-completa' }, [campo('Apellidos', apellidos), campo('Nombres', nombres), campo('Documento', documento, 'campo-medio'), cNumero, campo('Celular (opcional)', celular, 'campo-corto')]));
    f.appendChild(N('div', { clase: 'fila fila-completa' }, [campo('Tipo', tipo), cSede, cTurno, cZona, arma.nodo]));
    f.appendChild(N('fieldset', { clase: 'grupo' }, [N('legend', { texto: 'Días de descanso habituales (con ellos se arma la semana; puede quedar sin marcar)' })].concat(dias.map(function (d) { return d.nodo; }))));
    f.appendChild(error);
    // D277: si el cambio alcanza días ya programados, aquí se muestran antes de guardar.
    const semana = N('div', { clase: 'fila-completa semana-cambia', hidden: true, role: 'status' });
    f.appendChild(semana);
    const mio = abierto;
    let cancelado = false;
    const acciones = N('div', { clase: 'acciones' }, [N('button', { type: 'submit', clase: 'boton', texto: a ? 'Guardar cambios' : 'Registrar agente' }), boton('Cancelar', function () { cancelado = true; cerrarFormulario(); })]);
    f.appendChild(acciones);
    function ocultarSemana() { CECOM.vaciar(semana); semana.hidden = true; acciones.hidden = false; }
    // Si se corrige un dato, los días que se mostraron ya no valen: hay que revisarlos de nuevo.
    f.addEventListener('input', ocultarSemana);
    f.addEventListener('change', ocultarSemana);
    function escrito() {
      const titular = tipo.value === 'TITULAR';
      return {
        documento: documento.value, dni: dni.value, nombres: nombres.value, apellidos: apellidos.value, celular: celular.value, tipo: tipo.value,
        sedeId: titular && sede.value ? Number(sede.value) : null, turno: titular ? turno.value : null,
        zona: titular ? null : zona.value, conArma: arma.control.checked,
        descansos: dias.filter(function (x) { return x.control.checked; }).map(function (x) { return x.valor; }), version: a ? a.version : null
      };
    }
    f.addEventListener('submit', async function (e) {
      e.preventDefault();
      if (!acciones.hidden && !ocupado) {
        const cuerpo = escrito();
        if (!a) { enviar('/api/v1/personal/agentes', cuerpo, 'No se pudo guardar el agente.', error); return; }
        const ruta = '/api/v1/personal/agentes/' + a.id;
        const r = await revisarSemana(ruta, cuerpo, error);
        if (!r) { return; }
        // Se cerró el formulario mientras se revisaba: ya no se guarda nada (D279). Al pasar a «Semana»
        // sigue a la vista hasta que llegan los datos: por eso se mira también qué está abierto.
        if (!f.isConnected || abierto !== mio) {
          if (!cancelado) { avisar('No se guardó el cambio de ' + persona(a) + ': saliste del formulario mientras se revisaba su programación. Vuelve a hacerlo.', 'aviso-error'); }
          return;
        }
        if (JSON.stringify(escrito()) !== JSON.stringify(cuerpo)) {
          // Se corrigió un dato mientras se revisaba: lo de antes no se guarda ni se ofrece (D279).
          const m = 'Cambiaste un dato mientras se revisaba su programación. No se guardó nada: pulsa «Guardar cambios» otra vez.';
          avisar(m, 'aviso-error');
          error.textContent = m;
          error.hidden = false;
          return;
        }
        if (!r.cambian.length && !r.seQuedan.length) { enviar(ruta, cuerpo, 'No se pudo guardar el agente.', error); return; }
        error.hidden = true;
        avisar('');
        CECOM.vaciar(semana);
        semana.appendChild(panelSemana(r, function (huella) {
          enviar(ruta + (huella ? '?semana=' + encodeURIComponent(huella) : ''), cuerpo, 'No se pudo guardar el agente.', error)
            .then(function () { if (f.isConnected) { ocultarSemana(); } });   // no se guardó: hay que revisar los días de nuevo
        }, ocultarSemana));
        semana.hidden = false;
        acciones.hidden = true;
        semana.scrollIntoView({ behavior: 'smooth', block: 'nearest' });
      }
    });
    return f;
  }

  /* D277: pregunta al servidor qué días ya programados cambiarían. No guarda nada. Null si no se pudo. */
  async function revisarSemana(ruta, cuerpo, parrafo) {
    ocupado = true;
    try {
      const r = await ctx.pedir('POST', ruta + '/semana/revisar', cuerpo);
      if (r.bien) { return r.datos; }
      const m = mensaje(r, 'No se pudo revisar su programación. Inténtalo de nuevo.');
      avisar(m, 'aviso-error');
      parrafo.textContent = m;
      parrafo.hidden = false;
      return null;
    } finally { ocupado = false; }
  }

  function fechaConDia(iso) {
    const p = iso.split('-');
    const d = new Date(Number(p[0]), Number(p[1]) - 1, Number(p[2]), 12);
    return DIAS[(d.getDay() + 6) % 7] + ' ' + p[2] + '/' + p[1] + '/' + p[0];
  }

  /* Los días que cambiarían, los que se quedan igual (con el porqué) y los botones para decidir. */
  function panelSemana(r, guardar, volver) {
    const n = r.cambian.length;
    const c = N('div', { clase: 'aviso' });
    if (n) {
      c.appendChild(N('strong', { texto: n === 1 ? 'Este cambio alcanza a 1 día de su programación' : 'Este cambio alcanza a ' + n + ' días de su programación' }));
      c.appendChild(N('div', { clase: 'rollo rollo-dias' }, [N('table', {}, [
        N('thead', {}, [N('tr', {}, ['Día', 'Tiene ahora', 'Quedará'].map(function (t) { return N('th', { texto: t }); }))]),
        N('tbody', {}, r.cambian.map(function (d) { return N('tr', {}, [N('td', { texto: fechaConDia(d.fecha) }), N('td', { texto: d.hoy }), N('td', {}, [N('strong', { texto: d.quedara })])]); }))
      ])]));
    } else {
      c.appendChild(N('strong', { texto: 'Los días que ya están programados se quedan como están' }));
    }
    for (const t of r.avisos) { c.appendChild(N('p', { clase: 'aviso-error', texto: t })); }
    if (r.seQuedan.length) {
      // Se juntan los días que tienen lo mismo y se quedan por lo mismo.
      const grupos = {};
      for (const d of r.seQuedan) {
        const clave = d.porQue + '|' + d.hoy;
        grupos[clave] = grupos[clave] || { porQue: d.porQue, hoy: d.hoy, dias: [] };
        grupos[clave].dias.push(fechaConDia(d.fecha));
      }
      c.appendChild(N('p', { clase: 'nota', texto: r.seQuedan.length === 1 ? 'Este día no cambia:' : 'Estos ' + r.seQuedan.length + ' días no cambian:' }));
      c.appendChild(N('ul', { clase: 'lista-dias' }, Object.keys(grupos).map(function (k) {
        const g = grupos[k];
        return N('li', {}, [N('strong', { texto: g.hoy }), ', porque ' + g.porQue + ': ' + g.dias.join(', ') + '.']);
      })));
    }
    // Al descansero disponible, su descanso nuevo se le pone en las semanas ya armadas (D279).
    const vacios = r.cambian.some(function (d) { return d.hoy === 'Sin programar'; });
    c.appendChild(N('p', { clase: 'nota', texto: 'Las vacaciones, permisos, descansos médicos y feriados libres no se tocan. Los ' + (vacios ? 'demás ' : '') + 'días sin programar siguen así: se llenan con «Programar la semana automáticamente…».' }));
    c.appendChild(N('div', { clase: 'acciones' }, n
      ? [boton(n === 1 ? 'Guardar y cambiar ese día' : 'Guardar y cambiar esos ' + n + ' días', function () { guardar(r.huella); }, 'boton'), boton('Guardar sin tocar la semana', function () { guardar(null); }), boton('Volver', volver)]
      : [boton('Guardar', function () { guardar(null); }, 'boton'), boton('Volver', volver)]));
    return c;
  }

  /* ---- App del agente (fase F2.1): estado, código de activación y bloqueo ---- */
  const AVISOS_APP = { ACEPTO: 'aceptó el aviso de ubicación', NO_ACEPTO: 'NO aceptó el aviso de ubicación', PENDIENTE: 'aún no responde el aviso de ubicación' };
  function estadoApp(a) { return app[a.id] || { estado: 'SIN_ACTIVAR' }; }
  /* D275: la marca «No tiene celular» y la app activa nunca van juntas (lo cuida el servidor). */
  function sinCelular(e) { return !!e.sinCelularDesde && e.estado !== 'ACTIVA'; }
  function desdeCuando(e) { return 'Desde el ' + String(e.sinCelularDesde).replace(' a las ', ' ') + (e.sinCelularMotivo ? ' · ' + e.sinCelularMotivo : ''); }
  /* ¿El servidor manda ese dato? Si no se pudo leer el estado de la app, no se ofrece marcar a ciegas. */
  function sabeSinCelular() { return Object.keys(app).some(function (id) { return app[id].sinCelularDesde !== undefined; }); }
  /* El código que se le dio para el celular nuevo: la marca sigue hasta que lo use. */
  function codigoDelNuevo(e) { return e.codigoVence ? 'Código pendiente: vence el ' + e.codigoVence + '.' : e.codigoVencido ? 'Código vencido el ' + e.codigoVencido + ': genera otro.' : ''; }
  function textoEstadoApp(e) {
    if (sinCelular(e)) { return ['No tiene celular', desdeCuando(e), codigoDelNuevo(e)].filter(Boolean).join(' · '); }
    if (e.estado === 'ACTIVA') {
      return 'Activa en ' + e.celular + ' (último contacto ' + e.ultimoContacto + '). El agente ' + (AVISOS_APP[e.aviso] || AVISOS_APP.PENDIENTE) + '.'
        + (e.estadoCelular ? ' Estado del celular: ' + e.estadoCelular + '.' : '')
        + (e.codigoVence ? ' Hay un código pendiente para otro celular (vence el ' + e.codigoVence + ').' : '');
    }
    if (e.estado === 'CODIGO') { return 'Código pendiente: el agente todavía no lo usa. Vence el ' + e.codigoVence + '.'; }
    // Hallazgo 296: un código vencido no es lo mismo que «nunca tuvo código»: hay que darle otro.
    if (e.estado === 'CODIGO_VENCIDO') { return 'Código vencido el ' + e.codigoVencido + ': genera otro.'; }
    if (e.estado === 'BLOQUEADA') { return 'App bloqueada. ' + (e.bloqueo || ''); }
    return 'Sin activar: todavía no tiene un código.';
  }
  async function abrirApp(id) {
    abrir('appAgente', id);
    if (await cargarApp() && abierto && abierto.tipo === 'appAgente' && abierto.id === id) { pintar(); }
  }
  /* Vuelve a leer el estado sin cerrar el panel: el código recién generado sigue a la vista. */
  async function actualizarApp(parrafo) {
    if (ocupado) { return; }
    ocupado = true;
    try {
      if (await cargarApp()) {
        // Si el código recién generado ya no está pendiente (el agente lo usó, o se anuló), deja de
        // mostrarse: ya no sirve y solo confundiría.
        if (codigoApp && !estadoApp({ id: codigoApp.agenteId }).codigoVence) { codigoApp = null; }
        pintar();
        avisar('Estado de la app actualizado.', 'aviso-bien');
      }
      else { parrafo.textContent = 'No se pudo leer el estado de la app. Inténtalo de nuevo.'; parrafo.hidden = false; }
    } finally { ocupado = false; }
  }
  function celdaApp(a) {
    if (!a.activo) { return N('td', { texto: '—' }); }
    const e = estadoApp(a);
    if (sinCelular(e)) {
      return N('td', {}, [N('span', { clase: 'chip chip-parcial', texto: 'No tiene celular' }), N('div', { clase: 'nota', texto: desdeCuando(e) }),
        codigoDelNuevo(e) ? N('div', { clase: 'nota', texto: codigoDelNuevo(e) }) : null]);
    }
    if (e.estado === 'ACTIVA') {
      return N('td', {}, [N('span', { clase: 'chip chip-activo', texto: 'Activa' }),
        N('div', { clase: 'nota', texto: e.celular + ' · último contacto ' + e.ultimoContacto }),
        N('div', { clase: 'nota', texto: 'El agente ' + (AVISOS_APP[e.aviso] || AVISOS_APP.PENDIENTE) + '.' }),
        e.codigoVence ? N('div', { clase: 'nota', texto: 'Hay un código pendiente para otro celular (vence el ' + e.codigoVence + ').' }) : null]);
    }
    if (e.estado === 'CODIGO') { return N('td', {}, [N('span', { clase: 'chip chip-pendiente', texto: 'Código pendiente' }), N('div', { clase: 'nota', texto: 'Vence el ' + e.codigoVence })]); }
    if (e.estado === 'CODIGO_VENCIDO') { return N('td', {}, [N('span', { clase: 'chip chip-bloqueado', texto: 'Código vencido' }), N('div', { clase: 'nota', texto: 'Venció el ' + e.codigoVencido + ': genera otro.' })]); }
    if (e.estado === 'BLOQUEADA') { return N('td', {}, [N('span', { clase: 'chip chip-bloqueado', texto: 'App bloqueada' }), N('div', { clase: 'nota', texto: e.bloqueo || '' }), sabeSinCelular() ? N('div', { clase: 'nota', texto: 'Si no tiene otro celular, pulsa «No tiene celular…».' }) : null]); }
    return N('td', {}, [N('span', { clase: 'nota', texto: 'Sin activar' })]);
  }

  async function generarCodigo(a, parrafo) {
    if (ocupado) { return; }
    if (estadoApp(a).estado === 'ACTIVA' && !window.confirm(persona(a) + ' ya tiene la app activa. ¿Generar un código para OTRO celular? El celular actual sigue funcionando hasta que se active el nuevo; en ese momento queda bloqueado.')) { return; }
    ocupado = true;
    try {
      const r = await ctx.pedir('POST', '/api/v1/personal/agentes/' + a.id + '/app/codigo');
      if (!r.bien) {
        const m = mensaje(r, 'No se pudo generar el código.');
        avisar(m, 'aviso-error');
        parrafo.textContent = m; parrafo.hidden = false;
        return;
      }
      await cargar();
      codigoApp = { agenteId: a.id, codigo: r.datos.codigo, vence: r.datos.vence };
      pintar();
      avisar('Código generado para ' + r.datos.agente + '. Anótalo ahora: no se vuelve a mostrar.', 'aviso-bien');
    } finally { ocupado = false; }
  }

  function quitarMarca(a, parrafo) {
    if (window.confirm('¿Quitar la marca de ' + persona(a) + '? Su app quedó bloqueada: hasta que active una nueva, nadie podrá registrar su ingreso.')) {
      enviar('/api/v1/personal/agentes/' + a.id + '/sin-celular/quitar', undefined, 'No se pudo quitar la marca.', parrafo);
    }
  }

  function panelApp(a) {
    const e = estadoApp(a);
    const c = N('div', { clase: 'formulario' });
    c.appendChild(N('h3', { texto: 'App de ' + persona(a) }));
    c.appendChild(N('p', { texto: 'Estado: ' + textoEstadoApp(e) }));
    if (codigoApp && codigoApp.agenteId === a.id) {
      c.appendChild(N('div', { clase: 'caja-codigo', role: 'status' }, [
        N('strong', { texto: 'Código de activación (se muestra solo esta vez):' }),
        N('code', { clase: 'codigo-app', texto: codigoApp.codigo }),
        N('span', { texto: 'Vale hasta el ' + codigoApp.vence + ' y sirve una sola vez. Díctaselo o envíaselo solo a ' + persona(a) + ': lo escribe en la app junto con su ' + docDe(a) + '. Si se pierde, genera otro.' })
      ]));
    }
    if (sinCelular(e)) { c.appendChild(linea('Genera su código. La marca «No tiene celular» se quita sola cuando active la app; mientras tanto se le sigue registrando a mano.', 'nota resaltada')); }
    const error = parrafoError();
    c.appendChild(error);
    c.appendChild(N('div', { clase: 'acciones' }, [
      boton(e.estado === 'ACTIVA' ? 'Generar código para otro celular' : 'Generar código para la app', function () { generarCodigo(a, error); }, 'boton'),
      e.estado === 'ACTIVA' || e.estado === 'CODIGO' ? boton('Bloquear la app…', function () { abrir('bloquearApp', a.id); }, 'boton-2 boton-peligro') : null,
      boton('Actualizar estado', function () { actualizarApp(error); }),
      boton('Cerrar', cerrarFormulario)
    ]));
    if (sinCelular(e)) { c.appendChild(N('div', { clase: 'acciones' }, [boton('Quitar la marca (se puso por error)', function () { quitarMarca(a, error); }, 'boton-2 boton-peligro')])); }
    c.appendChild(linea('El agente no tiene contraseña: entra a la app con su ' + docDe(a) + ' y este código, una sola vez, y su celular queda registrado a su nombre. Para usar otro celular necesita un código nuevo. Si pierde el celular y no tiene otro, pulsa «No tiene celular…» en su fila: bloquea la app y deja que el operador registre su ingreso. Cuando el agente termine en su celular, pulsa «Actualizar estado» para verlo como «Activa».'));
    return c;
  }

  function filaAgente(a) {
    const acciones = N('div', { clase: 'acciones' });
    if (a.activo) {
      acciones.appendChild(boton('Editar', function () { abrir('agente', a.id); }));
      acciones.appendChild(boton('App…', function () { abrirApp(a.id); }));
      if (sinCelular(estadoApp(a))) { acciones.appendChild(boton('Ya tiene celular…', function () { abrirApp(a.id); })); }
      else if (sabeSinCelular()) { acciones.appendChild(boton('No tiene celular…', function () { abrir('sinCelular', a.id); })); }
      acciones.appendChild(boton('Dar de baja…', function () { abrir('bajaAgente', a.id); }, 'boton-2 boton-peligro'));
    } else {
      acciones.appendChild(boton('Reactivar', function () {
        if (window.confirm('¿Reactivar a ' + persona(a) + '?')) { enviar('/api/v1/personal/agentes/' + a.id + '/reactivar', undefined, 'No se pudo reactivar.'); }
      }));
    }
    const estado = a.activo ? null : N('div', { clase: 'nota', texto: 'De baja desde ' + (a.bajaHora || '—') + (a.bajaMotivo ? ': ' + a.bajaMotivo : '') });
    return N('tr', { clase: a.activo ? '' : 'fila-baja' }, [
      N('td', {}, [N('strong', { texto: persona(a) }), estado]),
      N('td', { texto: a.documento === 'CE' ? 'CE ' + a.dni : a.dni, title: a.documento === 'CE' ? 'Carnet de extranjería' : 'DNI' }),
      N('td', { texto: a.celular || '—' }),
      N('td', {}, [N('span', { clase: 'chip ' + (a.tipo === 'DESCANSERO' ? 'chip-pendiente' : 'chip-activo'), texto: TIPOS[a.tipo] || a.tipo })]),
      N('td', {}, [puestoDe(a), N('div', { clase: 'nota', texto: 'Descansa: ' + (a.descansos.length ? a.descansos.map(function (d) { return DIAS[d - 1]; }).join(', ') : 'sin día fijo') }), a.activo && !a.sedeVigente ? N('div', {}, [N('span', { clase: 'chip chip-bloqueado', texto: 'Sede dada de baja: asígnale otra' })]) : null]),
      N('td', { texto: ZONAS[a.zona] || a.zona }),
      N('td', { texto: a.conArma ? 'Sí' : 'No' }),
      celdaApp(a),
      N('td', {}, [acciones])
    ]);
  }

  function pintarTablaAgentes() {
    const cuerpo = porId('prog-agentes');
    if (!cuerpo) { return; }
    CECOM.vaciar(cuerpo);
    const t = filtro.texto.trim().toLowerCase();
    const lista = datos.agentes.filter(function (a) {
      if (a.activo === filtro.bajas) { return false; }
      if (filtro.sinCelular && !sinCelular(estadoApp(a))) { return false; }
      if (filtro.zona && a.zona !== filtro.zona) { return false; }
      if (filtro.tipo && a.tipo !== filtro.tipo) { return false; }
      if (!t) { return true; }
      return (a.apellidos + ' ' + a.nombres + ' ' + a.dni + ' ' + (a.sede || '')).toLowerCase().indexOf(t) >= 0;
    });
    if (!lista.length) {
      cuerpo.appendChild(N('tr', {}, [N('td', { colspan: '9', texto: filtro.bajas ? 'No hay agentes de baja con ese filtro.' : 'No hay agentes con ese filtro.' })]));
    }
    for (const a of lista) { cuerpo.appendChild(filaAgente(a)); }
    porId('prog-cuenta').textContent = lista.length === 1 ? '1 agente en la lista' : lista.length + ' agentes en la lista';
  }

  function pintarPersonal(c) {
    const vigentes = datos.agentes.filter(function (a) { return a.activo; });
    const cuenta = function (f) { return vigentes.filter(f).length; };
    const conMarca = sabeSinCelular();
    if (!conMarca) { filtro.sinCelular = false; }
    c.appendChild(N('div', { clase: 'resumen' }, [
      N('span', { clase: 'cuenta', texto: 'Vigentes: ' + vigentes.length }),
      N('span', { clase: 'cuenta', texto: 'Titulares de día: ' + cuenta(function (a) { return a.tipo === 'TITULAR' && a.turno === 'DIURNO'; }) }),
      N('span', { clase: 'cuenta', texto: 'Titulares de noche: ' + cuenta(function (a) { return a.tipo === 'TITULAR' && a.turno === 'NOCTURNO'; }) }),
      N('span', { clase: 'cuenta', texto: 'Descanseros: ' + cuenta(function (a) { return a.tipo === 'DESCANSERO'; }) }),
      N('span', { clase: 'cuenta', texto: 'De baja: ' + (datos.agentes.length - vigentes.length) }),
      conMarca ? N('span', { clase: 'cuenta', texto: 'Sin celular: ' + cuenta(function (a) { return sinCelular(estadoApp(a)); }) }) : null
    ]));
    const buscar = N('input', { type: 'search', maxlength: '60', placeholder: 'Apellido, nombre, documento o sede', value: filtro.texto });
    buscar.addEventListener('input', function () { filtro.texto = buscar.value; pintarTablaAgentes(); });
    const zona = selector([['', 'Todas']].concat(Object.keys(ZONAS).map(function (z) { return [z, ZONAS[z]]; })), filtro.zona, 'Zona');
    zona.addEventListener('change', function () { filtro.zona = zona.value; pintarTablaAgentes(); });
    const tipo = selector([['', 'Todos'], ['TITULAR', 'Titulares'], ['DESCANSERO', 'Descanseros']], filtro.tipo, 'Tipo');
    tipo.addEventListener('change', function () { filtro.tipo = tipo.value; pintarTablaAgentes(); });
    const bajas = casilla('Ver los de baja', filtro.bajas);
    bajas.control.addEventListener('change', function () { filtro.bajas = bajas.control.checked; pintarTablaAgentes(); });
    const soloSinCelular = casilla('Ver solo sin celular', filtro.sinCelular);
    soloSinCelular.control.addEventListener('change', function () { filtro.sinCelular = soloSinCelular.control.checked; pintarTablaAgentes(); });
    c.appendChild(N('div', { clase: 'fila' }, [campo('Buscar', buscar), campo('Zona', zona, 'campo-corto'), campo('Tipo', tipo, 'campo-corto'), bajas.nodo, conMarca ? soloSinCelular.nodo : null,
      boton('Nuevo agente…', function () { abrir('agente', null); }, 'boton')]));
    const zonaForm = N('div', { id: 'prog-form' });
    if (abierto && abierto.tipo === 'agente') {
      const a = abierto.id === null ? null : datos.agentes.find(function (x) { return x.id === abierto.id; });
      if (abierto.id === null || a) { zonaForm.appendChild(formularioAgente(a)); }
    } else if (abierto && abierto.tipo === 'bajaAgente') {
      const a = datos.agentes.find(function (x) { return x.id === abierto.id; });
      if (a) { zonaForm.appendChild(formularioMotivo('Vas a dar de baja a ' + persona(a) + '. No se borra: su historia se conserva y se le puede reactivar.', 'Dar de baja', '/api/v1/personal/agentes/' + a.id + '/baja')); }
    } else if (abierto && abierto.tipo === 'appAgente') {
      const a = datos.agentes.find(function (x) { return x.id === abierto.id; });
      if (a) { zonaForm.appendChild(panelApp(a)); }
    } else if (abierto && abierto.tipo === 'bloquearApp') {
      const a = datos.agentes.find(function (x) { return x.id === abierto.id; });
      if (a) { zonaForm.appendChild(formularioMotivo('Vas a bloquear la app de ' + persona(a) + '. Su celular dejará de estar registrado en este momento y, si tenía un código pendiente, se anula. Para volver a entrar necesitará un código nuevo.', 'Bloquear la app', '/api/v1/personal/agentes/' + a.id + '/app/bloquear')); }
    } else if (abierto && abierto.tipo === 'sinCelular') {
      const a = datos.agentes.find(function (x) { return x.id === abierto.id; });
      if (a) { zonaForm.appendChild(formularioMotivo('Vas a marcar que ' + persona(a) + ' no tiene celular. Su ingreso lo registrará a mano el operador. Si tenía la app activa, ese celular se desconecta ahora. No escribas datos de salud.', 'Marcar sin celular', '/api/v1/personal/agentes/' + a.id + '/sin-celular')); }
    }
    c.appendChild(zonaForm);
    c.appendChild(N('p', { clase: 'nota', id: 'prog-cuenta' }));
    c.appendChild(N('div', { clase: 'rollo' }, [N('table', {}, [
      N('thead', {}, [N('tr', {}, ['Apellidos y nombres', 'DNI / CE', 'Celular', 'Tipo', 'Sede y turno', 'Zona', 'Arma', 'App', 'Acciones'].map(function (t) { return N('th', { texto: t }); }))]),
      N('tbody', { id: 'prog-agentes' })
    ])]));
    if (conMarca) { c.appendChild(linea('«Celular» es el número para llamarlo. «No tiene celular» quiere decir que no tiene uno donde usar la app; si tiene un número, déjalo.')); }
  }

  // ==================================================================== AGENTES POR SEDE
  function estadoTitulares(tiene, pide) {
    if (tiene === pide) { return null; }
    const n = Math.abs(tiene - pide);
    return N('span', { clase: 'chip ' + (tiene < pide ? 'chip-pendiente' : 'chip-parcial'), texto: (tiene < pide ? (n === 1 ? 'Falta 1' : 'Faltan ' + n) : (n === 1 ? 'Sobra 1' : 'Sobran ' + n)) });
  }

  function filaSede(s) {
    const dia = N('input', { type: 'number', min: '0', max: String(datos.dotacionMax), step: '1', value: String(s.diurno), 'aria-label': 'Agentes de día en ' + s.nombre, clase: 'numero' });
    const noche = N('input', { type: 'number', min: '0', max: String(datos.dotacionMax), step: '1', value: String(s.nocturno), 'aria-label': 'Agentes de noche en ' + s.nombre, clase: 'numero' });
    const guardar = boton('Guardar', function () {
      enviar('/api/v1/personal/sedes/' + s.id + '/dotacion', { diurno: dia.value === '' ? null : Number(dia.value), nocturno: noche.value === '' ? null : Number(noche.value), version: s.version }, 'No se pudo guardar.');
    });
    guardar.disabled = true;
    const cambio = function () { guardar.disabled = Number(dia.value) === s.diurno && Number(noche.value) === s.nocturno; };
    dia.addEventListener('input', cambio);
    noche.addEventListener('input', cambio);
    return N('tr', {}, [
      N('td', {}, [N('strong', { texto: s.codigo + ' · ' + s.nombre })]),
      N('td', { texto: ZONAS[s.zona] || s.zona }),
      N('td', {}, [dia]),
      N('td', {}, [noche]),
      N('td', {}, ['Día: ' + s.titularesDiurno + ' de ' + s.diurno + ' ', estadoTitulares(s.titularesDiurno, s.diurno)]),
      N('td', {}, ['Noche: ' + s.titularesNocturno + ' de ' + s.nocturno + ' ', estadoTitulares(s.titularesNocturno, s.nocturno)]),
      N('td', {}, [N('div', { clase: 'acciones' }, [guardar])])
    ]);
  }

  function pintarSedes(c) {
    const suma = function (k) { return datos.sedes.reduce(function (t, s) { return t + s[k]; }, 0); };
    c.appendChild(linea('Aquí defines cuántos agentes necesita cada sede en cada turno (desde 0 hasta ' + datos.dotacionMax + '). Con ese número el sistema sabrá, al programar, si a una sede le falta gente. «Titulares asignados» cuenta a los agentes de la lista «Personal» que tienen esa sede y ese turno.'));
    c.appendChild(N('div', { clase: 'resumen' }, [
      N('span', { clase: 'cuenta', texto: 'Sedes vigentes: ' + datos.sedes.length }),
      N('span', { clase: 'cuenta', texto: 'Piden de día: ' + suma('diurno') + ' (titulares: ' + suma('titularesDiurno') + ')' }),
      N('span', { clase: 'cuenta', texto: 'Piden de noche: ' + suma('nocturno') + ' (titulares: ' + suma('titularesNocturno') + ')' })
    ]));
    const zona = selector([['', 'Todas']].concat(Object.keys(ZONAS).map(function (z) { return [z, ZONAS[z]]; })), filtro.zonaSedes, 'Zona');
    zona.addEventListener('change', function () { filtro.zonaSedes = zona.value; pintar(); });
    c.appendChild(N('div', { clase: 'fila' }, [campo('Zona', zona, 'campo-corto')]));
    const cuerpo = N('tbody', {});
    for (const s of datos.sedes) {
      if (!filtro.zonaSedes || s.zona === filtro.zonaSedes) { cuerpo.appendChild(filaSede(s)); }
    }
    c.appendChild(N('div', { clase: 'rollo' }, [N('table', {}, [
      N('thead', {}, [N('tr', {}, ['Sede', 'Zona', 'Agentes de día', 'Agentes de noche', 'Titulares de día', 'Titulares de noche', ''].map(function (t) { return N('th', { texto: t }); }))]),
      cuerpo
    ])]));
  }

  // ==================================================================== SUPERVISORES
  function formularioSupervisor(s) {
    const f = N('form', { clase: 'formulario', novalidate: true });
    const apellidos = N('input', { type: 'text', maxlength: '80', autocomplete: 'off', value: s ? s.apellidos : '' });
    const nombres = N('input', { type: 'text', maxlength: '80', autocomplete: 'off', value: s ? s.nombres : '' });
    const dni = N('input', { type: 'text', inputmode: 'numeric', maxlength: '8', autocomplete: 'off', value: s ? s.dni : '' });
    const celular = N('input', { type: 'text', inputmode: 'numeric', maxlength: '11', autocomplete: 'off', value: s && s.celular ? s.celular : '' });
    const turno = selector([['DIURNO', 'Día (' + CECOM.tramo('DIURNO') + ')'], ['NOCTURNO', 'Noche (' + CECOM.tramo('NOCTURNO') + ')']], s ? s.turno : 'DIURNO', 'Turno');
    const zonas = Object.keys(ZONAS).map(function (z) { const c = casilla(ZONAS[z], s && s.zonas.indexOf(z) >= 0); c.valor = z; return c; });
    const dias = DIAS.map(function (d, i) { const c = casilla(d, s && s.descansos.indexOf(i + 1) >= 0); c.valor = i + 1; return c; });
    const error = parrafoError();
    f.appendChild(N('h3', { texto: s ? 'Cambiar datos de ' + persona(s) : 'Nuevo supervisor' }));
    f.appendChild(N('div', { clase: 'fila fila-completa' }, [campo('Apellidos', apellidos), campo('Nombres', nombres), campo('DNI (8 números)', dni, 'campo-corto'), campo('Celular (opcional)', celular, 'campo-corto'), campo('Turno', turno, 'campo-corto')]));
    f.appendChild(N('fieldset', { clase: 'grupo' }, [N('legend', { texto: 'Zonas a cargo (una o varias)' })].concat(zonas.map(function (z) { return z.nodo; }))));
    f.appendChild(N('fieldset', { clase: 'grupo' }, [N('legend', { texto: 'Días de descanso habituales' })].concat(dias.map(function (d) { return d.nodo; }))));
    f.appendChild(error);
    f.appendChild(N('div', { clase: 'acciones' }, [N('button', { type: 'submit', clase: 'boton', texto: s ? 'Guardar cambios' : 'Registrar supervisor' }), boton('Cancelar', cerrarFormulario)]));
    f.addEventListener('submit', function (e) {
      e.preventDefault();
      const marcados = function (lista) { return lista.filter(function (x) { return x.control.checked; }).map(function (x) { return x.valor; }); };
      enviar(s ? '/api/v1/personal/supervisores/' + s.id : '/api/v1/personal/supervisores', {
        dni: dni.value, nombres: nombres.value, apellidos: apellidos.value, celular: celular.value, turno: turno.value,
        zonas: marcados(zonas), descansos: marcados(dias), version: s ? s.version : null
      }, 'No se pudo guardar el supervisor.', error);
    });
    return f;
  }

  function filaSupervisor(s) {
    const acciones = N('div', { clase: 'acciones' });
    if (s.activo) {
      acciones.appendChild(boton('Editar', function () { abrir('supervisor', s.id); }));
      acciones.appendChild(boton('Quitar de la lista…', function () { abrir('bajaSupervisor', s.id); }, 'boton-2 boton-peligro'));
    }
    const estado = s.activo ? null : N('div', { clase: 'nota', texto: 'De baja desde ' + (s.bajaHora || '—') + (s.bajaMotivo ? ': ' + s.bajaMotivo : '') });
    return N('tr', { clase: s.activo ? '' : 'fila-baja' }, [
      N('td', {}, [N('strong', { texto: persona(s) }), estado]),
      N('td', { texto: s.dni }),
      N('td', { texto: s.celular || '—' }),
      N('td', {}, [N('span', { clase: 'chip ' + (s.turno === 'NOCTURNO' ? 'chip-baja' : 'chip-activo'), texto: TURNOS[s.turno] })]),
      N('td', { texto: s.zonas.map(function (z) { return ZONAS[z] || z; }).join(', ') }),
      N('td', { texto: s.descansos.length ? s.descansos.map(function (d) { return DIAS[d - 1]; }).join(', ') : 'Sin día fijo' }),
      N('td', {}, [acciones])
    ]);
  }

  function tablaSupervisores(lista) {
    const cuerpo = N('tbody', {});
    if (!lista.length) { cuerpo.appendChild(N('tr', {}, [N('td', { colspan: '7', texto: 'Todavía no hay supervisores en la lista. Pulsa «Nuevo supervisor…».' })])); }
    for (const s of lista) { cuerpo.appendChild(filaSupervisor(s)); }
    return N('div', { clase: 'rollo' }, [N('table', {}, [
      N('thead', {}, [N('tr', {}, ['Apellidos y nombres', 'DNI', 'Celular', 'Turno', 'Zonas a cargo', 'Descansa', 'Acciones'].map(function (t) { return N('th', { texto: t }); }))]),
      cuerpo
    ])]);
  }

  function pintarSupervisores(c) {
    const vigentes = datos.supervisores.filter(function (s) { return s.activo; });
    const deBaja = datos.supervisores.filter(function (s) { return !s.activo; });
    c.appendChild(linea('Lista de supervisores para la programación: quién supervisa, en qué turno, qué zonas tiene a cargo y qué días descansa. Todos los datos se pueden cambiar.'));
    c.appendChild(linea('Importante: lo que cada supervisor puede hacer al entrar a la consola depende de su cuenta en «Usuarios»: su zona principal y las zonas adicionales que le dé el administrador (D217; por ejemplo, el de noche, las cuatro). Esta lista no cambia su cuenta.', 'nota resaltada'));
    c.appendChild(N('div', { clase: 'resumen' }, [
      N('span', { clase: 'cuenta', texto: 'De día: ' + vigentes.filter(function (s) { return s.turno === 'DIURNO'; }).length }),
      N('span', { clase: 'cuenta', texto: 'De noche: ' + vigentes.filter(function (s) { return s.turno === 'NOCTURNO'; }).length })
    ]));
    c.appendChild(N('div', { clase: 'fila' }, [boton('Nuevo supervisor…', function () { abrir('supervisor', null); }, 'boton')]));
    const zonaForm = N('div', { id: 'prog-form' });
    if (abierto && abierto.tipo === 'supervisor') {
      const s = abierto.id === null ? null : vigentes.find(function (x) { return x.id === abierto.id; });
      if (abierto.id === null || s) { zonaForm.appendChild(formularioSupervisor(s)); }
    } else if (abierto && abierto.tipo === 'bajaSupervisor') {
      const s = vigentes.find(function (x) { return x.id === abierto.id; });
      if (s) { zonaForm.appendChild(formularioMotivo('Vas a quitar a ' + persona(s) + ' de la lista de supervisores. Su registro se conserva.', 'Quitar de la lista', '/api/v1/personal/supervisores/' + s.id + '/baja')); }
    }
    c.appendChild(zonaForm);
    c.appendChild(tablaSupervisores(vigentes));
    if (deBaja.length) {
      c.appendChild(N('details', { clase: 'ayuda' }, [N('summary', { texto: 'Supervisores que ya no están en la lista (' + deBaja.length + ')' }), tablaSupervisores(deBaja)]));
    }
  }

  // ==================================================================== FERIADOS
  function fechaLarga(iso) {
    const p = iso.split('-');
    const d = new Date(Number(p[0]), Number(p[1]) - 1, Number(p[2]), 12);
    const texto = d.toLocaleDateString('es-PE', { weekday: 'long', day: 'numeric', month: 'long', year: 'numeric' });
    return texto.charAt(0).toUpperCase() + texto.slice(1);
  }

  function filaFeriado(f) {
    const nombre = N('input', { type: 'text', maxlength: '80', value: f.nombre, 'aria-label': 'Nombre del feriado del ' + f.fecha });
    const guardar = boton('Guardar nombre', function () { enviar('/api/v1/personal/feriados/' + f.id, { nombre: nombre.value, version: f.version }, 'No se pudo guardar.'); });
    guardar.disabled = true;
    nombre.addEventListener('input', function () { guardar.disabled = nombre.value.trim() === f.nombre; });
    const quitar = boton('Quitar', function () {
      if (window.confirm('¿Quitar el feriado del ' + fechaLarga(f.fecha) + ' (' + f.nombre + ')? Ese día volverá a contar como un día normal.')) {
        enviar('/api/v1/personal/feriados/' + f.id + '/quitar', { version: f.version }, 'No se pudo quitar.');
      }
    }, 'boton-2 boton-peligro');
    return N('tr', {}, [N('td', { texto: fechaLarga(f.fecha) }), N('td', {}, [nombre]), N('td', {}, [N('div', { clase: 'acciones' }, [guardar, quitar])])]);
  }

  function pintarFeriados(c) {
    c.appendChild(linea('Días feriados que usará la programación. Vienen cargados los feriados nacionales del Perú; puedes agregar los que falten (por ejemplo, un día no laborable que declare el Gobierno), cambiarles el nombre o quitarlos. Para cambiar la fecha de un feriado, quítalo y agrégalo con la fecha correcta.'));
    const fecha = N('input', { type: 'date', min: '2020-01-01', max: '2100-12-31' });
    const nombre = N('input', { type: 'text', maxlength: '80', autocomplete: 'off' });
    const error = parrafoError();
    const f = N('form', { clase: 'formulario', novalidate: true }, [campo('Fecha', fecha, 'campo-corto'), campo('Nombre del feriado', nombre), N('button', { type: 'submit', clase: 'boton', texto: 'Agregar feriado' }), error]);
    f.addEventListener('submit', function (e) { e.preventDefault(); enviar('/api/v1/personal/feriados', { fecha: fecha.value, nombre: nombre.value }, 'No se pudo agregar el feriado.', error); });
    c.appendChild(N('div', { id: 'prog-form' }, [f]));
    const cuerpo = N('tbody', {});
    if (!datos.feriados.length) { cuerpo.appendChild(N('tr', {}, [N('td', { colspan: '3', texto: 'No hay feriados cargados desde este año.' })])); }
    for (const x of datos.feriados) { cuerpo.appendChild(filaFeriado(x)); }
    c.appendChild(N('div', { clase: 'rollo' }, [N('table', {}, [
      N('thead', {}, [N('tr', {}, ['Fecha', 'Nombre', 'Acciones'].map(function (t) { return N('th', { texto: t }); }))]),
      cuerpo
    ])]));
  }

  // ==================================================================== general
  function pintarMenu() {
    const m = porId('prog-menu');
    CECOM.vaciar(m);
    for (const s of SECCIONES) {
      if (deSemana(s[0]) ? !puedeVerSemana() : !puedeGestionar()) { continue; }
      m.appendChild(N('button', { type: 'button', clase: 'boton-2', 'aria-pressed': s[0] === seccion ? 'true' : 'false', texto: s[1],
        alClic: function () { if (!SEMANA.puedeSalir(s[0] === seccion)) { return; } seccion = s[0]; abierto = null; SEMANA.reiniciar(); avisar(''); pintar(); } }));
    }
  }

  function deSemana(s) { return s === 'semana' || s === 'descanseros'; }
  function tiene(p) { const yo = ctx.yo(); return !!yo && yo.permisos.indexOf(p) >= 0; }
  function puedeProgramar() { return tiene('ASIGNACIONES_EDITAR'); }
  /* Mirar la Semana y los Descanseros también lo puede el supervisor (D136); el resto, solo quien gestiona el personal. */
  function puedeVerSemana() { return puedeProgramar() || tiene('PROGRAMACION_VER'); }
  function puedeGestionar() { return tiene('PERSONAL_GESTIONAR'); }

  async function pintar() {
    if (deSemana(seccion) && !puedeVerSemana()) { seccion = 'personal'; }
    if (!deSemana(seccion) && !puedeGestionar()) { seccion = 'semana'; }
    pintarMenu();
    const mia = ++pintura;
    const c = porId('prog-cuerpo');
    if (deSemana(seccion)) {
      // La semana se pide al servidor: se arma aparte y se muestra solo si sigue siendo la última.
      const caja = N('div', { clase: 'prog-cuerpo' });
      if (seccion === 'semana') { await SEMANA.pintarSemana(caja); } else { await SEMANA.pintarDescanseros(caja); }
      if (mia !== pintura) { return; }
      CECOM.vaciar(c);
      c.appendChild(caja);
      return;
    }
    CECOM.vaciar(c);
    if (!datos) { return; }
    if (seccion === 'personal') {
      pintarPersonal(c);
      pintarTablaAgentes();
      IMPORTAR.enPersonal(c, avisar, async function () { if (await cargar()) { await pintar(); } });
    }
    else if (seccion === 'sedes') { pintarSedes(c); }
    else if (seccion === 'supervisores') {
      pintarSupervisores(c);
      if (puedeProgramar()) {
        // La semana de los supervisores se pide al servidor y se agrega debajo de la lista.
        const caja = N('div', { clase: 'prog-cuerpo' });
        await SEMANA.pintarSupervisores(caja);
        if (mia === pintura) { c.appendChild(caja); }
      }
    }
    else { pintarFeriados(c); }
  }

  async function mostrar(vista) {
    if (vista !== 'programacion' || !ctx) { return; }
    abierto = null;
    SEMANA.reiniciar();
    avisar('');
    const sinGuardarse = SEMANA.loPendiente();
    if (sinGuardarse) { avisar(sinGuardarse, 'aviso-error'); }
    if (puedeGestionar()) { await cargar(); }
    await pintar();
    // Si la carga falló, su aviso tapó el de lo que no se guardó: se dicen los dos (D289).
    const a = porId('prog-aviso');
    if (sinGuardarse && !a.hidden && a.className.indexOf('aviso-error') >= 0 && a.textContent !== sinGuardarse) { avisar(sinGuardarse + ' ' + a.textContent, 'aviso-error'); }
  }

  function iniciar(contexto) { ctx = contexto; SEMANA.iniciar(contexto, avisar, pintar); IMPORTAR.iniciar(contexto); }

  return { iniciar: iniciar, mostrar: mostrar };
})();
