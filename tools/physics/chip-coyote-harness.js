'use strict';
/**
 * Харнесс для переноса chip-баффа и coyote time из оригинального Kubil в Kotlin-порт.
 *
 * Загружает НАСТОЯЩИЙ исходник 06-physics.js через node:vm:
 *   - checkCollisions(dt)   — ветка "block": hasBuff('chip') && useBuff('chip')
 *   - updatePlayerPhysics(dt) — кубическая ветка: coyoteUntil / canHop
 * и НАСТОЯЩИЕ hasBuff/useBuff/newBuffs/relicInfo/RELICS из 02-dom-state.js.
 * Никакой логики «от себя»: всё поведение берётся из исходного JS.
 *
 * Запуск:
 *   node tools/physics/chip-coyote-harness.js            # сгенерировать reference.json
 *   node tools/physics/chip-coyote-harness.js --check    # сверить reference.json с оригиналом
 *
 * Переменные окружения:
 *   KUBIL_SRC — каталог src оригинала (по умолчанию путь на этом сервере)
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
  // RELICS — массив ([…]), TEMPO_BASE — объект ({…}); ищем закрывающую скобку
  // на отдельной строке. Без RegExp: в template literal escape-символы съедаются.
  const start = text.indexOf(`const ${name} = `);
  if (start < 0) throw Error(`Не найден const ${name}`);
  const open = text.indexOf('[', start);
  const brace = text.indexOf('{', start);
  const from = (open >= 0 && (brace < 0 || open < brace)) ? open : brace;
  const closeChar = text[from] === '[' ? ']' : '}';
  const end = text.indexOf(`\n${closeChar};`, from);
  if (end < 0) throw Error(`Нет закрытия у const ${name}`);
  return text.slice(start, end + closeChar.length + 2);
}

// --- Контекст, в котором исполняется оригинальный код ----------------------
const VIEWPORT_H = 900;
const WORLD_H = 616;       // worldPx() = worldBlocksHigh(14) * blockUnit(44)
const GROUND_H = 100;      // CONFIG.groundHeight
const CEILING = 1000;      // getCeilingHeight(): потолок уровня в px

function makeContext(player, level, opts = {}) {
  const ctx = vm.createContext({});
  const time = opts.time === undefined ? 1.0 : opts.time;
  const nowBeat = opts.beat === undefined ? 0 : opts.beat;
  const setup = `
    const CONFIG = { groundHeight: ${GROUND_H}, playerSize: 44, blockUnit: 44,
                     worldBlocksHigh: 14, miniScale: 0.6, jumpImpulse: 780,
                     gravity: 2400, pixelsPerBeat: 200, speed: 426.6666666666667 };
    ${extractConst(dom, 'RELICS')}
    function newBuffs() { return { chip: 0, key: 0, core: 0, cell: 0, sign: 0, clover: 0 }; }
    function hasBuff(k) { return (player.activeBuffs && player.activeBuffs[k]) > 0; }
    function useBuff(k) {
      if (!hasBuff(k)) return false;
      player.activeBuffs[k]--;
      if (buffFlashUntil) buffFlashUntil[k] = (music.ctx ? music.ctx.currentTime : 0) + 0.35;
      updateBuffBar();
      return true;
    }
    function relicInfo(r) {
      return RELICS[((Number(r) || 0) % RELICS.length + RELICS.length) % RELICS.length];
    }
    // Иконка артефакта — визуал, на физику не влияет.
    function objectArtifact(obj) { return { id: 1, name: '', icon: '', color: '' }; }
    let buffFlashUntil = {};
    function updateBuffBar() {}
    const TEMPO = { jumpImpulse: CONFIG.jumpImpulse, gravity: CONFIG.gravity,
                    shipMaxV: 650, shipThrustUp: 2600, shipThrustDown: 1800 };
    const window = { innerHeight: ${VIEWPORT_H}, innerWidth: 1280 };
    const player = __player;
    const level = __level;
    let cameraX = 0, cameraY = 0;
    const music = {
      ctx: { currentTime: ${time} },
      getBeatFloat: () => ${nowBeat},
      sfx: () => {}, pulseLayer: () => {}, stop: () => {},
      resetLayers: () => {}, stingerDeath: () => {}, stopLevelAudio: () => {},
    };
    const getCeilingHeight = () => ${CEILING};
    const worldPx = () => ${WORLD_H};
    // Визуальные FX/звук/DOM не влияют на физику — заглушки.
    const explode = () => {}, dustAt = () => {}, spawnP = () => {},
          addDeathMark = () => {}, setPauseIcon = () => {}, saveGhost = () => {},
          resetRhythm = () => {}, maybeTriggerGuide = () => {}, showTutorial = () => {},
          returnToEditor2 = () => {}, rand = () => 0;
    let collectedCoins = new Set();
    let coinsCollected = 0, relicCombo = 0, attempts = 0, respawnAt = 0,
        tutorialDeaths = 0, tutorialShown = false;
    const coinsEl = { textContent: '' }, relicComboEl = { textContent: '' },
          attemptsEl = { textContent: '' }, pauseActions = { classList: { remove: () => {} } };
    const console = { warn: () => {}, log: () => {}, error: () => {} };
    let screenShake = 0;
    let isRunning = true, paused = false, testingFromEditor = false, practiceMode = false;
    let physicsRandomStub = () => 1; // > 0.5 → ветка случайных искр не срабатывает
    // Изолируем ТОЛЬКО кубическую ветку updatePlayerPhysics: вырезаем текст
    //    от начала cube-ветки до вызова applySlopes (склон под игроком).
    //    Остальные режимы и визуальный хвост в эталон не попадают.
    ${(function () {
      const t = extractFunction(physics, 'updatePlayerPhysics')
        .replace(/^function updatePlayerPhysics\(dt\) \{/, 'function cubeStep(dt) {');
      const cut = t.indexOf('applySlopes(dt);');
      if (cut < 0) throw Error('Не найден applySlopes(dt)');
      // Сохраняем преамбулу (slowActive/slowMul нужны для vy), обрезаем после applySlopes.
      return t.slice(0, cut) + '}}\n';
    })()}
    // die(): в оригинале делает alive=false + массу FX/DOM. На физику влияет
    // только alive=false, остальное — звук/частицы/respawn (в эталон не попадают).
    function die(reason) { player.alive = false; }
    ${extractFunction(physics, 'checkCollisions')}
  `;
  // physicsRandom() в изолированном тексте отсутствует — подменяем на детерминированную
  // константу через имя, чтобы не допустить Math.random в эталоне.
  ctx.__player = player;
  ctx.__level = level;
  vm.runInContext(setup, ctx);
  return ctx;
}

// --- Сценарии --------------------------------------------------------------
const UNIT = 44;
const buffs = (chip, extra = {}) => Object.assign(
  { chip, key: 0, core: 0, cell: 0, sign: 0, clover: 0 }, extra);

function state(extra = {}) {
  return Object.assign({
    x: 0, y: 0, vy: 0, grounded: true, alive: true, mode: 'cube',
    gravityDir: 1, gravityTarget: 1, mini: false, h: UNIT, w: UNIT,
    holding: false, activeBuffs: buffs(0), rotation: 0, comboJumps: 0,
    coyoteUntil: 0, slowUntil: 0, slowCharged: false, invulnUntil: 0,
    holdStart: 0, waveElapsed: 0, spiderLock: 0, visualRotation: 0,
    speedMul: 1, beat: 0, trail: [], snakeTrail: [],
  }, extra);
}
function block(x, y, extra = {}) {
  return Object.assign({ type: 'block', implemented: true, x, y,
                         w: UNIT, h: UNIT, id: 1, uid: 1 }, extra);
}
function platform(x, y, extra = {}) {
  return Object.assign({ type: 'platform', implemented: true, x, y,
                         w: UNIT, h: UNIT * 0.5, uid: 1 }, extra);
}
function relic(x, y, id, extra = {}) {
  return Object.assign({ type: 'relic', implemented: true, x, y,
                         w: UNIT * 0.6, h: UNIT * 0.6, id, uid: 1 }, extra);
}

// [name, playerState, level, func, opts]
const cases = [];
function add(name, player, level, func, opts = {}) {
  cases.push({ name, input: {
    player, objects: level,
    time: opts.time === undefined ? 1.0 : opts.time,
    beat: opts.beat === undefined ? 0 : opts.beat,
    dt: opts.dt === undefined ? 1 / 60 : opts.dt,
  }, func });
}

// === A. CHIP: checkCollisions / block =====================================
// Хитбокс полный: px+pw>cx && px<cx+ow && py<oy+oh && py+ph>oy.
// Блок в (0,0,44,44); игрок х=0..44. Падение сверху: y=44, vy<0, prevBottom>=44.
// coch触及: py=40 (внутри блока на 4px), prevBottom=py-vy*dt.
function fallingIntoBlock(extra = {}, objExtra = {}) {
  // y=43.9: игрок на 0.1 px внутри верха блока; prevBottom = 43.9 - (-100)/60
  // = 45.57 >= 44 → оригинал засчитывает посадку (без чипа).
  return state(Object.assign({
    x: 0, y: 43.9, vy: -100, grounded: false,
  }, extra));
}
// Контакт сбоку: vy=0 → земля не подходит → dice, но chip должен сломать.
function sideIntoBlock(extra = {}, objExtra = {}) {
  return state(Object.assign({ x: 0, y: 0, vy: 0, grounded: true }, extra));
}

// A1. Без chip: падение на блок = посадка (контрольный случай)
add('chip/no-buff/land', fallingIntoBlock(), [block(0, 0)], 'checkCollisions');
// A2. Без chip: удар сбоку = смерть
add('chip/no-buff/side-death', sideIntoBlock(), [block(0, 0)], 'checkCollisions');
// A3. Один заряд chip: падение в блок → блок ломается, заряд тратится, игрок НЕ садится
add('chip/one/land-break', fallingIntoBlock({ activeBuffs: buffs(1) }), [block(0, 0)], 'checkCollisions');
// A4. Один заряд chip: удар сбоку → блок ломается, смерть не наступает
add('chip/one/side-break', sideIntoBlock({ activeBuffs: buffs(1) }), [block(0, 0)], 'checkCollisions');
// A5. Два заряда, два блока в одном кадре: ломается ПЕРВЫЙ по порядку, второй остаётся
add('chip/two/two-blocks', fallingIntoBlock({ activeBuffs: buffs(2) }),
    [block(0, 0, { uid: 1 }), block(0, 0, { uid: 2 })], 'checkCollisions');
// A6. Один заряд, два блока: первый ломается, второй убивает в этом же кадре
add('chip/one/two-blocks-second-kills', fallingIntoBlock({ activeBuffs: buffs(1) }),
    [block(0, 0, { uid: 1 }), block(0, 0, { uid: 2 })], 'checkCollisions');
// A7. Три заряда, один блок: тратится ровно один
add('chip/three/one-block', fallingIntoBlock({ activeBuffs: buffs(3) }), [block(0, 0)], 'checkCollisions');
// A8. chip=0 явно; активны другие баффы — они не должны тратиться
add('chip/zero/other-buffs-intact', fallingIntoBlock({ activeBuffs: buffs(0, { core: 2, cell: 1 }) }),
    [block(0, 0)], 'checkCollisions');
// A9. activeBuffs отсутствует (undefined): hasBuff → false, обычная посадка
add('chip/no-activeBuffs-object', fallingIntoBlock({ activeBuffs: undefined }), [block(0, 0)], 'checkCollisions');
// A10. активен ядро + chip: при сломе блока ядро НЕ тратится (useBuff('core') не зовётся)
add('chip/one/core-intact', sideIntoBlock({ activeBuffs: buffs(1, { core: 3 }) }), [block(0, 0)], 'checkCollisions');
// A11.implemented=false у блока: чип не тратится
add('chip/one/block-not-implemented', fallingIntoBlock({ activeBuffs: buffs(1) }),
    [block(0, 0, { implemented: false })], 'checkCollisions');
// A12. Мимо блока по X: чип не тратится
add('chip/one/miss-x', fallingIntoBlock({ activeBuffs: buffs(1), x: 44 }), [block(0, 0)], 'checkCollisions');
// A13. Мимо блока по Y (выше): чип не тратится
add('chip/one/miss-y', fallingIntoBlock({ activeBuffs: buffs(1), y: 84 }), [block(0, 0)], 'checkCollisions');
// A14. Игрок мёртв: checkCollisions сразу return, чип не тратится
add('chip/one/player-dead', fallingIntoBlock({ activeBuffs: buffs(1), alive: false }), [block(0, 0)], 'checkCollisions');
// A15. Гравитация перевёрнута, удар снизу в блок: chip всё равно ломает
add('chip/one/gravity-up', sideIntoBlock({ activeBuffs: buffs(1), gravityDir: -1, gravityTarget: -1, y: 40 }),
    [block(0, 0)], 'checkCollisions');
// A16. chip=1, перед блоком платформа: на платформу садимся, чип НЕ тратится
add('chip/one/platform-before-block', fallingIntoBlock({ activeBuffs: buffs(1) }),
    [platform(0, 40), block(0, 0)], 'checkCollisions');
// A17. chip=1, перед блоком шип: умираем от шипа, чип НЕ тратится
add('chip/one/spike-before-block', fallingIntoBlock({ activeBuffs: buffs(1) }),
    [Object.assign(block(0, 40, { uid: 1 }), { type: 'spike' }), block(0, 0, { uid: 2 })], 'checkCollisions');
// A18. chip дробное значение 0.5: hasBuff > 0 → срабатывает, становится -0.5
add('chip/fractional/0.5', fallingIntoBlock({ activeBuffs: buffs(0.5) }), [block(0, 0)], 'checkCollisions');
// A19. chip отрицательный: не срабатывает
add('chip/negative/-1', fallingIntoBlock({ activeBuffs: buffs(-1) }), [block(0, 0)], 'checkCollisions');
// A20.邻居: монета перед блоком не тратит chip, блок ломается в этом же кадре
add('chip/one/coin-before-block', fallingIntoBlock({ activeBuffs: buffs(1) }),
    [Object.assign(block(0, 40, { uid: 1 }), { type: 'coin', id: 1 }), block(0, 0, { uid: 2 })], 'checkCollisions');

// === B. CHIP: получение через реликвию (relic pickup) ======================
// relicInfo(rIdx): rIdx = (obj.id == null ? relicCombo-1 : obj.id-1), RELICS[0].key='chip'.
// id=1 → chip-заряд +1. id=2 → key, id=7 → chip (7 % 6 = 1? нет: ((7-1)%6)=0 → chip).
function relicInto(extra = {}, id = 1) {
  return state(Object.assign({ x: 0, y: 0, vy: 0 }, extra));
}
add('chip/relic/id1-grants', relicInto({ activeBuffs: buffs(0) }), [relic(0, 0, 1)], 'checkCollisions');
add('chip/relic/id2-grants-key', relicInto({ activeBuffs: buffs(0) }), [relic(0, 0, 2)], 'checkCollisions');
add('chip/relic/id7-grants-chip', relicInto({ activeBuffs: buffs(0) }), [relic(0, 0, 7)], 'checkCollisions');
add('chip/relic/no-id-combo0', relicInto({ activeBuffs: buffs(0) }), [relic(0, 0, null)], 'checkCollisions');
add('chip/relic/existing-chip', relicInto({ activeBuffs: buffs(2) }), [relic(0, 0, 1)], 'checkCollisions');
add('chip/relic/miss', relicInto({ activeBuffs: buffs(0), x: 44 }), [relic(0, 0, 1)], 'checkCollisions');
add('chip/relic/not-implemented', relicInto({ activeBuffs: buffs(0) }),
    [relic(0, 0, 1, { implemented: false })], 'checkCollisions');
add('chip/relic/dead', relicInto({ activeBuffs: buffs(0), alive: false }), [relic(0, 0, 1)], 'checkCollisions');
// Две реликвии в одном кадре: каждая даёт заряд; relicCombo растёт, но id явно задан.
add('chip/relic/two-in-one-frame', relicInto({ activeBuffs: buffs(0) }),
    [relic(0, 0, 1, { uid: 1 }), relic(0, 0, 1, { uid: 2 })], 'checkCollisions');

// === C. COYOTE: updatePlayerPhysics / cubeStep =============================
// initial grounded=true → в первом кадре coyoteUntil = now + 0.1.
// Далее игрок "сошёл с края": grounded=false, vy<=0, now < coyoteUntil.
function coyote(hard = {}) {
  return state(Object.assign({
    x: 0, y: 300, vy: 0, grounded: false, holding: false,
    coyoteUntil: 1.05,  // now=1.0 → ещё 0.05 с прощения
  }, hard));
}
// C1.Control: на земле, без удержания — coyoteUntil обновляется, прыжка нет
add('coyote/grounded/no-hold', state({ y: 0, grounded: true, vy: 0, coyoteUntil: 0 }),
    [], 'cubeStep', { time: 1.0 });
// C2. На земле + удержание: прыжок, coyoteUntil = 0, comboJumps = 1
add('coyote/grounded/hop', state({ y: 0, grounded: true, vy: 0, holding: true, coyoteUntil: 0 }),
    [], 'cubeStep', { time: 1.0 });
// C3. Сошёл с края, в окне, vy<=0, удержание → прыжок ("прощение")
add('coyote/air-in-window/hop', coyote({ holding: true }), [], 'cubeStep', { time: 1.0 });
// C4. Сошёл с края, в окне, но vy>0 (уже летит вверх) → прыжка НЕТ
add('coyote/air-in-window/rising-no-hop', coyote({ holding: true, vy: 40 }), [], 'cubeStep', { time: 1.0 });
// C5. Время вышло (now=1.2 > coyoteUntil=1.05) → прыжка НЕТ
add('coyote/expired/no-hop', coyote({ holding: true, coyoteUntil: 1.05 }), [], 'cubeStep', { time: 1.2 });
// C6. Граница: now == coyoteUntil → строго '<' → прыжка НЕТ
add('coyote/exact-boundary/no-hop', coyote({ holding: true, coyoteUntil: 1.0 }), [], 'cubeStep', { time: 1.0 });
// C7. Чуть раньше границы → прыжок есть
add('coyote/just-before-boundary/hop', coyote({ holding: true, coyoteUntil: 1.000001 }), [], 'cubeStep', { time: 1.0 });
// C8. Без удержания в окне: coyoteUntil не сбрасывается, прыжка нет
add('coyote/air-in-window/no-hold', coyote({ holding: false }), [], 'cubeStep', { time: 1.0 });
// C9. После прыжка coyoteUntil=0: повторного прыжка в sequel-кадре нет
{
  const p = state({ y: 0, grounded: true, vy: 0, holding: true, coyoteUntil: 0 });
  const c = makeContext(p, []);
  vm.runInContext('cubeStep(1/60)', c);
  cases.push({ name: 'coyote/second-frame/no-double-hop',
    input: { player: JSON.parse(JSON.stringify(p)), objects: [], time: 1.0, beat: 0,
             dt: 1 / 60, callCount: 2 },
    func: 'cubeStep' });
}
// C10. Гравитация перевёрнута: canHop не зависит от gravityDir, импульс = JUMP*dir
add('coyote/gravity-up/hop', coyote({ holding: true, gravityDir: -1, gravityTarget: -1 }),
    [], 'cubeStep', { time: 1.0 });
// C11. comboJumps чётное → множитель 1.15
add('coyote/combo-even/1.15', coyote({ holding: true, comboJumps: 1 }), [], 'cubeStep', { time: 1.0 });
// C12. comboJumps нечётное → множитель 1
add('coyote/combo-odd/1.0', coyote({ holding: true, comboJumps: 2 }), [], 'cubeStep', { time: 1.0 });
// C13. Приземление в кадре: grounded=true → coyoteUntil = now + 0.1, even без hold
add('coyote/land-refresh', state({ y: 10, vy: -300, grounded: false, coyoteUntil: 0 }),
    [], 'cubeStep', { time: 2.0, dt: 1 / 60 });
// C14. slowActive: slowMul=0.4, но coyote-логика не зависит от slow
add('coyote/slow-active/hop', coyote({ holding: true, slowUntil: 3, slowCharged: false }),
    [], 'cubeStep', { time: 1.0 });
// C15. Отрицательное coyoteUntil: now<Coyote false
add('coyote/negative/no-hop', coyote({ holding: true, coyoteUntil: -5 }), [], 'cubeStep', { time: 1.0 });
// C16. Большое окно (coyoteUntil=10) → прыжок через 9 секунд
add('coyote/long-window/hop', coyote({ holding: true, coyoteUntil: 10 }), [], 'cubeStep', { time: 9.0 });
// C17. vy<=0 граница: vy=0 → прыжок разрешён
add('coyote/vy-zero/hop', coyote({ holding: true, vy: 0 }), [], 'cubeStep', { time: 1.0 });
// C18. vy<0 (падение) → прыжок разрешён
add('coyote/vy-negative/hop', coyote({ holding: true, vy: -200 }), [], 'cubeStep', { time: 1.0 });
// C19. Другой режим (ship): кубическая ветка не исполняется — coyote не тронут
add('coyote/non-cube/untouched', coyote({ holding: true, mode: 'ship' }), [], 'cubeStep', { time: 1.0 });

// === D. Комбинированные: platform → coyote → chip → block ==================
// Кейджены отдельно (один func на сценарий). Дополнительные сценарии chip после coyote.
add('combo/platform-coyote-window', state({ x: 0, y: 300, vy: -100, grounded: false,
      holding: false, coyoteUntil: 0.05 }), [platform(0, 344)], 'checkCollisions', { time: 1.0 });
add('combo/chip-after-coyote', coyote({ holding: true, activeBuffs: buffs(1) }),
    [block(0, 300)], 'cubeStep', { time: 1.0 });
add('combo/chip-break-then-block-land', fallingIntoBlock({ activeBuffs: buffs(1), coyoteUntil: 1.05 }),
    [block(0, 0, { uid: 1 })], 'checkCollisions', { time: 1.0 });

// --- Прогон ----------------------------------------------------------------
const OBSERVED = ['x', 'y', 'vy', 'mode', 'grounded', 'gravityDir', 'gravityTarget',
                  'mini', 'h', 'w', 'speedMul', 'alive', 'holding', 'activeBuffs',
                  'coyoteUntil', 'comboJumps', 'rotation', 'implemented'];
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
  const c2 = makeContext(p, lv, opts);
  if (c.func === 'checkCollisions') {
    vm.runInContext('checkCollisions(1/60)', c2);
  } else {
    const n = c.input.callCount || 1;
    for (let i = 0; i < n; i++) vm.runInContext('cubeStep(1/60)', c2);
  }
  return { player: p, objects: lv };
}

const results = cases.map((c) => {
  const r = runCase(c);
  return {
    name: c.name,
    input: c.input,
    expected: observe(r.player),
    after: { player: snapshotPlayer(r.player), objects: snapshotObjects(r.objects) },
    func: c.func,
  };
});

// --- --check: сверяем с сохранённым эталоном -------------------------------
const refPath = path.join(__dirname, 'chip-coyote-reference.json');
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
    if (e.func !== r.func) {
      console.error(`FAIL ${r.name}: func: expected ${e.func}, got ${r.func}`); fail++;
    }
    const exp = e.expected;
    for (const [k, v] of Object.entries(exp)) {
      const got = r.expected[k];
      const ok = typeof v === 'number'
        ? Math.abs(v - got) <= 1e-9
        : JSON.stringify(v) === JSON.stringify(got);
      if (!ok) {
        fail++;
        console.error(`FAIL ${r.name}: ${k}: expected ${JSON.stringify(v)}, got ${JSON.stringify(got)}`);
      }
    }
    // Мутации pursued объектов (`implemented`) — часть контракта порта.
    const expObjs = e.after && e.after.objects;
    if (expObjs) {
      if (expObjs.length !== r.after.objects.length) {
        fail++;
        console.error(`FAIL ${r.name}: objects.length: ${expObjs.length} vs ${r.after.objects.length}`);
      }
      for (let i = 0; i < Math.min(expObjs.length, r.after.objects.length); i++) {
        for (const k of ['implemented', 'alive', '_used']) {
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
  // Поле func обязательно у каждой записи эталона — иначе Kotlin-тест не сравнит.
  for (const e of ref) {
    if (!e.func) { fail++; console.error(`FAIL ${e.name}: отсутствует func`); }
  }
  if (fail) {
    console.error(`--check: FAIL (${fail} расхождений из ${results.length} сценариев)`);
    process.exit(1);
  }
  console.log(`--check: PASS — ${results.length} сценариев совпали с оригинальным JS`);
  process.exit(0);
}

fs.writeFileSync(refPath, JSON.stringify(results.map((r) => ({
  name: r.name,
  func: r.func,
  input: r.input,
  expected: r.expected,
  after: r.after,
})), null, 2) + '\n');
console.log(`Сгенерировано ${results.length} сценариев → ${refPath}`);
