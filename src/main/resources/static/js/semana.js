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
  /* D278: lo que se pone con un toque o en «Editar su semana», en este orden: [tipo, letra, nombre]. */
  const RAPIDAS = [
    ['DIURNO', 'D', 'Día'], ['NOCTURNO', 'N', 'Noche'], ['RETEN_DIURNO', 'RD', 'Retén de día'], ['RETEN_NOCTURNO', 'RN', 'Retén de noche'],
    ['DESCANSO', 'X', 'Descanso'], ['PERMISO', 'P', 'Permiso'], ['DESCANSO_MEDICO', 'M', 'Descanso médico'], ['VACACIONES', 'V', 'Vacaciones'],
    ['FERIADO', 'F', 'Feriado libre'], ['SIN_PROGRAMAR', '—', 'Sin programar']
  ];

  let ctx = null;
  let avisar = null;
  let repintar = null;       // función de programacion.js que vuelve a pintar la sección actual
  let lunes = null;          // lunes (AAAA-MM-DD) de la semana que se muestra; null = la actual
  let datos = null;          // la semana que envió el servidor
  let vista = '';            // id de la sede elegida, o 'DESC' (descanseros)
  let abierto = null;        // { agenteId, i }: día que se está cambiando
  let armar = null;          // formulario «Programar la semana» abierto, con lo que se eligió para el feriado: { feriados }
  let ausencia = null;       // formulario de ausencia de varios días abierto, con lo que se va escribiendo: { agenteId, tipo, desde, hasta } (D277)
  let quedaron = null;       // puestos que dejó libres la última ausencia: [{ fecha, puesto }]
  let menu = null;           // { agenteId, i }: día con el menú de un toque abierto (D278)
  let suSemana = null;       // id de la persona cuya semana se cambia entera (D278)
  let hecho = null;          // { agenteId, lista, volverA }: lo que acaba de cambiar, debajo de su fila
  let elegidos = null;       // «Editar su semana»: lo elegido y sin guardar { agenteId, lunes, dias: { fecha: { tipo, huella } }, sede, sedeInicial, aviso, enviando }
  let sinPedir = false;      // la pintura que empieza «redibujar» usa la semana ya cargada (abrir o cerrar un menú)
  let pedidas = 0;           // cargas pedidas al servidor: la semana o la de los supervisores
  let alDia = 0;             // número de la carga que dejó la semana en «datos»; 0 si no fue la semana
  let aLaVista = new Set();  // a quién se le cambió algo aquí con un toque o con «Editar su semana»: sigue en la tabla de la sede aunque ya no tenga días en ella
  let vistaN = 0;            // cambia con la sede, la semana o la sección: lo que se guarde después ya no va debajo de una fila
  let dia = null;            // día (AAAA-MM-DD) elegido en «Descanseros»
  let delDia = null;         // puestos libres y descanseros disponibles de ese día
  let diaCon = 0;            // la carga de la semana («alDia») con la que se pidió «delDia»
  let pedidosDia = 0;        // cargas del día pedidas al servidor
  let enCarga = null;        // la última carga pedida (la semana o el día), mientras está en camino; null si llegó o falló (D288)
  let ocupado = false;       // hay un guardado en camino: uno a la vez, y mientras tanto la tabla no responde
  let enCamino = null;       // ese guardado: { que, otro }; «otro»: mientras tanto se tocó algo distinto, que no se guardó (D287)
  let sinCarga = false;      // la última carga falló y la pantalla quedó vacía: lo elegido en «Editar su semana» se conserva (D287)
  let porQueSinCarga = '';   // lo que se avisó cuando falló esa carga
  let pendiente = '';        // un guardado que no se hizo mientras se miraba otra pantalla de la consola: se avisa al volver (D289)
  let saliendo = false;      // la consola ya se va al ingreso: no se pregunta nada más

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

  /* Pide lo que se va a dibujar. Si tarda y lo que se ve es de otra sede, semana o sección, se nota:
     la tabla se ve más clara y el título dice «Cargando…» (D288). */
  async function pedirCarga(ruta) {
    const esta = enCarga = {};
    const reloj = window.setTimeout(function () { if (enCarga === esta) { marcarCargando(true); } }, 250);
    try {
      return await ctx.pedir('GET', ruta);
    } catch (e) {
      if (enCarga === esta) { marcarCargando(false); }   // sin red: la tabla anterior sigue ahí
      throw e;
    } finally {
      window.clearTimeout(reloj);
      if (enCarga === esta) { enCarga = null; }
    }
  }
  /* Si la carga llega, lo nuevo se dibuja encima y la marca se va sola. */
  function marcarCargando(si) {
    const rollo = document.getElementById('sem-rollo');
    const titulo = document.getElementById('sem-titulo');
    if (!rollo || !titulo || si === rollo.classList.contains('cargando') || (si && rollo.dataset.vista === String(vistaN))) { return; }
    rollo.classList.toggle('cargando', si);
    if (si) {
      titulo.style.minWidth = titulo.getBoundingClientRect().width + 'px';   // «Semana siguiente ▶» no se corre
      titulo.dataset.texto = titulo.textContent;
      titulo.textContent = 'Cargando…';
    } else { titulo.textContent = titulo.dataset.texto; }
  }

  /* La carga falló y la pantalla queda vacía: si había días elegidos en «Editar su semana», se dice
     que no se perdieron y cómo volver a ellos (D287). */
  function noCargo(texto, seccion) {
    const n = diasCambiados();
    sinCarga = true;
    porQueSinCarga = texto + (n ? ' Lo que elegiste en «Editar su semana» no se perdió: pulsa «' + seccion + '», arriba, para volver a intentar.' : '');
    avisar(porQueSinCarga, 'aviso-error');
  }

  /* Todo llegó y se va a dibujar. Si ya se pidió otra vez, lo hará esa otra carga. */
  function yaCargo() { if (alDia === pedidas) { sinCarga = false; } }

  async function cargarSemana(rapido, seccion) {
    // Sin pedir, solo si lo último que se pidió fue la semana y ya llegó: con una carga en camino,
    // lo que se ve y «datos» podrían ser de semanas distintas y se guardaría en otras fechas.
    if (rapido && datos && alDia === pedidas) { return true; }
    const mia = ++pedidas;
    const r = await pedirCarga('/api/v1/programacion/semana' + (lunes ? '?desde=' + encodeURIComponent(lunes) : ''));
    if (mia !== pedidas) { return false; }   // llegó tarde: después se pidió otra y esta ya no vale
    // Sin datos: la respuesta llegó cortada (D289).
    if (!r.bien || !r.datos) { noCargo(mensaje(r, 'No se pudo cargar la semana.'), seccion); datos = null; alDia = 0; return false; }
    datos = r.datos;
    lunes = datos.lunes;
    alDia = mia;
    return true;
  }

  async function cargarDia(rapido) {
    // Sin pedir, solo si es ese día y se pidió con la última carga de la semana: si la semana se
    // volvió a cargar después de un cambio, la lista de puestos libres también.
    if (rapido && delDia && delDia.fecha === dia && diaCon === alDia) { return true; }
    const con = alDia;
    const mia = ++pedidosDia;
    const r = await pedirCarga('/api/v1/programacion/descanseros?fecha=' + encodeURIComponent(dia));
    if (mia !== pedidosDia) { return false; }   // llegó tarde: después se pidió otra y esta ya no vale
    if (!r.bien || !r.datos) { noCargo(mensaje(r, 'No se pudo cargar ese día.'), 'Descanseros'); delDia = null; return false; }
    delDia = r.datos;
    diaCon = con;
    return true;
  }

  /* Envía un cambio y vuelve a pintar. Si no se pudo, el motivo se repite junto al botón.
     D278: con «quieto» (el id de lo que queda con el foco), la pantalla no sube al aviso de arriba:
     se sigue programando en el mismo lugar de la tabla. Si el resultado o el motivo ya se ve ahí, el
     aviso de arriba ni sale: empujaría la tabla hacia abajo (D288). «alChocar» (D287): qué hacer si el
     servidor responde que lo que se ve ya no es lo que hay (409); la tabla sigue sin responder hasta
     que termina. Después de cada guardado siempre queda UN resultado a la vista, también si se corta la
     red o si la pantalla no se pudo volver a cargar (D289). */
  async function enviar(ruta, cuerpo, porDefecto, parrafo, alHacerlo, quieto, alChocar) {
    const que = ruta + ' ' + JSON.stringify(cuerpo);
    if (ocupado) {
      // El mismo guardado otra vez (un doble clic): ya va en camino, no hay nada que avisar (D287).
      if (que === enCamino.que) { return; }
      // Un guardado a la vez: si este no se hace, que se sepa (D278), también cuando termine el que
      // va en camino (D287).
      enCamino.otro = true;
      const espera = 'Espera: todavía se está guardando lo anterior. Esto no se guardó: hazlo de nuevo en un momento.';
      if (parrafo && parrafo.isConnected) { parrafo.textContent = espera; parrafo.hidden = false; } else { avisar(espera, 'aviso-error'); }
      return;
    }
    ocupado = true;
    const este = enCamino = { que: que, otro: false };
    if (parrafo) { parrafo.hidden = true; }   // el motivo de un intento anterior ya no vale
    decir('');
    marcarGuardando(true, !!quieto);
    const vistaAntes = vistaN;
    // El formulario de donde salió lo que se guarda: ese se cierra; otro que se abra después, no.
    const suyo = parrafo && parrafo.closest('#sem-form') ? abierto || armar || ausencia : null;
    try {
      let r;
      try { r = await ctx.pedir('POST', ruta, cuerpo); } catch (e) {
        if (e.message !== 'sin sesion') { noHuboRespuesta(parrafo, este.otro); }
        throw e;
      }
      // Si mientras tanto se cambió de sede, de semana o de sección, la pantalla sube al aviso de
      // arriba y lo que se guardó ya no va debajo de una fila (D278).
      const misma = vistaN === vistaAntes;
      if (!r.bien) {
        const m = mensaje(r, porDefecto) + (este.otro ? ' Lo otro que tocaste mientras tanto tampoco se guardó.' : '');
        if (parrafo) { parrafo.textContent = m; parrafo.hidden = false; }
        // Junto al botón solo si va a seguir ahí: con una carga en camino, la pantalla se dibuja otra vez.
        if (quieto && misma && parrafo && parrafo.isConnected && !enCarga) { avisar(''); aLaVistaYa(parrafo); } else { avisar(m, 'aviso-error'); }
        // Un 400 también puede ser porque lo que se ve ya no es lo que hay («Esos días ya están así.»).
        if ((r.estado === 409 || r.estado === 400) && misma && alChocar) { await alChocar(m); }
        if (oculta()) { pendiente = m; }
        return;
      }
      // «Editar su semana» con cambios sin guardar sigue abierta si lo guardado era otra cosa (por
      // ejemplo, un puesto en «Descanseros»): sus cambios no se pierden (D278).
      const sigue = sinGuardar() ? { persona: suSemana, cambios: elegidos } : null;
      // Igual un formulario que se está llenando y no es el que se guardó (D289).
      const lleno = abierto || armar || ausencia;
      const otro = lleno && lleno !== suyo ? { abierto: abierto, armar: armar, ausencia: ausencia } : null;
      cerrarFormularios();
      if (sigue) { suSemana = sigue.persona; elegidos = sigue.cambios; }
      if (otro) { abierto = otro.abierto; armar = otro.armar; ausencia = otro.ausencia; }
      const debajo = !!quieto && misma && !otro;   // con un formulario abierto, el resultado va arriba: no se mueve a otra fila
      if (alHacerlo) { alHacerlo(r.datos, debajo); }
      try { if (debajo) { await redibujar(quieto, true); } else { await repintar(); } } catch (e) {
        if (e.message === 'sin sesion') { throw e; }
        // Se guardó, pero la red se cortó al volver a cargar: lo que se ve es de antes (D289).
        if (!sigue && !otro) { quitarLoDeAntes(); }
        seGuardoPero(r, ' Pero no se pudo volver a cargar la pantalla: lo que ves es de antes.', este.otro);
        return;
      }
      if (sinCarga) {
        seGuardoPero(r, ' ' + porQueSinCarga, este.otro);
        return;
      }
      // Lo que se tocó mientras tanto y no se guardó va primero y en rojo: si no, el «Hecho» de lo
      // anterior taparía el «Espera…» y parecería que todo se guardó (D287).
      if (este.otro) { enRojo('Lo último que tocaste no se guardó, porque se estaba guardando lo anterior: hazlo de nuevo. Lo anterior sí se guardó: ' + mensaje(r, 'Hecho.')); return; }
      // Si no quedó debajo de su fila, la pantalla sí sube al aviso de arriba: si no, no se vería.
      if (debajo && document.getElementById('sem-hecho')) { avisar(''); decir(mensaje(r, 'Hecho.')); } else { avisar(mensaje(r, 'Hecho.'), 'aviso-bien'); }
    } finally { ocupado = false; enCamino = null; marcarGuardando(false); }
  }

  /* Para el lector de pantalla: un renglón fijo y fuera de la vista donde se repite el resultado que
     sale debajo de la fila. Uno que nace ya escrito dentro de la tabla, muchos no lo leen (D289). */
  function decir(texto) { const x = document.getElementById('prog-estado'); if (x) { x.textContent = texto; } }
  /* ¿Se está mirando otra pantalla de la consola? */
  function oculta() { const x = document.getElementById('prog-cuerpo'); return !!x && x.offsetParent === null; }
  /* Arriba y en rojo; si se está mirando otra pantalla, también al volver. */
  function enRojo(m) { if (oculta()) { pendiente = m; } avisar(m, 'aviso-error'); }
  /* Se guardó, pero lo que se ve no se pudo actualizar. Al volver de otra pantalla la tabla se carga de
     nuevo: entonces solo hace falta decir lo otro que no se guardó. */
  function seGuardoPero(r, pero, otro) {
    const si = 'Se guardó: ' + mensaje(r, 'Hecho.');
    const no = otro ? ' Lo otro que tocaste mientras tanto no se guardó.' : '';
    if (otro && oculta()) { pendiente = si + no; }
    avisar(si + pero + no, 'aviso-error');
  }
  /* Lo que se envió pudo guardarse o no: no se sabe (D289). Lo que se ve puede no ser lo que hay: el
     siguiente paso vuelve a pedir la semana. */
  function noHuboRespuesta(parrafo, otro) {
    alDia = 0;
    const m = 'Se cortó la conexión: no se sabe si se guardó. Cuando vuelva, hazlo de nuevo: si ya estaba guardado, te lo dice.' + (otro ? ' Lo otro que tocaste mientras tanto no se guardó.' : '');
    if (oculta()) { pendiente = m; }
    // Con una carga en camino, lo que hay junto al botón se va a borrar: el aviso va arriba.
    if (parrafo && parrafo.isConnected && !enCarga) { parrafo.textContent = m; parrafo.hidden = false; aLaVistaYa(parrafo); } else { avisar(m, 'aviso-error'); }
  }
  /* El menú y «Su semana» que quedaron dibujados de antes: ya se guardaron. */
  function quitarLoDeAntes() {
    for (const id of ['sem-menu', 'sem-semana-caja']) {
      const x = document.getElementById(id);
      if (x) { x.closest('tr').remove(); }
    }
    document.querySelectorAll('#sem-rollo .fila-edicion, #sem-form').forEach(function (x) { x.remove(); });
  }

  /* Trae a la vista un aviso que quedó debajo del borde de la ventana; si ya se ve, nada se mueve. */
  function aLaVistaYa(x) { x.scrollIntoView({ behavior: 'smooth', block: 'nearest' }); }

  /* Mientras se guarda, la tabla de la semana no responde (D278): un toque en otro día se perdería
     sin aviso, o cerraría el menú donde sale el error. Se ve más clara y con el cursor de espera; si
     lo que se guarda salió del menú o de «Su semana» («enLaCaja»), ahí mismo dice «Guardando…», en
     el lugar donde sale el error: junto a los botones, no al final (D287). La tabla que se dibuja
     durante el guardado nace así (tablaSemana). */
  function marcarGuardando(si, enLaCaja) {
    const rollo = document.getElementById('sem-rollo');
    if (rollo) { rollo.classList.toggle('guardando', si); }
    const antes = document.getElementById('sem-guardando');
    if (antes) { antes.remove(); }
    const caja = si && enLaCaja ? document.getElementById('sem-menu') || document.getElementById('sem-semana-caja') : null;
    if (caja) { caja.insertBefore(N('p', { clase: 'nota nota-guardando', id: 'sem-guardando', role: 'status', texto: 'Guardando…' }), caja.querySelector('[role="alert"]')); }
  }

  /* Vuelve a dibujar sin mover la pantalla (D278): la tabla queda donde estaba y el foco, en
     «enfocar». Sin «conPedido» usa la semana ya cargada: abrir o cerrar un menú es al instante. */
  async function redibujar(enfocar, conPedido) {
    const antes = document.getElementById('sem-rollo');
    const izquierda = antes ? antes.scrollLeft : 0;
    // «sinPedir» lo lee solo la pintura que empieza aquí, al empezar: otra que empiece mientras esta
    // espera al servidor (◀, ▶, un guardado) sí vuelve a pedir la semana.
    sinPedir = !conPedido;
    let pintura;
    try { pintura = repintar(); } finally { sinPedir = false; }
    await pintura;
    const rollo = document.getElementById('sem-rollo');
    if (rollo) { rollo.scrollLeft = izquierda; }
    const x = enfocar ? document.getElementById(enfocar) : null;
    if (x) { x.focus({ preventScroll: true }); }
    // Lo que se acaba de abrir (el menú, «Su semana» o lo que cambió) se muestra entero si quedó
    // debajo del borde de la ventana; si ya se ve, la pantalla no se mueve.
    for (const id of ['sem-menu', 'sem-semana-caja', 'sem-hecho']) {
      const p = document.getElementById(id);
      if (p) { p.scrollIntoView({ behavior: 'smooth', block: 'nearest' }); break; }
    }
  }

  /* Solo hay un formulario abierto a la vez; la lista de puestos libres se va con el siguiente paso. */
  function cerrarFormularios() { abierto = null; armar = null; ausencia = null; quedaron = null; menu = null; suSemana = null; elegidos = null; hecho = null; }
  /* Días cambiados en «Editar su semana», se estén guardando o no (0 si no está en la pantalla, salvo
     que falte porque la carga falló: ahí siguen contando, para no perderlos sin preguntar, D287). */
  function diasCambiados() {
    if (suSemana === null || !elegidos || elegidos.agenteId !== suSemana || (!sinCarga && !document.getElementById('sem-semana-caja'))) { return 0; }
    return Object.keys(elegidos.dias).length;
  }
  /* De esos, los que faltan guardar: ninguno si se están guardando ahora mismo con su «Guardar la
     semana» (D278). */
  function sinGuardar() { return elegidos && elegidos.enviando ? 0 : diasCambiados(); }
  /* Con días cambiados sin guardar en «Editar su semana», se pregunta (D278). Aquí no se olvidan: en
     «Salir», si la sesión no se pudo cerrar, siguen ahí (D288). */
  function preguntarSinGuardar() {
    const n = sinGuardar();
    if (!n) { return true; }
    const f = datos && datos.filas ? datos.filas.find(function (x) { return x.id === suSemana; }) : null;
    return window.confirm('Hay ' + (n === 1 ? '1 día cambiado' : n + ' días cambiados') + ' sin guardar en la semana de ' + (f ? f.nombre : 'esa persona') + (n === 1 ? '. ¿Salir sin guardarlo?' : '. ¿Salir sin guardarlos?'));
  }
  /* Antes de cerrar «Editar su semana»: si la respuesta es salir, esos cambios se olvidan; si no, no
     se hace lo que se tocó. */
  function dejarSinGuardar() {
    const n = sinGuardar();
    if (!preguntarSinGuardar()) { return false; }
    if (n) { elegidos = null; }
    return true;
  }
  /* «Salir»: también se pregunta si un guardado sigue en camino, porque su resultado no se vería (D289). */
  function puedeCerrar() {
    if (!ocupado) { return preguntarSinGuardar(); }
    // Una sola pregunta, también si además hay días sin guardar.
    return window.confirm('Todavía se está guardando lo último. Si sales ahora, no verás si se guardó'
      + (sinGuardar() ? ', y los días cambiados en «Editar su semana» se quedan sin guardar' : '') + '. ¿Salir igual?');
  }
  /* La consola se va al ingreso: ya no hay nada que preguntar (D288). */
  function olvidar() { elegidos = null; saliendo = true; }
  /* Recargar la página o cerrar la pestaña con días sin guardar o con un guardado en camino: pregunta
     el navegador, con su propio texto (D288). */
  function alDejarLaPagina(e) { if (!saliendo && (ocupado || sinGuardar())) { e.preventDefault(); e.returnValue = true; } }
  /* ¿Se puede pasar a otra sección? Si la carga falló y se pulsa la misma, es para reintentar: no se
     pregunta y «Editar su semana» vuelve con lo elegido (reiniciar, D287). */
  function puedeSalir(laMisma) { return (laMisma && sinCarga) || dejarSinGuardar(); }
  /* Otra sede, otra semana u otra sección: a quien se cambió antes ya no se lo mantiene a la vista. */
  function otraVista() { vistaN++; aLaVista.clear(); }
  /* ¿La tabla dibujada con «v» ya se va? Se cambió de sede, de semana o de sección y la nueva todavía
     no llega, o no pudo llegar (sin red): lo que se toque en ella no se hace. La vista nueva se vuelve
     a pedir solo si no está en camino: si no, cada toque empezaría la espera otra vez (D288). Si lo
     tocado guardaba algo, el aviso de arriba dice que no se guardó. */
  function yaSeVa(v, guardaba) {
    if (v === vistaN) { return false; }
    if (guardaba) { avisar('No se guardó nada: la pantalla estaba cambiando. Vuelve a hacerlo en la que aparece ahora.', 'aviso-error'); }
    if (!enCarga) { repintar(); }
    return true;
  }
  /* Otra sede a la vista: se cierra lo que era de la anterior. */
  function cambiarSede(nueva) { vista = nueva; abierto = null; quedaron = null; menu = null; suSemana = null; elegidos = null; hecho = null; otraVista(); }
  function irASemana(n) {
    if (!dejarSinGuardar()) { return; }
    // Después de «Semana actual», «lunes» no se sabe hasta que llega: se cuenta desde la que se ve (D289).
    const desde = lunes || (datos ? datos.lunes : null);
    lunes = n === 0 || !desde ? null : mas(desde, n * 7); dia = null; cerrarFormularios(); otraVista(); avisar(''); repintar();
  }
  /* El formulario se trae a la vista y el foco va a su primer campo, para seguir con el teclado. */
  function mostrarFormulario() {
    repintar().then(function () {
      const x = document.getElementById('sem-form');
      if (!x) { return; }
      x.scrollIntoView({ behavior: 'smooth', block: 'nearest' });
      const primero = x.querySelector('select, input, button');
      if (primero) { primero.focus({ preventScroll: true }); }
    });
  }

  function navegacion() {
    return N('div', { clase: 'fila' }, [
      boton('◀ Semana anterior', function () { irASemana(-1); }),
      N('strong', { clase: 'semana-titulo', id: 'sem-titulo', texto: 'Semana del ' + corta(datos.lunes) + ' al ' + larga(datos.domingo) }),
      boton('Semana siguiente ▶', function () { irASemana(1); }),
      boton('Semana actual', function () { irASemana(0); })
    ]);
  }

  /* La semana que se ve pasa del último día que se puede cambiar: se dice cuál es (D288). «Programar
     la semana automáticamente…» sí la llena entera, si su lunes entra en el plazo. */
  function hastaCuando() {
    if (!edita() || !datos.ultimoDia || datos.domingo <= datos.ultimoDia) { return null; }
    return linea('Hoy puedes cambiar días hasta el ' + DIAS_LARGOS[(comoFecha(datos.ultimoDia).getDay() + 6) % 7].toLowerCase() + ' ' + larga(datos.ultimoDia)
      + (datos.lunes > datos.ultimoDia ? '. Esta semana se ve, pero todavía no se puede programar.' : '. Los siguientes se ven, pero todavía no se pueden cambiar uno por uno.'), 'aviso');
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

  function celda(f, i, enSede, v) {
    const c = f.dias[i];
    const atributos = { clase: 'celda ' + claseCelda(c), texto: textoCelda(c, enSede), title: tituloCelda(c), 'aria-label': f.nombre + ', ' + DIAS_LARGOS[i] + ': ' + tituloCelda(c) };
    if (!c.editable) { return N('span', atributos); }
    const elegida = !!menu && menu.agenteId === f.id && menu.i === i;
    atributos.type = 'button';
    atributos.id = idCelda(f.id, i);
    atributos['aria-expanded'] = elegida ? 'true' : 'false';
    if (elegida) { atributos.clase += ' celda-elegida'; }
    // El segundo clic de un doble clic no cuenta: si no, cerraría el menú que el primero abrió.
    atributos.alClic = function (e) { if (e.detail > 1 || yaSeVa(v)) { return; } abrirMenu(f.id, i); };
    return N('button', atributos);
  }

  // ==================================================================== un toque y la semana entera (D278)
  function idCelda(agenteId, i) { return 'sem-c-' + agenteId + '-' + i; }
  function conSede(tipo) { return tipo === 'DIURNO' || tipo === 'NOCTURNO'; }
  function claseDe(tipo) { return tipo === 'SIN_PROGRAMAR' ? 'dia-vacio' : (TIPOS[tipo] || ['', '', 'dia-libre'])[2]; }

  /* Sede de un «Día» o «Noche» rápido: la suya; si no tiene (descansero), la sede que se está
     mirando. null: hay que elegirla en el formulario completo. */
  function sedeRapida(f, enSede) { return f.tipo === 'TITULAR' && f.sedeId ? f.sedeId : enSede; }

  /* ¿Ese día ya tiene exactamente eso? (un turno, en esa sede, y nada más ese día) */
  function yaLoTiene(c, tipo, sedeId) {
    if (c.ademas) { return false; }
    if (!c.tipo) { return tipo === 'SIN_PROGRAMAR'; }
    return c.tipo === tipo && (!conSede(tipo) || c.sedeId === sedeId);
  }

  /* Tocar un día abre su menú debajo de la fila; tocarlo otra vez lo cierra. El foco va a la cabeza
     del menú (quién, qué día y qué tiene), no a una opción: un segundo Enter no guarda nada. */
  function abrirMenu(agenteId, i) {
    if (!dejarSinGuardar()) { return; }
    const mismo = !!menu && menu.agenteId === agenteId && menu.i === i;
    cerrarFormularios();
    if (!mismo) { menu = { agenteId: agenteId, i: i }; }
    avisar('');
    redibujar(mismo ? idCelda(agenteId, i) : 'sem-menu-cabeza');
  }

  function abrirSuSemana(agenteId) {
    if (!dejarSinGuardar()) { return; }
    const misma = suSemana === agenteId;
    cerrarFormularios();
    if (!misma) { suSemana = agenteId; }
    avisar('');
    redibujar(misma ? 'sem-semana-' + agenteId : 'sem-semana-primero');
  }

  /* El formulario completo de un día (otra sede con su motivo, o la sede de un descansero). */
  function abrirCompleto(agenteId, i, tipo) {
    if (!dejarSinGuardar()) { return; }
    cerrarFormularios();
    abierto = { agenteId: agenteId, i: i, tipo: tipo };
    avisar('');
    mostrarFormulario();
  }

  /* Escape cierra el menú o la semana y devuelve el foco a donde estaba. */
  function conEscape(caja, volverA) {
    caja.addEventListener('keydown', function (e) {
      if (e.key !== 'Escape') { return; }
      e.preventDefault();
      if (!dejarSinGuardar()) { return; }
      cerrarFormularios(); redibujar(volverA);
    });
    return caja;
  }

  function filaAncha(clase, hijos) { return N('tr', { clase: clase }, [N('td', { colspan: '8' }, hijos)]); }

  /* El menú de un toque, debajo de la fila de la persona: cada botón guarda ese día al instante. */
  function filaMenu(f, enSede, v) {
    const i = menu.i;
    const c = f.dias[i];
    const d = datos.dias[i];
    if (!c || !c.editable) { return null; }
    const sedeId = sedeRapida(f, enSede);
    const s = sedeId ? sedeDe(sedeId) : null;
    const error = N('p', { clase: 'aviso-error', role: 'alert', hidden: true });
    const botones = N('div', { clase: 'opciones-rapidas', role: 'group', 'aria-label': 'Qué tendrá ese día' });
    for (const o of RAPIDAS) {
      if (o[0] === 'FERIADO' && !d.feriado) { continue; }
      const deTurno = conSede(o[0]);
      const tiene = yaLoTiene(c, o[0], sedeId);
      let texto = (tiene ? '✓ ' : '') + o[1] + ' · ' + o[2];
      let titulo = tiene ? 'Ese día ya tiene esto' : o[2];
      if (deTurno && !s) { texto += '…'; titulo = 'Elige en qué sede'; }
      else if (deTurno) {
        // La sede va escrita si no es la que se está mirando: un descansero, o un titular de otra
        // sede que se ve aquí (su «Día» o «Noche» es en su sede).
        if (f.tipo !== 'TITULAR' || s.id !== enSede) { texto += ' en ' + s.codigo; }
        if (!tiene) { titulo = 'Turno de ' + (o[0] === 'DIURNO' ? 'día' : 'noche') + ' (' + CECOM.tramo(o[0]) + ') en ' + s.codigo + ' · ' + s.nombre; }
      }
      botones.appendChild(N('button', { type: 'button', clase: 'celda opcion-rapida ' + claseDe(o[0]), texto: texto, title: titulo, disabled: tiene, 'aria-pressed': tiene ? 'true' : 'false',
        alClic: function () {
          // «D · Día…» sin sede solo abre el formulario: si la pantalla cambiaba, no había nada que guardar.
          if (yaSeVa(v, !(deTurno && !s))) { return; }
          if (deTurno && !s) { abrirCompleto(f.id, i, o[0]); return; }
          enviar('/api/v1/programacion/dia', { agenteId: f.id, fecha: d.fecha, tipo: o[0], sedeId: deTurno ? s.id : null, motivo: null }, 'No se pudo guardar ese día.', error,
            function (r, misma) { if (misma) { hecho = { agenteId: f.id, lista: [(r && r.mensaje) || 'Hecho.'], volverA: idCelda(f.id, i) }; aLaVista.add(f.id); } }, idCelda(f.id, i));
        } }));
    }
    const partes = [
      N('p', { clase: 'menu-cabeza', id: 'sem-menu-cabeza', tabindex: '-1' }, [N('strong', { texto: f.nombre + ' · ' + DIAS_LARGOS[i] + ' ' + larga(d.fecha) }), ' · Tiene ahora: ' + tituloCelda(c) + '.']),
      botones
    ];
    if (d.feriado) { partes.push(linea('Es feriado (' + d.feriado + '): si trabaja, se le paga doble (lo calculará el tareo).')); }
    partes.push(error);
    partes.push(N('div', { clase: 'acciones' }, [
      boton('Otra sede u otras opciones…', function () { if (yaSeVa(v)) { return; } abrirCompleto(f.id, i, null); }),
      boton('Varios días seguidos (vacaciones, permiso…)', function () { if (yaSeVa(v)) { return; } abrirAusencia(f.id, 'VACACIONES', d.fecha); }),
      boton('Cerrar', function () { cerrarFormularios(); redibujar(idCelda(f.id, i)); })
    ]));
    return filaAncha('fila-menu', [conEscape(N('div', { clase: 'menu-dia', id: 'sem-menu' }, partes), idCelda(f.id, i))]);
  }

  /* «Editar su semana»: los 7 días en una fila, cada uno con su lista, y un solo «Guardar». Solo
     se envían los días que cambian; el servidor guarda todos o ninguno. Lo elegido y sin guardar
     vive en «elegidos»: si la tabla se vuelve a dibujar (otro día en «Descanseros», un guardado de
     otra cosa, volver a esta pantalla), las listas lo conservan (D278). Si uno de esos días
     cambió entretanto (por ejemplo, lo cambió otra persona), ese no se conserva y se avisa: guardarlo
     borraría lo nuevo (D287). */
  function filasSuSemana(f, enSede, v) {
    if (!elegidos || elegidos.agenteId !== f.id || elegidos.lunes !== datos.lunes) { elegidos = { agenteId: f.id, lunes: datos.lunes, dias: {}, sede: null, sedeInicial: null, aviso: null, enviando: false }; }
    const mios = elegidos;
    const propia = f.tipo === 'TITULAR' && f.sedeId ? f.sedeId : null;
    // Un titular de otra sede que se ve aquí: su «Día» o «Noche» es en su sede, y la lista lo dice.
    const deOtra = propia && propia !== enSede ? sedeDe(propia) : null;
    let sede = null;
    if (!propia) {
      // Un descansero no tiene sede: la de los días que pase a Día o Noche se elige aquí. La que sale
      // al abrir se recuerda como si se hubiera elegido: si se calculara otra vez en cada dibujo,
      // cambiaría sola al asignarle un puesto en otra sede (D287).
      if (mios.sede === null || !datos.sedes.some(function (s) { return String(s.id) === mios.sede; })) {
        const veces = {};
        f.dias.forEach(function (c) { if (c.sedeId) { veces[c.sedeId] = (veces[c.sedeId] || 0) + 1; } });
        let masVeces = null;
        Object.keys(veces).forEach(function (k) { if (masVeces === null || veces[k] > veces[masVeces]) { masVeces = k; } });
        mios.sedeInicial = enSede || (masVeces ? Number(masVeces) : (datos.sedes.length ? datos.sedes[0].id : null));
        mios.sede = mios.sedeInicial === null ? '' : String(mios.sedeInicial);
      }
      sede = selector(datos.sedes.map(function (s) { return [String(s.id), s.codigo + ' · ' + s.nombre + ' (' + ZONAS[s.zona] + ')']; }), mios.sede, 'Sede de los días que pongas en Día o Noche');
      sede.addEventListener('change', function () { mios.sede = sede.value; });
    }
    function sedeElegida() { return propia || (sede && sede.value ? Number(sede.value) : null); }
    // Lo que tiene cada día se compara con la sede de siempre, no con la que se eligió después.
    const sedeInicial = propia || mios.sedeInicial;
    const quitados = [];   // días elegidos que cambiaron entretanto (D287)
    const cerrados = [];   // días elegidos que ya no se pueden cambiar, o no a eso (D289)
    const controles = [];
    const guardar = N('button', { type: 'button', id: 'sem-semana-guardar', clase: 'boton', texto: 'Guardar la semana', disabled: true });
    function cambiados() { return controles.filter(function (x) { return x.sel.value !== x.inicial; }); }
    function alCambiar() {
      mios.dias = {};
      for (const x of controles) {
        const cambio = x.sel.value !== x.inicial;
        x.sel.classList.toggle('cambiado', cambio);
        if (cambio) { mios.dias[x.fecha] = { tipo: x.sel.value, huella: x.huella }; }
      }
      const n = cambiados().length;
      guardar.disabled = n === 0;
      guardar.textContent = n === 0 ? 'Guardar la semana' : 'Guardar la semana (' + (n === 1 ? '1 día cambiado' : n + ' días cambiados') + ')';
    }
    const fila = N('tr', { clase: 'fila-edicion' }, [N('td', {}, [N('strong', { texto: 'Su semana' }), N('div', { clase: 'nota', texto: 'Elige cada día' })])]);
    for (let i = 0; i < 7; i++) {
      const c = f.dias[i];
      const d = datos.dias[i];
      if (!c.editable) {
        fila.appendChild(N('td', { clase: 'celda-td' }, [N('span', { clase: 'celda ' + claseCelda(c), texto: textoCelda(c, enSede), title: tituloCelda(c) + (d.fecha > datos.ultimoDia ? ' · todavía no se puede cambiar' : ' · ya no se cambia') })]));
        if (mios.dias[d.fecha]) { cerrados.push(DIAS_LARGOS[i].toLowerCase() + ' ' + larga(d.fecha) + ' (tiene: ' + tituloCelda(c) + ')'); }
        continue;
      }
      // Solo el nombre: así la lista cabe en la columna del día.
      const opciones = RAPIDAS.filter(function (o) { return o[0] !== 'FERIADO' || d.feriado; })
        .map(function (o) { return [o[0], o[2] + (deOtra && conSede(o[0]) ? ' (' + deOtra.codigo + ')' : '')]; });
      // Solo entre las opciones de ese día: un «Feriado libre» de un feriado que ya se quitó queda «Igual».
      let inicial = null;
      for (const o of opciones) { if (yaLoTiene(c, o[0], sedeInicial)) { inicial = o[0]; break; } }
      if (inicial === null) {
        // Lo que tiene no está en la lista (otra sede, dos turnos…): queda igual si no se toca.
        inicial = 'IGUAL';
        opciones.unshift(['IGUAL', 'Igual: ' + textoCelda(c, enSede)]);
      }
      const sel = selector(opciones, inicial, f.nombre + ', ' + DIAS_LARGOS[i] + ' ' + larga(d.fecha));
      const antes = mios.dias[d.fecha];
      const huella = f.huellas ? f.huellas[i] : null;
      if (antes && antes.huella !== huella) {
        // Si ya tiene justo lo que se iba a poner, no hay nada que avisar.
        if (antes.tipo !== inicial) { quitados.push(DIAS_LARGOS[i].toLowerCase() + ' ' + larga(d.fecha) + ' (ahora tiene: ' + tituloCelda(c) + ')'); }
      } else if (antes && opciones.some(function (o) { return o[0] === antes.tipo; })) { sel.value = antes.tipo; }
      else if (antes) { cerrados.push(DIAS_LARGOS[i].toLowerCase() + ' ' + larga(d.fecha) + ' (tiene: ' + tituloCelda(c) + ')'); }
      sel.classList.add('select-dia');
      if (!controles.length) { sel.id = 'sem-semana-primero'; }
      sel.addEventListener('change', alCambiar);
      controles.push({ sel: sel, inicial: inicial, fecha: d.fecha, huella: huella });   // la fecha que se ve, no la de «datos» al guardar
      fila.appendChild(N('td', { clase: 'celda-td' }, [sel]));
    }
    alCambiar();
    if (quitados.length) {
      // Si el servidor no guardó justo por eso, basta con decirlo una vez.
      const previo = !mios.aviso ? '' : (mios.aviso.indexOf('cambió mientras lo editabas') >= 0 ? 'No se guardó ningún día. ' : mios.aviso + ' ');
      mios.aviso = previo + (quitados.length === 1 ? 'Mientras lo editabas cambió el ' : 'Mientras los editabas cambiaron estos días: ') + quitados.join('; ')
        + '. Lo que habías elegido ahí se quitó para no borrar lo nuevo: si todavía hace falta, elígelo otra vez.';
    }
    if (cerrados.length) {
      mios.aviso = (mios.aviso ? mios.aviso + ' ' : '') + 'Lo que elegiste para ' + (cerrados.length === 1 ? 'este día' : 'estos días') + ' ya no se puede poner y se quitó: ' + cerrados.join('; ') + '.';
    }
    const error = N('p', { clase: 'aviso-error', id: 'sem-semana-error', role: 'alert', hidden: !mios.aviso, texto: mios.aviso });
    guardar.addEventListener('click', async function () {
      if (yaSeVa(v, true)) { return; }
      const dias = cambiados().map(function (x) {
        return { fecha: x.fecha, tipo: x.sel.value, sedeId: conSede(x.sel.value) ? sedeElegida() : null, motivo: null, huella: x.huella };
      });
      if (!dias.length) { return; }
      // Mientras va, «enviar» sabe que este guardado es el de «Su semana»: si sale bien, se cierra.
      mios.enviando = true;
      mios.aviso = null;
      try {
        await enviar('/api/v1/programacion/semana/persona', { agenteId: f.id, dias: dias }, 'No se pudo guardar la semana.', error,
          function (r, misma) { if (misma) { hecho = { agenteId: f.id, lista: r && r.mensaje ? [r.mensaje].concat(r.cambios || []) : ['Hecho.'], volverA: 'sem-semana-' + f.id }; aLaVista.add(f.id); } }, 'sem-semana-' + f.id,
          async function (m) {
            // La semana que se ve ya no es la que hay: se vuelve a pedir y sigue abierta con lo que se
            // eligió, menos los días que cambió otra persona; el motivo sigue junto a los botones.
            mios.enviando = false;
            mios.aviso = m;
            await redibujar(null, true);
            const e = document.getElementById('sem-semana-error');
            // Esa persona ya no está en la tabla: el motivo va arriba (si falló la carga, ya hay un aviso).
            if (!e || elegidos !== mios) { if (!sinCarga) { avisar(m, 'aviso-error'); } return; }
            const g = document.getElementById('sem-semana-guardar');
            avisar('');   // el motivo ya está aquí: arriba sobraría
            (g && !g.disabled ? g : document.getElementById('sem-semana-primero') || e).focus({ preventScroll: true });
            aLaVistaYa(e);
          });
      } finally { mios.enviando = false; }
    });
    const acciones = (sede ? [campo('Sede de los días que pongas en Día o Noche', sede)] : []).concat([guardar,
      boton('Cancelar', function () { cerrarFormularios(); redibujar('sem-semana-' + f.id); })]);
    const caja = N('div', { clase: 'menu-dia', id: 'sem-semana-caja' }, [
      N('div', { clase: 'acciones' }, acciones),
      error,   // antes de la nota: al final quedaba debajo del borde de la ventana (D287)
      linea('Se guardan solo los días que cambies, todos juntos: si uno no se puede, no se guarda ninguno y te dice cuál. '
        + (propia ? '' : 'Los días que pongas en Día o Noche van a la sede elegida aquí. ')
        + 'Para poner un solo día en otra sede: primero guarda o cancela; después toca ese día.')
    ]);
    return [conEscape(fila, 'sem-semana-' + f.id), filaAncha('fila-menu', [conEscape(caja, 'sem-semana-' + f.id)])];
  }

  /* Lo que acaba de cambiar, debajo de la fila de la persona. Se va con el siguiente paso. */
  function filaHecho() {
    const partes = [N('strong', { texto: hecho.lista[0] })];
    if (hecho.lista.length > 1) {
      const ul = N('ul', { clase: 'lista-dias' });
      for (const t of hecho.lista.slice(1)) { ul.appendChild(N('li', { texto: t })); }
      partes.push(ul);
    }
    // «Cerrar» devuelve el foco al día o al botón desde donde se hizo el cambio.
    partes.push(N('div', { clase: 'acciones' }, [boton('Cerrar', function () { const volverA = hecho ? hecho.volverA : null; hecho = null; redibujar(volverA || null); })]));
    return filaAncha('fila-menu', [N('div', { clase: 'aviso', id: 'sem-hecho' }, partes)]);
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
    const mio = abierto;
    const e0 = mio.escrito || {};   // lo que ya se eligió, si la pantalla se volvió a dibujar (D289)
    const tipo = selector(opciones, e0.tipo || mio.tipo || c.tipo || (f.turno || 'DIURNO'), 'Ese día tendrá');
    const sedes = datos.sedes.map(function (s) { return [String(s.id), s.codigo + ' · ' + s.nombre + ' (' + ZONAS[s.zona] + ')']; });
    const propia = f.tipo === 'TITULAR' && f.sedeId ? f.sedeId : null;
    const sede = selector(sedes, e0.sede || c.sedeId || propia || (vista && vista !== 'DESC' ? vista : sedes.length ? sedes[0][0] : ''), 'Sede donde trabaja ese día');
    const motivo = N('input', { type: 'text', maxlength: '300', autocomplete: 'off', value: e0.motivo === undefined ? c.motivo || '' : e0.motivo });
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
    function recordar() { mio.escrito = { tipo: tipo.value, sede: sede.value, motivo: motivo.value }; }
    forma.addEventListener('input', recordar);
    forma.addEventListener('change', recordar);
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
    if (!dejarSinGuardar()) { return; }
    cerrarFormularios();
    ausencia = { agenteId: agenteId, tipo: tipo, desde: desde, hasta: null };
    avisar('');
    mostrarFormulario();
  }

  /* Lo escrito vive en «ausencia»: si la pantalla se vuelve a dibujar con el formulario abierto (otra
     sede en «Ver la semana de», otro día en «Descanseros»), no se pierde (D279). */
  function formularioAusencia() {
    const mia = ausencia;
    const personas = datos.filas.map(function (f) {
      const s = f.sedeId ? sedeDe(f.sedeId) : null;
      return [String(f.id), f.nombre + (s ? ' (' + s.codigo + ' · ' + s.nombre + ')' : f.tipo === 'DESCANSERO' ? ' (descansero)' : '')];
    });
    const quien = selector([['', 'Elige a la persona…']].concat(personas), ausencia.agenteId, 'Persona que se ausenta');
    const tipo = selector(AUSENCIAS, ausencia.tipo || 'VACACIONES', 'Motivo de la ausencia');
    const desde = N('input', { type: 'date', min: datos.hoy, max: datos.ultimoDia, value: ausencia.desde || '' });
    const hasta = N('input', { type: 'date', min: datos.hoy, max: datos.ultimoDia, value: ausencia.hasta || '' });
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
    function recordar() { mia.agenteId = quien.value; mia.tipo = tipo.value; mia.desde = desde.value; mia.hasta = hasta.value; }
    forma.addEventListener('input', recordar);
    forma.addEventListener('change', recordar);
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

  function abrirArmar() {
    if (!dejarSinGuardar()) { return; }
    const elegido = armar;   // si ya estaba abierto, sigue con lo que se eligió
    cerrarFormularios();
    armar = elegido || { feriados: 'TRABAJAN' };
    avisar('');
    repintar();
  }

  function formularioArmar() {
    const mio = armar;
    const conFeriado = datos.dias.filter(function (d) { return d.feriado; });
    const forma = N('form', { clase: 'formulario', id: 'sem-form', novalidate: true });
    forma.appendChild(N('h3', { texto: 'Programar la semana del ' + corta(datos.lunes) + ' al ' + larga(datos.domingo) }));
    forma.appendChild(N('p', { clase: 'nota fila-completa', texto: 'El sistema llena, en TODAS las sedes, los días que todavía están sin programar: cada titular trabaja en su sede y turno habituales y descansa en sus días de descanso; los descanseros solo reciben su descanso y quedan disponibles para cubrir puestos. Lo que ya programaste a mano no se toca.' }));
    const modo = selector([['TRABAJAN', 'Todos trabajan (después marcas a quién le toca libre)'], ['LIBRES', 'Todos quedan libres (después marcas quién trabaja)']], mio.feriados, 'En los feriados');
    // Al cambiar «Ver la semana de», el formulario se vuelve a dibujar: lo elegido no se pierde.
    modo.addEventListener('change', function () { mio.feriados = modo.value; });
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

  /* «v»: el número de vista con que se dibuja (ver «yaSeVa»). */
  function tablaSemana(filas, enSede, v) {
    const cuerpo = N('tbody', {});
    if (!filas.length) { cuerpo.appendChild(N('tr', {}, [N('td', { colspan: '8', texto: enSede === null ? 'No hay descanseros vigentes. Regístralos en «Personal».' : 'Esta sede no tiene titulares ni nadie programado esta semana.' })])); }
    for (const f of filas) {
      const quien = [N('strong', { texto: f.nombre })];
      const detalle = f.tipo === 'DESCANSERO' ? 'Descansero · zona ' + (ZONAS[f.zona] || f.zona) : (enSede !== null && f.sedeId !== enSede ? 'De otra sede' : 'Titular · ' + (TURNOS[f.turno] || 'sin turno'));
      quien.push(N('div', { clase: 'nota', texto: detalle }));
      if (edita() && f.dias.some(function (c) { return c.editable; })) {
        quien.push(N('button', { type: 'button', id: 'sem-semana-' + f.id, clase: 'boton-2 boton-chico', texto: 'Editar su semana', 'aria-label': 'Editar su semana: ' + f.nombre, 'aria-expanded': suSemana === f.id ? 'true' : 'false',
          alClic: function (e) { if (e.detail > 1 || yaSeVa(v)) { return; } abrirSuSemana(f.id); } }));
      }
      const tr = N('tr', { clase: menu && menu.agenteId === f.id || suSemana === f.id ? 'fila-abierta' : null }, [N('td', {}, quien)]);
      for (let i = 0; i < 7; i++) { tr.appendChild(N('td', { clase: 'celda-td' }, [celda(f, i, enSede, v)])); }
      cuerpo.appendChild(tr);
      // D278: el menú de un toque, «Editar su semana» y lo que acaba de cambiar van debajo de su fila.
      if (menu && menu.agenteId === f.id) { const m = filaMenu(f, enSede, v); if (m) { cuerpo.appendChild(m); } }
      if (suSemana === f.id) { for (const x of filasSuSemana(f, enSede, v)) { cuerpo.appendChild(x); } }
      if (hecho && hecho.agenteId === f.id) { cuerpo.appendChild(filaHecho()); }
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
    const rollo = N('div', { clase: 'rollo' + (ocupado ? ' guardando' : ''), id: 'sem-rollo', 'data-vista': v }, [N('table', { clase: 'tabla-semana' }, [cabecera(enSede === null ? 'Descansero' : 'Agente'), cuerpo, N('tfoot', {}, pie)])]);
    // D278: un toque cuenta solo si cae donde se quiso tocar. Por eso, en toda la tabla y antes que
    // cada botón, no cuentan: lo que se toque mientras se guarda (marcarGuardando), el segundo clic
    // de un doble clic, ni un toque en el primer momento después de dibujarla (el menú que se abre
    // corre las filas de abajo y el dedo caería en otra cosa).
    const nacio = performance.now();
    rollo.addEventListener('click', function (e) {
      if (ocupado || e.detail > 1 || performance.now() - nacio < 400) { e.preventDefault(); e.stopPropagation(); }
    }, true);
    // Con el teclado, igual: mientras se guarda solo se puede pasar de un lugar a otro (Tab), y
    // Enter mantenido no se repite.
    rollo.addEventListener('keydown', function (e) {
      if ((ocupado && e.key !== 'Tab') || (e.key === 'Enter' && e.repeat)) { e.preventDefault(); e.stopPropagation(); }
    }, true);
    return rollo;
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
    if (!(await cargarSemana(sinPedir, 'Semana'))) { return; }
    yaCargo();
    if (vista === '' && datos.sedes.length) { vista = datos.sedes[0].id; }
    // La sede que se miraba ya no está (se dio de baja): se pasa a la primera y se cierra lo de aquella.
    if (vista !== 'DESC' && !sedeDe(vista) && datos.sedes.length) { cambiarSede(datos.sedes[0].id); }
    c.appendChild(linea(edita()
      ? 'Aquí decides qué hace cada persona cada día. De esta programación sale el tablero de «Sedes y relevos»: quien no esté programado no aparece ahí. Toca un día y elige qué tendrá: se guarda con ese toque. Para cambiar varios días de una persona y guardarlos juntos, usa «Editar su semana», debajo de su nombre. Los días pasados y los turnos que ya empezaron no se cambian.'
      : 'Aquí ves qué tiene programado cada persona cada día, en todas las sedes. Es solo para mirar: la programación la cambia el administrador.'));
    c.appendChild(navegacion());
    const limite = hastaCuando();
    if (limite) { c.appendChild(limite); }
    const opciones = datos.sedes.map(function (s) { return [String(s.id), s.codigo + ' · ' + s.nombre + ' (' + ZONAS[s.zona] + ')']; });
    opciones.push(['DESC', 'Descanseros (todos)']);
    const ver = selector(opciones, vista, 'Ver');
    ver.addEventListener('change', function () {
      if (!dejarSinGuardar()) { ver.value = String(vista); return; }
      cambiarSede(ver.value === 'DESC' ? 'DESC' : Number(ver.value)); avisar(''); repintar();
    });
    // Una semana que empieza después del límite no se puede armar: no se ofrece (D288).
    const seArma = edita() && datos.lunes <= datos.ultimoDia;
    c.appendChild(N('div', { clase: 'fila' }, [campo('Ver la semana de', ver)].concat(seArma ? [boton('Programar la semana automáticamente…', abrirArmar, 'boton')] : [], edita() ? [
      boton('Vacaciones, descanso médico o permiso…', function () { abrirAusencia(null, 'VACACIONES', null); })] : [])));
    if (datos.sinProgramar > 0) {
      c.appendChild(linea('En esta semana hay ' + datos.sinProgramar + ' días de titulares sin programar (contando todas las sedes).' + (seArma ? ' «Programar la semana automáticamente…» los llena; si ya lo hiciste, son los que no entraron porque su sede ya tiene todos los agentes que pide.' : ''), 'aviso'));
    }
    if (!edita()) { cerrarFormularios(); }
    if (quedaron) { c.appendChild(listaQuedaron()); }
    if (armar) { c.appendChild(formularioArmar()); }
    else if (ausencia) { c.appendChild(formularioAusencia()); }
    else if (abierto) { const f = formularioDia(); if (f) { c.appendChild(f); } }
    const enSede = vista === 'DESC' ? null : vista;
    const filas = datos.filas.filter(function (f) {
      if (enSede === null) { return f.tipo === 'DESCANSERO'; }
      // A quien se le cambió algo aquí con un toque o con «Editar su semana» (o tiene su menú abierto)
      // sigue a la vista aunque ya no tenga días en esta sede, para seguir con sus otros días; se va
      // al cambiar de sede, semana o sección. El formulario completo y el de ausencia no lo agregan.
      return f.sedeId === enSede || f.dias.some(function (d) { return d.sedeId === enSede; }) || aLaVista.has(f.id) || (!!menu && menu.agenteId === f.id) || suSemana === f.id;
    });
    c.appendChild(tablaSemana(filas, enSede, vistaN));
    c.appendChild(leyenda());
  }

  // ==================================================================== descanseros
  /* «fecha» y «v»: el día y la vista con que se dibujó. Con la red lenta, «dia» y «delDia» pueden ser
     ya de otro día: se guarda en el que se ve, nunca en otro (D289). */
  function filaPuesto(p, fecha, v) {
    const quien = p.titular ? [N('strong', { texto: p.titular }), N('div', { clase: 'nota', texto: p.ausencia })] : [N('span', { clase: 'nota', texto: p.ausencia })];
    let cubre;
    let accion = null;
    if (p.cubreId) {
      cubre = N('span', { clase: 'chip chip-activo', texto: p.cubre || 'Cubierto' });
      if (p.puedeQuitar) {
        // El segundo clic de un doble clic no cuenta: caería en la fila que sube a ese lugar (D289).
        accion = boton('Quitar', function (e) { if (e.detail > 1 || yaSeVa(v, true)) { return; } enviar('/api/v1/programacion/dia', { agenteId: p.cubreId, fecha: fecha, tipo: 'SIN_PROGRAMAR' }, 'No se pudo quitar.'); });
      }
    } else {
      cubre = N('span', { clase: 'chip chip-pendiente', texto: 'Sin cubrir' });
      if (!edita()) { accion = null; }
      else if (!p.editable) { accion = N('span', { clase: 'nota', texto: fecha > datos.ultimoDia ? 'Todavía no se puede programar.' : 'Ese turno ya terminó.' }); }
      else if (!delDia.disponibles.length) { accion = N('span', { clase: 'nota', texto: 'No queda ningún descansero disponible este día.' }); }
      else {
        const deLaZona = delDia.disponibles.filter(function (d) { return d.zona === p.zona; });
        const otros = delDia.disponibles.filter(function (d) { return d.zona !== p.zona; });
        const opciones = [['', 'Elegir descansero…']].concat(deLaZona.concat(otros).map(function (d) { return [String(d.id), d.nombre + ' (zona ' + (ZONAS[d.zona] || d.zona) + ')']; }));
        const sel = selector(opciones, '', 'Descansero que cubre ' + p.sede + ' de ' + TURNOS[p.turno]);
        sel.addEventListener('change', function () {
          if (!sel.value) { return; }
          if (yaSeVa(v, true)) { sel.value = ''; return; }
          // Si no se guardó, la lista vuelve a «Elegir…»: así no parece asignado y se puede elegir otra vez a la misma persona.
          enviar('/api/v1/programacion/dia', { agenteId: Number(sel.value), fecha: fecha, tipo: p.turno, sedeId: p.sedeId, cubreA: p.titularId }, 'No se pudo asignar.')
            .finally(function () { sel.value = ''; });
        });
        accion = N('div', { clase: 'acciones' }, [sel]);
      }
    }
    return N('tr', {}, [N('td', { texto: p.sede }), N('td', { texto: TURNOS[p.turno] }), N('td', {}, quien), N('td', {}, [cubre]), N('td', {}, [accion])]);
  }

  async function pintarDescanseros(c) {
    const rapido = sinPedir;   // se lee antes de esperar nada: solo vale para esta pintura
    if (!(await cargarSemana(rapido, 'Descanseros'))) { return; }
    if (!dia || dia < datos.lunes || dia > datos.domingo) { dia = datos.hoy >= datos.lunes && datos.hoy <= datos.domingo ? datos.hoy : datos.lunes; }
    if (!(await cargarDia(rapido))) { return; }
    yaCargo();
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
    const limite = hastaCuando();
    if (limite) { c.appendChild(limite); }
    const dias = N('div', { clase: 'sub-menu' });
    datos.dias.forEach(function (d, i) {
      dias.appendChild(N('button', { type: 'button', clase: 'boton-2', 'aria-pressed': d.fecha === dia ? 'true' : 'false', texto: DIAS[i] + ' ' + corta(d.fecha) + (d.feriado ? ' ★' : ''),
        alClic: function () { dia = d.fecha; avisar(''); repintar(); } }));
    });
    c.appendChild(dias);
    const fecha = dia;
    const v = vistaN;
    const i = datos.dias.findIndex(function (d) { return d.fecha === dia; });
    c.appendChild(N('div', { clase: 'fila' }, [
      N('strong', { clase: 'semana-titulo', texto: DIAS_LARGOS[i] + ' ' + larga(dia) + (delDia.feriado ? ' (feriado: ' + delDia.feriado + ')' : '') + ': ' + delDia.libres + ' sin cubrir · ' + delDia.cubiertos + ' cubiertos · ' + delDia.disponibles.length + ' descanseros disponibles' })
    ].concat(edita() && dia <= datos.ultimoDia ? [boton('Repartir a los disponibles automáticamente', function () { if (yaSeVa(v, true)) { return; } enviar('/api/v1/programacion/descanseros/repartir', { fecha: fecha }, 'No se pudo repartir.'); })] : [])));
    if (delDia.sinProgramar > 0) {
      c.appendChild(linea('Ese día hay ' + delDia.sinProgramar + ' titulares todavía sin programar: no cuentan como puestos libres.' + (edita() && datos.lunes <= datos.ultimoDia ? ' Primero programa la semana en «Semana».' : ''), 'aviso'));
    }
    const cuerpo = N('tbody', {});
    if (!delDia.puestos.length) { cuerpo.appendChild(N('tr', {}, [N('td', { colspan: '5', texto: 'Ese día no queda ningún puesto libre.' })])); }
    for (const p of delDia.puestos) { cuerpo.appendChild(filaPuesto(p, fecha, v)); }
    c.appendChild(N('div', { clase: 'rollo' }, [N('table', {}, [
      N('thead', {}, [N('tr', {}, ['Sede', 'Turno', 'Puesto que queda libre', '¿Quién lo cubre?', ''].map(function (t) { return N('th', { texto: t }); }))]),
      cuerpo
    ])]));
    c.appendChild(N('h3', { texto: 'La semana de cada descansero' }));
    if (quedaron) { c.appendChild(listaQuedaron()); }
    if (ausencia) { c.appendChild(formularioAusencia()); }
    else if (abierto) { const f = formularioDia(); if (f) { c.appendChild(f); } }
    c.appendChild(tablaSemana(datos.filas.filter(function (f) { return f.tipo === 'DESCANSERO'; }), null, vistaN));
    c.appendChild(leyenda());
  }

  // ==================================================================== supervisores
  /* La semana de los supervisores (D59): cada día, trabaja o descansa. Se pinta debajo de la lista
     de supervisores. Si no se anota nada, vale el descanso habitual de cada uno. */
  async function pintarSupervisores(c) {
    const mia = ++pedidas;
    const r = await ctx.pedir('GET', '/api/v1/programacion/supervisores' + (lunes ? '?desde=' + encodeURIComponent(lunes) : ''));
    if (mia !== pedidas) { return; }   // llegó tarde: no pisa la semana que se pidió después
    if (!r.bien || !r.datos) { c.appendChild(linea(mensaje(r, 'No se pudo cargar la semana de los supervisores.'), 'aviso-error')); return; }
    const s = r.datos;
    datos = { lunes: s.lunes, domingo: s.domingo, hoy: s.hoy, ultimoDia: s.ultimoDia, dias: s.dias, sedes: [], filas: [] };
    lunes = s.lunes;
    alDia = 0;
    sinCarga = false;   // esta sí cargó: lo de «Semana» ya no cuenta
    c.appendChild(N('h3', { texto: 'La semana de los supervisores' }));
    c.appendChild(linea('Los supervisores también rotan y descansan. Pulsa un día para pasar de «Trabaja» a «Descansa» (o al revés): lo que no cambies sigue su descanso habitual. Los días con borde ámbar son cambios respecto de lo habitual. El panel «Servicios del turno» de «Sedes y relevos» cuenta solo a los que trabajan ese día.'));
    c.appendChild(navegacion());
    const limite = hastaCuando();
    if (limite) { c.appendChild(limite); }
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
          // El segundo clic de un doble clic no cuenta: caería en el día ya cambiado y lo desharía (D287).
          atributos.alClic = function (e) { if (e.detail > 1) { return; } enviar('/api/v1/programacion/supervisores/dia', { supervisorId: f.id, fecha: s.dias[i].fecha, trabaja: !d.trabaja }, 'No se pudo cambiar ese día.'); };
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

  /* Al entrar a esta pantalla o a otra sección, se cierra lo que estaba abierto. «Editar su semana»
     con días sin guardar sigue abierta si se fue a otra pantalla y se volvió (D278); al cambiar de
     sección, antes se pregunta (puedeSalir). Al volver de otra pantalla mientras esos días se guardan,
     también sigue: si sale bien, «enviar» la cierra; si no se pudo, lo elegido sigue ahí. Y si la
     carga había fallado, vuelve con lo elegido (D287). */
  function reiniciar() {
    const sigue = diasCambiados() ? { persona: suSemana, cambios: elegidos } : null;
    cerrarFormularios(); otraVista();
    if (sigue) { suSemana = sigue.persona; elegidos = sigue.cambios; }
  }
  /* Lo que no se guardó mientras se miraba otra pantalla; se dice una sola vez (D289). */
  function loPendiente() { const m = pendiente; pendiente = ''; return m; }
  function iniciar(contexto, avisarProg, repintarProg) { ctx = contexto; avisar = avisarProg; repintar = repintarProg; window.addEventListener('beforeunload', alDejarLaPagina); }

  return { iniciar: iniciar, pintarSemana: pintarSemana, pintarDescanseros: pintarDescanseros, pintarSupervisores: pintarSupervisores, reiniciar: reiniciar, puedeSalir: puedeSalir, puedeCerrar: puedeCerrar, olvidar: olvidar, loPendiente: loPendiente };
})();
