module.exports = (Component) => {
  const out = []; const M = ['2 horas antes del turno · 05:00', 'Inicio del turno diurno · 06:56', 'Reporte del turno diurno · 10:00', 'Ronda de pulso nocturno · 02:31'];
  const U = ['Dentro de la geocerca (18 m)', 'Fuera de la geocerca (95 m)', 'Señal GPS débil (±85 m)'];
  const P = ['ingreso', 'consent', 'inicio', 'semana', 'horas', 'novedad', 'emergencia'];
  const nuevo = (m, u, cambios) => { const c = new Component(); c.props.momento = m; c.props.ubicacion = u; c.renderVals(); c.state = Object.assign({}, c.s, cambios); return c; };
  for (const m of M) for (const u of U) for (const p of P) out.push([m + '/' + u + '/' + p, nuevo(m, u, { pantalla: p })]);
  for (const m of M) { out.push([m + ' llegó', nuevo(m, U[0], { pantalla: 'inicio', llego: true })]); out.push([m + ' llegó arma', nuevo(m, U[0], { pantalla: 'inicio', llego: true, arma: 'si' })]); out.push([m + ' eq hecho', nuevo(m, U[0], { pantalla: 'inicio', llego: true, eqHecho: true, arma: 'no' })]);
    out.push([m + ' resultado', nuevo(m, U[0], { pantalla: 'inicio', resultado: { titulo: 'x', t: 'y', css: '' }, error: 'e', ayuda: true })]);
    out.push([m + ' novedad con fotos', nuevo(m, U[0], { pantalla: 'novedad', fotos: [1, 1], novedades: [{ hora: '1', t: 'a', fotos: '1 foto' }], error: 'x' })]);
    out.push([m + ' emergencia enviada', nuevo(m, U[0], { pantalla: 'emergencia', emergencia: true })]);
    out.push([m + ' asist no', nuevo(m, U[0], { pantalla: 'inicio', asistNo: true })]); out.push([m + ' asist si', nuevo(m, U[0], { pantalla: 'inicio', asist: 'si' })]); }
  return out;
};
