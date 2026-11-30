'use strict';
/* Prueba de ejecución completa: juega las 5 misiones de principio a fin con un
   jugador automático sobre el motor real del juego. Detecta cualquier excepción,
   estado inconsistente o bloqueo durante la ejecución. */
const fs = require('fs');
const path = require('path');
const vm = require('vm');

function stubEl() {
  return {
    style: {}, innerHTML: '', textContent: '',
    children: [],
    appendChild(c) { this.children.push(c); },
    removeChild(c) { const i = this.children.indexOf(c); if (i >= 0) this.children.splice(i, 1); },
    get firstChild() { return this.children[0]; },
    setAttribute() {}, getAttribute() { return null; },
    addEventListener() {}, onclick: null, disabled: false,
    getContext: () => ctxStub,
    getBoundingClientRect: () => ({ left: 0, top: 0, width: 800, height: 400 }),
  };
}
const ctxStub = new Proxy({}, { get: (t, p) => p === 'canvas' ? {} : (() => {}), set: () => true });
const els = {};
global.window = { addEventListener() {}, innerWidth: 800, innerHeight: 400, devicePixelRatio: 1 };
global.document = {
  getElementById(id) { return els[id] || (els[id] = stubEl()); },
  createElement: () => stubEl(),
  querySelectorAll: () => [],
};
global.localStorage = { _d: {}, getItem(k) { return this._d[k] || null; }, setItem(k, v) { this._d[k] = v; }, removeItem(k) { delete this._d[k]; } };
global.performance = { now: () => Date.now() };
global.requestAnimationFrame = () => 0;

const realSetTimeout = setTimeout;
let errors = [];
process.on('uncaughtException', e => { errors.push(e.stack); console.error('UNCAUGHT:', e.stack); });

const src = fs.readFileSync(path.join(__dirname, '..', 'src', 'main', 'assets', 'game.js'), 'utf8');
vm.runInThisContext(src + `\n;globalThis.__X = { MISSIONS, UT, GENERALS, buildMission, selectUnit, confirmMove,
  playerAttack, endTurn, doDeploy, findHq, alive, unitAt, mapW, mapH, getG: () => G, getBusy: () => busy };`,
  { filename: 'game.js' });

// Ejecuta los temporizadores del juego sin esperas reales (modo acelerado)
global.setTimeout = (fn, ms) => realSetTimeout(fn, 0);

const X = globalThis.__X;
const sleep = ms => new realSetTimeout(r => r(), ms); // espera real
let fails = 0;
const check = (ok, msg) => { if (ok) console.log('  OK  ' + msg); else { fails++; console.log('  FAIL ' + msg); } };

function waitUntil(cond, timeoutMs, what) {
  return new Promise((res, rej) => {
    const t0 = Date.now();
    const poll = () => {
      if (cond()) return res();
      if (Date.now() - t0 > timeoutMs) return rej(new Error('timeout esperando: ' + what));
      realSetTimeout(poll, 4);
    };
    poll();
  });
}

/* Jugador automático: infantería/recon van a por ciudades y el C.G. enemigo;
   el resto busca al enemigo más cercano y concentra fuego en el más débil. */
