'use strict';
(function () {
  const formulario = document.getElementById('formulario');
  const aviso = document.getElementById('aviso');
  const boton = document.getElementById('entrar');
  const campoUsuario = document.getElementById('usuario');
  const campoSecreto = document.getElementById('secreto');

  function decir(texto) {
    aviso.textContent = texto;
    aviso.hidden = !texto;
  }

  formulario.addEventListener('submit', async function (evento) {
    evento.preventDefault();
    decir('');
    const u = campoUsuario.value.trim();
    const s = campoSecreto.value;
    if (!u || !s) { decir('Escribe tu usuario y tu clave.'); return; }
    boton.disabled = true;
    try {
      const r = await CECOM.api('POST', '/api/v1/sesion/ingresar', { usuario: u, clave: s });
      if (r.bien) { window.location.replace('/'); return; }
      if (r.datos && r.datos.mensaje) { decir(r.datos.mensaje); }
      else if (r.estado === 403) { decir('La página venció. Recárgala e intenta de nuevo.'); }
      else { decir('No se pudo ingresar. Intenta de nuevo.'); }
    } catch (e) {
      decir('No hay conexión con el servidor.');
    } finally {
      boton.disabled = false;
      campoSecreto.value = '';
    }
  });

  campoUsuario.focus();
})();
