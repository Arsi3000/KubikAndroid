// harness.js — снимает эталонные траектории из ОРИГИНАЛЬНОЙ JS-физики Kubil.
//
// Зачем: переезд физики в Kotlin нельзя проверять «на глазок». Скрипт гоняет
// ровно ту функцию physicsStep, что работает в браузере, ВМЕСТЕ с onAction
// (импульсы прыжков живут там, а не в physicsStep), и складывает позиции в JSON.
// Kotlin-порт обязан воспроизвести их до 0.01 px.
//
// Запуск: node harness.js

const fs = require('fs');
const path = require('path');

// --- глобалы, которые ждёт physicsStep --------------------------------
const CONFIG = {
  BPM: 128,
  pixelsPerBeat: 200,
  gravity: 2400,
  jumpImpulse: 780,
  groundHeight: 100,
  playerSize: 44,
  robotHoldTime: 0.22,
  robotHoldBonus: 420,
  speed: 200 * 128 / 60, // = 426.666… px/с
  shipThrustUp: 2600,
  shipThrustDown: 1800,
  shipMaxV: 650,
  ballImpulse: 400,
  ufoImpulse: 620,
  robotJump: 700,
};

const BASE_BPM = 128;
// applyTempo(BPM) при bpm == BASE_BPM даёт k = 1, то есть TEMPO == TEMPO_BASE
const TEMPO = {
  bpm: CONFIG.BPM,
  k: 1,
  jumpImpulse: CONFIG.jumpImpulse,
  gravity: CONFIG.gravity,
  ballImpulse: CONFIG.ballImpulse,
  ufoImpulse: CONFIG.ufoImpulse,
  robotJump: CONFIG.robotJump,
  shipThrustUp: CONFIG.shipThrustUp,
  shipThrustDown: CONFIG.shipThrustDown,
  shipMaxV: CONFIG.shipMaxV,
};

// В браузере зависит от высоты окна; для эталона берём фиксированное значение.
const CEILING = 1000;
function getCeilingHeight() { return CEILING; }

// --- сама физика (извлечена дословно из 06-physics.js) ----------------
const physicsSrc = fs.readFileSync(path.join(__dirname, 'physicsStep.extracted.js'), 'utf8');
eval(physicsSrc);

/**
 * Физическая часть onAction из 05-input.js, без звука/частиц/DOM.
 * Возвращает НОВОЕ состояние (чистая функция над объектом игрока).
 */
function action(state, type, time) {
  const s = Object.assign({}, state);
  if (s.mode === 'cube') {
    s.holding = (type === 'down');
    if (type === 'up') s.comboJumps = 0;
    if (type === 'down' && s.grounded) {
      s.vy = TEMPO.jumpImpulse;
      s.comboJumps = 1;
      s.grounded = false;
      s.rotation = (s.rotation || 0) + Math.PI / 2;
    }
  } else if (s.mode === 'ship') {
    s.holding = (type === 'down');
  } else if (s.mode === 'ball') {
    if (type === 'down') {
      s.gravityTarget = -(s.gravityTarget || 1);
      s.gravityDir = s.gravityTarget;
      s.vy = -s.gravityDir * TEMPO.ballImpulse;
    }
  } else if (s.mode === 'ufo') {
    if (type === 'down') {
      s.vy = TEMPO.ufoImpulse * (s.gravityDir || 1);
      s.grounded = false;
    }
  } else if (s.mode === 'robot') {
    if (type === 'down' && s.grounded) {
      s.holdStart = time;
      s.holdElapsed = 0;
      s.vy = TEMPO.robotJump * (s.gravityDir || 1);
      s.grounded = false;
      s.rotation = 0;
    }
  } else if (s.mode === 'spider') {
    if (type === 'down' && !(time - (s.spiderLock || 0) < 0.05 && s.spiderLock)) {
      s.gravityTarget = -(s.gravityTarget || 1);
      s.gravityDir = s.gravityTarget;
      const ceiling = getCeilingHeight();
      if (s.y <= ceiling / 2) { s.y = ceiling - (s.h || CONFIG.playerSize); s.vy = 0; }
      else { s.y = 0; s.vy = 0; }
      s.spiderLock = time;
    }
  } else if (s.mode === 'wave' || s.mode === 'swing') {
    s.holding = (type === 'down');
  }
  return s;
}

// --- сценарии ввода ---------------------------------------------------
const patterns = {
  'pulse8':  (i) => (i % 16) < 8,
  'pulse20': (i) => (i % 40) < 20,
  'tap3':    (i) => (i % 24) < 3,
  'hold':    () => true,
  'idle':    () => false,
  'jitter':  (i) => ((i * 7) % 13) < 6,
};

const MODES = ['cube', 'ship', 'ball', 'ufo', 'robot', 'spider', 'wave', 'swing'];
const DT = 1 / 60;
const STEPS = 300;

function makeState(mode) {
  return {
    x: 0, y: 0, vy: 0, grounded: true, mode: mode,
    gravityDir: 1, gravityTarget: 1, speedMul: 1, mini: false,
    h: CONFIG.playerSize, beat: 0, rotation: 0,
    holdStart: 0, holdElapsed: 0, waveElapsed: 0, slowActive: false,
    holding: false, comboJumps: 0, spiderLock: 0,
  };
}

const result = {
  meta: { dt: DT, steps: STEPS, ceiling: CEILING, baseBpm: BASE_BPM, config: CONFIG },
  cases: [],
};

for (const mode of MODES) {
  for (const [pname, fn] of Object.entries(patterns)) {
    let s = makeState(mode);
    let prevHold = false;
    const frames = [];
    for (let i = 0; i < STEPS; i++) {
      const hold = fn(i);
      const time = i * DT;

      // фронт нажатия/отпускания → onAction, как в игре
      if (hold && !prevHold) s = action(s, 'down', time);
      if (!hold && prevHold) s = action(s, 'up', time);
      prevHold = hold;

      s = physicsStep(s, { hold }, DT);

      frames.push({
        x: round4(s.x),
        y: round4(s.y),
        vy: round4(s.vy),
        rot: round4(s.rotation || 0),
        g: s.grounded ? 1 : 0,
        gd: s.gravityDir || 1,
      });
    }
    result.cases.push({ mode, pattern: pname, frames });
  }
}

function round4(v) { return Math.round(v * 10000) / 10000; }

fs.writeFileSync(path.join(__dirname, 'reference.json'), JSON.stringify(result));
console.log('кейсов:', result.cases.length, '| кадров в каждом:', STEPS);
