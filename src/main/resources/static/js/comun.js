'use strict';
/* Funciones compartidas por todas las pantallas. Nunca se pinta HTML recibido: todo texto entra
   con textContent, así un dato malicioso no puede ejecutarse en el navegador. */
const CECOM = (function () {
  function galleta(nombre) {
    const partes = document.cookie ? document.cookie.split('; ') : [];
    for (const p of partes) {
      const i = p.indexOf('=');
      if (p.slice(0, i) === nombre) { return decodeURIComponent(p.slice(i + 1)); }
    }
    return '';
  }

  /* Ficha contra falsificación de peticiones: el servidor la entrega y hay que devolverla. */
  async function ficha() {
    const guardada = galleta('XSRF-TOKEN');
    if (guardada) { return guardada; }
    const r = await fetch('/api/v1/sesion/csrf', { credentials: 'same-origin', headers: { Accept: 'application/json' } });
    const j = await r.json();
    return j.ficha;
  }

  async function api(metodo, ruta, cuerpo) {
    const opciones = { method: metodo, credentials: 'same-origin', headers: { Accept: 'application/json' } };
    if (metodo !== 'GET') { opciones.headers['X-XSRF-TOKEN'] = await ficha(); }
    if (cuerpo !== undefined) {
      opciones.headers['Content-Type'] = 'application/json';
      opciones.body = JSON.stringify(cuerpo);
    }
    const r = await fetch(ruta, opciones);
    let datos = null;
    const tipo = r.headers.get('Content-Type') || '';
    if (tipo.indexOf('application/json') >= 0) {
      try { datos = await r.json(); } catch (e) { datos = null; }
    }
    return { estado: r.status, bien: r.ok, datos: datos };
  }

  /* Crea un elemento de forma segura. atributos: clase, texto, y cualquier atributo HTML;
     las claves que empiezan con "al" (alClic, alCambiar, alEnviar) son eventos. */
  function nodo(etiqueta, atributos, hijos) {
    const e = document.createElement(etiqueta);
    const a = atributos || {};
    for (const k of Object.keys(a)) {
      const v = a[k];
      if (v === undefined || v === null || v === false) { continue; }
      if (k === 'clase') { e.className = v; }
      else if (k === 'texto') { e.textContent = v; }
      else if (k === 'alClic') { e.addEventListener('click', v); }
      else if (k === 'alCambiar') { e.addEventListener('change', v); }
      else if (k === 'alEnviar') { e.addEventListener('submit', v); }
      else if (v === true) { e.setAttribute(k, ''); }
      else { e.setAttribute(k, String(v)); }
    }
    for (const h of hijos || []) {
      if (h) { e.appendChild(typeof h === 'string' ? document.createTextNode(h) : h); }
    }
    return e;
  }

  function vaciar(elemento) {
    while (elemento.firstChild) { elemento.removeChild(elemento.firstChild); }
  }

  /* D219: horario de los turnos vigente hoy. La consola lo lee al iniciar (/api/v1/horario-turnos). */
  const horario = { dia: '07:00', noche: '19:00' };
  function tramo(turno) { return turno === 'NOCTURNO' ? horario.noche + ' a ' + horario.dia : horario.dia + ' a ' + horario.noche; }

  return { api: api, nodo: nodo, vaciar: vaciar, horario: horario, tramo: tramo };
})();
