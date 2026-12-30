// @ts-check
'use strict';
/* Pruebas de la consola en un navegador de verdad (Chromium sin ventana), D282. La versión de
   Playwright está fija en package.json y package-lock.json. Una prueba que falla no se repite: si
   falla una vez, el filtro falla, igual que el filtro Java. */
const { defineConfig } = require('@playwright/test');

const PUERTO = Number(process.env.PUERTO || 4173);
const EN_GITHUB = !!process.env.CI;

module.exports = defineConfig({
  testDir: '.',
  testMatch: '*.spec.js',
  outputDir: 'resultados',
  fullyParallel: true,
  forbidOnly: EN_GITHUB,
  retries: 0,
  workers: EN_GITHUB ? 2 : undefined,
  timeout: 30000,
  expect: { timeout: 5000 },
  reporter: EN_GITHUB ? [['list'], ['html', { outputFolder: 'informe', open: 'never' }]] : [['list']],
  use: {
    baseURL: 'http://127.0.0.1:' + PUERTO,
    browserName: 'chromium',
    headless: true,
    locale: 'es-PE',
    timezoneId: 'America/Lima',
    viewport: { width: 1366, height: 900 },
    trace: 'retain-on-failure',
    screenshot: 'only-on-failure'
  },
  webServer: {
    command: 'node servidor.js',
    url: 'http://127.0.0.1:' + PUERTO + '/pruebas/semana.html',
    reuseExistingServer: !EN_GITHUB,
    timeout: 30000
  }
});
