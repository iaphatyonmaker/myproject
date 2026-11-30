'use strict';
/* Frente de Guerra 1942 — juego de estrategia por turnos (mecánicas clásicas de
   estrategia WW2: mapa por casillas, movimiento según terreno, asalto y contraataque,
   captura de ciudades, economía, despliegue de unidades y comandantes con bonos). */

/* ============================== DATOS ============================== */

const TER = {
  P: { name:'Llanura',  def:0,  cost:{foot:1, veh:1},  col:'#7d9b52' },
  F: { name:'Bosque',   def:25, cost:{foot:2, veh:2},  col:'#4e7a3a' },
  M: { name:'Montaña',  def:45, cost:{foot:3, veh:99}, col:'#8f8a7a' },
  C: { name:'Ciudad',   def:40, cost:{foot:1, veh:1},  col:'#9a8f78' },
  W: { name:'Agua',     def:0,  cost:{foot:99,veh:99}, col:'#3a6a9a' },
};

const UT = {
  inf:   { name:'Infantería',    cls:'soft', move:'foot', mv:3, hp:10, cost:100, rng:1,
           atk:{soft:5, hard:3},  desc:'Barata y capaz de capturar ciudades.' },
  at:    { name:'Antitanque',    cls:'soft', move:'foot', mv:2, hp:8,  cost:200, rng:1,
           atk:{soft:3, hard:9},  desc:'Especialista contra vehículos.' },
  recon: { name:'Reconocimiento',cls:'hard', move:'veh',  mv:6, hp:8,  cost:150, rng:1,
           atk:{soft:5, hard:4},  desc:'Rápido, ideal para tomar ciudades.' },
  tank:  { name:'Tanque',        cls:'hard', move:'veh',  mv:5, hp:10, cost:300, rng:1,
           atk:{soft:8, hard:7},  desc:'Golpe duro y gran movilidad.' },
  art:   { name:'Artillería',    cls:'hard', move:'veh',  mv:2, hp:8,  cost:250, rng:3, minRng:2,
           atk:{soft:8, hard:7},  desc:'Fuego indirecto. No puede disparar tras moverse.' },
  hq:    { name:'C. General',    cls:'soft', move:'foot', mv:2, hp:12, cost:0,   rng:1,
           atk:{soft:2, hard:1},  desc:'Protege tu base. Da fondos y permite desplegar.' },
};

const MAX_RANK = 3;
const GENERALS = {
  P: [
    { id:'valdez',  name:'Gral. Valdez',  bonus:'atk', rank:MAX_RANK },
    { id:'rios',    name:'Gral. Ríos',    bonus:'def', rank:MAX_RANK },
    { id:'campos',  name:'Gral. Campos',  bonus:'mov', rank:MAX_RANK },
  ],
  E: [
    { id:'kraus',   name:'Mariscal Kraus', bonus:'atk', rank:1 },
    { id:'hoffner', name:'Gral. Hoffner',  bonus:'def', rank:1 },
  ],
};
const genInfo = (side, id) => (GENERALS[side] || []).find(g => g.id === id) || null;
const genAtkMult = g => g ? 1.3 + 0.15 * (g.rank - 1) : 1;
const genDefMult = g => g ? [1, 0.8, 0.7, 0.6][g.rank] : 1;
const genMoveBonus = g => g ? g.rank : 0;
const genDesc = g => {
  if (!g) return '';
  if (g.bonus === 'atk') return `+${Math.round((genAtkMult(g) - 1) * 100)}% ataque (rango ${g.rank})`;
  if (g.bonus === 'def') return `-${Math.round((1 - genDefMult(g)) * 100)}% daño recibido (rango ${g.rank})`;
  return `+${genMoveBonus(g)} movimiento (rango ${g.rank})`;
};

const SIDE_NAME = { P:'Aliados', E:'Eje' };
const SIDE_COL  = { P:'#3b6fd4', E:'#b03a3a' };
const SIDE_DARK = { P:'#26447e', E:'#6d2626' };

/* Mapas: '.' llanura, 'f' bosque, 'm' montaña, 'c' ciudad neutral,
   'C' ciudad aliada, 'X' ciudad Eje, 'P' C.G. aliado, 'E' C.G. Eje, 'w' agua. */
const MISSIONS = [
  {
    name:'Operación Amanecer', short:'Escaramuza fronteriza',
    brief:'El enemigo ha cruzado la frontera. Destruye todas sus unidades para asegurar el sector.',
    win:'rout', fundsP:250, fundsE:200, aiFrugal:true,
    map: [
      'w...c...E.',
      '.Pf......X',
      '.P........',
      '..f..m..f.',
      '....mm....',
      '..f..m..f.',
      '..........',
      '.C......c.',
      'w...c.....',
    ],
    unitsP: [ ['inf',1,2], ['inf',2,5], ['inf',6,5], ['recon',1,7] ],
    unitsE: [ ['inf',8,2], ['inf',7,3], ['inf',9,7], ['at',8,7] ],
  },
  {
    name:'Defensa del Río', short:'Resiste 12 turnos',
    brief:'Una ofensiva enemiga masiva se acerca al río. Mantén tu Cuartel General en pie durante 12 turnos.',
    win:'survive', turnLimit:12, fundsP:300, fundsE:400,
    map: [
      'E.X..ww..c.',
      '.Xc..ww....',
      '.....ww..m.',
      '..f..ww.f..',
      '.Pf..ww....',
      '.Cf..ww....',
      '.....ww.c.C',
      '..f..ww..f.',
      'c....ww....',
    ],
    unitsP: [ ['inf',2,4], ['inf',2,5], ['inf',0,6], ['at',1,5], ['art',3,5] ],
    unitsE: [ ['inf',4,0], ['inf',4,1], ['inf',3,2], ['inf',3,1], ['tank',1,1], ['tank',9,1], ['art',2,0] ],
  },
  {
    name:'Contrataque', short:'Captura el C.G. enemigo',
    brief:'La ventana de oportunidad está abierta: avanza y captura el Cuartel General enemigo.',
    win:'hq', fundsP:400, fundsE:350,
    map: [
      'mm....E.X.m',
      'm..f...X..m',
      '.....f..c..',
      '..f...f....',
      '.P.......f.',
      '.C..c......',
      '....f...f..',
      'm..c....X.m',
      'mm...f..X.m',
    ],
    unitsP: [ ['inf',1,4], ['inf',2,5], ['tank',1,5], ['recon',2,4], ['art',2,6], ['at',0,4] ],
    unitsE: [ ['inf',8,1], ['inf',7,1], ['tank',9,0], ['tank',8,2], ['at',5,2], ['art',8,3], ['inf',3,7] ],
  },
  {
    name:'Bosque de Hierro', short:'Captura 5 ciudades',
    brief:'El control de la región depende de sus poblaciones. Captura 5 ciudades antes que el enemigo.',
    win:'cities', citiesGoal:5, fundsP:350, fundsE:350,
    map: [
      '..c...f...c.',
      '.Cf.f.ff..E.',
      '....f....c..',
      '.ff...ff.f..',
      'P...mm....f.',
      '.C..mm.c....',
      '.ff...ff..f.',
      '....f....c..',
      '.Xf.ff..c.X.',
      '..c...f.....',
    ],
    unitsP: [ ['inf',0,4], ['inf',1,5], ['recon',2,4], ['tank',1,3], ['art',2,5] ],
    unitsE: [ ['inf',10,1], ['inf',11,8], ['inf',9,8], ['tank',10,8], ['recon',11,1], ['art',9,1] ],
  },
  {
    name:'Batalla Decisiva', short:'Destruye el C.G. enemigo',
    brief:'La última gran batalla. Aplasta a las fuerzas enemigas y toma su Cuartel General.',
    win:'hq', fundsP:600, fundsE:600,
    map: [
      'E...X...c..m.',
      '.X...f..X....',
      '..f.....f..c.',
      '.c...ff......',
      '....mm...f...',
      '.P..mm..f....',
      'C.....f...c..',
      '..c..ff..X...',
      '....c..X..m..',
      'w...........E',
    ],
    unitsP: [ ['inf',0,4], ['inf',1,5], ['inf',1,6], ['tank',1,4], ['tank',2,6], ['art',2,5], ['at',0,6], ['recon',1,7] ],
    unitsE: [ ['inf',5,0], ['inf',8,1], ['inf',7,8], ['tank',10,1], ['tank',8,7], ['tank',12,0], ['art',4,3], ['art',10,6], ['at',5,3] ],
  },
];

