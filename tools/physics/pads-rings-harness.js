'use strict';
/**
 * Харнесс для переноса checkPads / checkRings из оригинального Kubil в Kotlin-порт.
 *
 * Загружает НАСТОЯЩИЙ исходник 06-physics.js через node:vm, вырезая тела функций
 * checkPads() и checkRings() вместе с зависимыми константами из original-файлов.
 * Никакой логики «от себя»: всё поведение берётся из исходного JS.
 *
 * Запуск:
 *   node tools/physics/pads-rings-harness.js            # сгенерировать reference.json
 *   node tools/physics/pads-rings-harness.js --check    # сверить reference.json с оригиналом
 *
 * Переменные окружения:
 *   KUBIL_SRC        — каталог src оригинала (по умолчанию путь на этом сервере)
 */
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const root = path.resolve(__dirname, '../..');
const src = process.env.KUBIL_SRC ||
  '/home/agent/.openclaw/workspace/GD/gd-core/src';
const read = (p) => fs.readFileSync(path.join(src, p), 'utf8');
const physics = read('06-physics/06-physics.js');
const dom = read('02-dom-state/02-dom-state.js');
const fx = read('03-fx/03-fx.js');

// --- Извлекаем один TOP-LEVEL function по имени, считая скобки --------------
function extractFunction(text, name) {
  const marker = `function ${name}(`;
  const start = text.indexOf(marker);
  if (start < 0) throw Error(`Не найдена функция ${name}()`);
  let i = text.indexOf('{', start);
  if (i < 0) throw Error(`Нет тела у ${name}()`);
  let depth = 0;
  for (; i < text.length; i++) {
    if (text[i] === '{') depth++;
    else if (text[i] === '}') {
      depth--;
      if (depth === 0) return text.slice(start, i + 1);
    }
  }
  throw Error(`Незакрытая функция ${name}()`);
}

function extractConst(text, name) {
  const m = text.match(new RegExp(`const ${name}\\s*=\\s*(\\{[\\s\\S]*?\\n\\};?)`));
  if (!m) throw Error(`Не найден const ${name}`);
  return `const ${name} = ${m[1]}`;
}

// --- Контекст, в котором executes оригинальный код --------------------------
// window.innerHeight влияет ТОЛЬКО на визуальные координаты explode(...), на состояние
// игрока не влияет. Фиксируем 900 — как в normalizeObject() порта.
const VIEWPORT_H = 900;
const WORLD_H = 616;       // worldPx() = worldBlocksHigh(14) * blockUnit(44)
const GROUND_H = 100;      // CONFIG.groundHeight

function makeContext(player, level, opts = {}) {
  const ctx = vm.createContext({});
  const time = opts.time === undefined ? 1.0 : opts.time;
  const setup = `
    const CONFIG = { groundHeight: ${GROUND_H}, playerSize: 44, blockUnit: 44,
                     worldBlocksHigh: 14, miniScale: 0.6, jumpImpulse: 780,
                     speed: 426.6666666666667 };
    ${extractConst(dom, 'TEMPO_BASE')}
    const TEMPO = { jumpImpulse: CONFIG.jumpImpulse, gravity: 2400 };
    const window = { innerHeight: ${VIEWPORT_H}, innerWidth: 1280 };
    const player = __player;
    const level = __level;
    let cameraX = __cameraX;
    let cameraY = __cameraY;
    // Бокс наружу: dash-пад МЕНЯЕТ speedState.mul, и эталон обязан это записать.
    // Раньше наружу отдавался входной opts.mul, поэтому эффект dash терялся.
    const __speedBox = { mul: __mul };
    globalThis.__speedBox = __speedBox;
    const speedState = __speedBox;
    const music = {
      ctx: { currentTime: ${time} },
      sfx: () => {},
    };
    let screenShake = 0;
    const worldPx = () => ${WORLD_H};
    // Визуальные FX не влияют на физику — заглушки, чтобы не дёргать DOM/Canvas.
    const explode = () => {};
    const spawnP = () => {};
    const dustAt = () => {};
    const updateGravityIndicator = () => {};
    const updateModeIndicator = () => {};
    const console = { warn: () => {}, log: () => {} };
    // applyPlayerSize копирует логику 03-fx/03-fx.js:948-954 домашнего оригинала.
    function applyPlayerSize(mini) {
      player.mini = !!mini;
      const s = CONFIG.playerSize * (mini ? CONFIG.miniScale : 1);
      player.w = s; player.h = s;
    }
    function flipGravity() {
      player.gravityTarget = -player.gravityTarget;
      player.gravityDir = player.gravityTarget;
    }
    ${extractFunction(physics, 'checkPads')}
    ${extractFunction(physics, 'checkRings')}
  `;
  ctx.__player = player;
  ctx.__level = level;
  ctx.__cameraX = opts.cameraX === undefined ? 0 : opts.cameraX;
  ctx.__cameraY = opts.cameraY === undefined ? 0 : opts.cameraY;
  ctx.__mul = opts.mul === undefined ? 1 : opts.mul;
  vm.runInContext(setup, ctx);
  return ctx;
}

