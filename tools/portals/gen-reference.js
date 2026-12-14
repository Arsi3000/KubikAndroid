#!/usr/bin/env node
'use strict';
/*
 * gen-reference.js — создаёт эталон порталов прогоном оригинального кода (node:vm).
 *
 * Каждый сценарий в reference.json содержит ввод (prevX/x/порталы/стартовое состояние)
 * и ОЖИДАНИЕ, полученное вызовом настоящих checkPortals() и setMode() из GD-исходников.
 * Ни одно ожидание не пишется руками.
 *
 *   node tools/portals/gen-reference.js                 # (пере)создать reference.json
 *
 * Формула prevX в оригинале: checkPortals() сам считает prevX из dt,
 * поэтому генератор подбирает dt под нужный prevX (см. original-runtime.js).
 */

const fs = require('node:fs');
const path = require('node:path');
const { loadOriginal } = require('./original-runtime.js');

const REF_PATH = path.join(__dirname, 'portals-reference.json');

// Полное «грязное» состояние игрока: все поля, которые трогает setMode,
// заведомо отличны от значений, которые выставляет setMode. Так видно каждый сброс.
const DIRTY = {
  y: 123, vy: 321.5, gravityDir: -1, gravityTarget: -1,
  holding: true, grounded: true, rotation: 137.5,
  trail: [1, 2, 3, 4], snakeTrail: [1, 2, 3],
  holdStart: 9.75, holdElapsed: 8.5, waveElapsed: 12.25,
  spiderLock: 7.5, mini: true, dual: true,
  waveBase: 55.5, modeTransition: 0.66,
};

function P(overrides) { return Object.assign({}, DIRTY, overrides || {}); }

const MODES = [
  { name: 'ball',    grounded: true  },
  { name: 'ship',    grounded: false },
  { name: 'ufo',     grounded: false },
  { name: 'wave',    grounded: false },
  { name: 'swing',   grounded: false },
  { name: 'robot',   grounded: false },
  { name: 'cube',    grounded: true  },
  { name: 'spider',  grounded: true  },
];

const SPEEDS = ['slow', 'normal', 'fast', 'veryfast', 'extreme'];

function sc(id, desc, opts) {
  return Object.assign({ id, desc, prevX: 95, x: 105 }, opts);
}