/* ============================== ESTADO ============================== */

let G = null;                 // estado de la batalla actual
let unlocked = 1;             // misiones desbloqueadas (campaña)
let screen = 'menu';          // menu | missions | battle | help
let anims = [];               // animaciones activas
let floats = [];              // números de daño flotantes
let busy = false;             // bloquea input (IA ejecutando / animando)
let muted = false;
let lastSave = null;
let hardMode = true;          // dificultad alta: IA con ingresos dobles y generales de rango 2

const cv = document.getElementById('game');
const ctx = cv.getContext('2d');
const $ = id => document.getElementById(id);

/* ============================== SONIDO ============================== */

let AC = null;
function beep(freq, dur, type, vol) {
  if (muted) return;
  try {
    AC = AC || new (window.AudioContext || window.webkitAudioContext)();
    const o = AC.createOscillator(), g = AC.createGain();
    o.type = type || 'square'; o.frequency.value = freq;
    g.gain.value = vol || 0.05;
    o.connect(g); g.connect(AC.destination);
    o.start();
    g.gain.exponentialRampToValueAtTime(0.001, AC.currentTime + dur);
    o.stop(AC.currentTime + dur);
  } catch (e) { /* audio no disponible */ }
}
const sfx = {
  select: () => beep(660, .06, 'square', .03),
  move:   () => beep(440, .07, 'sine', .04),
  attack: () => { beep(180, .12, 'sawtooth', .06); setTimeout(() => beep(120, .15, 'sawtooth', .05), 60); },
  boom:   () => { beep(90, .25, 'sawtooth', .08); },
  capture:() => { beep(523, .1, 'triangle', .05); setTimeout(() => beep(784, .15, 'triangle', .05), 100); },
  win:    () => [0,150,300].forEach((d,i) => setTimeout(() => beep([523,659,784][i], .18, 'triangle', .06), d)),
  lose:   () => [0,180,360].forEach((d,i) => setTimeout(() => beep([392,330,262][i], .22, 'sine', .06), d)),
};

/* ============================== INICIO DE PARTIDA ============================== */

function buildMission(idx) {
  const M = MISSIONS[idx];
  const map = M.map.map(row => row.split('').map(ch => ({
    t: ch === '.' ? 'P' : (ch === 'P' || ch === 'E' || ch === 'C' || ch === 'X') ? 'C' : ch.toUpperCase(),
    owner: ch === 'P' || ch === 'C' ? 'P' : ch === 'E' || ch === 'X' ? 'E' : null,
    hq: ch === 'P' ? 'P' : ch === 'E' ? 'E' : null,
  })));
  const mk = (type, side, x, y) => ({
    id: 'u' + (mk.n++), type, side, x, y, hp: UT[type].hp, maxHp: UT[type].hp,
    stars: 0, kills: 0, gen: null, moved: false, attacked: false,
  });
  mk.n = 1;
  const units = [];
  M.unitsP.forEach(u => units.push(mk(u[0], 'P', u[1], u[2])));
  M.unitsE.forEach(u => units.push(mk(u[0], 'E', u[1], u[2])));
  G = {
    mission: idx, turn: 1, phase: 'P',
    funds: { P: M.fundsP, E: Math.round(M.fundsE * (hardMode ? 1.5 : 1)) },
    infFunds: true,
    hard: hardMode,
    map, units, status: 'playing',
    selected: null, reach: null, targets: null, deployTile: null,
  };
  screen = 'battle';
  hideOverlay();
  $('hud').style.display = 'flex';
  $('info').style.display = 'block';
  layout();
  showHint('Toca una unidad propia para moverla y atacar.');
  addLog(`— Misión ${idx + 1}: ${M.name} —`);
  $('btnFin').disabled = false;
  saveGame();
  updateHud();
}

const mapW = () => G.map[0].length;
const mapH = () => G.map.length;
const terAt = (x, y) => TER[G.map[y][x].t];
const unitAt = (x, y) => G.units.find(u => u.hp > 0 && u.x === x && u.y === y);
const cityIncome = side => {
  let n = 0;
  for (const row of G.map) for (const c of row) if (c.t === 'C' && c.owner === side) n++;
  return (80 + 50 * n) * (side === 'E' && G.hard ? 2 : 1);
};
const citiesOwned = side => {
  let n = 0;
  for (const row of G.map) for (const c of row) if (c.t === 'C' && c.owner === side) n++;
  return n;
};
const alive = side => G.units.filter(u => u.side === side && u.hp > 0);
const hasGen = side => GENERALS[side].length > 0;
const genLeading = (side, gid) => alive(side).some(u => u.gen === gid);

/* ============================== MOVIMIENTO ============================== */

function moveCost(u, x, y) {
  const t = terAt(x, y);
  return t.cost[UT[u.type].move];
}

function reachableTiles(u) {
  const mv = UT[u.type].mv + (u.gen && genInfo(u.side, u.gen).bonus === 'mov' ? genMoveBonus(genInfo(u.side, u.gen)) : 0);
  const stop = {}; // casillas donde puede terminar el movimiento
  stop[u.y * mapW() + u.x] = 0;
  const dist = {}; // coste de tránsito (se puede atravesar aliados)
  dist[u.y * mapW() + u.x] = 0;
  const q = [[u.x, u.y, 0]];
  while (q.length) {
    q.sort((a, b) => a[2] - b[2]);
    const [cx, cy, cd] = q.shift();
    if (cd > dist[cy * mapW() + cx]) continue;
    for (const [dx, dy] of [[1,0],[-1,0],[0,1],[0,-1]]) {
      const nx = cx + dx, ny = cy + dy;
      if (nx < 0 || ny < 0 || nx >= mapW() || ny >= mapH()) continue;
      const occ = unitAt(nx, ny);
      if (occ && occ.side !== u.side) continue;
      const c = moveCost(u, nx, ny);
      if (c >= 99) continue;
      const nd = cd + c;
      if (nd > mv) continue;
      const k = ny * mapW() + nx;
      if (dist[k] === undefined || nd < dist[k]) {
        dist[k] = nd;
        if (!occ) stop[k] = nd;
        q.push([nx, ny, nd]);
      }
    }
  }
  return stop; // incluye casilla de origen (0)
}

