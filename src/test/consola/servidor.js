'use strict';
/* Servidor de archivos para las pruebas de la consola (D282). Sin dependencias: solo Node.
   Entrega la consola real (src/main/resources/static) y, bajo /pruebas/, la página de prueba y el
   servidor simulado (carpeta «pagina»). Las rutas /api/ las contesta el simulador dentro de la
   página: aquí no llegan, y si llegan se responde 404.

   Uso a mano: «node servidor.js» y abrir http://127.0.0.1:4173/pruebas/semana.html
   PUERTO cambia el puerto. CONSOLA_DIR cambia la carpeta de la consola: el filtro de GitHub la usa
   para comprobar que las pruebas fallan con una consola rota a propósito. */
const http = require('node:http');
const fs = require('node:fs');
const path = require('node:path');

const PUERTO = Number(process.env.PUERTO || 4173);
const CONSOLA = path.resolve(process.env.CONSOLA_DIR || path.join(__dirname, '..', '..', 'main', 'resources', 'static'));
const PRUEBAS = path.resolve(__dirname, 'pagina');
const TIPOS = {
  '.html': 'text/html; charset=utf-8', '.js': 'text/javascript; charset=utf-8', '.css': 'text/css; charset=utf-8',
  '.json': 'application/json; charset=utf-8', '.svg': 'image/svg+xml', '.png': 'image/png', '.ico': 'image/x-icon',
  '.woff2': 'font/woff2'
};

/* El archivo pedido, solo si queda dentro de «raiz» (nada de «../»). */
function dentro(raiz, ruta) {
  const archivo = path.resolve(raiz, '.' + path.posix.normalize('/' + ruta));
  return archivo.startsWith(raiz + path.sep) ? archivo : null;
}

function contestar(respuesta, estado, tipo, cuerpo) {
  respuesta.writeHead(estado, { 'Content-Type': tipo, 'Cache-Control': 'no-store', 'X-Content-Type-Options': 'nosniff' });
  respuesta.end(cuerpo);
}

const servidor = http.createServer(function (pedido, respuesta) {
  let ruta = null;
  try { ruta = decodeURIComponent(new URL(pedido.url, 'http://127.0.0.1').pathname); } catch (e) { ruta = null; }
  if (ruta === null || ruta.indexOf('\0') >= 0) { contestar(respuesta, 400, 'text/plain; charset=utf-8', 'Dirección inválida.'); return; }
  if (pedido.method !== 'GET' && pedido.method !== 'HEAD') { contestar(respuesta, 405, 'text/plain; charset=utf-8', 'Solo GET.'); return; }
  if (ruta.indexOf('/api/') === 0) {
    contestar(respuesta, 404, 'application/json; charset=utf-8', JSON.stringify({ mensaje: 'Aquí no hay servidor: las rutas /api/ las contesta el simulador de la página.' }));
    return;
  }
  if (ruta === '/') { ruta = '/pruebas/semana.html'; }
  const archivo = ruta.indexOf('/pruebas/') === 0 ? dentro(PRUEBAS, ruta.slice('/pruebas'.length)) : dentro(CONSOLA, ruta);
  if (!archivo) { contestar(respuesta, 404, 'text/plain; charset=utf-8', 'No existe.'); return; }
  fs.readFile(archivo, function (error, contenido) {
    if (error) { contestar(respuesta, 404, 'text/plain; charset=utf-8', 'No existe.'); return; }
    contestar(respuesta, 200, TIPOS[path.extname(archivo).toLowerCase()] || 'application/octet-stream', pedido.method === 'HEAD' ? undefined : contenido);
  });
});

servidor.listen(PUERTO, '127.0.0.1', function () {
  console.log('Consola de prueba en http://127.0.0.1:' + PUERTO + '/pruebas/semana.html (consola: ' + CONSOLA + ')');
});