// ---------------------------------------------------------------------------
function buildScenarioDefs() {
  const defs = [];

  // A. Границы пересечения: obj.x > prevX && obj.x <= player.x (06-physics.js:599)
  defs.push(sc('A01', 'портал строго внутри (95<100<=105)', {
    portals: [{ uid: 1, x: 100, mode: 'ball' }], player: P({ mode: 'cube' }) }));
  defs.push(sc('A02', 'портал ровно на prevX — НЕ срабатывает (obj.x > prevX строго)', {
    prevX: 100, x: 105, portals: [{ uid: 1, x: 100, mode: 'ball' }], player: P({ mode: 'cube' }) }));
  defs.push(sc('A03', 'портал ровно на player.x — срабатывает (obj.x <= player.x)', {
    prevX: 95, x: 100, portals: [{ uid: 1, x: 100, mode: 'ball' }], player: P({ mode: 'cube' }) }));
  defs.push(sc('A04', 'портал правее player.x — не срабатывает', {
    prevX: 95, x: 105, portals: [{ uid: 1, x: 101, mode: 'ball' }], player: P({ mode: 'cube' }) }));
  defs.push(sc('A05', 'портал левее prevX — не срабатывает (уже пройден)', {
    prevX: 95, x: 105, portals: [{ uid: 1, x: 94, mode: 'ball' }], player: P({ mode: 'cube' }) }));
  defs.push(sc('A06', 'порталов нет — состояние не меняется', {
    portals: [], player: P({ mode: 'cube' }) }));
  defs.push(sc('A07', 'не-портал (block) на пути игнорируется', {
    portals: [{ uid: 1, x: 100, type: 'block', mode: 'ship' }], player: P({ mode: 'cube' }) }));
  defs.push(sc('A08', 'два портала в одном кадре — оба по порядку(level)', {
    portals: [{ uid: 1, x: 98, mode: 'ship' }, { uid: 2, x: 102, mode: 'ball' }],
    player: P({ mode: 'cube' }) }));
  defs.push(sc('A09', 'два портала в обратном порядке в level — последний побеждает', {
    portals: [{ uid: 1, x: 102, mode: 'ball' }, { uid: 2, x: 98, mode: 'ship' }],
    player: P({ mode: 'cube' }) }));
  defs.push(sc('A10', ' narrow frame: prevX=100.5, x=100.5 — ничего не пересечено', {
    prevX: 100.5, x: 100.5, portals: [{ uid: 1, x: 100.5, mode: 'ball' }], player: P({ mode: 'cube' }) }));

  // B. setMode: все режимы и «воздушность» (03-fx.js:954-978)
  MODES.forEach((m, i) => {
    defs.push(sc(`B${String(i + 1).padStart(2, '0')}`,
      `переход cube → ${m.name} (грязное состояние; grounded=${m.grounded})`, {
        portals: [{ uid: 1, x: 100, mode: m.name }],
        player: P({ mode: 'cube' }) }));
  });
  // Переход между не-cube режимами — setMode сбрасывает всё и там.
  defs.push(sc('B09', 'переход ship → ball (не из cube)', {
    portals: [{ uid: 1, x: 100, mode: 'ball' }], player: P({ mode: 'ship' }) }));
  defs.push(sc('B10', 'тот же режим: ball → ball — setMode возвращается раньше (03-fx.js:956)', {
    portals: [{ uid: 1, x: 100, mode: 'ball' }], player: P({ mode: 'ball' }) }));
  defs.push(sc('B11', 'тот же режим: ship → ship — состояние НЕ трогается', {
    portals: [{ uid: 1, x: 100, mode: 'ship' }], player: P({ mode: 'ship' }) }));
  defs.push(sc('B12', 'неизвестный режим «dragon» — setMode всё равно применяет его', {
    portals: [{ uid: 1, x: 100, mode: 'dragon' }], player: P({ mode: 'cube' }) }));

  // C. mini / full / dual — особые ветки (03-fx.js:955, 06-physics.js:609)
  defs.push(sc('C01', 'портал mini — applyPlayerSize(true), без сброса физики', {
    portals: [{ uid: 1, x: 100, mode: 'mini' }], player: P({ mode: 'cube', mini: false }) }));
  defs.push(sc('C02', 'портал full — applyPlayerSize(false)', {
    portals: [{ uid: 1, x: 100, mode: 'full' }], player: P({ mode: 'cube', mini: true }) }));
  defs.push(sc('C03', 'портал mini когда уже mini — без изменений', {
    portals: [{ uid: 1, x: 100, mode: 'mini' }], player: P({ mode: 'cube', mini: true }) }));
  defs.push(sc('C04', 'портал dual — только player.dual=true (06-physics.js:610)', {
    portals: [{ uid: 1, x: 100, mode: 'dual' }], player: P({ mode: 'cube', dual: false }) }));
  defs.push(sc('C05', 'портал dual при уже включённом dual', {
    portals: [{ uid: 1, x: 100, mode: 'dual' }], player: P({ mode: 'cube', dual: true }) }));
  defs.push(sc('C06', 'портал без mode и без speed — только fired, состояние не тронуто', {
    portals: [{ uid: 1, x: 100 }], player: P({ mode: 'cube' }) }));
  defs.push(sc('C07', 'mini и speed на одном портале — скорость раньше размера', {
    portals: [{ uid: 1, x: 100, mode: 'mini', speed: 'fast' }], player: P({ mode: 'cube', mini: false }) }));

  // D. Скорость (06-physics.js:601-608, 03-fx.js:263-269)
  SPEEDS.forEach((s, i) => {
    defs.push(sc(`D${String(i + 1).padStart(2, '0')}`, `${s}: 1 → ${s} и обратная связь`, {
      portals: [{ uid: 1, x: 100, speed: s }], player: P({ mode: 'cube' }) }));
  });
  defs.push(sc('D06', 'скорость уже равна множителю портала — mul не меняется', {
    portals: [{ uid: 1, x: 100, speed: 'normal' }], player: P({ mode: 'cube' }), startSpeedMul: 1 }));
  defs.push(sc('D07', 'неизвестная скорость «turbo» — множитель не меняется', {
    portals: [{ uid: 1, x: 100, speed: 'turbo' }], player: P({ mode: 'cube' }) }));
  defs.push(sc('D08', 'speed и mode на ОДНОМ портале — скорость раньше, режим НЕ применяется', {
    portals: [{ uid: 1, x: 100, mode: 'ship', speed: 'fast' }], player: P({ mode: 'cube' }) }));
  defs.push(sc('D09', 'два speed-портала в кадре — последний множитель побеждает', {
    portals: [{ uid: 1, x: 98, speed: 'fast' }, { uid: 2, x: 102, speed: 'slow' }],
    player: P({ mode: 'cube' }) }));
  defs.push(sc('D10', 'speed → mode (два портала): оба работают в порядке level', {
    portals: [{ uid: 1, x: 98, speed: 'veryfast' }, { uid: 2, x: 102, mode: 'wave' }],
    player: P({ mode: 'cube' }) }));
  defs.push(sc('D11', 'mode → speed (два портала): режим применён, затем скорость', {
    portals: [{ uid: 1, x: 98, mode: 'wave' }, { uid: 2, x: 102, speed: 'extreme' }],
    player: P({ mode: 'cube' }) }));
  defs.push(sc('D12', 'startSpeedMul=0.807 + slow-портал — equality ветка', {
    portals: [{ uid: 1, x: 100, speed: 'slow' }], player: P({ mode: 'cube' }), startSpeedMul: 0.807 }));
  defs.push(sc('D13', 'startSpeedMul=1.243 + slow-портал — множитель понижается', {
    portals: [{ uid: 1, x: 100, speed: 'slow' }], player: P({ mode: 'cube' }), startSpeedMul: 1.243 }));

  // E. Триггеры вызываются из checkPortals (06-physics.js:623, 630-642)
  defs.push(sc('E01', 'trigger с грубым значением, портал рядом — trigger тоже срабатывает', {
    portals: [
      { uid: 1, x: 100, mode: 'ship' },
      { uid: 2, x: 103, type: 'trigger', action: 'rotate', target: 1, value: 45 },
    ], player: P({ mode: 'cube' }) }));
  defs.push(sc('E02', 'trigger правее player.x — не срабатывает', {
    portals: [{ uid: 1, x: 101, type: 'trigger', action: 'rotate', target: 2, value: 45 }],
    player: P({ mode: 'cube' }) }));
  defs.push(sc('E03', 'уже fired trigger — повторно не срабатывает', {
    portals: [{ uid: 1, x: 100, type: 'trigger', action: 'rotate', target: 2, value: 45, _fired: true }],
    player: P({ mode: 'cube' }) }));
  defs.push(sc('E04', 'trigger ровно на prevX — не срабатывает (строго > prevX)', {
    prevX: 100, x: 105,
    portals: [{ uid: 1, x: 100, type: 'trigger', action: 'rotate', target: 2, value: 45 }],
    player: P({ mode: 'cube' }) }));

  // F. Несколько порталов в кадре + грязное состояние, проверка всех полей setMode
  defs.push(sc('F01', 'два портала + триггер в одном кадре — порядок: speed → mode → trigger', {
    portals: [
      { uid: 1, x: 97, speed: 'fast' },
      { uid: 2, x: 99, mode: 'wave' },
      { uid: 3, x: 101, type: 'trigger', action: 'rotate', target: 2, value: 45 },
    ], player: P({ mode: 'cube' }) }));
  defs.push(sc('F02', 'портал с dual + speed — dual НЕ включается (speed ветка)', {
    portals: [{ uid: 1, x: 100, mode: 'dual', speed: 'fast' }], player: P({ mode: 'cube', dual: false }) }));
  defs.push(sc('F03', 'портал mode=robot с мусорным speed — speed не найден, режим применяется', {
    portals: [{ uid: 1, x: 100, mode: 'robot', speed: 'turbo' }], player: P({ mode: 'cube' }) }));
  defs.push(sc('F04', 'длинный кадр: prevX=0, x=1000, три портала', {
    prevX: 0, x: 1000,
    portals: [
      { uid: 1, x: 100, speed: 'slow' },
      { uid: 2, x: 400, mode: 'ball' },
      { uid: 3, x: 800, mode: 'ship' },
    ], player: P({ mode: 'cube' }) }));

  return defs;
}

