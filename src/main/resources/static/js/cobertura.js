'use strict';
/* Cubrir un puesto sin asignar (fase F1.6, segunda parte, D113): el operador registra la solicitud
   y la autoriza el supervisor de la zona o el administrador. Aquí solo se muestra y se envía: el
   SERVIDOR decide quién puede cubrir y quién puede autorizar. Todo texto entra con textContent
   (CECOM.nodo). */
const COBERTURA = (function () {
  const N = CECOM.nodo;
  const ZONAS = { NORTE: 'Norte', SUR: 'Sur', ESTE: 'Este', CENTRO: 'Centro' };
  const TURNOS = { DIURNO: 'Día', NOCTURNO: 'Noche' };
  const ESTADOS = { PENDIENTE: 'Pendiente', AUTORIZADA: 'Autorizada', RECHAZADA: 'Rechazada', SIN_EFECTO: 'Sin efecto' };
  const SITUACION = { LIBRE: 'sin turno ese día', DESCANSO: 'en su día de descanso', FERIADO: 'en su feriado libre' };

  let ctx = null;
  let formulario = null; // { sede, opciones } mientras alguien escribe una solicitud
  let pintura = 0;

  function porId(id) { return document.getElementById(id); }
  function puede(p) { const yo = ctx.yo(); return !!yo && yo.permisos.indexOf(p) >= 0; }
  function participa() { return puede('COBERTURA_SOLICITAR') || puede('COBERTURA_AUTORIZAR'); }
  function mensaje(r, porDefecto) { return (r.datos && r.datos.mensaje) || porDefecto; }
  function boton(texto, alClic, clase) { return N('button', { type: 'button', clase: clase || 'boton-2', texto: texto, alClic: alClic }); }
  function hora(iso) {
    if (!iso) { return ''; }
    try { return new Date(iso).toLocaleTimeString('es-PE', { timeZone: 'America/Lima', hour: '2-digit', minute: '2-digit', hour12: false }); } catch (e) { return ''; }
  }
  function dia(f) { const p = String(f || '').split('-'); return p.length === 3 ? p[2] + '/' + p[1] : String(f || ''); }

  /* Hallazgo 174: mientras la decisión va al servidor, otro clic no la repite; sin red, se avisa.
     Hallazgo 202: el candado es de esa solicitud, no de toda la pantalla. */
  const enviando = {};
  async function decidir(id, verbo, motivo, aviso, despues) {
    if (enviando[id]) { return; }
    enviando[id] = true;
    try {
      await CECOM.unaVez(null, async function () {
        const r = await ctx.pedir('POST', '/api/v1/coberturas/' + id + '/' + verbo, motivo ? { motivo: motivo } : {});
        ctx.avisar(aviso, mensaje(r, r.bien ? 'Hecho.' : 'No se pudo completar.'), r.bien ? 'aviso-bien' : 'aviso-error');
        if (r.bien) { CECOM.olvidarEscrito('cobertura-cob-aviso-' + id); CECOM.olvidarEscrito('cobertura-rel-aviso-' + id); }
        await despues();
      }, function () { ctx.avisar(aviso, 'Sin conexión con el servidor: no se sabe si se guardó. Revisa la pantalla antes de repetirlo.', 'aviso-error'); });
    } finally {
      delete enviando[id];
    }
  }

  function acciones(item, aviso, despues) {
    const s = item.solicitud;
    const acc = N('div', { clase: 'acciones' });
    if (item.vencida) { acc.appendChild(N('span', { clase: 'nota', texto: 'El turno ya terminó.' })); }
    if (item.aviso && item.puedoDecidir) { acc.appendChild(N('strong', { clase: 'aviso-turno-seguido', texto: item.aviso })); }
    if (item.puedoDecidir) {
      // Hallazgo 170: lo escrito no se borra cuando la lista se actualiza sola.
      const motivo = CECOM.campoQueRecuerda(N('input', { type: 'text', maxlength: '500', placeholder: 'Motivo (opcional)', 'aria-label': 'Motivo de la decisión' }), 'cobertura-' + aviso + '-' + s.id);
      acc.appendChild(motivo);
      if (!item.vencida) { acc.appendChild(boton('Autorizar', function () { decidir(s.id, 'autorizar', motivo.value, aviso, despues); }, 'boton')); }
      acc.appendChild(boton('Rechazar', function () { decidir(s.id, 'rechazar', motivo.value, aviso, despues); }, 'boton-2 boton-peligro'));
    }
    if (item.puedoRetirar) { acc.appendChild(boton('Retirar', function () { decidir(s.id, 'retirar', null, aviso, despues); })); }
    return acc;
  }

  // ==================================================================== pestaña «Solicitudes»
  function fila(item) {
    const s = item.solicitud;
    let estado = ESTADOS[s.estado] || s.estado;
    if (s.resueltoPor) { estado += ' por ' + s.resueltoPor + ' (' + hora(s.resueltoEn) + ')'; }
    if (s.motivoResolucion) { estado += ' · ' + s.motivoResolucion; }
    const clase = s.estado === 'PENDIENTE' ? 'chip-pendiente' : s.estado === 'AUTORIZADA' ? 'chip-activo' : 'chip-baja';
    return N('tr', {}, [
      N('td', { texto: s.sede + ' (' + (ZONAS[s.zona] || s.zona) + ')' }),
      N('td', { texto: (TURNOS[s.turno] || s.turno) + ' · ' + dia(s.fecha) }),
      N('td', { texto: s.agente }),
      N('td', { texto: (s.horas ? 'Doble turno (' + s.horas + ' h). ' : '') + s.motivo }),
      N('td', { texto: s.solicitadoPor + ' · ' + hora(s.solicitadoEn) }),
      N('td', {}, [N('span', { clase: 'chip ' + clase, texto: estado })]),
      N('td', {}, [acciones(item, 'cob-aviso', cargarBandeja)])
    ]);
  }

  async function cargarBandeja() {
    const caja = porId('cob-caja');
    if (!ctx || !participa()) { caja.hidden = true; return; }
    caja.hidden = false;
    const r = await ctx.pedir('GET', '/api/v1/coberturas');
    if (!r.bien) { ctx.avisar('cob-aviso', mensaje(r, 'No se pudieron leer las solicitudes de cobertura.'), 'aviso-error'); return; }
    const c = porId('cob-filas');
    CECOM.vaciar(c);
    if (!r.datos.solicitudes.length) { c.appendChild(N('tr', {}, [N('td', { colspan: '7', texto: 'No hay coberturas pendientes ni resueltas en las últimas 24 horas.' })])); }
    for (const i of r.datos.solicitudes) { c.appendChild(fila(i)); }
  }

  // ==================================================================== detalle de una sede
  function formularioSede(s, recargar) {
    const o = formulario.opciones;
    const f = N('form', { clase: 'formulario', novalidate: true });
    const cancelar = boton('Cancelar', function () { formulario = null; recargar(); });
    f.appendChild(N('h3', { texto: 'Pedir cobertura de un puesto sin asignar' }));
    if (!o) { f.appendChild(N('p', { clase: 'nota', texto: 'Buscando agentes disponibles…' })); return f; }
    const dobles = o.candidatosDoble || [];
    if (!o.candidatos.length && !dobles.length) {
      f.appendChild(N('p', { clase: 'nota', texto: o.faltan ? 'No hay agentes disponibles para este turno: nadie está libre y nadie del turno anterior tiene su relevo validado para quedarse en doble turno.' : 'Esta sede ya no tiene puestos sin asignar en este turno.' }));
      f.appendChild(N('div', { clase: 'acciones' }, [cancelar]));
      return f;
    }
    const sel = N('select', { 'aria-label': 'Agente que cubrirá el puesto' });
    if (o.candidatos.length) {
      const g1 = N('optgroup', { label: 'Cubren el turno completo (no trabajan hoy)' });
      for (const c of o.candidatos) {
        g1.appendChild(N('option', { value: 'D' + c.id, texto: c.nombre + ' — ' + (c.tipo === 'DESCANSERO' ? 'descansero' : 'titular') + ', zona ' + (ZONAS[c.zona] || c.zona) + ', ' + (SITUACION[c.situacion] || c.situacion) }));
      }
      sel.appendChild(g1);
    }
    if (dobles.length) {
      const g2 = N('optgroup', { label: 'En doble turno (salen del turno anterior)' });
      for (const c of dobles) {
        g2.appendChild(N('option', { value: 'X' + c.id, texto: c.nombre + ' — sale de ' + (c.sedeAnterior || 'su sede') + ', zona ' + (ZONAS[c.zona] || c.zona) + (c.turnoPropioDespues ? ' (ojo: luego le toca su turno propio)' : '') }));
      }
      sel.appendChild(g2);
    }
    const tope = o.horasMax || 12; // las que quedan del turno, si el puesto ya tuvo otro doble turno
    const horas = N('input', { type: 'number', min: '1', max: String(tope), step: '1', value: String(tope), 'aria-label': 'Horas extras del doble turno' });
    const campoHoras = N('label', { clase: 'campo campo-corto' }, ['Horas extras (1 a ' + tope + ')', horas]);
    const esDoble = function () { return sel.value.charAt(0) === 'X'; };
    const alElegir = function () { campoHoras.hidden = !esDoble(); };
    sel.addEventListener('change', alElegir);
    const t = N('textarea', { maxlength: '300', rows: '2', 'aria-label': 'Motivo de la cobertura' });
    f.appendChild(N('label', { clase: 'campo' }, ['Agente que cubrirá el puesto', sel]));
    f.appendChild(campoHoras);
    alElegir();
    f.appendChild(N('label', { clase: 'campo campo-ancho' }, ['Motivo (mínimo 10 letras): por qué el puesto está sin asignar', t]));
    f.appendChild(N('p', { clase: 'nota', texto: 'El agente recién queda en el puesto cuando lo autorice el supervisor de la zona o el administrador. Si está en su día de descanso, ese día pasa a ser trabajado. En doble turno puede apoyar en otra sede: las horas extras entran a su tareo cuando llegue y se valide su relevo.' + (o.desdeAhora ? ' Las horas se cuentan desde ahora.' : '') + ' Si se queda en la misma sede donde acaba de trabajar, tiene que tocar «Reportar mi llegada» en su celular. Si no tiene celular, lo registras tú aquí. Queda en la bitácora quién pidió y quién autorizó.' }));
    f.appendChild(N('div', { clase: 'acciones' }, [N('button', { type: 'submit', clase: 'boton', texto: 'Pedir autorización' }), cancelar]));
    f.addEventListener('submit', async function (e) {
      e.preventDefault();
      const cuerpo = { sedeId: s.id, agenteId: Number(sel.value.slice(1)), motivo: t.value };
      if (esDoble()) { cuerpo.horas = Number(horas.value); }
      const r = await ctx.pedir('POST', '/api/v1/coberturas', cuerpo);
      ctx.avisar('rel-aviso', mensaje(r, r.bien ? 'Hecho.' : 'No se pudo pedir la cobertura.'), r.bien ? 'aviso-bien' : 'aviso-error');
      /* Si el servidor lo rechaza, el formulario se queda como está: no se pierde lo escrito. */
      if (r.bien) { formulario = null; await recargar(); }
      porId('rel-aviso').scrollIntoView({ behavior: 'smooth', block: 'nearest' });
    });
    return f;
  }

  async function abrirFormulario(s, recargar) {
    formulario = { sede: s.id, opciones: null };
    recargar();
    const r = await ctx.pedir('GET', '/api/v1/coberturas/opciones?sedeId=' + encodeURIComponent(s.id));
    if (!formulario || formulario.sede !== s.id) { return; }
    if (!r.bien) { ctx.avisar('rel-aviso', mensaje(r, 'No se pudo buscar agentes disponibles.'), 'aviso-error'); formulario = null; recargar(); return; }
    formulario.opciones = r.datos;
    recargar();
  }

  /* Dentro del detalle de una sede en «Sedes y relevos»: las coberturas por autorizar de esa sede
     en ese turno y, si falta asignar puestos, el botón para pedir una. tablero: el turno que se
     está viendo; esActual: si es el turno en curso (solo ahí se piden coberturas). */
  function enSede(contenedor, s, tablero, esActual, repintar, recargar) {
    if (!ctx || !participa()) { return; }
    const caja = N('div', { clase: 'cobertura-sede' });
    contenedor.appendChild(caja);
    const abierto = formulario && formulario.sede === s.id;
    if (abierto) { caja.appendChild(formularioSede(s, repintar)); }
    const lista = N('div', {});
    caja.appendChild(lista);
    const turno = ++pintura;
    ctx.pedir('GET', '/api/v1/coberturas').then(function (r) {
      if (turno !== pintura || !r.bien) { return; }
      const mias = r.datos.solicitudes.filter(function (i) {
        const x = i.solicitud;
        return x.estado === 'PENDIENTE' && x.sedeId === s.id && x.fecha === tablero.fechaOperativa && x.turno === tablero.turno;
      });
      for (const i of mias) {
        const x = i.solicitud;
        lista.appendChild(N('div', { clase: 'puesto' }, [
          N('div', { clase: 'puesto-cabeza' }, [N('strong', { texto: x.agente }), N('span', { clase: 'chip chip-pendiente', texto: x.horas ? 'Doble turno por autorizar (' + x.horas + ' h)' : 'Cobertura por autorizar' })]),
          N('p', { clase: 'nota', texto: 'La pidió ' + x.solicitadoPor + ' a las ' + hora(x.solicitadoEn) + ' · Motivo: ' + x.motivo }),
          acciones(i, 'rel-aviso', recargar)
        ]));
      }
      if (esActual && !abierto && puede('COBERTURA_SOLICITAR') && s.sinAsignar > mias.length) {
        lista.appendChild(N('div', { clase: 'acciones' }, [boton('Pedir cobertura…', function () { abrirFormulario(s, repintar); }, 'boton')]));
      }
    }).catch(function () { /* sin sesión: ya se redirigió */ });
  }

  function ocupado() { return !!formulario; }
  function cerrar() { formulario = null; }
  function iniciar(contexto) { ctx = contexto; }

  return { iniciar: iniciar, enSede: enSede, cargarBandeja: cargarBandeja, ocupado: ocupado, cerrar: cerrar };
})();