function distMapTo(tx, ty, moveKind) {
  const dist = {};
  dist[ty * mapW() + tx] = 0;
  const q = [[tx, ty, 0]];
  while (q.length) {
    q.sort((a, b) => a[2] - b[2]);
    const [cx, cy, cd] = q.shift();
    if (cd > dist[cy * mapW() + cx]) continue;
    for (const [dx, dy] of [[1,0],[-1,0],[0,1],[0,-1]]) {
      const nx = cx + dx, ny = cy + dy;
      if (nx < 0 || ny < 0 || nx >= mapW() || ny >= mapH()) continue;
      const c = TER[G.map[ny][nx].t].cost[moveKind];
      if (c >= 99) continue;
      const nd = cd + c;
      const k = ny * mapW() + nx;
      if (dist[k] === undefined || nd < dist[k]) {
        dist[k] = nd;
        q.push([nx, ny, nd]);
      }
    }
  }
  return dist;
}

/* ============================== COMBATE ============================== */

function inRange(u, tx, ty, moved) {
  const t = UT[u.type];
  const d = Math.abs(u.x - tx) + Math.abs(u.y - ty);
  if (t.minRng) {
    if (moved) return false;
    return d >= t.minRng && d <= t.rng;
  }
  return d <= t.rng;
}

function calcDamage(att, def, defTile) {
  const spec = UT[att.type];
  let base = spec.atk[UT[def.type].cls];
  base *= att.hp / att.maxHp;
  base *= 1 + 0.15 * att.stars;
  if (att.gen && genInfo(att.side, att.gen).bonus === 'atk') base *= genAtkMult(genInfo(att.side, att.gen));
  let mit = 1 - terAt(def.x, def.y).def / 100;
  if (def.gen && genInfo(def.side, def.gen).bonus === 'def') mit *= genDefMult(genInfo(def.side, def.gen));
  const dmg = Math.max(1, Math.round(base * mit * (0.9 + Math.random() * 0.2)));
  return Math.min(dmg, def.hp);
}

function attack(att, def, indirect) {
  const dmg = calcDamage(att, def);
  def.hp -= dmg;
  addFloat(def.x, def.y, '-' + dmg, '#ff9d6a');
  addLog(`${SIDE_NAME[att.side]}: ${UT[att.type].name} asalta a ${UT[def.type].name} (${dmg}).`);
  sfx.attack();
  if (def.hp <= 0) {
    def.hp = 0;
    att.kills++;
    att.stars = Math.min(3, Math.floor(att.kills));
    if (def.gen) addLog(`☠️ Ha caído ${genInfo(def.side, def.gen).name}.`);
    addLog(`☠️ ${UT[def.type].name} de ${SIDE_NAME[def.side]} destruido.`);
    sfx.boom();
  } else if (!indirect && !UT[att.type].minRng && !UT[def.type].minRng &&
             Math.abs(att.x - def.x) + Math.abs(att.y - def.y) === 1) {
    const cdmg = Math.max(1, Math.round(calcDamage(def, att) * 0.55));
    att.hp -= cdmg;
    addFloat(att.x, att.y, '-' + cdmg, '#9db4ff');
    if (att.hp <= 0) {
      att.hp = 0;
      def.kills++;
      def.stars = Math.min(3, Math.floor(def.kills));
      addLog(`☠️ ${UT[att.type].name} de ${SIDE_NAME[att.side]} destruido en el contraataque.`);
      sfx.boom();
    }
  }
  att.attacked = true;
  att.moved = true;
}

/* ============================== CAPTURA Y ECONOMÍA ============================== */

function tryCapture(u) {
  const c = G.map[u.y][u.x];
  if (u.type === 'inf' && c.t === 'C' && c.owner !== u.side) {
    const wasHq = c.hq;
    c.owner = u.side;
    addLog(`🚩 ${SIDE_NAME[u.side]} captura ${wasHq ? 'el Cuartel General' : 'una ciudad'} (${u.x},${u.y}).`);
    sfx.capture();
    checkEnd();
    return true;
  }
  return false;
}

function collectIncome() {
  for (const side of ['P', 'E']) {
    const inc = cityIncome(side);
    G.funds[side] += inc;
  }
}

/* ============================== FIN DE PARTIDA ============================== */

function missionWin() {
  const M = MISSIONS[G.mission];
  if (G.status !== 'playing') return false;
  if (M.win === 'rout') {
    return alive('E').length === 0;
  }
  if (M.win === 'survive') {
    return G.turn > M.turnLimit;
  }
  if (M.win === 'cities') {
    return citiesOwned('P') >= (M.citiesGoal || 5);
  }
  if (M.win === 'hq') {
    const ehq = findHq('E');
    if (ehq && G.map[ehq.y][ehq.x].owner === 'P') return true;
  }
  return false;
}

function missionLose() {
  const M = MISSIONS[G.mission];
  if (G.status !== 'playing') return false;
  const phq = findHq('P');
  if (phq && G.map[phq.y][phq.x].owner === 'E') return true;
  if (!G.infFunds && alive('P').length === 0 && G.funds.P < 100) return true;
  return false;
}

function findHq(side) {
  for (let y = 0; y < mapH(); y++)
    for (let x = 0; x < mapW(); x++)
      if (G.map[y][x].hq === side) return { x, y };
  return null;
}

function checkEnd() {
  if (G.status !== 'playing') return;
  if (missionWin()) { G.status = 'won'; endGame(true); }
  else if (missionLose()) { G.status = 'lost'; endGame(false); }
}

function endGame(won) {
  busy = true;
  setTimeout(() => {
    busy = false;
    if (won) {
      if (G.mission + 1 > unlocked - 1) unlocked = Math.min(MISSIONS.length, G.mission + 2);
      localStorage.setItem('wfp_unlocked', unlocked);
      sfx.win();
    } else sfx.lose();
    clearSave();
    showEndScreen(won);
  }, 700);
}

/* ============================== TURNOS ============================== */

function endTurn() {
  if (busy || G.status !== 'playing') return;
  deselect();
  if (G.phase === 'P') {
    G.phase = 'E';
    $('btnFin').disabled = true;
    addLog('— Turno del Eje —');
    runAI();
  } else {
    G.turn++;
    G.phase = 'P';
    collectIncome();
    for (const u of G.units) { u.moved = false; u.attacked = false; }
    addLog(`— Turno ${G.turn}: Aliados —`);
    saveGame();
    updateHud();
    checkEnd();
  }
}

/* ============================== IA ENEMIGA ============================== */