// ---------------------------------------------------------------------------
function main() {
  const { run, sourceInfo } = loadOriginal();
  const defs = buildScenarioDefs();
  const ids = new Set();
  for (const d of defs) {
    if (ids.has(d.id)) throw new Error('Дублирующийся id: ' + d.id);
    ids.add(d.id);
  }

  const scenarios = defs.map((d) => {
    const expected = run(d);
    return {
      id: d.id,
      desc: d.desc,
      input: {
        prevX: d.prevX,
        x: d.x,
        startSpeedMul: d.startSpeedMul != null ? d.startSpeedMul : 1,
        portals: (d.portals || []).map((o) => {
          const copy = Object.assign({}, o);
          if (copy.type == null) delete copy.type;
          return copy;
        }),
        player: Object.assign({}, d.player),
      },
      expected: {
        mode: expected.mode,
        speedMul: expected.speedMul,
        grounded: expected.grounded,
        vy: expected.vy,
        gravityDir: expected.gravityDir,
        fired: expected.fired,
        triggered: expected.triggered,
        gravityTarget: expected.gravityTarget,
        holding: expected.holding,
        rotation: expected.rotation,
        mini: expected.mini,
        holdStart: expected.holdStart,
        holdElapsed: expected.holdElapsed,
        waveElapsed: expected.waveElapsed,
        spiderLock: expected.spiderLock,
        dual: expected.dual,
        trailLen: expected.trailLen,
        snakeTrailLen: expected.snakeTrailLen,
        modeTransition: expected.modeTransition,
        waveBase: expected.waveBase,
        triggersFired: expected.triggersFired,
        sfx: expected.events.sfx,
      },
    };
  });

  const ref = {
    format: 'kubik-portals-reference/1',
    purpose: 'Эталон checkPortals()+setMode(), снятый исполнением оригинального JS через node:vm',
    generation: {
      method: 'executed original JS via node:vm; expectations are NOT handwritten',
      generator: 'tools/portals/gen-reference.js',
      runtime: 'tools/portals/original-runtime.js',
      node: process.version,
      generatedAtUTC: new Date().toISOString(),
      source: sourceInfo,
      note: 'prevX воспроизводится подбором dt в checkPortals: dt = (x-prevX)/(CONFIG.speed*startSpeedMul), CONFIG.speed = pixelsPerBeat*BPM/60.',
    },
    fields: {
      input: 'prevX, x, startSpeedMul, portals[{uid,x,mode,speed,type,...}], player[полное состояние]',
      expected: 'mode, speedMul, grounded, vy, gravityDir, fired + расширенные поля setMode',
    },
    scenarios,
  };

  fs.writeFileSync(REF_PATH, JSON.stringify(ref, null, 2) + '\n', 'utf8');
  console.log(`Записано ${scenarios.length} сценариев → ${REF_PATH}`);
  const byMode = {};
  for (const s of scenarios) byMode[s.expected.mode] = (byMode[s.expected.mode] || 0) + 1;
  console.log('Итоговые режимы:', JSON.stringify(byMode));
}

if (require.main === module) main();
module.exports = { buildScenarioDefs, main, REF_PATH };