async function autoTurn() {
  const G = X.getG();

  // despliegue (fondos ilimitados): hasta 3 casillas propias libres por turno
  const spots = [];
  const hq = X.findHq('P');
  if (hq && !X.unitAt(hq.x, hq.y)) spots.push(hq);
  for (let y = 0; y < X.mapH(); y++)
    for (let x = 0; x < X.mapW(); x++) {
      const c = G.map[y][x];
      if (c.t === 'C' && c.owner === 'P' && !c.hq && !X.unitAt(x, y)) spots.push({ x, y });
    }
  const roster = ['inf', 'tank', 'inf'];
  spots.slice(0, 3).forEach((s, i) => X.doDeploy(roster[i % roster.length], s, i % 2 ? 'rios' : 'valdez'));

  // acciones de unidades
  const ids = X.alive('P').map(u => u.id);
  for (const id of ids) {
    if (X.getG().status !== 'playing') return;
    const u = X.getG().units.find(v => v.id === id);
    if (!u || u.hp <= 0 || u.moved) continue;
    X.selectUnit(u);
    let G2 = X.getG();
    const weakest = () => {
      const ts = [...G2.targets].map(tid => G2.units.find(v => v.id === tid)).filter(Boolean);
      ts.sort((a, b) => a.hp - b.hp);
      return ts[0];
    };
    if (G2.targets && G2.targets.size > 0) {
      const t = weakest();
      if (t) { X.playerAttack(t.id); await waitUntil(() => !X.getBusy(), 3000, 'asalto'); }
      continue;
    }
    // objetivos según rol
    const goals = [];
    if (u.type === 'inf' || u.type === 'recon') {
      const ehq2 = X.findHq('E');
      if (ehq2 && G2.map[ehq2.y][ehq2.x].owner !== 'P') goals.push({ x: ehq2.x, y: ehq2.y });
      for (let y = 0; y < X.mapH(); y++)
        for (let x = 0; x < X.mapW(); x++) {
          const c = G2.map[y][x];
          if (c.t === 'C' && c.owner !== 'P') goals.push({ x, y });
        }
    }
    if (!goals.length) goals.push(...X.alive('E').map(f => ({ x: f.x, y: f.y })));
    if (!goals.length) break;
    let best = null, bestD = 1e9;
    for (const k of Object.keys(G2.reach)) {
      const x = k % X.mapW(), y = Math.floor(k / X.mapW());
      for (const g of goals) {
        const d = Math.abs(g.x - x) + Math.abs(g.y - y);
        if (d < bestD) { bestD = d; best = { x, y }; }
      }
    }
    if (best && !(best.x === u.x && best.y === u.y)) {
      X.confirmMove(best.x, best.y);
      await waitUntil(() => !X.getBusy(), 3000, 'animación de movimiento');
      G2 = X.getG();
      if (G2.status !== 'playing') return;
      if (G2.selected && G2.targets && G2.targets.size > 0) {
        const t = weakest();
        if (t) X.playerAttack(t.id);
      }
    } else {
      const w = X.getG().units.find(v => v.id === id);
      if (w) { w.moved = true; w.attacked = true; }
      X.getG().selected = null;
    }
    await waitUntil(() => !X.getBusy(), 3000, 'acción de unidad');
  }

  await waitUntil(() => !X.getBusy(), 3000, 'fin de fase del jugador');
  X.endTurn();
  // el turno de la IA termina cuando vuelve a 'P' o la partida acaba
  await waitUntil(() => (X.getG().phase === 'P' || X.getG().status !== 'playing') && !X.getBusy(),
    10000, 'turno de la IA');
}

(async () => {
  console.log('== Partida autónoma completa: 5 misiones, motor real ==');
  const t0 = Date.now();
  for (let i = 0; i < X.MISSIONS.length; i++) {
    X.buildMission(i);
    let G = X.getG();
    const startUnits = X.alive('P').length;
    let deploys = 0, guard = 0, stuck = false;
    while (G.status === 'playing' && guard++ < 60) {
      const before = G.turn;
      await autoTurn();
      G = X.getG();
      // consistencia del estado tras cada turno completo
      const occ = new Set();
      let bad = '';
      for (const u of G.units) {
        if (u.hp <= 0) continue;
        if (u.x < 0 || u.y < 0 || u.x >= X.mapW() || u.y >= X.mapH()) bad = 'fuera del mapa';
        const key = u.x + ',' + u.y;
        if (occ.has(key)) bad = 'dos unidades en ' + key;
        occ.add(key);
      }
      if (bad) { fails++; console.log('  FAIL M' + (i + 1) + ': estado inválido (' + bad + ') en T' + G.turn); stuck = true; break; }
      if (G.status !== 'playing') break;
      if (G.turn === before) { fails++; console.log('  FAIL M' + (i + 1) + ': turno atascado en T' + before); stuck = true; break; }
      deploys = X.alive('P').length - startUnits;
    }
    G = X.getG();
    const res = G.status === 'won' ? '🏆 VICTORIA' : G.status === 'lost' ? '💀 derrota' : '⏱️ 60 turnos sin resolución (sin errores)';
    check(!stuck, `Misión ${i + 1} (${X.MISSIONS[i].name}): ${res} · ${G.turn} turnos · +${Math.max(0, deploys)} despliegues`);
    if (errors.length) { fails++; console.log(errors.join('\n')); break; }
  }
  console.log(`== Excepciones durante la ejecución: ${errors.length} ==`);
  console.log(`== Tiempo total (acelerado): ${((Date.now() - t0) / 1000).toFixed(1)}s ==`);
  if (fails === 0 && errors.length === 0) console.log('\nPLAYTHROUGH COMPLETO SIN ERRORES');
  else console.log(`\n${fails} FALLOS, ${errors.length} EXCEPCIONES`);
  process.exitCode = (fails === 0 && errors.length === 0) ? 0 : 1;
})().catch(e => { console.error('EXCEPTION', e); process.exitCode = 2; });