function runAI() {
  busy = true;
  const acts = [];
  const M = MISSIONS[G.mission];

  // Despliegue enemigo
  let aiFunds = G.funds.E;
  const deploySpots = [];
  const ehq = findHq('E');
  if (ehq && !unitAt(ehq.x, ehq.y)) deploySpots.push(ehq);
  for (let y = 0; y < mapH(); y++)
    for (let x = 0; x < mapW(); x++) {
      const c = G.map[y][x];
      if (c.t === 'C' && c.owner === 'E' && !c.hq && !unitAt(x, y)) deploySpots.push({ x, y });
    }
  const menu = (G.hard || !M.aiFrugal) ? ['tank', 'art', 'inf', 'at', 'recon'] : ['inf', 'at'];
  const maxDeploys = G.hard ? 2 : 1;
  for (const spot of deploySpots.slice(0, maxDeploys)) {
    for (const type of menu) {
      if (aiFunds >= UT[type].cost) {
        acts.push({ kind: 'deploy', type, x: spot.x, y: spot.y });
        aiFunds -= UT[type].cost;
        break;
      }
    }
  }

  // Acciones de unidades
  for (const u of alive('E')) {
    const plan = planAIUnit(u);
    if (plan) acts.push(plan);
  }

  let i = 0;
  const step = () => {
    if (i >= acts.length) {
      busy = false;
      G.funds.E = aiFunds;
      for (const u of G.units) { u.moved = false; u.attacked = false; }
      G.phase = 'P';
      G.turn++;
      collectIncome();
      addLog(`— Turno ${G.turn}: Aliados —`);
      updateHud();
      $('btnFin').disabled = false;
      saveGame();
      checkEnd();
      return;
    }
    const a = acts[i++];
    if (a.kind === 'deploy') {
      if (!unitAt(a.x, a.y) && G.funds.E >= UT[a.type].cost) {
        const gen = hasGen('E') && (a.type === 'tank' || a.type === 'art');
        const u = mkUnit(a.type, 'E', a.x, a.y, gen);
        G.funds.E -= UT[a.type].cost;
        addLog(`⚠️ El Eje despliega ${UT[a.type].name}${u.gen ? ' con ' + genInfo('E', u.gen).name : ''}.`);
        updateHud();
      }
      setTimeout(step, 200);
    } else if (a.kind === 'attack') {
      const att = G.units.find(v => v.id === a.id);
      const def = G.units.find(v => v.id === a.target);
      if (att && def && att.hp > 0 && def.hp > 0) {
        const doAttack = () => {
          if (def.hp > 0 && att.hp > 0 && inRange(att, def.x, def.y, att.moved)) {
            attack(att, def, !!a.indirect);
            updateHud();
            checkEnd();
            if (G.status !== 'playing') { busy = false; return; }
          }
          setTimeout(step, 380);
        };
        if ((a.x !== att.x || a.y !== att.y) && !unitAt(a.x, a.y)) {
          addAnim(att, a.x, a.y, () => { att.x = a.x; att.y = a.y; att.moved = true; doAttack(); });
        } else {
          doAttack();
        }
        return;
      }
      setTimeout(step, 380);
    } else if (a.kind === 'move') {
      const u = G.units.find(v => v.id === a.id);
      if (u && u.hp > 0 && !unitAt(a.x, a.y)) {
        addAnim(u, a.x, a.y, () => {
          u.x = a.x; u.y = a.y; u.moved = true;
          tryCapture(u);
          updateHud();
          checkEnd();
          if (G.status !== 'playing') { busy = false; return; }
          setTimeout(step, 180);
        });
        return;
      }
      setTimeout(step, 100);
    } else {
      setTimeout(step, 100);
    }
  };
  setTimeout(step, 350);
}

function mkUnit(type, side, x, y, withGen) {
  const u = {
    id: 'u' + (mkUnit.n++), type, side, x, y, hp: UT[type].hp, maxHp: UT[type].hp,
    stars: 0, kills: 0, gen: null, moved: false, attacked: false,
  };
  if (withGen && hasGen(side)) {
    const free = GENERALS[side].find(g => !genLeading(side, g.id));
    if (free) u.gen = free.id;
  }
  G.units.push(u);
  return u;
}
mkUnit.n = 1000;

function planAIUnit(u) {
  const spec = UT[u.type];
  const reach = reachableTiles(u);
  const players = alive('P');
  if (!players.length) return null;

  let best = null, bestScore = -1e9;
  for (const k of Object.keys(reach)) {
    const x = k % mapW(), y = Math.floor(k / mapW());
    for (const e of players) {
      const d = Math.abs(e.x - x) + Math.abs(e.y - y);
      let shootable = false;
      if (spec.minRng) shootable = !reach[k] && d >= spec.minRng && d <= spec.rng && u.x === x && u.y === y;
      else shootable = d <= spec.rng;
      if (!shootable) continue;
      const ghost = { ...u, x, y };
      const dmg = calcDamage(ghost, e);
      const risk = (spec.minRng ? 0 : Math.max(1, Math.round(calcDamage(e, ghost) * 0.55)));
      const score = dmg * 2 - risk + (e.hp - dmg <= 0 ? 6 : 0) + (UT[e.type].cost / 100);
      if (score > bestScore) { bestScore = score; best = { kind:'attack', id:u.id, target:e.id, x, y, indirect:!!spec.minRng }; }
    }
  }
  if (best && bestScore > 0) {
    // quedarse quieto si ya está a rango
    if (best.x === u.x && best.y === u.y) return best;
    const spec2 = UT[u.type];
    if (spec2.minRng) return null; // artillería no puede mover y disparar
    return best;
  }

  // sin objetivo alcanzable: avanzar hacia el objetivo más cercano
  let targets = players.map(p => ({ x: p.x, y: p.y }));
  if (u.type === 'inf' || Math.random() < 0.35) {
    for (let y = 0; y < mapH(); y++)
      for (let x = 0; x < mapW(); x++) {
        const c = G.map[y][x];
        if (c.t === 'C' && c.owner !== 'E') targets.push({ x, y, city:true });
      }
  }
  if (!targets.length) return { kind:'wait', id:u.id };

  let bestMove = null, bestDist = 1e9;
  const dists = targets.map(t => distMapTo(t.x, t.y, spec.move));
  for (const k of Object.keys(reach)) {
    const x = k % mapW(), y = Math.floor(k / mapW());
    let d = 1e9;
    dists.forEach(dm => { if (dm[y * mapW() + x] !== undefined) d = Math.min(d, dm[y * mapW() + x]); });
    if (d < bestDist) { bestDist = d; bestMove = { x, y }; }
  }
  if (!bestMove || (bestMove.x === u.x && bestMove.y === u.y)) return { kind:'wait', id:u.id };
  return { kind:'move', id:u.id, x:bestMove.x, y:bestMove.y };
}

/* ============================== ANIMACIONES ============================== */

function addAnim(unit, tx, ty, done) {
  const a = { unit, fx: unit.x, fy: unit.y, tx, ty, t0: performance.now(), dur: 220, done };
  anims.push(a);
  setTimeout(() => {
    const i = anims.indexOf(a);
    if (i >= 0) { anims.splice(i, 1); if (a.done) a.done(); }
  }, a.dur + 60);
}

function addFloat(x, y, text, col) {
  floats.push({ x, y, text, col, t0: performance.now() });
}

/* ============================== SELECCIÓN Y ACCIONES DEL JUGADOR ============================== */

function selectUnit(u) {
  G.selected = u.id;
  G.mode = 'move';
  G.reach = reachableTiles(u);
  G.targets = new Set(adjacentFoes(u).map(f => f.id));
  sfx.select();
  showUnitInfo(u);
  $('actionBar').style.display = 'flex';
}