// --- Сценарии --------------------------------------------------------------
const UNIT = 44;
const PAD_W = UNIT;                 // 44
const PAD_H = UNIT * 0.2;           // 8.8
const RING_W = UNIT * 1.8;          // 79.2
const RING_R = UNIT * 0.9;          // 39.6
const COLORS = ['yellow', 'red', 'purple', 'blue', 'dash', 'black', 'spider', 'unknown'];

function pad(color, x, y, extra = {}) {
  return Object.assign({
    type: 'pad', implemented: true, color,
    x, y, w: PAD_W, h: PAD_H, _used: false, uid: 1,
  }, extra);
}
function ring(id, toId, x, y, extra = {}) {
  return Object.assign({
    type: 'ring', id, toId,
    x, y, w: RING_W, h: RING_W, radius: RING_R,
    _cooldownUntil: 0, implemented: true, uid: 1,
  }, extra);
}
function state(extra = {}) {
  return Object.assign({
    x: 0, y: 0, vy: 0, grounded: true, mode: 'cube',
    gravityDir: 1, gravityTarget: 1, mini: false,
    h: UNIT, w: UNIT, speedMul: 1, alive: true,
  }, extra);
}

// [name, playerState, level, options, func]
const cases = [];
function add(name, player, level, func, opts = {}) {
  cases.push({ name, input: {
    player, objects: level,
    time: opts.time === undefined ? 1.0 : opts.time,
    cameraX: opts.cameraX === undefined ? 0 : opts.cameraX,
    cameraY: opts.cameraY === undefined ? 0 : opts.cameraY,
    speedMul: opts.mul === undefined ? 1 : opts.mul,
  }, func });
}

// --- Пэды: все цвета, касания, повторы, implement=false, углы --------------
for (const color of COLORS) {
  // центр по X, нижняя грань игрока точно входит в пад
  add(`pad/${color}/center`, state(), [pad(color, 0, 0)], 'checkPads');
  // касание верхней гранью (py = obj.y + obj.h - 1 → пересечение)
  add(`pad/${color}/top-edge`,
      state({ y: PAD_H - 1 }), [pad(color, 0, 0)], 'checkPads');
  // касание углом: правый край игрока на 1px внутри пада, низ на 1px внутри
  add(`pad/${color}/corner`,
      state({ x: 1 - UNIT, y: PAD_H - 1 }), [pad(color, 0, 0)], 'checkPads');
  // выше пада: py >= obj.y + obj.h → нет пересечения
  add(`pad/${color}/above`,
      state({ y: PAD_H }), [pad(color, 0, 0)], 'checkPads');
  // правее пада: px >= obj.x + obj.w → нет пересечения
  add(`pad/${color}/right`,
      state({ x: PAD_W }), [pad(color, 0, 0)], 'checkPads');
  // уже использован
  add(`pad/${color}/used`,
      state(), [pad(color, 0, 0, { _used: true })], 'checkPads');
  // не реализован
  add(`pad/${color}/not-implemented`,
      state(), [pad(color, 0, 0, { implemented: false })], 'checkPads');
}

