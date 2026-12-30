'use strict';
/* Arranque de la página de prueba (D282). Hace con la pantalla «Programación» lo mismo que
   js/consola.js: el mismo «pedir» (con la franja «Sin conexión»), el mismo «avisar» y el mismo
   usuario de la sesión («yo»). Después, como consola.js, llama a PROGRAMACION.iniciar, que a su vez
   llama a SEMANA.iniciar(ctx, avisar, repintar). Si «pedir», «avisar» o «marcarConexion» cambian en
   consola.js, hay que copiarlas aquí también.

   Quién mira se elige en la dirección: semana.html (administrador, cambia la programación) o
   semana.html?permisos=PROGRAMACION_VER (supervisor, solo mira). */
(function () {
  function porId(id) { return document.getElementById(id); }

  // ------------------------------------------------------------------ copia de js/consola.js
  function marcarConexion(hay) {
    const franja = porId('aviso-conexion');
    if (hay) { franja.hidden = true; franja.textContent = ''; return; }
    if (!franja.hidden) { return; } // ya está puesta: se conserva la hora del primer fallo
    const hora = new Date().toLocaleTimeString('es-PE', { timeZone: 'America/Lima', hour: '2-digit', minute: '2-digit', hourCycle: 'h23' });
    franja.textContent = 'Sin conexión con el servidor desde las ' + hora + '. Lo que ves puede estar desactualizado.';
    franja.hidden = false;
  }

  async function pedir(metodo, ruta, cuerpo) {
    let r;
    try {
      r = await CECOM.api(metodo, ruta, cuerpo);
    } catch (e) {
      marcarConexion(false);
      throw e;
    }
    // consola.js vuelve a la pantalla de ingreso; aquí solo se anota.
    if (r.estado === 401) { PRUEBA.sinSesion = true; throw new Error('sin sesion'); }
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

  // ------------------------------------------------------------------ lo que miran las pruebas
  /* errores: los de la página (una prueba falla si aparece uno que no esperaba).
     quieta(ms): ¿pasaron «ms» milisegundos sin que cambie nada en la pantalla? La tabla de la semana
     no cuenta un toque en los primeros 400 ms después de dibujarse (semana.js): las pruebas esperan
     a que esté quieta antes de tocarla, como una persona. */
  const PRUEBA = window.PRUEBA = {
    lista: false, sinSesion: false, errores: [], cambio: performance.now(),
    quieta: function (ms) { return performance.now() - PRUEBA.cambio >= ms; }
  };
  window.addEventListener('error', function (e) { PRUEBA.errores.push(String(e.message)); });
  window.addEventListener('unhandledrejection', function (e) { PRUEBA.errores.push(String(e.reason && e.reason.message || e.reason)); });
  new MutationObserver(function () { PRUEBA.cambio = performance.now(); })
    .observe(porId('prog-cuerpo'), { childList: true, subtree: true, attributes: true, characterData: true });

  const permisos = new URLSearchParams(location.search).get('permisos');
  const yo = { usuario: 'admin.prueba', nombre: 'Administrador de prueba', permisos: permisos ? permisos.split(',') : ['ASIGNACIONES_EDITAR'] };
  SIMULADOR.permisos(yo.permisos);
  PROGRAMACION.iniciar({ pedir: pedir, avisar: avisar, yo: function () { return yo; } });
  PROGRAMACION.mostrar('programacion').then(function () { PRUEBA.lista = true; });
})();