function deselect() {
  G.selected = null;
  G.mode = null;
  G.reach = null;
  G.targets = null;
  G.deployTile = null;
  $('actionBar').style.display = 'none';
}

function confirmMove(x, y) {
  const u = G.units.find(v => v.id === G.selected);
  if (!u) return;
  busy = true;
  deselectSoft();
  addAnim(u, x, y, () => {
    u.x = x; u.y = y; u.moved = true;
    sfx.move();
    tryCapture(u);
    updateHud();
    checkEnd();
    if (G.status !== 'playing') { busy = false; return; }
    // modo ataque
    const foes = adjacentFoes(u);
    if (foes.length && !u.attacked) {
      G.selected = u.id;
      G.mode = 'attack';
      G.targets = new Set(foes.map(f => f.id));
      G.reach = null;
      showAttackInfo(u);
      $('actionBar').style.display = 'flex';
    } else {
      u.attacked = true; // sin objetivos: termina su activación
      deselect();
      showTileHint();
    }
    busy = false;
  });
}

function deselectSoft() {
  G.reach = null;
  G.targets = null;
  $('actionBar').style.display = 'none';
}

function adjacentFoes(u) {
  const res = [];
  const spec = UT[u.type];
  for (const e of G.units) {
    if (e.side === u.side || e.hp <= 0) continue;
    const d = Math.abs(e.x - u.x) + Math.abs(e.y - u.y);
    if (spec.minRng) {
      if (u.moved) continue;
      if (d >= spec.minRng && d <= spec.rng) res.push(e);
    } else if (d <= spec.rng) res.push(e);
  }
  return res;
}

function playerAttack(defId) {
  const att = G.units.find(v => v.id === G.selected);
  const def = G.units.find(v => v.id === defId);
  if (!att || !def) return;
  busy = true;
  deselectSoft();
  attack(att, def, !!UT[att.type].minRng);
  updateHud();
  setTimeout(() => {
    checkEnd();
    if (G.status === 'playing') showTileHint();
    deselect();
    busy = false;
  }, 350);
}

function waitUnit() {
  const u = G.units.find(v => v.id === G.selected);
  if (u) { u.moved = true; u.attacked = true; }
  deselect();
  showTileHint();
}

/* Despliegue del jugador */
function openDeploy(x, y) {
  G.deployTile = { x, y };
  const types = ['inf', 'recon', 'at', 'art', 'tank'];
  let html = `<div class="panel"><h2>Desplegar unidad</h2>
    <p class="sub">Fondos: <span class="cost">∞ ilimitados</span> — selecciona una unidad para (${x},${y}).</p>
    <div class="unitgrid">`;
  for (const t of types) {
    const s = UT[t];
    html += `<button class="btn unit-btn" data-deploy="${t}">
      <span>${s.name}</span>
      <small>HP ${s.hp} · Mov ${s.mv} · Atq ${s.atk.soft}/${s.atk.hard}</small>
    </button>`;
  }
  html += `</div><div class="menu"><button class="btn ghost" id="depClose">Cerrar</button></div></div>`;
  showOverlay(html);
  $('depClose').onclick = () => { hideOverlay(); G.deployTile = null; };
  document.querySelectorAll('[data-deploy]').forEach(b => {
    b.onclick = () => {
      const t = b.getAttribute('data-deploy');
      hideOverlay();
      chooseGeneral(t, G.deployTile);
    };
  });
}

function chooseGeneral(type, tile) {
  const gens = GENERALS.P;
  let html = `<div class="panel"><h2>Asignar comandante</h2>
    <p class="sub">Todos tus comandantes están desbloqueados al rango máximo. Elige quién lidera la unidad.</p><div class="menu">`;
  for (const g of gens) {
    html += `<button class="btn" data-gen="${g.id}">${g.name} <small style="font-weight:400">(${genDesc(g)})</small></button>`;
  }
  html += `<button class="btn ghost" data-gen="">Sin comandante</button>
    <button class="btn ghost" id="genCancel">Cancelar</button></div></div>`;
  showOverlay(html);
  document.querySelectorAll('[data-gen]').forEach(b => {
    b.onclick = () => {
      const gid = b.getAttribute('data-gen');
      hideOverlay();
      doDeploy(type, tile, gid || null);
    };
  });
  $('genCancel').onclick = () => { hideOverlay(); openDeploy(tile.x, tile.y); };
}

function doDeploy(type, tile, genId) {
  if (!tile || unitAt(tile.x, tile.y)) return;
  const u = mkUnit(type, 'P', tile.x, tile.y, false);
  if (genId && GENERALS.P.some(g => g.id === genId)) u.gen = genId;
  addLog(`Despliegue aliado: ${UT[type].name}${u.gen ? ' con ' + genInfo('P', u.gen).name : ''}.`);
  sfx.move();
  G.deployTile = null;
  updateHud();
  saveGame();
  showTileHint();
}

/* ============================== INPUT ============================== */

function tileFromEvent(ev) {
  const r = cv.getBoundingClientRect();
  const px = ev.clientX - r.left, py = ev.clientY - r.top;
  return { x: Math.floor(px / view.tile - view.ox), y: Math.floor(py / view.tile - view.oy) };
}

cv.addEventListener('pointerup', ev => {
  if (screen !== 'battle' || busy || !G || G.status !== 'playing' || G.phase !== 'P') return;
  const { x, y } = tileFromEvent(ev);
  if (x < 0 || y < 0 || x >= mapW() || y >= mapH()) return;
  handleClick(x, y);
});

function handleClick(x, y) {
  const u = unitAt(x, y);
  const sel = G.selected ? G.units.find(v => v.id === G.selected) : null;

  // atacar objetivo marcado
  if (sel && G.targets && G.targets.has(u && u.id) && u.side === 'E') {
    playerAttack(u.id);
    return;
  }
  // mover a casilla alcanzable
  if (sel && G.mode === 'move' && G.reach && G.reach[y * mapW() + x] !== undefined && !u) {
    confirmMove(x, y);
    return;
  }
  // seleccionar unidad propia sin activar
  if (u && u.side === 'P' && !u.moved) {
    selectUnit(u);
    return;
  }
  // desplegar en ciudad propia vacía
  const c = G.map[y][x];
  if (!u && c.t === 'C' && c.owner === 'P') {
    deselect();
    openDeploy(x, y);
    return;
  }
  deselect();
  showTileInfo(x, y);
}

/* ============================== HUD E INFO ============================== */

function updateHud() {
  if (!G) return;
  const lim = MISSIONS[G.mission].turnLimit;
  $('hudTurno').textContent = lim ? `T${G.turn}/${lim}` : 'T' + G.turn;
  $('hudFondos').textContent = G.infFunds ? '∞' : G.funds.P;
  $('hudIngresos').textContent = G.infFunds ? '∞' : cityIncome('P');
  $('hudCiudades').textContent = citiesOwned('P') + '/' + totalCities();
  $('hudMision').textContent = `M${G.mission + 1} ${MISSIONS[G.mission].name}`;
}

function totalCities() {
  let n = 0;
  for (const row of G.map) for (const c of row) if (c.t === 'C') n++;
  return n;
}