// Гравитация перевёрнута: проверяем, что пады всё равно дёргают flipGravity
for (const color of ['blue', 'black', 'spider']) {
  add(`pad/${color}/gravity-up`,
      state({ gravityDir: -1, gravityTarget: -1, y: 200 }),
      [pad(color, 0, 200)], 'checkPads');
}

// mini: purple вызывает applyPlayerSize(true) — хитбокс сжимается до 26.4
add('pad/purple/mini-before', state({ mini: true, h: 26.4, w: 26.4 }),
    [pad('purple', 0, 0)], 'checkPads');

// Разные скорости: dash меняет speedState.mul (не состояние игрока, но проверяем )
add('pad/dash/speed-1.5', state(), [pad('dash', 0, 0)], 'checkPads', { mul: 1.5 });
add('pad/dash/speed-1.8', state(), [pad('dash', 0, 0)], 'checkPads', { mul: 1.8 });

// Несколько падов в одном кадре: первыйUsed, второй тоже срабатывает
add('pad/multiple/two-in-one-frame', state(), [
  pad('yellow', 0, 0, { uid: 1 }),
  pad('red', 0, 200, { uid: 2 }),
], 'checkPads');
add('pad/multiple/used-then-live', state(), [
  pad('yellow', 0, 0, { uid: 1, _used: true }),
  pad('red', 0, 0, { uid: 2 }),
], 'checkPads');

// Повторное касание: тот же объект два вызова подряд (второй — no-op)
{
  const p = state();
  const lv = [pad('yellow', 0, 0)];
  const c = makeContext(p, lv);
  vm.runInContext('checkPads(1/60)', c);
  cases.push({
    name: 'pad/repeat/second-touch',
    input: { player: JSON.parse(JSON.stringify(p)), objects: JSON.parse(JSON.stringify(lv)),
             time: 1.0, cameraX: 0, cameraY: 0, speedMul: 1 },
    func: 'checkPads', secondCall: true,
  });
}

// --- Кольца: телепорт, без toId, кулдаун, implement=false, углы ------------
function ringCase(name, player, level, opts) { add(name, player, level, 'checkRings', opts); }

// простое кольцо: id=1 → toId=2, игрок точно в центре
ringCase('ring/teleport/center',
  state({ x: -RING_W / 2 + 22, y: 100 }),
  [ring(1, 2, 0, 100), ring(2, 1, 400, 300)], {});
// cycling: из кольца 2 обратно в 1 (проверка toId="назад")
ringCase('ring/teleport/reverse',
  state({ x: 400 - RING_W / 2 + 22, y: 300 }),
  [ring(1, 2, 0, 100), ring(2, 1, 400, 300)], {});
// кольцо без toId (toId=0 → falsy → warn, no teleport)
ringCase('ring/no-toId',
  state({ x: -RING_W / 2 + 22, y: 100 }),
  [ring(1, 0, 0, 100), ring(2, 1, 400, 300)], {});
// кольцо без id (id=0 → пропускается)
ringCase('ring/no-id',
  state({ x: -RING_W / 2 + 22, y: 100 }),
  [ring(0, 2, 0, 100), ring(2, 1, 400, 300)], {});
// выход не найден
ringCase('ring/no-exit',
  state({ x: -RING_W / 2 + 22, y: 100 }),
  [ring(1, 99, 0, 100)], {});
// кулдаун активен (now=1.0 < _cooldownUntil=1.5)
ringCase('ring/cooldown/active',
  state({ x: -RING_W / 2 + 22, y: 100 }),
  [ring(1, 2, 0, 100, { _cooldownUntil: 1.5 }), ring(2, 1, 400, 300)], { time: 1.0 });
// кулдаун истёк ровно (now=1.5 == _cooldownUntil → срабатывает)
ringCase('ring/cooldown/expired-exact',
  state({ x: -RING_W / 2 + 22, y: 100 }),
  [ring(1, 2, 0, 100, { _cooldownUntil: 1.5 }), ring(2, 1, 400, 300)], { time: 1.5 });
