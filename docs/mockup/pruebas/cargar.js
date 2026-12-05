// Carga la lógica (class Component) de un archivo .dc.html del mockup para probarla sin navegador.
const fs = require('fs');
global.window = global.window || {};
global.navigator = global.navigator || { clipboard: { writeText: () => Promise.resolve() } };
class DCLogic { constructor() { this.props = {}; this.state = null; } setState(s) { this.state = s; } }
module.exports = (archivo) => {
  const html = fs.readFileSync(archivo, 'utf8');
  const i = html.indexOf('class Component extends DCLogic'), j = html.indexOf('</script>', i);
  if (i < 0) throw new Error('No se encontró la lógica en ' + archivo);
  const Component = eval('(' + html.slice(i, j).replace('class Component extends DCLogic', 'class extends DCLogic') + ')');
  return { Component, html, plantilla: html.slice(0, html.indexOf('<script type="text/x-dc"')) };
};
