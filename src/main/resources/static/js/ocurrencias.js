'use strict';
/* Ocurrencias con foto (fase F1.8, D58). La consola muestra lo que decide el servidor. Las fotos
   se piden solo cuando alguien pulsa «Ver fotos» (queda en la bitácora) y no se guardan en el
   navegador. Todo texto entra con textContent (CECOM.nodo). */
const OCURRENCIAS = (function () {
  const N = CECOM.nodo;
  const ZONAS = { NORTE: 'Norte', SUR: 'Sur', ESTE: 'Este', CENTRO: 'Centro' };

  let ctx = null;
  let datos = null;
  let visible = false;
  let atendiendo = null;     // id de la ocurrencia cuyo formulario está abierto
  let abiertas = {};         // id → fotos ya pedidas en esta visita a la pestaña
  let reloj = null;

  function porId(id) { return document.getElementById(id); }
  function puede(p) { const yo = ctx.yo(); return !!yo && yo.permisos.indexOf(p) >= 0; }
  function avisar(texto, clase) { ctx.avisar('ocu-aviso', texto, clase); }
  function mensaje(r, porDefecto) { return (r.datos && r.datos.mensaje) || porDefecto; }
  function boton(texto, alClic, clase) { return N('button', { type: 'button', clase: clase || 'boton-2', texto: texto, alClic: alClic }); }

  function marcarPestana(n) {
    const b = document.querySelector('#menu button[data-vista="ocurrencias"]');
    if (b) { b.textContent = n > 0 ? 'Ocurrencias (' + n + ')' : 'Ocurrencias'; }
  }

  async function contar() {
    if (!ctx || !ctx.yo() || !puede('PULSO_VER')) { return; }
    const r = await ctx.pedir('GET', '/api/v1/ocurrencias/cuenta');
    if (r.bien) { marcarPestana(r.datos.sinAtender); }
  }

  async function cargar() {
    const r = await ctx.pedir('GET', '/api/v1/ocurrencias');
    if (!r.bien) { avisar(mensaje(r, 'No se pudieron leer las ocurrencias.'), 'aviso-error'); return false; }
    datos = r.datos;
    marcarPestana(datos.sinAtender);
    return true;
  }

  async function verFotos(o) {
    const r = await ctx.pedir('POST', '/api/v1/ocurrencias/' + o.id + '/fotos', {});
    if (!r.bien) { avisar(mensaje(r, 'No se pudieron abrir las fotos.'), 'aviso-error'); return; }
    abiertas[o.id] = r.datos;
    pintar();
  }

  function cajaFotos(o) {
    const caja = N('div', { clase: 'ocu-fotos' });
    for (const f of abiertas[o.id]) {
      if (!f.datos) { caja.appendChild(N('span', { clase: 'nota', texto: 'Foto ' + f.orden + ': ya no se guarda (cumplió su tiempo).' })); continue; }
      // Solo se acepta una imagen JPEG que el propio servidor reescribió.
      if (f.datos.indexOf('data:image/jpeg;base64,') !== 0) { continue; }
      caja.appendChild(N('img', { src: f.datos, alt: 'Foto ' + f.orden + ' de la ocurrencia de ' + o.agente, clase: 'ocu-foto' }));
    }
    caja.appendChild(boton('Ocultar fotos', function () { delete abiertas[o.id]; pintar(); }));
    return caja;
  }

  function formulario(o) {
    const texto = N('textarea', { rows: '2', maxlength: '500', 'aria-label': 'Respuesta' });
    const error = N('p', { clase: 'aviso-error', role: 'alert', hidden: true });
    const f = N('form', { clase: 'formulario', novalidate: '' }, [
      N('label', { clase: 'campo campo-ancho' }, ['Respuesta o qué se hizo', texto]),
      N('div', { clase: 'acciones' }, [N('button', { type: 'submit', clase: 'boton', texto: 'Marcar como atendida' }), boton('Cancelar', function () { atendiendo = null; pintar(); })]),
      error
    ]);
    f.addEventListener('submit', async function (e) {
      e.preventDefault();
      const r = await ctx.pedir('POST', '/api/v1/ocurrencias/' + o.id + '/atender', { respuesta: texto.value });
      if (!r.bien) { error.textContent = mensaje(r, 'No se pudo atender la ocurrencia.'); error.hidden = false; return; }
      atendiendo = null;
      avisar(mensaje(r, 'Ocurrencia atendida.'), 'aviso-bien');
      if (await cargar()) { pintar(); }
    });
    return f;
  }

  function pintar() {
    const c = porId('ocu-cuerpo');
    CECOM.vaciar(c);
    if (!datos) { return; }
    c.appendChild(N('div', { clase: 'resumen' }, [
      N('span', { clase: 'cuenta' + (datos.sinAtender ? ' cuenta-alarma' : ''), texto: 'Sin atender: ' + datos.sinAtender }),
      N('span', { clase: 'cuenta', texto: 'En la lista: ' + datos.ocurrencias.length })
    ]));
    c.appendChild(N('p', { clase: 'nota', texto: 'Se muestran las ocurrencias sin atender y las atendidas en los últimos 7 días. Las fotos se guardan ' + datos.retencionDias + ' días; después se vacían solas y queda el texto.' }));
    if (!datos.ocurrencias.length) { c.appendChild(N('p', { clase: 'nota', texto: 'No hay ocurrencias.' })); return; }
    for (const o of datos.ocurrencias) {
      const caja = N('div', { clase: 'ocu-caso' }, [
        N('div', {}, [N('span', { clase: 'chip ' + (o.atendida ? 'chip-baja' : 'chip-pendiente'), texto: o.atendida ? 'Atendida' : 'Sin atender' }), ' ',
          N('strong', { texto: o.agente }), ' · ' + o.sede + ' (' + (ZONAS[o.zona] || o.zona) + ') · ' + o.hora]),
        N('p', { clase: 'ocu-texto', texto: o.texto })
      ]);
      if (o.fotos > 0) {
        if (abiertas[o.id]) { caja.appendChild(cajaFotos(o)); }
        else if (o.fotosVigentes === 0) { caja.appendChild(N('p', { clase: 'nota', texto: 'Tenía ' + o.fotos + (o.fotos === 1 ? ' foto' : ' fotos') + ', que ya no se guardan (cumplieron su tiempo).' })); }
        else if (datos.puedoAtender) { caja.appendChild(boton(o.fotos === 1 ? 'Ver la foto' : 'Ver las ' + o.fotos + ' fotos', function () { verFotos(o); })); }
        else { caja.appendChild(N('p', { clase: 'nota', texto: 'Tiene ' + o.fotos + ' fotos. No tienes permiso para abrirlas.' })); }
      } else { caja.appendChild(N('p', { clase: 'nota', texto: 'Sin fotos.' })); }
      if (o.atendida) {
        caja.appendChild(N('p', {}, [N('strong', { texto: 'Atendida por ' + (o.atendidaPor || '—') + ' el ' + o.atendidaHora + ': ' }), o.respuesta || '']));
      } else if (datos.puedoAtender) {
        if (atendiendo === o.id) { caja.appendChild(formulario(o)); }
        else { caja.appendChild(boton('Atender…', function () { atendiendo = o.id; pintar(); }, 'boton')); }
      }
      c.appendChild(caja);
    }
  }

  async function refrescar() {
    if (!visible || atendiendo !== null || Object.keys(abiertas).length) { await contar(); return; }
    if (await cargar()) { pintar(); }
  }

  async function mostrar(vista) {
    visible = vista === 'ocurrencias';
    // Al salir de la pestaña, las fotos abiertas se sueltan: no quedan en memoria.
    abiertas = {};
    atendiendo = null;
    if (!visible) { const c = porId('ocu-cuerpo'); if (c) { CECOM.vaciar(c); } return; }
    avisar('');
    if (await cargar()) { pintar(); }
  }

  function iniciar(contexto) {
    ctx = contexto;
    if (reloj === null) { reloj = window.setInterval(function () { refrescar().catch(function () { /* sin sesión */ }); }, 30000); }
  }

  return { iniciar: iniciar, mostrar: mostrar, contar: contar };
})();