// implemented=false
ringCase('ring/not-implemented',
  state({ x: -RING_W / 2 + 22, y: 100 }),
  [ring(1, 2, 0, 100, { implemented: false }), ring(2, 1, 400, 300)], {});
// игрок мёртв
ringCase('ring/dead',
  state({ x: -RING_W / 2 + 22, y: 100, alive: false }),
  [ring(1, 2, 0, 100), ring(2, 1, 400, 300)], {});
// music.ctx отсутствует
ringCase('ring/no-ctx',
  state({ x: -RING_W / 2 + 22, y: 100 }),
  [ring(1, 2, 0, 100), ring(2, 1, 400, 300)], { noCtx: true });
// касание углом: игрок в углу круга — всё равно считается попаданием (radius^2)
ringCase('ring/corner',
  state({ x: -RING_W / 2 + 22 + RING_R / Math.SQRT2 - 10,
          y: 100 + RING_R / Math.SQRT2 - 10 }),
  [ring(1, 2, 0, 100), ring(2, 1, 400, 300)], {});
// чуть вне радиуса
ringCase('ring/out-of-radius',
  state({ x: -RING_W / 2 + 22 + RING_R, y: 100 }),
  [ring(1, 2, 0, 100), ring(2, 1, 400, 300)], {});
// несколько колец: первое по порядку и closest по кругу — берём первое
ringCase('ring/first-wins',
  state({ x: -RING_W / 2 + 22, y: 100 }),
  [ring(1, 2, 0, 100, { uid: 1 }), ring(3, 4, 5, 100, { uid: 2 }),
   ring(2, 1, 400, 300, { uid: 3 })], {});
// телепорт с ненулевым vy: vx не меняется, vy сохраняется
ringCase('ring/keep-vy',
  state({ x: -RING_W / 2 + 22, y: 100, vy: -321.5, grounded: true }),
  [ring(1, 2, 0, 100), ring(2, 1, 400, 300)], {});
// телепорт вниз (выход ниже входа)
ringCase('ring/teleport-down',
  state({ x: -RING_W / 2 + 22, y: 400 }),
  [ring(1, 2, 0, 400), ring(2, 1, 400, 50)], {});
// идём по кольцу в wrong direction: toId указывает на self
ringCase('ring/self-toId',
  state({ x: -RING_W / 2 + 22, y: 100 }),
  [ring(1, 1, 0, 100)], {});
// exit === obj за счёт того, что ищем !== obj; exit с тем же id но другой объект
ringCase('ring/duplicate-id-exit',
  state({ x: -RING_W / 2 + 22, y: 100 }),
  [ring(1, 2, 0, 100, { uid: 1 }), ring(2, 1, 400, 300, { uid: 2 }),
   ring(2, 3, 600, 500, { uid: 3 })], {});

// Комбинированные сценарии: пэд и кольцо в одном уровне, разных кадрах
add('combo/pad-then-ring', state(),
  [pad('yellow', 0, 0, { uid: 1 }), ring(1, 2, 0, 0, { uid: 2 }),
   ring(2, 1, 400, 300, { uid: 3 })], 'checkPads');

// --- Прогон ----------------------------------------------------------------
const OBSERVED = ['x', 'y', 'vy', 'mode', 'grounded', 'gravityDir', 'gravityTarget',
                  'mini', 'h', 'w', 'speedMul'];
function observe(p) {
  const out = {};
  for (const k of OBSERVED) if (p[k] !== undefined) out[k] = p[k];
  return out;
}
function snapshotPlayer(p) {
  return Object.fromEntries(Object.entries(p).map(([k, v]) =>
    [k, typeof v === 'object' && v !== null ? JSON.parse(JSON.stringify(v)) : v]));
}
function snapshotObjects(level) {
  return level.map((o) => Object.fromEntries(Object.entries(o)));
}

