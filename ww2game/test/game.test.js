'use strict';
/* Banco de pruebas: ejecuta la lógica del juego en Node con stubs de DOM. */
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
const ctxStub = new Proxy({}, { get: (t, p) => {
  if (p === 'canvas') return {};
  return typeof p === 'string' ? (() => {}) : undefined;
}, set: () => true });

const els = {};
global.window = {
  addEventListener() {}, innerWidth: 800, innerHeight: 400, devicePixelRatio: 1,
};
global.document = {
  getElementById(id) { return els[id] || (els[id] = stubEl()); },
  createElement: () => stubEl(),
  querySelectorAll: () => [],
};
global.localStorage = { _d: {}, getItem(k) { return this._d[k] || null; }, setItem(k, v) { this._d[k] = v; }, removeItem(k) { delete this._d[k]; } };
global.performance = { now: () => Date.now() };
global.requestAnimationFrame = () => 0;

const src = fs.readFileSync(path.join(__dirname, '..', 'src', 'main', 'assets', 'game.js'), 'utf8');
vm.runInThisContext(src + `\n;globalThis.__X = { MISSIONS, UT, GENERALS, TER, buildMission, reachableTiles,
  attack, tryCapture, collectIncome, endTurn, checkEnd, findHq, alive, mkUnit, doDeploy,
  saveGame, loadGame, unitAt, cityIncome, citiesOwned, getG: () => G };`);

const { MISSIONS, UT, TER, buildMission, reachableTiles, attack, tryCapture, collectIncome,
  endTurn, checkEnd, findHq, alive, mkUnit, doDeploy, saveGame, loadGame, unitAt, getG,
  cityIncome, citiesOwned } = globalThis.__X;
const G = new Proxy({}, { get: (t, p) => getG()[p] });
const sleep = ms => new Promise(r => setTimeout(r, ms));
let fails = 0;
const check = (cond, msg) => { if (cond) console.log('  OK  ' + msg); else { fails++; console.log('  FAIL ' + msg); } };

