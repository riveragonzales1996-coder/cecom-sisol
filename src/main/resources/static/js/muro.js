'use strict';
/* Muro de Inicio (D231): lo que mandan los agentes, como en un grupo de mensajes. Ocurrencias con sus
   fotos, emergencias y reportes de ronda de las últimas 24 horas, con la sede bien a la vista y un
   color por zona. Lo más nuevo, arriba. Las fotos se piden al servidor (cada apertura queda en la
   bitácora, como en la pestaña Ocurrencias) y no se guardan en el navegador. Arriba avisa los
   turnos sin nadie programado (D283). Todo texto entra con textContent (CECOM.nodo). */
const MURO = (function () {
  const N = CECOM.nodo;
  const ZONAS = { NORTE: 'Norte', SUR: 'Sur', ESTE: 'Este', CENTRO: 'Centro' };
  const MOTIVOS = {
    FUERA_GEOCERCA: 'fuera de su sede', LECTURA_ANTIGUA: 'ubicación antigua', BAJA_PRECISION: 'GPS impreciso',
    SIN_LECTURA: 'sin ubicación', FUERA_DE_VENTANA: 'fuera de la hora de la ronda', SIN_ASIGNACION: 'sin turno asignado',
    LLEGO_TARDE: 'llegó tarde'
  };
  const LADO_MURO = 720;          // fotos livianas en el muro; la original se abre al tocarla
  const FOTOS_SOLAS = 30;         // solo las 30 ocurrencias más nuevas cargan sus fotos solas
  const RONDAS_A_LA_VISTA = 200;
  const SEDES_A_LA_VISTA = 8;     // en el aviso de turnos sin nadie; las demás se cuentan
  const NUEVO_MS = 2 * 60 * 1000; // lo que llegó hace menos de 2 minutos se resalta

  let ctx = null;
  let datos = null;
  let visible = false;
  let reloj = null;
  let primeraCarga = true;
  let atendiendo = null;          // id de la ocurrencia con el formulario abierto
  let fotos = {};                 // id de ocurrencia → fotos livianas ya pedidas
  let pidiendo = {};              // id → true mientras se piden
  let cajasFotos = {};            // id → caja donde van sus fotos (se llena sin repintar todo)
  const vistos = new Map();       // clave → cuándo apareció por primera vez
  const filtro = { zona: '', sede: '', OCURRENCIA: true, EMERGENCIA: true, REPORTE: true };

  function porId(id) { return document.getElementById(id); }
  function mensaje(r, porDefecto) { return (r.datos && r.datos.mensaje) || porDefecto; }
  function boton(texto, alClic, clase) { return N('button', { type: 'button', clase: clase || 'boton-2', texto: texto, alClic: alClic }); }
  function avisar(texto, clase) { ctx.avisar('muro-aviso', texto, clase); }
  function zonaDe(x) { return ZONAS[x.zona] || x.zona || 'Sin zona'; }
  function claseZona(x) { return 'zona-' + String(x.zona || 'NINGUNA').toLowerCase(); }

  function esNuevo(clave) {
    const t = vistos.get(clave);
    return t !== undefined && t > 0 && Date.now() - t < NUEVO_MS;
  }

  function anotarVistos() {
    const ahora = Date.now();
    const todas = datos.mensajes.map(function (m) { return m.clave; }).concat(datos.reportes.map(function (r) { return r.clave; }));
    for (const c of todas) {
      // En la primera carga nada se marca como nuevo (0); después, lo que aparece se resalta.
      if (!vistos.has(c)) { vistos.set(c, primeraCarga ? 0 : ahora); }
    }
    primeraCarga = false;
  }

  function pasaFiltro(x, tipo) {
    if (!filtro[tipo]) { return false; }
    if (filtro.zona && x.zona !== filtro.zona) { return false; }
    if (filtro.sede && x.sedeCodigo !== filtro.sede) { return false; }
    return true;
  }

  async function cargar() {
    const r = await ctx.pedir('GET', '/api/v1/muro');
    if (!r.bien) { avisar(mensaje(r, 'No se pudo leer el muro.'), 'aviso-error'); return false; }
    datos = r.datos;
    anotarVistos();
    soltarLoQueSalio();
    return true;
  }

  /* Hallazgo 175: la consola queda abierta días enteros (D215). Las fotos y las marcas de «nuevo»
     de lo que ya salió del muro (pasadas las 24 horas) se sueltan de la memoria; lo que sigue en
     el muro se conserva (no se piden otra vez ni llenan la bitácora). */
  function soltarLoQueSalio() {
    const ids = new Set(datos.mensajes.map(function (m) { return String(m.id); }));
    for (const id of Object.keys(fotos)) { if (!ids.has(id)) { delete fotos[id]; } }
    const claves = new Set(datos.mensajes.map(function (m) { return m.clave; }).concat(datos.reportes.map(function (x) { return x.clave; })));
    for (const c of Array.from(vistos.keys())) { if (!claves.has(c)) { vistos.delete(c); } }
  }

  /* ---------- fotos ---------- */
  function cerrarVisor() {
    const v = porId('muro-visor');
    if (v) { v.remove(); }
    document.removeEventListener('keydown', teclaVisor);
  }

  function teclaVisor(e) { if (e.key === 'Escape') { cerrarVisor(); } }

  async function abrirGrande(m, orden) {
    // La foto original (más grande): también queda en la bitácora.
    const r = await ctx.pedir('POST', '/api/v1/ocurrencias/' + m.id + '/fotos', {});
    if (!r.bien) { avisar(mensaje(r, 'No se pudo abrir la foto.'), 'aviso-error'); return; }
    const f = r.datos.find(function (x) { return x.orden === orden; });
    if (!f || !f.datos || f.datos.indexOf('data:image/jpeg;base64,') !== 0) { avisar('Esa foto ya no se guarda.', 'aviso'); return; }
    cerrarVisor();
    const visor = N('div', { id: 'muro-visor', clase: 'muro-visor', role: 'dialog', 'aria-modal': 'true', 'aria-label': 'Foto en grande' }, [
      N('div', { clase: 'muro-visor-barra' }, [
        N('strong', { texto: m.sedeCorta + ' · ' + m.agente + ' · ' + m.horaTexto }),
        boton('Cerrar (Esc)', cerrarVisor, 'boton')
      ]),
      N('img', { src: f.datos, alt: 'Foto ' + orden + ' de la ocurrencia de ' + m.agente + ' en ' + m.sedeCorta, clase: 'muro-visor-foto' })
    ]);
    visor.addEventListener('click', function (e) { if (e.target === visor) { cerrarVisor(); } });
    document.body.appendChild(visor);
    document.addEventListener('keydown', teclaVisor);
  }

  function llenarFotos(m) {
    const caja = cajasFotos[m.id];
    if (!caja || !fotos[m.id]) { return; }
    CECOM.vaciar(caja);
    for (const f of fotos[m.id]) {
      if (!f.datos) { caja.appendChild(N('span', { clase: 'nota', texto: 'Foto ' + f.orden + ': ya no se guarda.' })); continue; }
      // Solo se acepta una imagen JPEG que el propio servidor reescribió.
      if (f.datos.indexOf('data:image/jpeg;base64,') !== 0) { continue; }
      const img = N('img', { src: f.datos, alt: 'Foto ' + f.orden + ' de ' + m.agente + ' en ' + m.sedeCorta + '. Tócala para verla en grande.', clase: 'muro-foto', tabindex: '0' });
      img.addEventListener('click', function () { abrirGrande(m, f.orden).catch(function () { /* sin sesión */ }); });
      img.addEventListener('keydown', function (e) { if (e.key === 'Enter') { abrirGrande(m, f.orden).catch(function () { /* sin sesión */ }); } });
      caja.appendChild(img);
    }
  }

  async function pedirFotos(m) {
    if (fotos[m.id] || pidiendo[m.id]) { llenarFotos(m); return; }
    pidiendo[m.id] = true;
    try {
      const r = await ctx.pedir('POST', '/api/v1/ocurrencias/' + m.id + '/fotos?lado=' + LADO_MURO, {});
      if (r.bien) { fotos[m.id] = r.datos; llenarFotos(m); }
    } finally { delete pidiendo[m.id]; }
  }

  /* ---------- tarjetas ---------- */
  function formulario(m) {
    const texto = N('textarea', { rows: '2', maxlength: '500', 'aria-label': 'Respuesta o qué se hizo' });
    const error = N('p', { clase: 'aviso-error', role: 'alert', hidden: true });
    const f = N('form', { clase: 'formulario', novalidate: '' }, [
      N('label', { clase: 'campo campo-ancho' }, ['Respuesta o qué se hizo', texto]),
      N('div', { clase: 'acciones' }, [N('button', { type: 'submit', clase: 'boton', texto: 'Marcar como atendida' }), boton('Cancelar', function () { atendiendo = null; pintar(); })]),
      error
    ]);
    f.addEventListener('submit', async function (e) {
      e.preventDefault();
      const r = await ctx.pedir('POST', '/api/v1/ocurrencias/' + m.id + '/atender', { respuesta: texto.value });
      if (!r.bien) { error.textContent = mensaje(r, 'No se pudo atender.'); error.hidden = false; return; }
      atendiendo = null;
      avisar(mensaje(r, 'Ocurrencia atendida.'), 'aviso-bien');
      if (await cargar()) { pintar(); }
    });
    return f;
  }

  function tarjeta(m, conFotos) {
    const emergencia = m.tipo === 'EMERGENCIA';
    const sinAtender = m.estado === 'SIN_ATENDER';
    const clases = ['muro-msj', claseZona(m)];
    if (emergencia) { clases.push('muro-emergencia'); }
    if (sinAtender) { clases.push('muro-sin-atender'); }
    if (esNuevo(m.clave)) { clases.push('muro-nuevo'); }
    const t = N('article', { clase: clases.join(' ') });
    t.appendChild(N('header', { clase: 'muro-msj-cabeza' }, [
      N('span', { clase: 'muro-sede', texto: m.sedeCorta }),
      N('span', { clase: 'muro-codigo', texto: (m.sedeCodigo ? m.sedeCodigo + ' · ' : '') + 'Zona ' + zonaDe(m) }),
      N('span', { clase: 'chip ' + (emergencia ? 'chip-bloqueado' : 'chip-activo'), texto: emergencia ? 'EMERGENCIA' : 'Ocurrencia' }),
      esNuevo(m.clave) ? N('span', { clase: 'chip chip-pendiente', texto: 'Nuevo' }) : null,
      N('span', { clase: 'muro-hora', texto: m.horaTexto })
    ]));
    t.appendChild(N('p', { clase: 'muro-agente', texto: m.agente }));
    if (m.texto) { t.appendChild(N('p', { clase: 'muro-texto', texto: m.texto })); }
    if (!emergencia && m.fotos > 0) {
      if (m.fotosVigentes === 0) {
        t.appendChild(N('p', { clase: 'nota', texto: (m.fotos === 1 ? 'Tenía 1 foto' : 'Tenía ' + m.fotos + ' fotos') + ', que ya no se guarda' + (m.fotos === 1 ? '' : 'n') + ' (cumplieron su tiempo).' }));
      } else if (!datos.puedoVerFotos) {
        t.appendChild(N('p', { clase: 'nota', texto: (m.fotos === 1 ? '1 foto' : m.fotos + ' fotos') + ': no tienes permiso para abrirlas.' }));
      } else {
        const caja = N('div', { clase: 'muro-fotos' });
        cajasFotos[m.id] = caja;
        t.appendChild(caja);
        if (fotos[m.id] || conFotos) { pedirFotos(m).catch(function () { /* sin sesión */ }); }
        else { caja.appendChild(boton(m.fotos === 1 ? 'Ver la foto' : 'Ver las ' + m.fotos + ' fotos', function () { pedirFotos(m).catch(function () { /* sin sesión */ }); })); }
      }
    }
    const pie = N('footer', { clase: 'muro-msj-pie' });
    if (!sinAtender) {
      pie.appendChild(N('p', { clase: 'muro-atendida' }, [N('strong', { texto: 'Atendida por ' + (m.atendidaPor || '—') + ' · ' + m.atendidaHora + ': ' }), m.respuesta || '']));
    } else if (emergencia) {
      pie.appendChild(N('p', { clase: 'muro-alerta', texto: 'Sin atender: se atiende en el aviso rojo de arriba.' }));
    } else if (datos.puedoAtender) {
      pie.appendChild(N('span', { clase: 'chip chip-bloqueado', texto: 'Sin atender' }));
      if (atendiendo === m.id) { pie.appendChild(formulario(m)); }
      else { pie.appendChild(boton('Atender…', function () { atendiendo = m.id; pintar(); }, 'boton')); }
    } else {
      pie.appendChild(N('span', { clase: 'chip chip-bloqueado', texto: 'Sin atender' }));
    }
    t.appendChild(pie);
    return t;
  }

  function linea(r) {
    const clases = ['muro-ronda', claseZona(r)];
    if (!r.valido) { clases.push('muro-ronda-mal'); }
    if (esNuevo(r.clave)) { clases.push('muro-nuevo'); }
    const estado = r.valido
      ? 'reportó' + (r.ronda ? ' (ronda ' + r.ronda + ')' : '')
      : 'reporte no válido: ' + (MOTIVOS[r.motivo] || r.motivo || 'sin motivo');
    return N('li', { clase: clases.join(' ') }, [
      N('span', { clase: 'muro-ronda-hora', texto: r.horaTexto }),
      N('span', { clase: 'muro-ronda-marca', 'aria-hidden': 'true', texto: r.valido ? '✓' : '✗' }),
      N('strong', { clase: 'muro-ronda-sede', texto: r.sedeCorta }),
      N('span', { texto: r.agente + ' · ' + estado + (r.simulador ? ' · simulador' : '') })
    ]);
  }

  /* ---------- turnos sin nadie programado (D283, hallazgo 208) ---------- */
  function nombresDe(sedes) {
    const v = sedes.slice(0, SEDES_A_LA_VISTA).map(function (s) { return s.codigo + ' ' + s.corta; });
    const mas = sedes.length - v.length;
    return v.join(', ') + (mas > 0 ? ' y ' + mas + ' más' : '');
  }

  function cuantasSinNadie(t) {
    if (t.sedes.length === t.piden) { return t.piden === 1 ? 'la única sede que pide agentes no tiene a nadie' : 'ninguna de las ' + t.piden + ' sedes tiene a nadie'; }
    return t.sedes.length + ' de ' + t.piden + ' sedes ' + (t.sedes.length === 1 ? 'no tiene' : 'no tienen') + ' a nadie';
  }

  function feriadoDe(t) { return t.feriado ? ' (feriado: ' + t.feriado + ')' : ''; }

  /* El turno en curso y el siguiente, con sus sedes; los de más adelante, solo si falta programarlos.
     No lleva role="alert": la pantalla se repinta cada 15 segundos y el lector lo repetiría. */
  function avisoSinNadie() {
    const turnos = datos.turnosSinNadie || [];
    if (!turnos.length) { return null; }
    const cerca = turnos.filter(function (t) { return t.cuando !== 'DESPUES'; });
    const despues = turnos.filter(function (t) { return t.cuando === 'DESPUES'; });
    const urgente = cerca.some(function (t) { return t.faltaProgramar; });
    const lista = N('ul', { clase: 'muro-sin-nadie-lista' }, cerca.map(function (t) {
      return N('li', {}, [
        N('strong', { texto: (t.cuando === 'EN_CURSO' ? 'Ahora' : 'El turno siguiente') + ', ' + t.texto + feriadoDe(t) + ': ' }),
        cuantasSinNadie(t) + (t.sedes.length === t.piden && t.piden > 1 ? '.' : ': ' + nombresDe(t.sedes) + '.')
      ]);
    }));
    if (despues.length) {
      lista.appendChild(N('li', {}, [
        N('strong', { texto: 'Más adelante, falta programar: ' }),
        despues.map(function (t) { return t.texto + (t.feriado ? ', feriado: ' + t.feriado : '') + ' (' + t.sedes.length + ' de ' + t.piden + (t.piden === 1 ? ' sede)' : ' sedes)'); }).join('; ') + '.'
      ]));
    }
    return N('section', { clase: 'muro-sin-nadie' + (urgente ? ' muro-sin-nadie-urgente' : ''), 'aria-label': 'Turnos sin nadie programado' }, [
      N('h3', { texto: 'Turnos sin nadie programado' }),
      lista,
      N('p', { texto: 'A quien no está programado no le sale «Reportar mi llegada» ni aparece en el Mapa. ' + comoSeArregla(turnos) })
    ]);
  }

  /* Qué puede hacer quien lo lee. En el turno en curso no hace falta esperar al administrador: el
     operador pide la cobertura y la autoriza el supervisor de la zona (D113). */
  function comoSeArregla(turnos) {
    if (ctx.yo().permisos.indexOf('ASIGNACIONES_EDITAR') >= 0) {
      return 'Si falta programar la semana: Programación → Semana (en un turno que ya empezó, tocando el día de cada agente). Si el titular está libre o la sede no tiene titular: Programación → Descanseros.';
    }
    const partes = [];
    if (turnos.some(function (t) { return t.cuando === 'EN_CURSO'; })) { partes.push('El turno en curso se puede cubrir ahora en Sedes y relevos: el operador abre la sede y pulsa «Pedir cobertura…», y la autoriza el supervisor de la zona o el administrador.'); }
    if (turnos.some(function (t) { return t.cuando !== 'EN_CURSO' || t.faltaProgramar; })) { partes.push('Avisa al administrador para que lo programe.'); }
    return partes.join(' ');
  }

  /* ---------- cabecera y filtros ---------- */
  function opcion(valor, texto, elegido) { return N('option', { value: valor, texto: texto, selected: elegido }); }

  function cabecera() {
    const s = datos.resumen;
    const zona = N('select', { 'aria-label': 'Zona', alCambiar: function (e) { filtro.zona = e.target.value; filtro.sede = ''; pintar(); } },
      [opcion('', 'Todas las zonas', !filtro.zona)].concat(Object.keys(ZONAS).map(function (z) { return opcion(z, 'Zona ' + ZONAS[z], filtro.zona === z); })));
    const sedes = {};
    for (const x of datos.mensajes.concat(datos.reportes)) {
      if (x.sedeCodigo && (!filtro.zona || x.zona === filtro.zona)) { sedes[x.sedeCodigo] = x.sedeCorta; }
    }
    const sede = N('select', { 'aria-label': 'Sede', alCambiar: function (e) { filtro.sede = e.target.value; pintar(); } },
      [opcion('', 'Todas las sedes', !filtro.sede)].concat(Object.keys(sedes).sort().map(function (c) { return opcion(c, sedes[c] + ' (' + c + ')', filtro.sede === c); })));
    function casilla(tipo, texto) {
      const c = N('input', { type: 'checkbox', checked: filtro[tipo], alCambiar: function (e) { filtro[tipo] = e.target.checked; pintar(); } });
      return N('label', { clase: 'muro-casilla' }, [c, texto]);
    }
    return N('div', { clase: 'muro-cabeza' }, [
      N('div', { clase: 'muro-titulo' }, [
        N('h3', { texto: 'Lo que mandan los agentes · últimas ' + datos.horas + ' horas' }),
        N('span', { clase: 'nota', texto: 'Se actualiza solo. Última vez: ' + new Date(datos.ahora).toLocaleTimeString('es-PE', { timeZone: 'America/Lima' }) })
      ]),
      N('div', { clase: 'muro-resumen' }, [
        N('span', { clase: 'chip ' + (s.ocurrenciasSinAtender ? 'chip-bloqueado' : 'chip-activo'), texto: s.ocurrencias + ' ocurrencias · ' + s.ocurrenciasSinAtender + ' sin atender' }),
        N('span', { clase: 'chip ' + (s.emergenciasSinAtender ? 'chip-bloqueado' : 'chip-baja'), texto: s.emergencias + (s.emergencias === 1 ? ' emergencia' : ' emergencias') + (s.emergenciasSinAtender ? ' · ' + s.emergenciasSinAtender + ' sin atender' : '') }),
        N('span', { clase: 'chip ' + (s.reportesNoValidos ? 'chip-pendiente' : 'chip-baja'), texto: s.reportes + ' reportes de ronda' + (s.reportesNoValidos ? ' · ' + s.reportesNoValidos + ' no válidos' : '') })
      ]),
      N('div', { clase: 'fila muro-filtros' }, [zona, sede, casilla('OCURRENCIA', 'Ocurrencias'), casilla('EMERGENCIA', 'Emergencias'), casilla('REPORTE', 'Reportes de ronda')])
    ]);
  }

  function pintar() {
    const c = porId('muro');
    if (!c || !datos) { return; }
    CECOM.vaciar(c);
    cajasFotos = {};
    const sinNadie = avisoSinNadie();
    if (sinNadie) { c.appendChild(sinNadie); }
    c.appendChild(cabecera());
    const cuerpo = N('div', { clase: 'muro-cuerpo' });
    const columna = N('div', { clase: 'muro-mensajes' });
    let conFotos = 0;
    const mensajes = datos.mensajes.filter(function (m) { return pasaFiltro(m, m.tipo); });
    for (const m of mensajes) {
      const cargarFotos = m.tipo === 'OCURRENCIA' && m.fotosVigentes > 0 && conFotos < FOTOS_SOLAS;
      if (cargarFotos) { conFotos++; }
      columna.appendChild(tarjeta(m, cargarFotos));
    }
    if (!mensajes.length) {
      columna.appendChild(N('p', { clase: 'muro-vacio', texto: filtro.OCURRENCIA || filtro.EMERGENCIA ? 'No hay ocurrencias ni emergencias en estas horas' + (filtro.zona || filtro.sede ? ' para este filtro.' : '.') : 'Ocurrencias y emergencias ocultas por el filtro.' }));
    }
    cuerpo.appendChild(columna);
    if (filtro.REPORTE) {
      const rondas = datos.reportes.filter(function (r) { return pasaFiltro(r, 'REPORTE'); });
      const lista = N('ul', { clase: 'muro-rondas-lista' }, rondas.slice(0, RONDAS_A_LA_VISTA).map(linea));
      const lado = N('aside', { clase: 'muro-rondas', 'aria-label': 'Reportes de ronda' }, [N('h3', { texto: 'Reportes de ronda (' + rondas.length + ')' }), lista]);
      if (!rondas.length) { lado.appendChild(N('p', { clase: 'nota', texto: 'Sin reportes en estas horas.' })); }
      if (rondas.length > RONDAS_A_LA_VISTA) { lado.appendChild(N('p', { clase: 'nota', texto: 'Se muestran los ' + RONDAS_A_LA_VISTA + ' más nuevos. Filtra por zona o sede para ver los demás.' })); }
      cuerpo.appendChild(lado);
    } else {
      cuerpo.classList.add('muro-sin-rondas');
    }
    c.appendChild(cuerpo);
  }

  async function refrescar() {
    // No se repinta mientras alguien escribe una respuesta o mira una foto en grande.
    if (!visible || atendiendo !== null || porId('muro-visor')) { return; }
    if (await cargar()) { pintar(); }
  }

  async function mostrar(vista) {
    visible = vista === 'inicio' && !!ctx.yo() && ctx.yo().permisos.indexOf('PULSO_VER') >= 0;
    const caja = porId('muro');
    if (caja) { caja.hidden = !visible; }
    document.body.classList.toggle('con-muro', visible);
    if (!visible) {
      // Las fotos ya pedidas se guardan solo en la memoria de esta página (no en el navegador):
      // así volver a Inicio no las pide otra vez ni llena la bitácora. Se sueltan al salir o
      // recargar la consola, y las de lo que ya salió del muro, al leerlo (hallazgo 175).
      cajasFotos = {};
      atendiendo = null;
      cerrarVisor();
      if (caja) { CECOM.vaciar(caja); }
      return;
    }
    avisar('');
    if (await cargar()) { pintar(); }
  }

  function iniciar(contexto) {
    ctx = contexto;
    if (reloj === null) { reloj = window.setInterval(function () { refrescar().catch(function () { /* sin sesión */ }); }, 15000); }
  }

  return { iniciar: iniciar, mostrar: mostrar };
})();