function runCase(c) {
  const p = structuredClone(c.input.player);
  const lv = structuredClone(c.input.objects);
  const opts = Object.assign({}, c.input);
  // в input эталона поле называется speedMul, а makeContext ждёт mul
  if (opts.mul === undefined && opts.speedMul !== undefined) opts.mul = opts.speedMul;
  if (opts.noCtx) opts.time = null;
  let c2;
  if (c.func === 'checkRings' && opts.noCtx) {
    // в оригинале `if (!music.ctx) return;` — нет AudioContext
    c2 = makeContext(p, lv, { ...opts, noCtx: true });
    c2.music.ctx = null;
    vm.runInContext('checkRings()', c2);
  } else if (c.func === 'checkPads') {
    c2 = makeContext(p, lv, opts);
    vm.runInContext('checkPads(1/60)', c2);
    if (c.secondCall) vm.runInContext('checkPads(1/60)', c2);
  } else {
    c2 = makeContext(p, lv, opts);
    vm.runInContext('checkRings()', c2);
  }
  const box = c2.__speedBox || null;
  const mul = box ? box.mul : (opts.mul === undefined ? 1 : opts.mul);
  return { player: p, objects: lv, speedMul: mul };
}

const results = cases.map((c) => {
  const r = runCase(c);
  return {
    name: c.name,
    input: c.input,
    expected: observe(r.player),
    after: { player: snapshotPlayer(r.player), objects: snapshotObjects(r.objects), speedMul: r.speedMul },
    func: c.func,
  };
});

// --- --check: сверяем с сохранённым эталоном -------------------------------
const refPath = path.join(__dirname, 'pads-rings-reference.json');
if (process.argv.includes('--check')) {
  if (!fs.existsSync(refPath)) {
    console.error('Нет эталона:', refPath);
    process.exit(2);
  }
  const ref = JSON.parse(fs.readFileSync(refPath, 'utf8'));
  let fail = 0;
  const byName = new Map(ref.map((x) => [x.name, x]));
  for (const r of results) {
    const e = byName.get(r.name);
    if (!e) { console.error(`FAIL ${r.name}: нет в эталоне`); fail++; continue; }
    const exp = e.expected;
    for (const [k, v] of Object.entries(exp)) {
      const got = r.expected[k];
      const ok = typeof v === 'number'
        ? Math.abs(v - got) <= 1e-9
        : v === got;
      if (!ok) {
        fail++;
        console.error(`FAIL ${r.name}: ${k}: expected ${v}, got ${got}`);
      }
    }
    // Сверяем и мутации объектов (_used / _cooldownUntil) — они часть контракта порта.
    const expObjs = e.after && e.after.objects;
    if (expObjs) {
      if (expObjs.length !== r.after.objects.length) {
        fail++;
        console.error(`FAIL ${r.name}: objects.length: ${expObjs.length} vs ${r.after.objects.length}`);
      }
      for (let i = 0; i < Math.min(expObjs.length, r.after.objects.length); i++) {
        for (const k of ['_used', '_cooldownUntil']) {
          const v = expObjs[i][k];
          const got = r.after.objects[i][k];
          if (v !== got) {
            fail++;
            console.error(`FAIL ${r.name}: objects[${i}].${k}: expected ${v}, got ${got}`);
          }
        }
      }
    }
  }
  if (ref.length !== results.length) {
    fail++;
    console.error(`FAIL count: reference ${ref.length}, harness ${results.length}`);
  }
  if (fail) {
    console.error(`--check: FAIL (${fail} расхождений из ${results.length} сценариев)`);
    process.exit(1);
  }
  console.log(`--check: PASS — ${results.length} сценариев совпали с оригинальным JS`);
  process.exit(0);
}

// Сохраняем эталон в плоском стабильном формате; after-поля objects/speedMul
// нужны только для отладки и Kotlin-тест их не читает.
fs.writeFileSync(refPath, JSON.stringify(results.map((r) => ({
  name: r.name,
  input: r.input,
  expected: r.expected,
  after: r.after,
})), null, 2) + '\n');
console.log(`Сгенерировано ${results.length} сценариев → ${refPath}`);