function unitBadge(u) {
  let b = `${SIDE_NAME[u.side]} · ${UT[u.type].name}`;
  if (u.gen) b += ` · ${genInfo(u.side, u.gen).name}`;
  return b;
}

function showUnitInfo(u) {
  const s = UT[u.type];
  const m = s.minRng ? `${s.minRng}-${s.rng}` : `${s.rng}`;
  $('info').innerHTML =
    `<div class="row"><span class="title">${s.name}${u.gen ? ' — ' + genInfo(u.side, u.gen).name : ''}</span>
     <span>HP ${u.hp}/${u.maxHp}</span><span>Mov ${s.mv}</span><span>Atq ${s.atk.soft}/${s.atk.hard}</span>
     <span>Alcance ${m}</span></div>
    <div class="hint">${u.stars ? 'Veterano ' + '★'.repeat(u.stars) + ' · ' : ''}${s.desc} Toca una casilla verde para mover; en rojo, para atacar.</div>`;
}

function showAttackInfo(u) {
  $('info').innerHTML =
    `<div class="row"><span class="title">${UT[u.type].name} — ¡listo para el asalto!</span></div>
     <div class="hint">Toca un enemigo resaltado para atacar, o "Esperar" para terminar.</div>`;
}

function showTileInfo(x, y) {
  const c = G.map[y][x];
  const t = TER[c.t];
  let s = `<div class="row"><span class="title">${t.name} (${x},${y})</span><span>Defensa +${t.def}%</span>`;
  if (c.t === 'C') {
    s += `<span>${c.hq ? 'Cuartel General ' : 'Ciudad '}`;
    s += c.owner ? `<span class="flag-${c.owner}">${SIDE_NAME[c.owner]}</span>` : 'neutral';
    s += `</span>`;
  }
  s += `</div><div class="hint">Coste de movimiento: a pie ${t.cost.foot}, vehículos ${t.cost.veh >= 99 ? 'imposible' : t.cost.veh}.</div>`;
  $('info').innerHTML = s;
}

function showTileHint() {
  $('info').innerHTML =
    `<div class="hint">Toca una unidad propia (azul) para actuar, o una ciudad propia para desplegar tropas.</div>`;
}

function showHint(t) {
  $('info').innerHTML = `<div class="hint">${t}</div>`;
}

function addLog(text) {
  const el = document.createElement('div');
  el.textContent = text;
  const log = $('log');
  log.appendChild(el);
  while (log.children.length > 4) log.removeChild(log.firstChild);
  setTimeout(() => { if (el.parentNode) el.parentNode.removeChild(el); }, 4200);
}

/* ============================== RENDER ============================== */

const view = { tile: 48, ox: 0, oy: 0, w: 0, h: 0 };

function resize() {
  const dpr = Math.min(2, window.devicePixelRatio || 1);
  cv.width = Math.floor(window.innerWidth * dpr);
  cv.height = Math.floor(window.innerHeight * dpr);
  cv.style.width = window.innerWidth + 'px';
  cv.style.height = window.innerHeight + 'px';
  ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
  view.w = window.innerWidth;
  view.h = window.innerHeight;
  layout();
}

function layout() {
  if (!G) return;
  const top = 44, bottom = 56;
  const tw = (view.w - 8) / mapW();
  const th = (view.h - top - bottom) / mapH();
  view.tile = Math.max(22, Math.min(72, Math.min(tw, th)));
  view.ox = (view.w - mapW() * view.tile) / 2 / view.tile;
  view.oy = (view.h - top - bottom - mapH() * view.tile) / 2 / view.tile + (top / view.tile);
}

window.addEventListener('resize', resize);

function draw(ts) {
  requestAnimationFrame(draw);
  if (screen !== 'battle' || !G) return;
  // animar movimiento
  for (let i = anims.length - 1; i >= 0; i--) {
    const a = anims[i];
    const p = Math.min(1, (ts - a.t0) / a.dur);
    if (p >= 1) { anims.splice(i, 1); a.done && a.done(); }
  }
  ctx.fillStyle = '#1a2016';
  ctx.fillRect(0, 0, view.w, view.h);
  const T = view.tile, OX = view.ox * T, OY = view.oy * T;

  for (let y = 0; y < mapH(); y++) {
    for (let x = 0; x < mapW(); x++) {
      const px = OX + x * T, py = OY + y * T;
      const c = G.map[y][x];
      ctx.fillStyle = TER[c.t].col;
      ctx.fillRect(px, py, T, T);
      // textura simple
      ctx.fillStyle = 'rgba(0,0,0,0.08)';
      if ((x + y) % 2 === 0) ctx.fillRect(px, py, T, T);
      // detalles de terreno
      if (c.t === 'F') drawTree(px, py, T);
      if (c.t === 'M') drawMountain(px, py, T);
      if (c.t === 'W') drawWave(px, py, T);
      if (c.t === 'C') drawCity(px, py, T, c);
      // rejilla
      ctx.strokeStyle = 'rgba(0,0,0,0.18)';
      ctx.strokeRect(px + .5, py + .5, T - 1, T - 1);
    }
  }

  // resaltados
  if (G.selected && G.mode === 'move' && G.reach) {
    ctx.fillStyle = 'rgba(120,220,120,0.30)';
    for (const k of Object.keys(G.reach)) {
      if (G.reach[k] === 0) continue;
      const x = k % mapW(), y = Math.floor(k / mapW());
      ctx.fillRect(OX + x * T + 3, OY + y * T + 3, T - 6, T - 6);
    }
  }
  if (G.selected && G.mode === 'attack' && G.targets) {
    for (const id of G.targets) {
      const e = G.units.find(v => v.id === id);
      if (!e || e.hp <= 0) continue;
      ctx.strokeStyle = '#ff5340';
      ctx.lineWidth = 3;
      ctx.strokeRect(OX + e.x * T + 2, OY + e.y * T + 2, T - 4, T - 4);
      ctx.lineWidth = 1;
    }
  }
  if (G.deployTile) {
    ctx.strokeStyle = '#f0d98c';
    ctx.lineWidth = 3;
    ctx.strokeRect(OX + G.deployTile.x * T + 2, OY + G.deployTile.y * T + 2, T - 4, T - 4);
    ctx.lineWidth = 1;
  }

  // unidades
  for (const u of G.units) {
    if (u.hp <= 0) continue;
    const a = anims.find(an => an.unit === u);
    let ux = u.x, uy = u.y;
    if (a) {
      const p = Math.min(1, (ts - a.t0) / a.dur);
      ux = a.fx + (a.tx - a.fx) * p;
      uy = a.fy + (a.ty - a.fy) * p;
    }
    drawUnit(u, OX + ux * T, OY + uy * T, T, G.selected === u.id);
  }

  // números flotantes
  for (let i = floats.length - 1; i >= 0; i--) {
    const f = floats[i];
    const p = (ts - f.t0) / 900;
    if (p >= 1) { floats.splice(i, 1); continue; }
    ctx.globalAlpha = 1 - p;
    ctx.fillStyle = f.col;
    ctx.font = `bold ${Math.round(T * 0.38)}px sans-serif`;
    ctx.textAlign = 'center';
    ctx.fillText(f.text, OX + (f.x + .5) * T, OY + f.y * T - p * T * 0.7);
    ctx.globalAlpha = 1;
  }

  if (G.status !== 'playing') {
    ctx.fillStyle = 'rgba(0,0,0,0.45)';
    ctx.fillRect(0, 0, view.w, view.h);
  }
}

