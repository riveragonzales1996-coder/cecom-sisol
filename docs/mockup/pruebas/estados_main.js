module.exports = (Component) => {
  const out = []; const ROLES = ['ADMIN', 'OPERADOR', 'SUPERVISOR (Zona Norte)', 'PANTALLA (televisor)'];
  const TABS = ['sedes', 'mapa', 'pulso', 'bitacora', 'ocurr', 'prog', 'tareo', 'parte', 'personal', 'usuarios', 'config', 'permisos', 'datos'];
  const nuevo = (rol, cambios, fase) => { const c = new Component(); c.props.rol = rol; if (fase) c.props.fase = fase; c.renderVals(); c.state = Object.assign({}, c.s, cambios); return c; };
  for (const r of ROLES) for (const t of TABS) out.push([r + '/' + t, nuevo(r, { tab: t })]);
  for (const r of ROLES) { out.push([r + '/tv', nuevo(r, { tv: true })]); out.push([r + '/ayuda', nuevo(r, { ayuda: true })]); }
  for (const f of ['Fase 1', 'Fase 2', 'Fase 3']) out.push(['fase ' + f, nuevo('ADMIN', {}, f)]);
  // cada sede seleccionada (cubre todos los estados de puesto)
  const base = nuevo('ADMIN', {});
  for (const sd of base.s.sedes) { out.push(['sel ' + sd.codigo, nuevo('ADMIN', { sel: sd.codigo })]); out.push(['sup sel ' + sd.codigo, nuevo('SUPERVISOR (Zona Norte)', { sel: sd.codigo })]); out.push(['op sel ' + sd.codigo, nuevo('OPERADOR', { sel: sd.codigo })]); out.push(['mapa sel ' + sd.codigo, nuevo('ADMIN', { tab: 'mapa', sel: sd.codigo })]); }
  for (const pv of ['sede', 'desc', 'sup']) for (const r of ROLES) out.push([r + '/prog ' + pv, nuevo(r, { tab: 'prog', progVista: pv })]);
  for (let d = 0; d < 7; d++) out.push(['desc día ' + d, nuevo('ADMIN', { tab: 'prog', progVista: 'desc', descDia: d })]);
  for (const mes of ['nov', 'dic']) for (const r of ROLES) out.push([r + '/tareo ' + mes, nuevo(r, { tab: 'tareo', mes: mes })]);
  // formularios abiertos más comunes
  for (const o of ['o1', 'o2', 'o3']) { out.push(['ocurr form ' + o, nuevo('ADMIN', { tab: 'ocurr', form: { tipo: 'ocu', id: o }, ocurrVer: o })]); }
  // estados que requieren una acción previa
  out.push(['clave temporal', nuevo('ADMIN', { tab: 'usuarios', clave: { u: 'operador1', c: 'Temporal-1234' } })]);
  out.push(['importado', nuevo('ADMIN', { tab: 'datos', imp: true, imports: [{ t: 'x' }] })]);
  for (const e of ['sedes', 'bitacora', 'tareo', 'asistencia', 'cambios', 'usuarios']) out.push(['exp ' + e, nuevo('ADMIN', { tab: 'datos', exp: e })]);
  for (const sd of base.s.sedes) for (const p of base.s.puestos.filter((q) => q.sede === sd.codigo && q.estado === 'PENDIENTE').slice(0, 1)) { out.push(['form apoyo ' + p.id, nuevo('SUPERVISOR (Zona Norte)', { sel: sd.codigo, form: { tipo: 'apoyo', id: p.id } })]); out.push(['form apoyo adm ' + p.id, nuevo('ADMIN', { sel: sd.codigo, form: { tipo: 'apoyo', id: p.id } })]); for (const tp of ['exc', 'doble', 'reten']) out.push(['form ' + tp + ' ' + p.id, nuevo('OPERADOR', { sel: sd.codigo, form: { tipo: tp, id: p.id } })]); }
  return out;
};