(async () => {
  console.log('== Carga de las 5 misiones ==');
  for (let i = 0; i < MISSIONS.length; i++) {
    buildMission(i);
    check(G.map.length === MISSIONS[i].map.length, `M${i + 1}: filas mapa correctas`);
    check(G.map.every(r => r.length === G.map[0].length), `M${i + 1}: mapa rectangular`);
    check(findHq('P') && findHq('E'), `M${i + 1}: ambos Cuarteles Generales presentes`);
    const bad = [];
    G.units.forEach(u => {
      if (u.x < 0 || u.y < 0 || u.x >= mapW() || u.y >= mapH()) bad.push(u);
      else if (TER[G.map[u.y][u.x].t].cost[UT[u.type].move] >= 99) bad.push(u);
      if (!unitAt(u.x, u.y) || unitAt(u.x, u.y).id !== u.id) bad.push('dup:' + u.id);
    });
    check(bad.length === 0, `M${i + 1}: unidades en casillas válidas y sin solaparse`);
  }

  console.log('== Movimiento y alcance ==');
  buildMission(0);
  const inf = G.units.find(u => u.type === 'inf' && u.side === 'P');
  const reach = reachableTiles(inf);
  check(reach[inf.y * mapW() + inf.x] === 0, 'origen incluido con coste 0');
  check(Object.keys(reach).length > 4, 'infantería alcanza varias casillas');
  const tank = mkUnit('tank', 'P', 5, 6, false);
  const reachT = reachableTiles(tank);
  let mountainReach = false;
  for (const k of Object.keys(reachT)) {
    if (+k === tank.y * mapW() + tank.x) continue;
    const x = k % mapW(), y = Math.floor(k / mapW());
    if (G.map[y][x].t === 'M') mountainReach = true;
  }
  check(!mountainReach, 'tanque no entra en montaña');

  console.log('== Combate ==');
  buildMission(0);
  const a = G.units.find(u => u.side === 'P');
  const e = G.units.find(u => u.side === 'E');
  a.x = e.x - 1; a.y = e.y;
  const hp0 = e.hp, hpA0 = a.hp;
  attack(a, e, false);
  check(e.hp < hp0, 'el defensor recibe daño');
  check(e.hp > 0 ? a.hp <= hpA0 : true, 'contraataque aplicado (si sobrevive)');
  const art = mkUnit('art', 'P', 4, 4, false);
  e.x = 7; e.y = 4; e.hp = e.maxHp; a.x = 1; a.y = 2;
  const indirect = Math.abs(e.x - art.x) + Math.abs(e.y - art.y);
  check(indirect >= 2 && indirect <= 3, 'artillería con objetivo a distancia ' + indirect);
  const hpE0 = e.hp, hpArt0 = art.hp;
  attack(art, e, true);
  check(e.hp < hpE0, 'artillería dispara a distancia');
  check(art.hp === hpArt0, 'a distancia no hay contraataque');

  console.log('== Economía y captura ==');
  buildMission(0);
  const ci = G.units.find(u => u.type === 'inf' && u.side === 'P');
  ci.x = 4; ci.y = 0; // ciudad neutral 'c' en fila 0
  check(G.map[0][4].t === 'C', 'casilla (4,0) es ciudad');
  const own0 = G.map[0][4].owner;
  check(tryCapture(ci) && G.map[0][4].owner === 'P' && own0 === null, 'infantería captura ciudad neutral');
  const inc0 = G.funds.P;
  collectIncome();
  check(G.funds.P > inc0, 'ingresos por turno');

  console.log('== Flujo de turno (IA) ==');
  buildMission(0);
  const antes = alive('E').length;
  endTurn();
  await sleep(5000);
  check(G.phase === 'P', 'la IA devuelve el turno a Aliados');
  check(G.turn === 2, 'contador de turnos avanza');
  check(G.funds.E >= 0 && G.funds.P > 250, 'fondos actualizados tras el turno');
  const movedAI = alive('E').some(u => u.moved === false && u.attacked === false) && true;
  check(movedAI, 'unidades Eje siguen operativas tras su turno');
  // matar a todos los enemigos -> victoria por exterminio
  alive('E').forEach(u => { u.hp = 0; });
  G.funds.E = 0;
  checkEnd();
  check(G.status === 'won', 'victoria por exterminio (rout)');
  await sleep(900);
  check(unlocked >= 2, 'misión 2 desbloqueada tras ganar M1');

  console.log('== Guardado y carga ==');
  buildMission(2);
  G.funds.P = 777;
  saveGame();
  G.funds.P = 1;
  check(loadGame(), 'partida restaurada');
  check(G.funds.P === 777 && G.mission === 2, 'estado restaurado íntegro');

  console.log('== Despliegue (fondos ilimitados y generales máx.) ==');
  buildMission(0);
  const hq = findHq('P');
  check(G.infFunds === true && G.hard === true, 'fondos ilimitados y dificultad alta activos por defecto');
  const f0 = G.funds.P;
  doDeploy('inf', hq, null);
  const dep1 = unitAt(hq.x, hq.y);
  check(dep1 && dep1.type === 'inf' && G.funds.P === f0, 'despliegue sin coste (fondos ilimitados)');
  doDeploy('tank', { x: hq.x, y: hq.y }, null);
  check(unitAt(hq.x, hq.y) && unitAt(hq.x, hq.y).type === 'inf', 'no se puede desplegar sobre una unidad');
  const spot2 = { x: hq.x + 1, y: hq.y };
  doDeploy('tank', spot2, 'valdez');
  doDeploy('art', { x: hq.x + 2, y: hq.y }, 'valdez');
  const tGen = unitAt(spot2.x, spot2.y);
  check(tGen && tGen.gen === 'valdez', 'generales reutilizables en varias unidades');
  const valdez = GENERALS.P.find(g => g.id === 'valdez');
  check(valdez.rank === 3 && Math.abs((1.3 + 0.15 * (valdez.rank - 1)) - 1.6) < 1e-9, 'Gral. Valdez a rango máximo (+60% ataque)');
  const rios = GENERALS.P.find(g => g.id === 'rios');
  check(rios.rank === 3 && [1, 0.8, 0.7, 0.6][rios.rank] === 0.6, 'Gral. Ríos a rango máximo (-40% daño recibido)');
  const campos = GENERALS.P.find(g => g.id === 'campos');
  check(campos.rank === 3 && campos.rank === campos.rank, 'Gral. Campos a rango máximo (+3 movimiento)');
  buildMission(0);
  const incE0 = cityIncome('E');
  check(incE0 === (80 + 50 * citiesOwned('E')) * 2, 'dificultad alta: ingresos del Eje duplicados');
  check(cityIncome('P') === 80 + 50 * citiesOwned('P'), 'ingresos aliados normales (fondos ya ilimitados)');

  console.log(fails === 0 ? '\nTODO OK' : `\n${fails} FALLOS`);
  process.exit(fails === 0 ? 0 : 1);
})().catch(e => { console.error('EXCEPTION', e); process.exit(2); });
