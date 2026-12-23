'use strict';
/* Pantallas de operación (fase F1.3): Sedes y relevos, Solicitudes, Bitácora y Simulador.
   Todo texto entra con textContent (CECOM.nodo): un dato malicioso nunca se ejecuta.
   Las reglas las decide el SERVIDOR; esta pantalla solo muestra botones según los permisos. */
const OPERACION = (function () {
  const N = CECOM.nodo;
  let ctx = null;            // { pedir, avisar, yo }
  let tablero = null;        // último tablero recibido
  let sedeAbierta = null;    // id de la sede cuyo detalle se muestra
  let formAbierto = null;    // { relevo, tipo } mientras se escribe en un formulario
  let turnoElegido = null;   // { fecha, turno } o null = turno actual
  let temporizador = null;
  let pedidoTablero = 0;     // cuántas veces se pidió el tablero: solo se pinta la respuesta del último pedido
  let lecturaFalla = false;  // la última lectura del tablero falló: lo que se ve es viejo (hallazgo 282)
  let avisoLectura = null;   // { texto, antes, clase }: aviso que puso la lectura y el que había en su lugar

  const ZONAS = { NORTE: 'Norte', SUR: 'Sur', ESTE: 'Este', CENTRO: 'Centro' };
  const FASES = { ANTES_DE_VENTANA: 'Antes de la ventana', FASE_1: 'Fase 1 · normal', FASE_2: 'Fase 2 · ámbar', FASE_3: 'Fase 3 · sin relevo' };
  const ESTADO_SEDE = { CUBIERTA: 'Cubierta', PARCIAL: 'Parcial', PENDIENTE: 'Pendiente', SIN_RELEVO: 'Sin relevo', SIN_PUESTOS: 'Sin puestos en este turno', SIN_ASIGNAR: 'Sin asignar' };
  const ESTADO_PUESTO = {
    PENDIENTE: 'Pendiente', VALIDADO: 'Relevo validado', VALIDADO_CON_EXCEPCION: 'Validado con excepción',
    CUBIERTO_DOBLE_TURNO: 'Cubierto: doble turno', CUBIERTO_RETEN: 'Cubierto: retén', CUBIERTO_CAMBIO_SEDE: 'Cubierto: cambio de sede'
  };
  const GPS = { EN_PUESTO: 'En puesto', EN_TRANSITO: 'En tránsito', FUERA_RANGO: 'Fuera de rango', SIN_SENAL: 'Sin señal', POR_CONFIRMAR: 'En el borde o imprecisa: por confirmar' };
  const TIPO = { DOBLE_TURNO: 'Doble turno', CAMBIO_SEDE: 'Cambio de sede' };
  const ESTADO_SOL = { PENDIENTE: 'Pendiente', AUTORIZADA: 'Autorizada', RECHAZADA: 'Rechazada', SIN_EFECTO: 'Sin efecto' };
  const ACCIONES = {
    RELEVO_VALIDADO: 'Relevo validado', RELEVO_VALIDADO_APP: 'Llegada validada por la app', AGENTE_RELEVADO: 'Agente entregó el puesto a su relevo', RETEN_LLEGADA_APP: 'Llegada del retén validada por la app', CAMBIO_SEDE_LLEGADA_APP: 'Llegada por cambio de sede validada por la app', RELEVO_EQUIPOS: 'Relevo de equipos', RELEVO_EXCEPCION: 'Relevo validado con excepción', RETEN_DESPACHADO: 'Retén enviado',
    RETEN_LLEGADA: 'Llegada del retén', RETEN_CANCELADO: 'Envío de retén cancelado', RETEN_SIN_LLEGADA: 'Retén ya no hace falta (vuelve a su zona)',
    CAMBIO_SEDE_SIN_LLEGADA: 'Cambio de sede sin llegada (vuelve a su sede)', CAMBIO_SEDE_FUERZA_MAYOR: 'Cambio de sede por fuerza mayor', GEOCERCA_CAMBIADA: 'Geocerca cambiada',
    GEOCERCA_PIN_AGREGADO: 'Pin de geocerca agregado', GEOCERCA_PIN_ELIMINADO: 'Pin de geocerca eliminado',
    SEDE_CREADA: 'Sede creada', SEDE_BAJA: 'Sede dada de baja', SEDE_REACTIVADA: 'Sede reactivada',
    AGENTE_CREADO: 'Agente registrado', AGENTE_EDITADO: 'Datos de agente cambiados', AGENTE_BAJA: 'Agente dado de baja', AGENTE_REACTIVADO: 'Agente reactivado',
    DOTACION_CAMBIADA: 'Agentes por sede cambiados', SUPERVISOR_CREADO: 'Supervisor registrado', SUPERVISOR_EDITADO: 'Datos de supervisor cambiados', SUPERVISOR_BAJA: 'Supervisor quitado de la lista',
    SUPERVISOR_DIA_CAMBIADO: 'Día de un supervisor cambiado', SUPERVISORES_REQUERIDOS_CAMBIADOS: 'Supervisores requeridos cambiados',
    AGENTES_IMPORTADOS: 'Agentes importados desde Excel', TAREO_CORREGIDO: 'Tareo corregido', TAREO_EXPORTADO: 'Excel del tareo descargado', REPORTES_ACTIVADOS: 'Reportes de ronda activados', REPORTES_DESACTIVADOS: 'Reportes de ronda desactivados', PROGRAMACION_EXPORTADA: 'Excel de la programación descargado', EXPORTACION_COMPLETA: 'Copia de todo el sistema descargada (función retirada, D242)',
    PROGRAMACION_CAMBIADA: 'Programación de un día cambiada', PROGRAMACION_SEMANA_ARMADA: 'Semana programada automáticamente',
    FERIADO_AGREGADO: 'Feriado agregado', FERIADO_EDITADO: 'Feriado renombrado', FERIADO_QUITADO: 'Feriado quitado',
    DOBLE_TURNO_SOLICITADO: 'Doble turno solicitado', DOBLE_TURNO_AUTORIZADO: 'Doble turno autorizado', DOBLE_TURNO_RECHAZADO: 'Doble turno rechazado',
    DOBLE_TURNO_LLEGADA_APP: 'Doble turno: el agente marcó su llegada', DOBLE_TURNO_SIN_MARCAR: 'Doble turno sin marcar: queda sin efecto', DOBLE_TURNO_TERMINADO: 'Doble turno terminado: el puesto vuelve a pendiente',
    CAMBIO_SEDE_SOLICITADO: 'Cambio de sede solicitado', CAMBIO_SEDE_AUTORIZADO: 'Cambio de sede autorizado', CAMBIO_SEDE_RECHAZADO: 'Cambio de sede rechazado',
    CAMBIO_SEDE_SALIDA: 'Agente salió por cambio de sede', CAMBIO_SEDE_LLEGADA: 'Llegada por cambio de sede', SOLICITUD_RETIRADA: 'Solicitud retirada',
    SOLICITUD_SIN_EFECTO: 'Solicitud sin efecto',
    COBERTURA_SOLICITADA: 'Cobertura de puesto solicitada', COBERTURA_AUTORIZADA: 'Cobertura de puesto autorizada', COBERTURA_RECHAZADA: 'Cobertura de puesto rechazada',
    COBERTURA_RETIRADA: 'Cobertura de puesto retirada', COBERTURA_SIN_EFECTO: 'Cobertura de puesto sin efecto', COBERTURA_TERMINADA: 'Cobertura en doble turno terminada: el puesto vuelve a sin asignar', NOTA_MANUAL: 'Nota', REGISTRO_ANULADO: 'Anulación', SIMULADOR_TURNO: 'Turno de prueba (simulador)',
    USUARIO_CREADO: 'Usuario creado', USUARIO_BLOQUEADO: 'Usuario bloqueado', USUARIO_DESBLOQUEADO: 'Usuario desbloqueado', USUARIO_BAJA: 'Usuario dado de baja',
    CLAVE_RESTABLECIDA: 'Clave temporal creada', USUARIO_ROL_CAMBIADO: 'Rol cambiado', ADMIN_INICIAL_CREADO: 'Primer administrador creado'
  };

  function porId(id) { return document.getElementById(id); }
  function puede(p) { const yo = ctx.yo(); return !!yo && yo.permisos.indexOf(p) >= 0; }
  function mensaje(r, porDefecto) { return (r.datos && r.datos.mensaje) || porDefecto; }
  function metros(m) { return (m === null || m === undefined) ? '—' : m.toFixed(1) + ' m'; }
  function chip(texto, clase) { return N('span', { clase: 'chip ' + clase, texto: texto }); }
  function boton(texto, alClic, clase) { return N('button', { type: 'button', clase: clase || 'boton-2', texto: texto, alClic: alClic }); }

  function hoyLima() {
    // Fecha de hoy en Lima (formato AAAA-MM-DD) para los campos de fecha.
    const p = new Intl.DateTimeFormat('en-CA', { timeZone: 'America/Lima', year: 'numeric', month: '2-digit', day: '2-digit' }).formatToParts(new Date());
    const v = {}; for (const x of p) { v[x.type] = x.value; }
    return v.year + '-' + v.month + '-' + v.day;
  }

  // ==================================================================== SEDES Y RELEVOS
  async function cargarRelevos() {
    let ruta = '/api/v1/tablero';
    if (turnoElegido) { ruta += '?fecha=' + encodeURIComponent(turnoElegido.fecha) + '&turno=' + encodeURIComponent(turnoElegido.turno); }
    const pedido = ++pedidoTablero;
    let r;
    try {
      r = await ctx.pedir('GET', ruta);
    } catch (e) {
      if (pedido === pedidoTablero) { lecturaFalla = true; pintarHora(); }
      throw e; // después de una acción, quien llama avisa que se cortó la red (hallazgo 174)
    }
    // Hallazgo 202: si mientras tanto se pidió otra vez, esta respuesta ya es vieja y no se pinta.
    if (pedido !== pedidoTablero) { return; }
    lecturaFalla = !r.bien;
    if (!r.bien) { pintarHora(); avisarLectura(mensaje(r, 'No se pudo leer el tablero.')); return; }
    quitarAvisoLectura();
    tablero = r.datos;
    pintarResumen();
    pintarSedes();
    if (sedeAbierta !== null) { pintarDetalle(); }
  }

  /* La lectura que nadie espera (al abrir, cada 20 s, al cambiar de turno). Si falla no hace falta
     otro aviso: ya lo dicen la franja de arriba y la hora marcada, y se reintenta sola. */
  function leerRelevos() { cargarRelevos().catch(function () { /* hallazgo 282: ya quedó marcado */ }); }

  /* Hallazgo 282: «No se pudo leer el tablero.» se quita solo cuando la lectura vuelve, y en su lugar
     queda lo que había antes (el resultado de una acción del operador no se pierde). */
  function avisarLectura(texto) {
    const e = porId('rel-aviso');
    const propio = avisoLectura && e.textContent === avisoLectura.texto;
    avisoLectura = { texto: texto, antes: propio ? avisoLectura.antes : e.textContent, clase: propio ? avisoLectura.clase : e.className };
    ctx.avisar('rel-aviso', texto, 'aviso-error');
  }
  function quitarAvisoLectura() {
    if (avisoLectura && porId('rel-aviso').textContent === avisoLectura.texto) { ctx.avisar('rel-aviso', avisoLectura.antes, avisoLectura.clase); }
    avisoLectura = null;
  }

  function pintarHora() {
    if (!tablero) { return; } // todavía no se leyó nada: no hay hora que marcar
    const e = porId('rel-hora');
    e.textContent = 'Actualizado ' + tablero.horaServidor + ' (hora del servidor)' + (lecturaFalla ? ' · DESACTUALIZADO: no se pudo volver a leer' : '');
    e.className = lecturaFalla ? 'nota desactualizado' : 'nota';
  }

  function pintarResumen() {
    const t = tablero;
    const fecha = t.fechaOperativa.split('-').reverse().join('/');
    porId('rel-turno').textContent = 'Turno ' + (t.turno === 'DIURNO' ? 'diurno' : 'nocturno') + ' del ' + fecha + (turnoElegido ? ' (otro turno)' : '');
    const f = porId('rel-fase');
    f.textContent = FASES[t.fase] || t.fase;
    f.className = 'chip ' + (t.fase === 'FASE_3' ? 'chip-bloqueado' : t.fase === 'FASE_2' ? 'chip-pendiente' : 'chip-activo');
    pintarHora();
    const c = porId('rel-resumen');
    CECOM.vaciar(c);
    const s = t.resumen;
    c.appendChild(N('span', { clase: 'cuenta est-cubierta', texto: 'Cubiertas: ' + s.cubiertas }));
    c.appendChild(N('span', { clase: 'cuenta est-parcial', texto: 'Parciales: ' + s.parciales }));
    c.appendChild(N('span', { clase: 'cuenta est-pendiente', texto: 'Pendientes: ' + s.pendientes }));
    c.appendChild(N('span', { clase: 'cuenta est-sin_relevo', texto: 'Sin relevo: ' + s.sinRelevo }));
    if (s.sinAsignar) { c.appendChild(N('span', { clase: 'cuenta est-sin_asignar', texto: 'Sin asignar: ' + s.sinAsignar })); }
    c.appendChild(N('span', { clase: 'cuenta', texto: 'Puestos listos: ' + s.listos + ' de ' + s.puestos }));
    pintarServicios();
  }

  /* Servicios del turno (D57): agentes que hay contra los que piden las sedes, y supervisores en servicio. */
  function pintarServicios() {
    const c = porId('rel-servicios');
    CECOM.vaciar(c);
    const v = tablero.servicios;
    if (!v) { c.hidden = true; return; }
    c.hidden = false;
    const plural = function (n, uno, varios) { return n === 1 ? '1 ' + uno : n + ' ' + varios; };
    c.appendChild(N('strong', { clase: 'servicios-titulo', texto: 'Servicios del turno' }));
    let balance = 'Completo';
    let clase = 'chip-activo';
    if (v.sinAsignar > 0) { balance = (v.sinAsignar === 1 ? 'Falta asignar 1' : 'Faltan asignar ' + v.sinAsignar); clase = 'chip-bloqueado'; }
    else if (v.sobran > 0) { balance = (v.sobran === 1 ? 'Sobra 1' : 'Sobran ' + v.sobran); clase = 'chip-parcial'; }
    c.appendChild(N('div', { clase: 'servicios-fila' }, [
      N('strong', { texto: 'Agentes: ' + v.programados + ' de ' + v.requeridos + ' ' }),
      N('span', { clase: 'chip ' + clase, texto: balance }),
      N('span', { clase: 'nota', texto: ' ' + plural(v.enPuesto, 'en su puesto', 'en su puesto') + ' · ' + v.porConfirmar + ' por confirmar · ' + v.sinAsignar + ' sin asignar' })
    ]));
    const total = Math.max(v.requeridos, v.programados, 1);
    const barra = N('div', { clase: 'servicios-barra', role: 'img', 'aria-label': v.enPuesto + ' en su puesto, ' + v.porConfirmar + ' por confirmar, ' + v.sinAsignar + ' sin asignar' });
    for (const p of [['tramo-listo', v.enPuesto], ['tramo-pendiente', v.porConfirmar], ['tramo-falta', v.sinAsignar]]) {
      if (p[1] > 0) { const t = N('span', { clase: p[0] }); t.style.width = (100 * p[1] / total) + '%'; barra.appendChild(t); }
    }
    c.appendChild(barra);
    const sup = v.supervisores.length;
    let balanceSup = 'Completo';
    let claseSup = 'chip-activo';
    if (sup < v.supervisoresRequeridos) { const n = v.supervisoresRequeridos - sup; balanceSup = n === 1 ? 'Falta 1' : 'Faltan ' + n; claseSup = 'chip-bloqueado'; }
    else if (sup > v.supervisoresRequeridos) { const n = sup - v.supervisoresRequeridos; balanceSup = n === 1 ? 'Sobra 1' : 'Sobran ' + n; claseSup = 'chip-parcial'; }
    c.appendChild(N('div', { clase: 'servicios-fila' }, [
      N('strong', { texto: 'Supervisores: ' + sup + ' de ' + v.supervisoresRequeridos + ' ' }),
      N('span', { clase: 'chip ' + claseSup, texto: balanceSup }),
      N('span', { clase: 'nota', texto: sup ? ' En servicio: ' + v.supervisores.join(' · ') : ' Ninguno programado en este turno.' })
    ]));
  }

  /* El supervisor ve todas las sedes (D134), pero solo actúa en las de sus zonas: la principal y
     las adicionales que le dio el administrador (D217, hallazgo 172). */
  function fueraDeMiZona() {
    const yo = ctx.yo();
    const s = tablero && tablero.sedes.find(function (x) { return x.id === sedeAbierta; });
    if (!yo || !yo.zona || !s) { return false; }
    const mias = (yo.zonas && yo.zonas.length ? yo.zonas : [yo.zona]).map(function (z) { return String(z).toUpperCase(); });
    return mias.indexOf(String(s.zona).toUpperCase()) < 0;
  }

  function sedesVisibles() {
    const z = porId('rel-zona').value;
    return tablero.sedes.filter(function (s) { return !z || s.zona === z; });
  }

  function pintarSedes() {
    const c = porId('rel-sedes');
    CECOM.vaciar(c);
    for (const s of sedesVisibles()) {
      const b = N('button', { type: 'button', clase: 'sede est-' + s.estado.toLowerCase() + (sedeAbierta === s.id ? ' abierta' : ''),
        'aria-pressed': sedeAbierta === s.id ? 'true' : 'false',
        alClic: function () { sedeAbierta = s.id; formAbierto = null; COBERTURA.cerrar(); ctx.avisar('rel-aviso', ''); pintarSedes(); pintarDetalle(); porId('rel-detalle').scrollIntoView({ behavior: 'smooth', block: 'start' }); } }, [
        N('span', { clase: 'sede-nombre', texto: s.codigo + ' · ' + s.nombre }),
        N('span', { clase: 'sede-zona', texto: 'Zona ' + (ZONAS[s.zona] || s.zona) }),
        N('span', { clase: 'sede-estado', texto: ESTADO_SEDE[s.estado] || s.estado }),
        N('span', { clase: 'sede-cuenta', texto: (s.total ? s.listos + ' de ' + s.total + ' listos' : '') + (s.sinAsignar ? (s.total ? ' · ' : '') + (s.sinAsignar === 1 ? '1 puesto sin asignar' : s.sinAsignar + ' puestos sin asignar') : '') })
      ]);
      c.appendChild(b);
    }
  }

  function textoEstadoPuesto(p) {
    if (p.enApoyoA) { return 'Salió por cambio de sede a ' + p.enApoyoA; }
    if (p.estado === 'PENDIENTE' && p.reten) { return 'Retén en camino'; }
    if (p.estado === 'PENDIENTE' && p.solicitud) {
      if (p.solicitud.estado === 'PENDIENTE') { return p.solicitud.tipo === 'DOBLE_TURNO' ? 'Doble turno por autorizar' : 'Cambio de sede por autorizar'; }
      if (p.solicitud.tipo === 'CAMBIO_SEDE' && p.solicitud.estado === 'AUTORIZADA') { return 'Cambio de sede en camino'; }
      if (p.solicitud.tipo === 'DOBLE_TURNO' && p.solicitud.estado === 'AUTORIZADA') { return 'Doble turno autorizado: falta que marque'; }
    }
    if (p.estado === 'PENDIENTE' && p.faltaQueMarque) { return 'Doble turno autorizado: falta que marque'; }
    return ESTADO_PUESTO[p.estado] || p.estado;
  }

  function clasePuesto(p) {
    if (p.enApoyoA) { return 'chip-pendiente'; }
    if (p.estado === 'VALIDADO') { return 'chip-activo'; }
    if (p.estado === 'PENDIENTE') { return tablero.fase === 'FASE_3' ? 'chip-bloqueado' : 'chip-pendiente'; }
    return 'chip-parcial';
  }

  function pintarDetalle() {
    const d = porId('rel-detalle');
    const s = tablero.sedes.find(function (x) { return x.id === sedeAbierta; });
    CECOM.vaciar(d);
    if (!s) { d.hidden = true; return; }
    d.hidden = false;
    d.appendChild(N('div', { clase: 'detalle-cabeza' }, [
      N('h3', { texto: s.codigo + ' · ' + s.nombre }),
      N('span', { clase: 'nota', texto: 'Zona ' + (ZONAS[s.zona] || s.zona) + ' · geocerca de ' + s.radioM + ' m · ' + (ESTADO_SEDE[s.estado] || s.estado) }),
      boton('Cerrar', function () { sedeAbierta = null; formAbierto = null; COBERTURA.cerrar(); d.hidden = true; pintarSedes(); })
    ]));
    if (s.sinAsignar) {
      d.appendChild(N('p', { clase: 'aviso-error', texto: 'Esta sede pide ' + (s.pide === 1 ? '1 agente' : s.pide + ' agentes') + ' en este turno y tiene ' + s.total + ' programados: ' + (s.sinAsignar === 1 ? 'falta asignar 1 puesto' : 'faltan asignar ' + s.sinAsignar + ' puestos') + '. Para cubrirlo, el operador pide la cobertura y la autoriza el supervisor de la zona o el administrador (el administrador también puede asignarlo en Programación → Descanseros).' }));
    }
    for (const x of s.dobles || []) {
      if (!x.relevoId) { d.appendChild(linea(x.agente + ' cubrió un puesto en doble turno de ' + x.desde + ' a ' + x.hasta + ' (' + x.horas + ' h).' + (s.sinAsignar ? ' Ese puesto volvió a quedar sin asignar.' : ''))); }
    }
    COBERTURA.enSede(d, s, tablero, !turnoElegido, pintarDetalle, cargarRelevos);
    if (!s.puestos.length) { d.appendChild(N('p', { clase: 'nota', texto: 'Esta sede no tiene agentes programados en este turno.' })); }
    for (const p of s.puestos) { d.appendChild(tarjetaPuesto(s, p)); }
  }

  function linea(texto, clase) { return N('p', { clase: clase || 'nota', texto: texto }); }

  /* D273: los dobles turnos de este puesto que ya terminaron (el servidor puede no enviarlos). */
  function doblesDelPuesto(s, p) { return (s.dobles || []).filter(function (x) { return x.relevoId === p.relevoId; }); }

  function tarjetaPuesto(s, p) {
    const caja = N('div', { clase: 'puesto' });
    caja.appendChild(N('div', { clase: 'puesto-cabeza' }, [
      N('strong', { texto: p.agente }),
      p.conArma ? N('span', { clase: 'nota', texto: ' · con arma (dato informativo)' }) : null,
      chip(textoEstadoPuesto(p), clasePuesto(p))
    ]));
    if (p.gps) {
      const g = p.gps;
      const falsa = g.simulada && g.estado !== 'SIN_SENAL';   // D247
      // Hallazgos 223 y 224: el estado sale de la última lectura CONFIABLE (lo decide el servidor).
      // Una lectura simulada no tiene estado: solo se dice a cuántos metros dice estar.
      let t = 'Celular: ' + (falsa ? 'UBICACIÓN SIMULADA (GPS falso), no se sabe dónde está. Dice estar' : (GPS[g.estado] || g.estado));
      if (g.estado !== 'SIN_SENAL') { t += (falsa ? ' a ' : ' · a ') + metros(g.distanciaM) + ' del punto · precisión ±' + metros(g.precisionM) + ' · hace ' + g.minutos + ' min'; }
      else if (g.minutos !== null && g.minutos !== undefined) { t += ' · última lectura hace ' + g.minutos + ' min'; }
      if (g.estado !== 'SIN_SENAL' && !g.confiable && !falsa) {
        t += ' · lectura NO confiable';
        if (g.precisaHaceMin !== null && g.precisaHaceMin !== undefined) { t += ' · sin lectura precisa desde hace ' + g.precisaHaceMin + ' min'; }
      }
      if (g.estado !== 'SIN_SENAL' && g.aproximada) { t += ' · ubicación aproximada (Wi-Fi o antenas, sin GPS)'; }
      if (g.reciente) { t += ' · su lectura más nueva (hace ' + g.reciente.minutos + ' min) es imprecisa (±' + metros(g.reciente.precisionM) + (g.reciente.aproximada ? ', Wi-Fi o antenas' : '') + ') y no cambia su estado'; }
      caja.appendChild(linea(t, falsa ? 'nota resaltada' : undefined));
    }
    if (p.celular) { caja.appendChild(linea('Estado del celular: ' + p.celular, p.celularAviso ? 'nota resaltada' : 'nota')); }
    if (p.equipos) {
      const e = p.equipos;
      let t = 'Equipos (' + (e.agente || '—') + ', ' + e.hora + '): ' + (e.faltantes ? 'FALTA ' + e.faltantes : 'recibió todo') + (e.arma ? ' · recibió arma' : '');
      if (e.comentario) { t += ' · Comentario: «' + e.comentario + '»'; }
      caja.appendChild(linea(t, e.faltantes ? 'nota resaltada' : 'nota'));
    }
    if (p.validadoHora) {
      let t = 'Resuelto a las ' + p.validadoHora + ' por ' + (p.validadoPor || '—');
      if (p.distanciaM !== null && p.distanciaM !== undefined) { t += ' · a ' + metros(p.distanciaM); }
      caja.appendChild(linea(t));
    }
    if (p.excepcion) { caja.appendChild(linea('Motivo de la excepción: ' + p.excepcion)); }
    if (p.coberturaAgente) { caja.appendChild(linea('Cubre: ' + p.coberturaAgente + (p.coberturaTipo === 'DOBLE_TURNO' ? ' (doble turno)' : ' (retén)'))); }
    if (p.reten && p.estado === 'PENDIENTE') {
      caja.appendChild(linea('Retén en camino: ' + p.reten.agente + ', enviado por ' + (p.reten.por || '—') + ' hace ' + p.reten.minutos +
        ' min. Cubre el puesto cuando se confirme su llegada (el servidor mide la ubicación de su celular).', 'nota resaltada'));
    }
    const terminados = doblesDelPuesto(s, p);
    terminados.forEach(function (x, i) {
      const reabierto = p.estado === 'PENDIENTE' && i === terminados.length - 1;
      caja.appendChild(linea(x.agente + ' dobló de ' + x.desde + ' a ' + x.hasta + (x.anulado ? ': la autorización se anuló.' : ' (' + x.horas + ' h).') + (reabierto ? ' El puesto volvió a quedar pendiente.' : '')));
    });
    if (p.faltaQueMarque && p.estado === 'PENDIENTE') { caja.appendChild(linea('Ya estaba en esta sede: el puesto queda cubierto cuando toque «Reportar mi llegada» en su celular, dentro de la sede. Si no se queda, cubre el puesto con otro.', 'nota resaltada')); }
    const sol = p.solicitud;
    if (sol) {
      let t;
      if (sol.tipo === 'DOBLE_TURNO') { t = 'Doble turno: ' + sol.agente + ', ' + sol.horas + ' h extras, pedido por ' + sol.por + ' hace ' + sol.minutos + ' min.'; }
      else { t = 'Cambio de sede: ' + sol.agente + ' desde ' + sol.origen + ', pedido por ' + sol.por + '.'; }
      if (sol.estado === 'PENDIENTE') { t += sol.puedoDecidir ? ' Te toca decidir.' : (sol.tipo === 'DOBLE_TURNO' ? ' Espera la autorización del supervisor de la zona.' : ' Espera la autorización del administrador o del supervisor de la zona.'); }
      else if (sol.tipo === 'CAMBIO_SEDE' && !sol.llegada) { t += ' Autorizado: falta confirmar su llegada (el servidor mide su ubicación).'; }
      else if (sol.tipo === 'DOBLE_TURNO' && p.estado === 'PENDIENTE') {
        // D273: autorizarlo no cubre el puesto; lo cubre el agente cuando toca el botón en la sede.
        t += ' Autorizado' + (sol.hasta ? ' hasta las ' + sol.hasta : '') + '. El puesto sigue pendiente hasta que toque «Reportar mi llegada» en su celular, dentro de la sede.' + (sol.botonDesde ? ' El botón le sale a las ' + sol.botonDesde + ', cuando empieza el turno.' : '') + (sol.botonHasta ? ' El botón le sale hasta las ' + sol.botonHasta + ', porque su propio turno empieza a las ' + sol.suTurno + '.' : '') + ' Si no se queda, cubre el puesto con otro.';
      } else if (sol.tipo === 'DOBLE_TURNO' && p.estado === 'CUBIERTO_DOBLE_TURNO' && sol.hasta) { t += ' Cubre hasta las ' + sol.hasta + '.'; }
      caja.appendChild(linea(t, 'nota resaltada'));
      if (sol.otroAutorizado && p.estado === 'PENDIENTE') { caja.appendChild(linea(sol.otroAutorizado + ' ya está autorizado para quedarse en doble turno y todavía puede marcar. Si autorizas a otro, lo suyo queda sin efecto.', 'nota resaltada')); }
    }
    if (p.estado === 'PENDIENTE' && !p.enApoyoA) { caja.appendChild(acciones(s, p)); }
    if (puedeFuerzaMayor(s, p)) { caja.appendChild(accionFuerzaMayor(p)); }
    return caja;
  }

  function acciones(s, p) {
    const sol = p.solicitud;
    const pendiente = sol && sol.estado === 'PENDIENTE';
    const enCamino = sol && sol.tipo === 'CAMBIO_SEDE' && sol.estado === 'AUTORIZADA' && !sol.llegada;
    const retenEnCamino = !!p.reten;
    const zona = N('div', { clase: 'puesto-acciones' });
    const fila = N('div', { clase: 'acciones' });
    zona.appendChild(fila);
    const abierto = formAbierto && formAbierto.relevo === p.relevoId ? formAbierto.tipo : null;
    if ((enCamino || retenEnCamino) && puede('RELEVO_VALIDAR')) { fila.appendChild(boton('Confirmar llegada', function () { accion('/api/v1/relevos/' + p.relevoId + '/llegada'); }, 'boton')); }
    if (!enCamino && puede('RELEVO_VALIDAR')) { fila.appendChild(boton('Validar relevo', function () { accion('/api/v1/relevos/' + p.relevoId + '/validar'); }, retenEnCamino ? 'boton-2' : 'boton')); }
    if (!enCamino && puede('RELEVO_EXCEPCION')) { fila.appendChild(boton('Excepción con motivo…', function () { abrir(p, 'exc'); })); }
    if (!pendiente && !enCamino && !retenEnCamino && puede('CONTINGENCIA_REGISTRAR')) { fila.appendChild(boton('Pedir doble turno…', function () { abrir(p, 'doble'); })); }
    if (!enCamino && !retenEnCamino && puede('RETEN_DESPACHAR')) { fila.appendChild(boton('Enviar retén…', function () { abrir(p, 'reten'); })); }
    if (retenEnCamino && puede('RETEN_DESPACHAR')) { fila.appendChild(boton('Cancelar envío del retén…', function () { abrir(p, 'cancelar'); }, 'boton-2 boton-peligro')); }
    if (!pendiente && !enCamino && !retenEnCamino && puede('CAMBIO_SEDE_SOLICITAR') && !fueraDeMiZona()) { fila.appendChild(boton('Pedir cambio de sede…', function () { abrir(p, 'cambio'); })); }
    if (pendiente && sol.puedoDecidir) {
      fila.appendChild(boton('Autorizar', function () { decidir(sol.id, 'autorizar', null, 'rel-aviso', cargarRelevos); }, 'boton'));
      fila.appendChild(boton('Rechazar', function () { decidir(sol.id, 'rechazar', null, 'rel-aviso', cargarRelevos); }, 'boton-2 boton-peligro'));
    }
    if (sol && sol.tipo === 'DOBLE_TURNO' && sol.puedoRetirar) { fila.appendChild(boton('Retirar doble turno', function () { decidir(sol.id, 'retirar', null, 'rel-aviso', cargarRelevos); }, 'boton-2 boton-peligro')); }
    if (abierto) { zona.appendChild(formulario(p, abierto)); }
    return zona;
  }

  // Cambio de sede por fuerza mayor con el turno empezado (D226): solo el administrador, con el
  // agente pendiente o ya llegado y sin nada en curso en el puesto. Debe volver a marcar su llegada.
  // Tampoco si el puesto ya tuvo un doble turno (D273): el servidor lo rechaza.
  function puedeFuerzaMayor(s, p) {
    const yo = ctx.yo();
    return !!yo && yo.rol === 'ADMIN' && puede('SEDES_GESTIONAR') && !p.enApoyoA && !p.solicitud && !p.reten &&
      !p.coberturaAgente && !doblesDelPuesto(s, p).length && (p.estado === 'PENDIENTE' || p.estado === 'VALIDADO');
  }

  function accionFuerzaMayor(p) {
    const zona = N('div', { clase: 'puesto-acciones' });
    const abierto = formAbierto && formAbierto.relevo === p.relevoId && formAbierto.tipo === 'fm';
    if (!abierto) {
      zona.appendChild(N('div', { clase: 'acciones' }, [boton('Cambio de sede por fuerza mayor…', function () { abrir(p, 'fm'); })]));
      return zona;
    }
    const f = N('form', { clase: 'formulario', novalidate: true });
    const sede = N('select', { 'aria-label': 'Sede nueva' });
    sede.appendChild(N('option', { value: '', texto: 'Elige la sede nueva…' }));
    for (const x of (tablero && tablero.sedes) || []) {
      if (x.id !== sedeAbierta) { sede.appendChild(N('option', { value: String(x.id), texto: x.codigo + ' · ' + x.nombre })); }
    }
    const t = N('textarea', { maxlength: '500', rows: '2', 'aria-label': 'Motivo de fuerza mayor' });
    f.appendChild(linea(p.estado === 'VALIDADO'
      ? p.agente + ' ya marcó su llegada aquí: en la sede nueva tendrá que marcarla otra vez. Este puesto quedará sin asignar.'
      : p.agente + ' tendrá que marcar su llegada en la sede nueva. Este puesto quedará sin asignar.', 'nota resaltada'));
    f.appendChild(N('label', { clase: 'campo' }, ['Sede nueva', sede]));
    f.appendChild(N('label', { clase: 'campo campo-ancho' }, ['Motivo de fuerza mayor (mínimo 10 letras)', t]));
    f.appendChild(N('div', { clase: 'acciones' }, [N('button', { type: 'submit', clase: 'boton', texto: 'Cambiar de sede' }), boton('Cancelar', cerrarForm)]));
    f.addEventListener('submit', function (e) {
      e.preventDefault();
      accion('/api/v1/relevos/' + p.relevoId + '/fuerza-mayor', { sedeId: sede.value ? Number(sede.value) : null, motivo: t.value });
    });
    setTimeout(function () { sede.focus(); }, 0);
    zona.appendChild(f);
    return zona;
  }

  function abrir(p, tipo) { formAbierto = { relevo: p.relevoId, tipo: tipo, opciones: null }; pintarDetalle(); }

  function cerrarForm() { formAbierto = null; pintarDetalle(); }

  function formulario(p, tipo) {
    const f = N('form', { clase: 'formulario', novalidate: true });
    const cancelar = boton('Cancelar', cerrarForm);
    if (tipo === 'cancelar') {
      const t = N('textarea', { maxlength: '500', rows: '2', 'aria-label': 'Motivo de la cancelación' });
      f.appendChild(N('label', { clase: 'campo campo-ancho' }, ['Motivo (mínimo 10 letras): por qué ya no va el retén', t]));
      f.appendChild(N('div', { clase: 'acciones' }, [N('button', { type: 'submit', clase: 'boton', texto: 'Cancelar el envío' }), cancelar]));
      f.addEventListener('submit', function (e) { e.preventDefault(); accion('/api/v1/relevos/' + p.relevoId + '/reten/cancelar', { motivo: t.value }); });
      setTimeout(function () { t.focus(); }, 0);
      return f;
    }
    if (tipo === 'exc') {
      const t = N('textarea', { maxlength: '500', rows: '2', 'aria-label': 'Motivo de la excepción' });
      f.appendChild(N('label', { clase: 'campo campo-ancho' }, ['Motivo (mínimo 10 letras): por qué se valida aunque esté fuera de la geocerca', t]));
      f.appendChild(N('div', { clase: 'acciones' }, [N('button', { type: 'submit', clase: 'boton', texto: 'Validar con excepción' }), cancelar]));
      f.addEventListener('submit', function (e) { e.preventDefault(); accion('/api/v1/relevos/' + p.relevoId + '/excepcion', { motivo: t.value }); });
      setTimeout(function () { t.focus(); }, 0);
      return f;
    }
    if (!formAbierto.opciones) {
      f.appendChild(linea('Buscando agentes disponibles…'));
      cargarOpciones(p.relevoId);
      return f;
    }
    const o = formAbierto.opciones;
    const lista = tipo === 'doble' ? o.salientes : tipo === 'reten' ? o.retenes : o.cambios;
    if (!lista.length) {
      const vacio = { doble: 'No hay a quién pedirle doble turno: nadie de esta sede del turno anterior está libre. Prueba con un retén o un cambio de sede.',
        reten: 'No hay retén disponible en esta zona y turno. Pide un doble turno.',
        cambio: 'No hay agentes que puedan salir en apoyo: deben estar validados en otra sede de la zona que se quede con al menos otro agente.' };
      f.appendChild(linea(vacio[tipo], 'nota resaltada'));
      f.appendChild(cancelar);
      return f;
    }
    const sel = N('select', { 'aria-label': 'Agente' });
    for (const x of lista) { sel.appendChild(N('option', { value: String(x.id), texto: x.agente + ' · ' + x.detalle })); }
    if (tipo === 'doble') {
      const tope = o.horasMax || 12; // las que quedan del turno, si el puesto ya tuvo otro doble turno
      const horas = N('input', { type: 'number', min: '1', max: String(tope), step: '1', value: String(tope), 'aria-label': 'Horas extras' });
      f.appendChild(N('label', { clase: 'campo' }, ['Agente que se queda', sel]));
      f.appendChild(N('label', { clase: 'campo campo-corto' }, ['Horas extras (1 a ' + tope + ')', horas]));
      f.appendChild(linea('Autorizado el doble turno, el puesto sigue pendiente hasta que el agente toque «Reportar mi llegada» en su celular, dentro de la sede.' + (o.desdeAhora ? ' Las horas se cuentan desde ahora.' : '')));
      f.appendChild(N('div', { clase: 'acciones' }, [N('button', { type: 'submit', clase: 'boton', texto: 'Pedir autorización' }), cancelar]));
      f.addEventListener('submit', function (e) {
        e.preventDefault();
        const id = lista.find(function (x) { return String(x.id) === sel.value; });
        accion('/api/v1/relevos/' + p.relevoId + '/doble-turno', { agenteId: id ? id.agenteId : null, horas: Number(horas.value) });
      });
    } else if (tipo === 'reten') {
      f.appendChild(N('label', { clase: 'campo' }, ['Retén de la zona', sel]));
      f.appendChild(linea('El puesto queda cubierto cuando el retén llegue: su celular debe reportar desde dentro de la geocerca y aquí se pulsa «Confirmar llegada».'));
      f.appendChild(N('div', { clase: 'acciones' }, [N('button', { type: 'submit', clase: 'boton', texto: 'Enviar retén' }), cancelar]));
      f.addEventListener('submit', function (e) { e.preventDefault(); accion('/api/v1/relevos/' + p.relevoId + '/reten', { asignacionId: Number(sel.value) }); });
    } else {
      const t = N('textarea', { maxlength: '500', rows: '2', 'aria-label': 'Motivo del cambio de sede' });
      f.appendChild(N('label', { clase: 'campo' }, ['Agente que cambia de sede', sel]));
      f.appendChild(N('label', { clase: 'campo campo-ancho' }, ['Motivo (mínimo 10 letras)', t]));
      f.appendChild(N('div', { clase: 'acciones' }, [N('button', { type: 'submit', clase: 'boton', texto: 'Pedir autorización' }), cancelar]));
      f.addEventListener('submit', function (e) { e.preventDefault(); accion('/api/v1/relevos/' + p.relevoId + '/cambio-sede', { relevoOrigenId: Number(sel.value), motivo: t.value }); });
    }
    return f;
  }

  async function cargarOpciones(relevo) {
    const r = await ctx.pedir('GET', '/api/v1/relevos/' + relevo + '/opciones');
    if (!formAbierto || formAbierto.relevo !== relevo) { return; }
    if (!r.bien) { ctx.avisar('rel-aviso', mensaje(r, 'No se pudo buscar agentes disponibles.'), 'aviso-error'); formAbierto = null; pintarDetalle(); return; }
    formAbierto.opciones = r.datos;
    pintarDetalle();
  }

  /* Hallazgo 174: mientras una acción va al servidor, otro clic no la repite; si se corta la red,
     se avisa (antes no pasaba nada en la pantalla). Hallazgo 202: el candado es de esa acción, no
     de toda la pantalla: mientras un puesto se guarda, el clic en otro puesto ya no se pierde. */
  const SIN_RED = 'Sin conexión con el servidor: no se sabe si se guardó. Revisa la pantalla antes de repetirlo.';
  const enviando = {};

  async function accion(ruta, cuerpo) {
    if (enviando[ruta]) { return; }
    enviando[ruta] = true;
    const formulario = formAbierto;
    try {
      await CECOM.unaVez(null, async function () {
        const r = await ctx.pedir('POST', ruta, cuerpo);
        ctx.avisar('rel-aviso', mensaje(r, r.bien ? 'Hecho.' : 'No se pudo completar la acción.'), r.bien ? 'aviso-bien' : 'aviso-error');
        // Se cierra el formulario desde el que se envió, no otro que se haya abierto mientras tanto.
        if (r.bien && formAbierto === formulario) { formAbierto = null; }
        await cargarRelevos();
        porId('rel-aviso').scrollIntoView({ behavior: 'smooth', block: 'nearest' });
      }, function () { ctx.avisar('rel-aviso', SIN_RED, 'aviso-error'); });
    } finally {
      delete enviando[ruta];
    }
  }

  async function decidir(id, verbo, motivo, aviso, recargar) {
    const candado = 'solicitud-' + id;
    if (enviando[candado]) { return; }
    enviando[candado] = true;
    try {
      await CECOM.unaVez(null, async function () {
        const r = await ctx.pedir('POST', '/api/v1/solicitudes/' + id + '/' + verbo, motivo ? { motivo: motivo } : {});
        ctx.avisar(aviso, mensaje(r, r.bien ? 'Hecho.' : 'No se pudo completar.'), r.bien ? 'aviso-bien' : 'aviso-error');
        if (r.bien) { CECOM.olvidarEscrito('solicitud-' + id); CECOM.olvidarEscrito('solicitud-urgente-' + id); }
        await recargar();
      }, function () { ctx.avisar(aviso, SIN_RED, 'aviso-error'); });
    } finally {
      delete enviando[candado];
    }
  }

  // ==================================================================== SOLICITUDES
  /* D273: si el agente ya marcó su doble turno y si ya terminó. Lo dice el servidor («cubrio»). */
  function marcaDelDoble(s) {
    if (s.cubrio === undefined) { return ''; }
    if (!s.cubrio) {
      if (s.estado === 'AUTORIZADA') { return ' · falta que marque'; }
      return autorizadaSinMarcar(s) ? ' · no marcó' : '';
    }
    return (s.llegadaHora ? ' · marcó ' + s.llegadaHora + ' a ' + metros(s.llegadaDistanciaM) : '') + (s.terminoHora ? ' · terminó ' + s.terminoHora : '');
  }
  function autorizadaSinMarcar(s) { return s.tipo === 'DOBLE_TURNO' && s.estado === 'SIN_EFECTO' && !!s.fueAutorizada && !s.cubrio; }

  function detalleSolicitud(s) {
    if (s.tipo === 'DOBLE_TURNO') { return s.horas + ' h extras' + marcaDelDoble(s); }
    let t = 'Desde ' + s.sedeOrigen + '. Motivo: ' + s.motivo;
    if (s.llegadaHora) { t += ' · Llegó ' + s.llegadaHora + ' a ' + metros(s.llegadaDistanciaM); }
    return t;
  }

  function filaSolicitud(item, urgente) {
    const s = item.solicitud;
    const acc = N('div', { clase: 'acciones' });
    if (item.puedoDecidir) {
      // Hallazgo 170: lo escrito no se borra cuando la lista se actualiza sola.
      const motivo = CECOM.campoQueRecuerda(N('input', { type: 'text', maxlength: '500', placeholder: urgente ? 'Motivo (obligatorio)' : 'Motivo (opcional)', 'aria-label': 'Motivo' }), (urgente ? 'solicitud-urgente-' : 'solicitud-') + s.id);
      acc.appendChild(motivo);
      acc.appendChild(boton(urgente ? 'Autorizar (urgente)' : 'Autorizar', function () { decidir(s.id, 'autorizar', motivo.value, 'sol-aviso', cargarSolicitudes); }, 'boton'));
      if (!urgente) { acc.appendChild(boton('Rechazar', function () { decidir(s.id, 'rechazar', motivo.value, 'sol-aviso', cargarSolicitudes); }, 'boton-2 boton-peligro')); }
    }
    if (item.puedoRetirar) { acc.appendChild(boton('Retirar', function () { decidir(s.id, 'retirar', null, 'sol-aviso', cargarSolicitudes); })); }
    let estado = ESTADO_SOL[s.estado] || s.estado;
    // La cerró el sistema cuando otro marcó: quien figura como responsable no la tocó.
    if (s.laCerroOtro) { estado += ' · el puesto se cubrió con otro (' + s.resueltoHora + ')'; }
    else if (s.resueltoPor) { estado += (autorizadaSinMarcar(s) ? ' · la había autorizado ' : ' por ') + s.resueltoPor + ' (' + s.resueltoHora + ')'; }
    if (s.urgente) { estado += ' · URGENTE: ' + (s.motivoResolucion || ''); }
    else if (s.motivoResolucion) { estado += ' · ' + s.motivoResolucion; }
    const clase = s.estado === 'PENDIENTE' ? 'chip-pendiente' : s.estado === 'AUTORIZADA' ? 'chip-activo' : 'chip-baja';
    return N('tr', {}, [
      N('td', { texto: TIPO[s.tipo] || s.tipo }),
      N('td', { texto: s.sedeNombre + ' (' + (ZONAS[s.zona] || s.zona) + ')' }),
      N('td', { texto: s.agente }),
      N('td', { texto: detalleSolicitud(s) }),
      N('td', { texto: s.solicitadoPor + ' · ' + s.solicitadoHora }),
      urgente ? N('td', { texto: 'hace ' + s.minutos + ' min' }) : N('td', {}, [chip(estado, clase)]),
      N('td', {}, [acc])
    ]);
  }

  async function cargarSolicitudes() {
    const r = await ctx.pedir('GET', '/api/v1/solicitudes');
    if (!r.bien) { ctx.avisar('sol-aviso', mensaje(r, 'No se pudieron leer las solicitudes.'), 'aviso-error'); return; }
    const b = r.datos;
    const cu = porId('sol-urgentes');
    CECOM.vaciar(cu);
    porId('sol-urgentes-caja').hidden = !b.urgentes.length;
    porId('sol-urgentes-nota').textContent = 'Solicitudes de otras zonas que llevan más de ' + b.esperaUrgenteMin + ' minutos sin respuesta. Si autorizas, escribe por qué (queda en la bitácora como autorización urgente).';
    for (const i of b.urgentes) { cu.appendChild(filaSolicitud(i, true)); }
    const c = porId('sol-filas');
    CECOM.vaciar(c);
    if (!b.solicitudes.length) { c.appendChild(N('tr', {}, [N('td', { colspan: '7', texto: 'No hay solicitudes pendientes ni resueltas en las últimas 24 horas.' })])); }
    for (const i of b.solicitudes) { c.appendChild(filaSolicitud(i, false)); }
    await COBERTURA.cargarBandeja();
  }

  // ==================================================================== BITÁCORA
  function detalleBitacora(texto) {
    const lista = N('ul', { clase: 'detalle-lista' });
    let datos = {};
    try { datos = JSON.parse(texto || '{}'); } catch (e) { datos = { detalle: String(texto) }; }
    for (const k of Object.keys(datos)) {
      lista.appendChild(N('li', {}, [N('span', { clase: 'clave-dato', texto: k.replace(/_/g, ' ') + ': ' }), String(datos[k])]));
    }
    return lista;
  }

  async function cargarBitacora() {
    const fecha = porId('bit-fecha').value || hoyLima();
    porId('bit-fecha').value = fecha;
    porId('bit-nota').hidden = !puede('BITACORA_ESCRIBIR');
    const r = await ctx.pedir('GET', '/api/v1/bitacora?fecha=' + encodeURIComponent(fecha));
    const c = porId('bit-filas');
    CECOM.vaciar(c);
    if (!r.bien) { ctx.avisar('bit-aviso', mensaje(r, 'No se pudo leer la bitácora.'), 'aviso-error'); return; }
    if (!r.datos.length) { c.appendChild(N('tr', {}, [N('td', { colspan: '7', texto: 'No hay registros ese día.' })])); }
    for (const b of r.datos) {
      const anul = N('div', { clase: 'acciones' });
      if (b.anulaA) { anul.appendChild(N('span', { texto: 'Anula al N.º ' + b.anulaA + '. Motivo: ' + b.motivoAnulacion })); }
      else if (b.anuladoPor) { anul.appendChild(chip('Anulado (ver N.º ' + b.anuladoPor + ')', 'chip-bloqueado')); }
      else if (puede('BITACORA_ANULAR')) {
        anul.appendChild(boton('Anular…', function () {
          CECOM.vaciar(anul);
          const m = N('input', { type: 'text', maxlength: '500', placeholder: 'Motivo (mínimo 10 letras)', 'aria-label': 'Motivo de la anulación' });
          anul.appendChild(m);
          anul.appendChild(boton('Confirmar anulación', async function () {
            const x = await ctx.pedir('POST', '/api/v1/bitacora/' + b.id + '/anular', { motivo: m.value });
            ctx.avisar('bit-aviso', mensaje(x, x.bien ? 'Anulado.' : 'No se pudo anular.'), x.bien ? 'aviso-bien' : 'aviso-error');
            if (x.bien) { cargarBitacora(); }
          }, 'boton-2 boton-peligro'));
          m.focus();
        }));
      }
      c.appendChild(N('tr', { clase: b.anuladoPor ? 'anulado' : '' }, [
        N('td', { texto: String(b.id) }),
        N('td', { texto: b.hora }),
        N('td', { texto: b.usuario + ' (' + b.rol.toLowerCase() + ')' }),
        N('td', { texto: b.sede || '—' }),
        N('td', { texto: ACCIONES[b.accion] || b.accion }),
        N('td', {}, [detalleBitacora(b.detalle)]),
        N('td', {}, [anul])
      ]));
    }
  }

  async function llenarSedesNota() {
    const sel = porId('bit-sede');
    if (sel.options.length > 1) { return; }
    if (!tablero) {
      const r = await ctx.pedir('GET', '/api/v1/tablero');
      if (!r.bien) { return; }
      tablero = r.datos;
    }
    for (const s of tablero.sedes) { sel.appendChild(N('option', { value: String(s.id), texto: s.codigo + ' · ' + s.nombre })); }
  }

  async function guardarNota(e) {
    e.preventDefault();
    const sede = porId('bit-sede').value;
    const r = await ctx.pedir('POST', '/api/v1/bitacora/notas', { texto: porId('bit-texto').value, sedeId: sede ? Number(sede) : null });
    ctx.avisar('bit-aviso', mensaje(r, r.bien ? 'Nota guardada.' : 'No se pudo guardar.'), r.bien ? 'aviso-bien' : 'aviso-error');
    if (r.bien) { porId('bit-nota').reset(); porId('bit-fecha').value = hoyLima(); cargarBitacora(); }
  }

  async function verificarIntegridad() {
    const r = await ctx.pedir('GET', '/api/v1/bitacora/integridad');
    ctx.avisar('bit-aviso', mensaje(r, 'No se pudo verificar.'), r.bien && r.datos.integra ? 'aviso-bien' : 'aviso-error');
  }

  // ==================================================================== SIMULADOR
  async function cargarSimulador() {
    const r = await ctx.pedir('GET', '/api/v1/simulador/estado');
    if (r.bien) {
      const d = r.datos;
      porId('sim-estado').textContent = 'Turno actual: ' + (d.turno === 'DIURNO' ? 'diurno' : 'nocturno') + ' del ' + d.fechaOperativa.split('-').reverse().join('/') + ' · puestos programados: ' + d.puestos + '.';
    }
    const a = await ctx.pedir('GET', '/api/v1/simulador/agentes');
    const sel = porId('sim-agente');
    CECOM.vaciar(sel);
    if (a.bien) {
      if (!a.datos.length) { sel.appendChild(N('option', { value: '', texto: 'Primero crea el turno de prueba' })); }
      for (const x of a.datos) { sel.appendChild(N('option', { value: String(x.agenteId), texto: x.sede + ' · ' + x.agente + ' (' + x.papel + ')' })); }
    }
  }

  async function simular(ruta, cuerpo) {
    const r = await ctx.pedir('POST', ruta, cuerpo);
    ctx.avisar('sim-aviso', mensaje(r, r.bien ? 'Hecho.' : 'No se pudo.'), r.bien ? 'aviso-bien' : 'aviso-error');
    await cargarSimulador();
  }

  // ==================================================================== arranque
  function iniciar(contexto) {
    ctx = contexto;
    porId('rel-fecha').value = hoyLima();
    porId('rel-zona').addEventListener('change', function () { if (tablero) { pintarSedes(); } });
    porId('rel-ver').addEventListener('click', function () {
      const f = porId('rel-fecha').value;
      if (!f) { ctx.avisar('rel-aviso', 'Elige una fecha.', 'aviso-error'); return; }
      turnoElegido = { fecha: f, turno: porId('rel-turno-sel').value }; sedeAbierta = null; formAbierto = null; COBERTURA.cerrar(); leerRelevos();
    });
    porId('rel-actual').addEventListener('click', function () { turnoElegido = null; sedeAbierta = null; formAbierto = null; COBERTURA.cerrar(); leerRelevos(); });
    porId('bit-ver').addEventListener('click', cargarBitacora);
    porId('bit-integridad').addEventListener('click', verificarIntegridad);
    porId('bit-nota').addEventListener('submit', guardarNota);
    porId('sim-turno').addEventListener('click', function () { simular('/api/v1/simulador/turno'); });
    porId('sim-reportes').addEventListener('click', function () { simular('/api/v1/simulador/reportes', {}); });
    porId('sim-asis-todos').addEventListener('click', function () { simular('/api/v1/simulador/asistencia', { dejarSinResponder: 2 }); });
    porId('sim-asis-no').addEventListener('click', function () { simular('/api/v1/simulador/asistencia', { asistira: false }); });
    porId('sim-ocurrencia').addEventListener('click', async function () { await simular('/api/v1/simulador/ocurrencia', {}); OCURRENCIAS.contar().catch(function () { /* sin sesión */ }); });
    porId('sim-emergencia').addEventListener('click', async function () { await simular('/api/v1/simulador/emergencia', {}); EMERGENCIA.cargar().catch(function () { /* sin sesión */ }); });
    for (const b of document.querySelectorAll('#vista-simulador [data-modo]')) {
      b.addEventListener('click', function () { simular('/api/v1/simulador/lecturas', { modo: b.dataset.modo }); });
    }
    porId('sim-uno').addEventListener('submit', function (e) {
      e.preventDefault();
      const ag = porId('sim-agente').value;
      if (!ag) { ctx.avisar('sim-aviso', 'Primero crea el turno de prueba.', 'aviso-error'); return; }
      simular('/api/v1/simulador/lecturas', { agenteId: Number(ag), modo: porId('sim-modo').value });
    });
  }

  /* Al abrir una pestaña. La de relevos se actualiza sola cada 20 s (salvo mientras se escribe). */
  function mostrar(vista) {
    if (temporizador) { window.clearInterval(temporizador); temporizador = null; }
    const yo = ctx.yo();
    if (vista === 'relevos') {
      porId('rel-zona-campo').hidden = false; /* D134: todos ven todas las zonas y pueden filtrar */
      leerRelevos();
      temporizador = window.setInterval(function () { if (!formAbierto && !COBERTURA.ocupado()) { leerRelevos(); } }, 20000);
    } else if (vista === 'solicitudes') {
      cargarSolicitudes();
      temporizador = window.setInterval(cargarSolicitudes, 30000);
    } else if (vista === 'bitacora') {
      if (!porId('bit-fecha').value) { porId('bit-fecha').value = hoyLima(); }
      cargarBitacora();
      if (puede('BITACORA_ESCRIBIR')) { llenarSedesNota(); }
    } else if (vista === 'simulador') {
      cargarSimulador();
    }
  }

  return { iniciar: iniciar, mostrar: mostrar };
})();
