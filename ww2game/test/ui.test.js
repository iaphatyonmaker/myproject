'use strict';
/* Prueba de UI real: carga el index.html + game.js del APK en jsdom (DOM auténtico),
   recorre el menú, inicia la misión 1, toca una unidad y pasa el turno.
   Verifica que no se produzca ningún error de JavaScript en la interfaz. */
const fs = require('fs');
const path = require('path');
const { JSDOM, VirtualConsole } = require('/tmp/uitest/node_modules/jsdom');

const ASSETS = path.join(__dirname, '..', 'src', 'main', 'assets');
const gameSrc = fs.readFileSync(path.join(ASSETS, 'game.js'), 'utf8');
const html = fs.readFileSync(path.join(ASSETS, 'index.html'), 'utf8')
  .replace('<script src="game.js"></script>',
    '<script>' + gameSrc.replace(/<\/(script)/gi, '<\\/$1') + '</script>');

const jsErrors = [];
const vc = new VirtualConsole();
vc.on('jsdomError', e => jsErrors.push(String(e.detail && e.detail.stack || e.stack || e)));
vc.on('error', (...a) => jsErrors.push('console.error: ' + a.join(' ')));

const noop = () => {};
const ctx2d = new Proxy({}, {
  get: (t, p) => (p === 'canvas' ? {} : noop),
  set: () => true,
});

const dom = new JSDOM(html, {
  url: 'file:///android_asset/index.html',
  runScripts: 'dangerously',
  resources: 'usable',
  pretendToBeVisual: true,
  virtualConsole: vc,
  beforeParse(window) {
    window.HTMLCanvasElement.prototype.getContext = () => ctx2d;
    window.innerWidth = 1024;
    window.innerHeight = 440;
  },
});
dom.window.addEventListener('error', e => jsErrors.push('window.onerror: ' + (e.error && e.error.stack || e.message)));

let fails = 0;
const check = (ok, msg) => { if (ok) console.log('  OK  ' + msg); else { fails++; console.log('  FAIL ' + msg); } };
const sleep = ms => new Promise(r => setTimeout(r, ms));
const $id = id => dom.window.document.getElementById(id);

function layoutMirror() {
  const w = 1024, h = 440, top = 44, bottom = 56;
  const cols = 10, rows = 9; // mapa de la misión 1
  const tile = Math.max(22, Math.min(72, Math.min((w - 8) / cols, (h - top - bottom) / rows)));
  const ox = (w - cols * tile) / 2 / tile;
  const oy = (h - top - bottom - rows * tile) / 2 / tile + top / tile;
  return { tile, ox, oy };
}

function tap(canvas, x, y) {
  const { tile, ox, oy } = layoutMirror();
  const ev = new dom.window.MouseEvent('pointerup', {
    bubbles: true, cancelable: true,
    clientX: (ox + x + 0.5) * tile,
    clientY: (oy + y + 0.5) * tile,
  });
  canvas.dispatchEvent(ev);
}

(async () => {
  await new Promise(r => dom.window.addEventListener('load', r));
  await sleep(200);
  const doc = dom.window.document;

  console.log('== Arranque de la app (index.html + game.js reales) ==');
  check(!!$id('overlay'), 'capa de menú presente');
  check($id('overlay').innerHTML.includes('FRENTE DE GUERRA 1942'), 'menú principal renderizado');
  check(!!$id('mCampaign'), 'botón Campaña en el menú');

  // navegar: Campaña -> Misión 1
  $id('mCampaign').dispatchEvent(new dom.window.MouseEvent('click', { bubbles: true }));
  await sleep(50);
  const m1 = doc.querySelector('[data-mi="0"]');
  check(!!m1, 'lista de misiones con la misión 1 desbloqueada');
  m1.dispatchEvent(new dom.window.MouseEvent('click', { bubbles: true }));
  await sleep(100);

  check($id('hud').style.display === 'flex', 'HUD visible en batalla');
  check($id('hudMision').textContent.includes('M1'), 'HUD muestra la misión 1');
  check($id('overlay').style.display === 'none', 'overlay cerrado tras iniciar la misión');

  // desplegar en el C.G. propio libre (1,1)
  const canvas = $id('game');
  tap(canvas, 1, 1);
  await sleep(100);
  const depBtn = doc.querySelector('[data-deploy="inf"]');
  check(!!depBtn, 'menú de despliegue abierto en el C.G. propio');
  if (depBtn) {
    depBtn.dispatchEvent(new dom.window.MouseEvent('click', { bubbles: true }));
    await sleep(50);
    const genBtn = doc.querySelector('[data-gen="valdez"]');
    check(!!genBtn, 'selector de comandantes (rango máx.) mostrado');
    if (genBtn) {
      genBtn.dispatchEvent(new dom.window.MouseEvent('click', { bubbles: true }));
      await sleep(50);
      check($id('overlay').style.display === 'none', 'unidad desplegada con comandante');
    }
  }

  // tocar la primera unidad propia
  tap(canvas, 1, 2); // infantería aliada inicial de la M1 en (1,2)
  await sleep(100);
  check($id('info').innerHTML.includes('Infantería') || $id('actionBar').style.display === 'flex',
    'toco una unidad propia: panel de acción activo');

  // fin de turno: la IA ejecuta y devuelve el turno
  $id('btnFin').dispatchEvent(new dom.window.MouseEvent('click', { bubbles: true }));
  await sleep(50);
  check($id('btnFin').disabled === true, 'botón de turno bloqueado durante la IA');
  let t = 0;
  while ($id('btnFin').disabled === true && t < 15000) { await sleep(100); t += 100; }
  check($id('btnFin').disabled === false, 'IA completa su turno y devuelve el control');
  check($id('hudTurno').textContent.includes('T2'), 'contador de turnos avanza a T2 (' + $id('hudTurno').textContent + ')');

  // pausa y volver al menú
  $id('btnMenu').dispatchEvent(new dom.window.MouseEvent('click', { bubbles: true }));
  await sleep(50);
  check($id('overlay').innerHTML.includes('Pausa'), 'menú de pausa funcional');
  const quit = $id('pQuit');
  if (quit) {
    quit.dispatchEvent(new dom.window.MouseEvent('click', { bubbles: true }));
    await sleep(50);
    check($id('overlay').innerHTML.includes('FRENTE DE GUERRA 1942'), 'vuelta al menú principal');
  }

  console.log('== Errores de JavaScript en la sesión: ' + jsErrors.length + ' ==');
  jsErrors.slice(0, 5).forEach(e => console.log('   ', e.split('\n')[0]));
  if (fails === 0 && jsErrors.length === 0) console.log('\nUI SIN ERRORES');
  else console.log(`\n${fails} FALLOS, ${jsErrors.length} ERRORES JS`);
  try { dom.window.close(); } catch (e) {}
  process.exitCode = (fails === 0 && jsErrors.length === 0) ? 0 : 1;
})().catch(e => { console.error('EXCEPTION', e); process.exitCode = 2; });