function drawTree(px, py, T) {
  ctx.fillStyle = '#3a5c2c';
  ctx.beginPath();
  ctx.arc(px + T * .35, py + T * .45, T * .16, 0, 7);
  ctx.arc(px + T * .62, py + T * .55, T * .19, 0, 7);
  ctx.fill();
}

function drawMountain(px, py, T) {
  ctx.fillStyle = '#6e695c';
  ctx.beginPath();
  ctx.moveTo(px + T * .12, py + T * .82);
  ctx.lineTo(px + T * .45, py + T * .25);
  ctx.lineTo(px + T * .78, py + T * .82);
  ctx.closePath();
  ctx.fill();
  ctx.fillStyle = '#e8e4da';
  ctx.beginPath();
  ctx.moveTo(px + T * .38, py + T * .40);
  ctx.lineTo(px + T * .45, py + T * .25);
  ctx.lineTo(px + T * .52, py + T * .40);
  ctx.closePath();
  ctx.fill();
}

function drawWave(px, py, T) {
  ctx.strokeStyle = 'rgba(255,255,255,0.35)';
  ctx.lineWidth = 2;
  ctx.beginPath();
  ctx.moveTo(px + T * .15, py + T * .45);
  ctx.quadraticCurveTo(px + T * .32, py + T * .35, px + T * .5, py + T * .45);
  ctx.quadraticCurveTo(px + T * .68, py + T * .55, px + T * .85, py + T * .45);
  ctx.stroke();
  ctx.lineWidth = 1;
}

function drawCity(px, py, T, c) {
  ctx.fillStyle = '#6b6357';
  const bw = T * .26, bh = T * .34;
  ctx.fillRect(px + T * .14, py + T * .52 - bh, bw, bh);
  ctx.fillRect(px + T * .44, py + T * .55 - bh * 1.25, bw, bh * 1.25);
  ctx.fillRect(px + T * .72, py + T * .52 - bh * .8, bw * .9, bh * .8);
  if (c.hq) {
    ctx.fillStyle = '#d8b23a';
    ctx.fillRect(px + T * .47, py + T * .08, T * .05, T * .3);
    ctx.fillRect(px + T * .52, py + T * .10, T * .18, T * .12);
  }
  if (c.owner) {
    ctx.fillStyle = SIDE_COL[c.owner];
    ctx.fillRect(px + 2, py + T - 5, T - 4, 3);
    ctx.fillRect(px + 2, py + 2, 3, T - 4);
  }
}

function drawUnit(u, px, py, T, selected) {
  const pad = T * .12, w = T - pad * 2, h = T * .62;
  const top = py + (T - h) / 2 - T * .06;
  // sombra base
  ctx.fillStyle = 'rgba(0,0,0,0.35)';
  ctx.fillRect(px + pad + 2, top + h - 2, w, 4);
  // cuerpo
  ctx.fillStyle = SIDE_COL[u.side];
  ctx.fillRect(px + pad, top, w, h);
  ctx.strokeStyle = selected ? '#f0d98c' : 'rgba(0,0,0,0.5)';
  ctx.lineWidth = selected ? 3 : 1;
  ctx.strokeRect(px + pad, top, w, h);
  ctx.lineWidth = 1;
  // símbolo OTAN estilizado
  ctx.strokeStyle = '#ffffff';
  ctx.lineWidth = Math.max(2, T * .05);
  const cx = px + pad + w / 2, cy = top + h / 2, r = w * .30;
  if (u.type === 'inf') {
    ctx.beginPath();
    ctx.moveTo(cx - r, cy - r); ctx.lineTo(cx + r, cy + r);
    ctx.moveTo(cx + r, cy - r); ctx.lineTo(cx - r, cy + r);
    ctx.stroke();
  } else if (u.type === 'tank') {
    ctx.beginPath();
    ctx.ellipse(cx, cy, r * 1.15, r * .7, 0, 0, 7);
    ctx.stroke();
  } else if (u.type === 'art') {
    ctx.fillStyle = '#ffffff';
    ctx.beginPath();
    ctx.arc(cx, cy, r * .45, 0, 7);
    ctx.fill();
    ctx.fillStyle = SIDE_COL[u.side];
  } else if (u.type === 'recon') {
    ctx.beginPath();
    ctx.moveTo(cx - r, cy + r * .8); ctx.lineTo(cx + r, cy - r * .8);
    ctx.stroke();
  } else if (u.type === 'at') {
    ctx.beginPath();
    ctx.moveTo(cx - r, cy + r * .7); ctx.lineTo(cx, cy - r * .7); ctx.lineTo(cx + r, cy + r * .7);
    ctx.stroke();
  } else if (u.type === 'hq') {
    ctx.beginPath();
    ctx.moveTo(cx - r * .8, cy + r); ctx.lineTo(cx - r * .8, cy - r);
    ctx.lineTo(cx + r, cy - r * .4); ctx.lineTo(cx - r * .8, cy + r * .2);
    ctx.stroke();
  }
  ctx.lineWidth = 1;
  // comandante
  if (u.gen) {
    ctx.fillStyle = '#d8b23a';
    ctx.beginPath();
    ctx.arc(px + T - pad - 4, top + 4, T * .09, 0, 7);
    ctx.fill();
  }
  // barras de HP y veteranía
  const hpf = u.hp / u.maxHp;
  ctx.fillStyle = '#222';
  ctx.fillRect(px + pad, py + T - 7, w, 4);
  ctx.fillStyle = hpf > .6 ? '#5ad45a' : hpf > .3 ? '#e8c840' : '#e85a40';
  ctx.fillRect(px + pad, py + T - 7, w * hpf, 4);
  if (u.stars > 0) {
    ctx.fillStyle = '#f0d98c';
    ctx.font = `bold ${Math.round(T * .22)}px sans-serif`;
    ctx.textAlign = 'left';
    ctx.fillText('★'.repeat(u.stars), px + pad + 1, top - 2);
  }
}

/* ============================== MENÚS ============================== */

function showOverlay(html) {
  $('overlay').innerHTML = html;
  $('overlay').style.display = 'flex';
}
function hideOverlay() {
  $('overlay').style.display = 'none';
  $('overlay').innerHTML = '';
}

function showMainMenu() {
  screen = 'menu';
  $('hud').style.display = 'none';
  $('info').style.display = 'none';
  $('actionBar').style.display = 'none';
  $('log').innerHTML = '';
  const cont = lastSave ? `<button class="btn" id="mContinue">▶ Continuar batalla</button>` : '';
  showOverlay(`<div class="panel">
    <h1>⚔️ FRENTE DE GUERRA 1942</h1>
    <p class="sub">Estrategia por turnos · Segunda Guerra Mundial</p>
    <div class="menu">
      ${cont}
      <button class="btn" id="mCampaign">🎖️ Campaña</button>
      <button class="btn ghost" id="mHelp">📖 Cómo jugar</button>
      <button class="btn ghost" id="mHard">⚔️ Dificultad: ${hardMode ? 'ALTA' : 'Normal'}</button>
      <button class="btn ghost" id="mMute">🔊 Sonido: ${muted ? 'OFF' : 'ON'}</button>
    </div></div>`);
  if (lastSave) $('mContinue').onclick = loadGame;
  $('mCampaign').onclick = showMissionSelect;
  $('mHelp').onclick = showHelp;
  $('mHard').onclick = () => {
    hardMode = !hardMode;
    try { localStorage.setItem('wfp_hard', hardMode ? '1' : '0'); } catch (e) {}
    showMainMenu();
  };
  $('mMute').onclick = () => { muted = !muted; showMainMenu(); };
}

