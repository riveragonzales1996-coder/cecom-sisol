'use strict';
/* Emergencias (fase F1.8, D150 a D153): una barra roja arriba de TODAS las pantallas, con sonido,
   hasta que alguien la atiende. La consola solo muestra lo que decide el servidor. Todo texto
   entra con textContent (CECOM.nodo). El sonido se genera en el navegador: no hay archivos de
   audio ni nada externo. */
const EMERGENCIA = (function () {
  const N = CECOM.nodo;
  const ZONAS = { NORTE: 'Norte', SUR: 'Sur', ESTE: 'Este', CENTRO: 'Centro' };

  let ctx = null;
  let datos = null;        // { activas, atendidas, puedoAtender }
  let atendiendo = null;   // id de la emergencia cuyo formulario está abierto
  let notaEscrita = '';    // lo que lleva escrito en la nota de esa emergencia (hallazgo 171)
  let pintadas = '';       // ids de las activas ya pintadas (para no repintar sin motivo)
  let audio = null;
  let reloj = null;
  let tono = null;

  function porId(id) { return document.getElementById(id); }
  function puede(p) { const yo = ctx.yo(); return !!yo && yo.permisos.indexOf(p) >= 0; }
  function mensaje(r, porDefecto) { return (r.datos && r.datos.mensaje) || porDefecto; }
  function boton(texto, alClic, clase) { return N('button', { type: 'button', clase: clase || 'boton-2', texto: texto, alClic: alClic }); }

  /* ---------- sonido ---------- */
  function contexto() {
    const Clase = window.AudioContext || window.webkitAudioContext;
    if (!Clase) { return null; }
    if (!audio) { try { audio = new Clase(); } catch (e) { audio = null; } }
    return audio;
  }
  function pitido() {
    const a = contexto();
    if (!a || a.state !== 'running') { return; }
    for (const p of [[880, 0], [660, 0.28], [880, 0.56]]) {
      const o = a.createOscillator();
      const g = a.createGain();
      o.type = 'square';
      o.frequency.value = p[0];
      g.gain.value = 0.18;
      o.connect(g);
      g.connect(a.destination);
      o.start(a.currentTime + p[1]);
      o.stop(a.currentTime + p[1] + 0.22);
    }
  }
  /* D250: aviso corto (dos tonos suaves) para las alertas de ubicación: alguien fuera de su
     puesto, sin señal o con GPS falso. Si ya está sonando una emergencia, no suena encima.
     Devuelve si sonó (el navegador solo deja sonar después de que la persona pulsa algo). */
  function aviso() {
    const a = contexto();
    if (!a || a.state !== 'running' || tono !== null) { return false; }
    for (const p of [[587, 0], [440, 0.22]]) {
      const o = a.createOscillator();
      const g = a.createGain();
      o.type = 'sine';
      o.frequency.value = p[0];
      g.gain.value = 0.22;
      o.connect(g);
      g.connect(a.destination);
      o.start(a.currentTime + p[1]);
      o.stop(a.currentTime + p[1] + 0.18);
    }
    return true;
  }
  function sonar(si) {
    if (si && tono === null) { pitido(); tono = window.setInterval(pitido, 2500); }
    if (!si && tono !== null) { window.clearInterval(tono); tono = null; }
  }
  function sonidoBloqueado() { const a = contexto(); return !a || a.state !== 'running'; }
  /* Los navegadores solo dejan sonar después de que la persona toca la página. */
  function despertarSonido() { const a = contexto(); if (a && a.state === 'suspended') { a.resume().then(function () { pintadas = ''; pintar(); }).catch(function () { /* sigue en silencio */ }); } }

  /* ---------- barra ---------- */
  function formulario(e) {
    const nota = N('textarea', { rows: '2', maxlength: '300', 'aria-label': 'Qué se hizo' });
    // Hallazgo 171: si la barra se vuelve a dibujar (llega otra emergencia o una ubicación nueva)
    // mientras se escribe, lo escrito no se pierde.
    nota.value = notaEscrita;
    nota.addEventListener('input', function () { notaEscrita = nota.value; });
    const error = N('p', { clase: 'aviso-error', role: 'alert', hidden: true });
    const enviar = N('button', { type: 'submit', clase: 'boton', texto: 'Marcar como atendida' });
    const f = N('form', { clase: 'formulario', novalidate: '' }, [
      N('label', { clase: 'campo campo-ancho' }, ['Qué se hizo (por ejemplo: «Se llamó a la policía y al supervisor; el agente está bien»)', nota]),
      N('div', { clase: 'acciones' }, [enviar, boton('Cancelar', function () { atendiendo = null; notaEscrita = ''; pintadas = ''; pintar(); })]),
      error
    ]);
    f.addEventListener('submit', async function (ev) {
      ev.preventDefault();
      if (enviar.disabled) { return; }
      enviar.disabled = true;   // hallazgo 174: un doble clic no la envía dos veces
      try {
        const r = await ctx.pedir('POST', '/api/v1/emergencias/' + e.id + '/atender', { nota: nota.value });
        if (!r.bien) { error.textContent = mensaje(r, 'No se pudo atender la emergencia.'); error.hidden = false; return; }
        atendiendo = null;
        notaEscrita = '';
        pintadas = '';
        await cargar();
      } finally {
        enviar.disabled = false;
      }
    });
    return f;
  }

  function pintar() {
    const barra = porId('emergencia-barra');
    const activas = datos ? datos.activas : [];
    sonar(activas.length > 0);
    document.title = (activas.length ? '(' + activas.length + ') EMERGENCIA · ' : '') + 'Centro de Control CECOM SISOL';
    const huellaPintada = activas.map(function (e) { return e.id + (e.ubicacion ? '@' + e.ubicacion.hora + '/' + e.ubicacion.precisionM : ''); }).join(',') + '|' + atendiendo + '|' + sonidoBloqueado();
    if (atendiendo !== null && activas.some(function (e) { return e.id === atendiendo; }) && huellaPintada === pintadas) { return; }
    if (huellaPintada === pintadas && activas.length) { for (const s of barra.querySelectorAll('[data-min]')) { const e = activas.find(function (x) { return String(x.id) === s.dataset.min; }); if (e) { s.textContent = 'hace ' + e.minutos + ' min'; } } return; }
    pintadas = huellaPintada;
    // Hallazgo 171: quien estaba escribiendo la nota sigue escribiendo después de redibujar.
    const escribiendo = document.activeElement !== null && document.activeElement.tagName === 'TEXTAREA' && barra.contains(document.activeElement);
    CECOM.vaciar(barra);
    barra.hidden = activas.length === 0;
    if (!activas.length) { return; }
    barra.appendChild(N('strong', { clase: 'emergencia-titulo', texto: activas.length === 1 ? 'EMERGENCIA' : activas.length + ' EMERGENCIAS' }));
    if (sonidoBloqueado()) { barra.appendChild(N('p', { clase: 'emergencia-nota', texto: 'El sonido está apagado en este navegador: pulsa en cualquier parte de la pantalla para activarlo.' })); }
    for (const e of activas) {
      const caja = N('div', { clase: 'emergencia-caso' }, [
        N('div', {}, [N('strong', { texto: e.agente }), ' · ' + e.sede + (e.zona ? ' (' + (ZONAS[e.zona] || e.zona) + ')' : '') + ' · ' + e.hora + ' · ', N('span', { 'data-min': String(e.id), texto: 'hace ' + e.minutos + ' min' })]),
        N('div', { clase: 'emergencia-texto', texto: e.texto || '' })
      ]);
      // Salió tarde (sin señal): cuándo la pulsó, según su celular (hallazgo 115).
      if (e.pulsada) { caja.appendChild(N('div', { clase: 'emergencia-nota', texto: 'La pulsó a las ' + e.pulsada + ' según su celular; llegó a las ' + e.hora + ' (estaba sin señal).' })); }
      ubicacion(caja, e);
      if (datos.puedoAtender) {
        if (atendiendo === e.id) { caja.appendChild(formulario(e)); }
        else { caja.appendChild(boton('Atender…', function () { atendiendo = e.id; notaEscrita = ''; pintadas = ''; pintar(); }, 'boton')); }
      }
      barra.appendChild(caja);
    }
    const nota = escribiendo ? barra.querySelector('textarea') : null;
    if (nota) { nota.focus(); nota.setSelectionRange(nota.value.length, nota.value.length); }
  }

  /* Dónde está el agente: la ubicación que envió con la emergencia (D204) o la última de su turno
     (D154). La trae el servidor solo a quien puede ver ubicaciones, y queda en el registro. */
  function ubicacion(caja, e) {
    if (!puede('TELEMETRIA_VER')) { return; }
    const u = e.ubicacion;
    if (!u) { caja.appendChild(N('div', { clase: 'emergencia-nota', texto: 'Sin ubicación: el celular no la envió.' })); return; }
    let t = u.fuente === 'ENVIADA'
      ? 'Ubicación enviada con la emergencia' + (u.enTurno ? '' : ' (fuera de turno: la eligió enviar el agente)')
      : 'Última ubicación de su turno';
    t += ', ' + u.hora + ' (hace ' + u.minutos + ' min), precisión ±' + Math.round(u.precisionM) + ' m';
    if (u.distanciaSedeM !== null && u.distanciaSedeM !== undefined) { t += ', a ' + u.distanciaSedeM + ' m de su sede'; }
    caja.appendChild(N('div', { clase: 'emergencia-texto', texto: t + '.' }));
    if (puede('MAPA_VER') && ctx.verEnMapa) {
      caja.appendChild(boton('Ver en el mapa', function () { ctx.verEnMapa(u.latitud, u.longitud, u.precisionM, 'EMERGENCIA · ' + e.agente + ' · ' + u.hora); }));
    }
  }

  async function cargar() {
    if (!ctx || !ctx.yo() || !puede('PULSO_VER')) { return; }
    const r = await ctx.pedir('GET', '/api/v1/emergencias');
    if (!r.bien) { return; }
    datos = r.datos;
    pintar();
  }

  /* Dentro de «Reportes y alertas»: las emergencias de las últimas 24 horas. */
  function historia(c) {
    c.appendChild(N('h3', { texto: 'Emergencias' }));
    if (!datos) { c.appendChild(N('p', { clase: 'nota', texto: 'Cargando…' })); return; }
    const todas = datos.activas.concat(datos.atendidas);
    if (!todas.length) { c.appendChild(N('p', { clase: 'nota', texto: 'No hay emergencias sin atender ni atendidas en las últimas 24 horas.' })); return; }
    const cuerpo = N('tbody', {});
    for (const e of todas) {
      cuerpo.appendChild(N('tr', {}, [
        N('td', {}, [N('span', { clase: 'chip ' + (e.atendida ? 'chip-baja' : 'chip-bloqueado'), texto: e.atendida ? 'Atendida' : 'SIN ATENDER' })]),
        N('td', {}, e.pulsada ? [N('div', { texto: e.hora }), N('div', { clase: 'nota', texto: 'la pulsó a las ' + e.pulsada + ' según su celular' })] : [e.hora]), N('td', {}, [N('strong', { texto: e.agente })]), N('td', { texto: e.sede + (e.zona ? ' (' + (ZONAS[e.zona] || e.zona) + ')' : '') }),
        N('td', { texto: e.texto || '' }),
        N('td', {}, e.atendida ? [N('div', { texto: 'Atendida por ' + (e.atendidaPor || '—') + ' el ' + e.atendidaHora }), N('div', { clase: 'nota', texto: e.nota || '' })] : [N('span', { clase: 'nota', texto: 'Se atiende en la barra roja de arriba.' })])
      ]));
    }
    c.appendChild(N('div', { clase: 'rollo' }, [N('table', {}, [
      N('thead', {}, [N('tr', {}, ['Estado', 'Hora', 'Agente', 'Sede', 'Qué avisó', 'Qué se hizo'].map(function (t) { return N('th', { texto: t }); }))]), cuerpo])]));
  }

  function iniciar(contexto) {
    ctx = contexto;
    document.addEventListener('click', despertarSonido);
    document.addEventListener('keydown', despertarSonido);
    if (reloj === null) { reloj = window.setInterval(function () { cargar().catch(function () { /* sin sesión */ }); }, 10000); }
  }

  return { iniciar: iniciar, cargar: cargar, historia: historia, aviso: aviso, sonidoBloqueado: sonidoBloqueado };
})();