function showMissionSelect() {
  let html = `<div class="panel"><h1>Campaña 1942</h1><p class="sub">Completa una misión para desbloquear la siguiente.</p><div class="menu">`;
  MISSIONS.forEach((m, i) => {
    const open = i < unlocked;
    const done = i < unlocked - 1;
    html += `<button class="btn mission-btn ${open ? '' : 'locked'}" data-mi="${i}" ${open ? '' : 'disabled'}>
      <span>▸ Misión ${i + 1}: ${m.name}</span>
      <span class="tag">${done ? '✔ Completada' : open ? m.short : '🔒 Bloqueada'}</span>
    </button>`;
  });
  html += `<button class="btn ghost" id="mBack">Volver</button></div></div>`;
  showOverlay(html);
  document.querySelectorAll('[data-mi]').forEach(b => {
    b.onclick = () => { buildMission(parseInt(b.getAttribute('data-mi'), 10)); };
  });
  $('mBack').onclick = showMainMenu;
}

function showHelp() {
  showOverlay(`<div class="panel">
    <h1>Cómo jugar</h1>
    <p>Cada turno mueves tus unidades, atacas y despliegas refuerzos. Después actúa el enemigo.</p>
    <table class="help">
      <tr><th>Acción</th><th>Descripción</th></tr>
      <tr><td>Mover</td><td>Toca una unidad propia y luego una casilla verde. El terreno (bosque, montaña) gasta más movimiento y otorga defensa.</td></tr>
      <tr><td>Atacar</td><td>Tras mover, toca un enemigo resaltado en rojo. La artillería dispara a 2-3 casillas sin moverse.</td></tr>
      <tr><td>Capturar</td><td>La infantería captura ciudades (y Cuarteles Generales) terminando el movimiento sobre ellas.</td></tr>
      <tr><td>Economía</td><td>Cada ciudad propia da fondos por turno. Toca una ciudad propia vacía para desplegar unidades.</td></tr>
      <tr><td>Veteranía</td><td>Cada baja conseguida da ★ (+15% de ataque, máx. 3).</td></tr>
      <tr><td>Comandantes</td><td>Tus tres generales están desbloqueados al rango máximo y puedes asignarlos libremente al desplegar: hasta +60% ataque, -40% daño recibido o +3 movimiento.</td></tr>
    <tr><td>Recursos</td><td>Tus fondos son ilimitados: despliega todas las unidades que quieras en tus ciudades. El Eje, en cambio, gana el doble de ingresos en dificultad alta.</td></tr>
    <tr><td>Dificultad alta</td><td>La IA recibe el doble de fondos, despliega unidades pesadas (tanques y artillería) desde el primer momento y sus generales combaten a rango 2.</td></tr>
    </table>
    <div class="menu"><button class="btn" id="hBack">Volver</button></div></div>`);
  $('hBack').onclick = screen === 'battle' ? () => hideOverlay() : showMainMenu;
}

function showEndScreen(won) {
  const last = G.mission === MISSIONS.length - 1;
  let html = `<div class="panel"><h1>${won ? '🏆 ¡Victoria!' : '💀 Derrota'}</h1>
    <p class="sub">${won ? (last ? 'Has completado toda la campaña. ¡Enhorabuena, Comandante!' : 'Misión ' + (G.mission + 2) + ' desbloqueada.') : 'El sector se ha perdido. Reintenta la misión.'}</p>
    <div class="menu">`;
  if (won && !last) html += `<button class="btn" id="eNext">▸ Siguiente misión</button>`;
  html += `<button class="btn ${won ? 'ghost' : ''}" id="eRetry">🔁 Reintentar</button>
    <button class="btn ghost" id="eMenu">📋 Menú principal</button></div></div>`;
  showOverlay(html);
  if (won && !last) $('eNext').onclick = () => buildMission(G.mission + 1);
  $('eRetry').onclick = () => buildMission(G.mission);
  $('eMenu').onclick = showMainMenu;
}

/* Menú de pausa */
$('btnMenu').addEventListener('click', () => {
  if (screen !== 'battle') return;
  saveGame();
  const resume = `<button class="btn" id="pResume">▶ Reanudar</button>`;
  showOverlay(`<div class="panel"><h1>Pausa</h1><div class="menu">
    ${resume}
    <button class="btn ghost" id="pHelp">📖 Cómo jugar</button>
    <button class="btn ghost" id="pMute">🔊 Sonido: ${muted ? 'OFF' : 'ON'}</button>
    <button class="btn danger" id="pQuit">🏁 Abandonar (menú)</button>
  </div></div>`);
  $('pResume').onclick = () => hideOverlay();
  $('pHelp').onclick = showHelp;
  $('pMute').onclick = (e) => { muted = !muted; e.target.textContent = `🔊 Sonido: ${muted ? 'OFF' : 'ON'}`; };
  $('pQuit').onclick = () => { clearSave(); showMainMenu(); };
});

$('btnFin').addEventListener('click', endTurn);
$('btnEsperar').addEventListener('click', () => { waitUnit(); });
$('btnCancelar').addEventListener('click', () => { deselect(); showTileHint(); });

/* ============================== GUARDADO ============================== */

function saveGame() {
  if (!G || G.status !== 'playing') return;
  try {
    localStorage.setItem('wfp_save', JSON.stringify(G));
    lastSave = true;
  } catch (e) { /* almacenamiento no disponible */ }
}

function clearSave() {
  try { localStorage.removeItem('wfp_save'); } catch (e) {}
  lastSave = null;
}

function loadGame() {
  try {
    const raw = localStorage.getItem('wfp_save');
    if (!raw) return false;
    G = JSON.parse(raw);
    if (!G || !G.map || !G.units) return false;
    G.selected = null; G.reach = null; G.targets = null; G.deployTile = null; G.mode = null;
    screen = 'battle';
    hideOverlay();
    $('hud').style.display = 'flex';
    $('info').style.display = 'block';
    layout();
    updateHud();
    showTileHint();
    addLog('— Batalla restaurada —');
    return true;
  } catch (e) { return false; }
}

/* ============================== ARRANQUE ============================== */

function boot() {
  try { unlocked = parseInt(localStorage.getItem('wfp_unlocked') || '1', 10) || 1; } catch (e) {}
  try { hardMode = (localStorage.getItem('wfp_hard') || '1') === '1'; } catch (e) {}
  try { lastSave = localStorage.getItem('wfp_save') ? true : null; } catch (e) {}
  resize();
  showMainMenu();
  requestAnimationFrame(draw);
}

/* La animación llama a done() dentro del draw loop; reengancho para asegurar paso de ts */
const _draw = draw;

boot();
