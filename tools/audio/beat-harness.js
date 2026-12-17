'use strict';
/**
 * Эталон для часов бита (BeatClock) Android-порта Kubik.
 *
 * Харнесс исполняет НАСТОЯЩИЙ исходник 01-music.js через node:vm, подменив
 * браузерное окружение (document/localStorage/window/console) управляемыми
 * заглушками. Никакой логики «от себя»: все значения берутся из реального
 * MusicEngine.getLevelBeat()/getBeatFloat()/ensureLevelAudio()/... .
 *
 * Запуск:
 *   node tools/audio/beat-harness.js             # сгенерировать beat-reference.json
 *   node tools/audio/beat-harness.js --check     # сверить reference.json с оригиналом
 *
 * Переменные окружения:
 *   KUBIL_SRC  — каталог src оригинала (по умолчанию путь на этом сервере)
 */
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const src = process.env.KUBIL_SRC ||
  '/home/agent/.openclaw/workspace/GD/gd-core/src';
const MUSIC_FILE = path.join(src, '01-music/01-music.js');
const musicSrc = fs.readFileSync(MUSIC_FILE, 'utf8');

// ---------------------------------------------------------------------------
// Заглушки браузерного окружения
// ---------------------------------------------------------------------------

// Управляемый <audio>. currentTime НЕ тикает сам — тест задаёт его явно,
// чтобы эталон был детерминированным (никакого performance.now/Date.now).
class FakeAudio {
  constructor(opts = {}) {
    this.readyState = opts.readyState === undefined ? 0 : opts.readyState;
    this.duration = opts.duration === undefined ? 0 : opts.duration;
    this.currentTime = opts.currentTime === undefined ? 0 : opts.currentTime;
    this.paused = opts.paused === undefined ? true : opts.paused;
    this.loop = false;
    this.preload = '';
    this.crossOrigin = '';
    this.src = '';
    this.playCount = 0;
    this.pauseCount = 0;
    this.playError = !!opts.playError;
  }
  play() {
    this.playCount++;
    if (this.playError) return Promise.reject(new Error('autoplay denied'));
    this.paused = false;
    return Promise.resolve();
  }
  pause() { this.pauseCount++; this.paused = true; }
}

// Управляемый AudioContext: только currentTime/state/resume — ровно то,
// что читает getBeatFloat(). Никаких Oscillator'ов в этих сценариях не нужно.
class FakeAudioContext {
  constructor(opts = {}) {
    this.currentTime = opts.currentTime === undefined ? 0 : opts.currentTime;
    this.state = opts.state === undefined ? 'running' : opts.state;
    this.sampleRate = 48000;
    this.destination = {};
  }
  resume() { this.state = 'running'; return Promise.resolve(); }
}

function makeEngine(opts = {}) {
  // localStorage: 'off' включает musicV2=off (ветка без <audio>).
  const storage = {
    gd_music_v2: opts.musicV2 === false ? 'off' : 'on'
  };
  const audioOpts = opts.audio || {};
  const created = [];
  const document = {
    createElement(tag) {
      if (tag !== 'audio') throw new Error('unexpected createElement: ' + tag);
      const a = new FakeAudio(audioOpts);
      created.push(a);
      return a;
    }
  };
  const localStorage = {
    getItem(k) { return Object.prototype.hasOwnProperty.call(storage, k) ? storage[k] : null; },
    setItem(k, v) { storage[k] = String(v); }
  };
  const window = { AudioContext: FakeAudioContext, webkitAudioContext: FakeAudioContext };
  const warnings = [];
  const consoleStub = { warn: (m) => warnings.push(String(m)), log: () => {}, error: () => {} };

  const context = vm.createContext({
    document, localStorage, window, console: consoleStub,
    MUSIC_BASE: 'https://arsi3000.github.io/Kubil/music/',
    Uint8Array, Math, Number, Object, Array, Promise, Error, setTimeout, clearTimeout,
    AbortController, fetch: () => Promise.reject(new Error('no fetch in harness'))
  });
  vm.runInContext(musicSrc + '\n;globalThis.__MusicEngine = MusicEngine;', context,
    { filename: '01-music.js' });
  const engine = new context.__MusicEngine();

  // init() создаёт Gain/Compressor/Analyser — в этих сценариях Sound не playing,
  // поэтому достаточно вручную воткнуть ctx минимальной заглушкой, когда нужно.
  function ensureCtx(t) {
    if (!engine.ctx) {
      engine.ctx = new FakeAudioContext({ currentTime: t });
    }
    return engine.ctx;
  }
  function ensureAudioMeta(meta) {
    if (meta) {
      engine.levelBpm = meta.bpm === undefined ? null : meta.bpm;
      engine.gridBpm = engine.levelBpm;
    }
  }
  return { engine, created, warnings, ensureCtx, ensureAudioMeta };
}

// ---------------------------------------------------------------------------
// Построение сценариев
// Каждый сценарий: {name, func, input, steps}
// steps — малокоммд: каждая команда задаёт состояние часов и дёргает функцию.
// В эталон пишется массив beats (по одному значению на команду) плюс
// финальные fallbackBeat / currentTime / paused / readyState и флаг warned.
// ---------------------------------------------------------------------------

//Helpers: commands are plain objects, applied in order.
// { readyState, duration, currentTime, paused } -> set on audio before call
// { dt } -> dt argument for getLevelBeat
// { call: 'getLevelBeat' | 'getBeatFloat' } -> which function to call
// { ctxTime } -> set AudioContext.currentTime (for the ctx clock branch)
// { action: 'pause'|'resume'|'restart'|'stop' }

function scenario(name, func, setup, steps, opts = {}) {
  return { name, func, setup: setup || {}, steps, opts };
}

const scenarios = [];

// --- A. Трек играет: readyState 0/1/2/4, duration есть/нет -----------------
for (const rs of [0, 1, 2, 4]) {
  for (const hasDur of [true, false]) {
    const bpm = 128;
    const audio = { readyState: rs, duration: hasDur ? 100 : 0,
                    currentTime: 0, paused: false };
    const steps = [
      { currentTime: 0, dt: 1 / 60, call: 'getLevelBeat' },
      { currentTime: 0.5, dt: 1 / 60, call: 'getLevelBeat' },
      { currentTime: 1.0, dt: 1 / 60, call: 'getLevelBeat' }
    ];
    scenarios.push(scenario(
      `ready/${rs}/duration-${hasDur ? 'yes' : 'no'}/playing`,
      'getLevelBeat',
      { bpm, audio },
      steps
    ));
  }
}

// --- B. getBeatFloat с треком (здесь dt внутри всегда 0) --------------------
for (const rs of [0, 1, 2, 4]) {
  scenarios.push(scenario(
    `getBeatFloat/ready-${rs}/duration-yes`,
    'getBeatFloat',
    { bpm: 128, audio: { readyState: rs, duration: 10, currentTime: 0, paused: false } },
    [
      { currentTime: 0, call: 'getBeatFloat' },
      { currentTime: 0.25, call: 'getBeatFloat' },
      { currentTime: 2, call: 'getBeatFloat' }
    ]
  ));
}

// --- C. fallback накапливается, когда трек не готов, и НЕ скачет назад -----
// readyState 1 (не готов), duration есть, paused=false -> условие строки 65
// не проходит (readyState<2), значит идёт fallback по dt (строка 69).
// Затем readyState=4 -> переключение на часы трека; проверяем, что бит не
// ушёл назад: currentTime в момент переключения выбран так, что
// trackBeat >= fallbackBeat.
scenarios.push(scenario(
  'fallback-to-track/switch-no-backjump',
  'getLevelBeat',
  { bpm: 128, audio: { readyState: 1, duration: 100, currentTime: 0, paused: false } },
  [
    { dt: 1 / 60, call: 'getLevelBeat' },
    { dt: 1 / 60, call: 'getLevelBeat' },
    { dt: 1 / 60, call: 'getLevelBeat' },
    { dt: 1 / 30, call: 'getLevelBeat' },
    // fallbackBeat ≈ 4 * (1/60)*128/60 + (1/30)*128/60 ≈ 0.1422
    // currentTime=0.1 -> trackBeat = 0.1*128/60 ≈ 0.2133 > fallback
    { readyState: 4, currentTime: 0.1, dt: 1 / 60, call: 'getLevelBeat' },
    { currentTime: 0.2, dt: 1 / 60, call: 'getLevelBeat' },
    { currentTime: 0.3, dt: 1 / 60, call: 'getLevelBeat' }
  ]
));

// Тот же переход, но currentTime маленький — в оригинале бит ВСЁ РАВНО
// перескакивает на trackBeat (это задокументированное поведение: строка 66
// ПРИСВАИВАЕТ fallbackBeat = currentTime*bpm/60, а не max(...)).
scenarios.push(scenario(
  'fallback-to-track/switch-can-jump-back',
  'getLevelBeat',
  { bpm: 128, audio: { readyState: 1, duration: 100, currentTime: 0, paused: false } },
  [
    { dt: 1 / 60, call: 'getLevelBeat' },
    { dt: 1 / 60, call: 'getLevelBeat' },
    { dt: 1 / 60, call: 'getLevelBeat' },
    { dt: 1 / 60, call: 'getLevelBeat' },
    { dt: 1 / 60, call: 'getLevelBeat' },
    { dt: 1 / 60, call: 'getLevelBeat' },
    { dt: 1 / 60, call: 'getLevelBeat' },
    { dt: 1 / 60, call: 'getLevelBeat' },
    { dt: 1 / 60, call: 'getLevelBeat' },
    { dt: 1 / 60, call: 'getLevelBeat' }, // ≈0.3556
    { readyState: 4, currentTime: 0.05, dt: 1 / 60, call: 'getLevelBeat' } // -> 0.1067
  ]
));

// --- D. Пауза / резюм ------------------------------------------------------
scenarios.push(scenario(
  'pause-resume/track-clock',
  'getLevelBeat',
  { bpm: 128, audio: { readyState: 4, duration: 100, currentTime: 0, paused: false } },
  [
    { currentTime: 0.5, dt: 1 / 60, call: 'getLevelBeat' },
    { currentTime: 1.0, dt: 1 / 60, call: 'getLevelBeat' },
    { action: 'pause', dt: 1 / 60, call: 'getLevelBeat' },   // paused=true -> fallback += dt
    { dt: 1 / 60, call: 'getLevelBeat' },
    { dt: 1 / 60, call: 'getLevelBeat' },
    { action: 'resume', currentTime: 1.2, dt: 1 / 60, call: 'getLevelBeat' }
  ]
));

// --- E. Рестарт уровня: ensureLevelAudio сбрасывает fallbackBeat = 0 -------
scenarios.push(scenario(
  'restart/level-rebuild-resets-fallback',
  'getLevelBeat',
  { bpm: 128, audio: { readyState: 0, duration: 0, currentTime: 0, paused: false } },
  [
    { dt: 1 / 60, call: 'getLevelBeat' },
    { dt: 1 / 60, call: 'getLevelBeat' },
    { dt: 1 / 60, call: 'getLevelBeat' },
    { dt: 1 / 60, call: 'getLevelBeat' },
    { dt: 1 / 60, call: 'getLevelBeat' },
    { action: 'restart', dt: 1 / 60, call: 'getLevelBeat' } // новый <audio>, fallback=0
  ]
));

// --- F. Разные BPM и dt ----------------------------------------------------
for (const bpm of [60, 75, 100, 120, 128, 140, 174, 200, 300]) {
  scenarios.push(scenario(
    `bpm-${bpm}/dt-1-60/fallback`,
    'getLevelBeat',
    { bpm, audio: { readyState: 0, duration: 100, currentTime: 0, paused: false } },
    [0, 1, 2, 3, 4, 5, 6, 7, 8, 9].map(() => ({ dt: 1 / 60, call: 'getLevelBeat' }))
  ));
}
for (const dt of [1 / 30, 0, 0.05, 0.25, 1]) {
  scenarios.push(scenario(
    `dt-${String(dt).replace('.', '_')}/fallback`,
    'getLevelBeat',
    { bpm: 128, audio: { readyState: 0, duration: 100, currentTime: 0, paused: false } },
    [
      { dt, call: 'getLevelBeat' },
      { dt, call: 'getLevelBeat' },
      { dt, call: 'getLevelBeat' }
    ]
  ));
}
// Трек готов: dt НЕ влияет на результат (ветка строки 65).
scenarios.push(scenario(
  'track-clock/dt-ignored',
  'getLevelBeat',
  { bpm: 128, audio: { readyState: 4, duration: 100, currentTime: 1, paused: false } },
  [
    { dt: 0, call: 'getLevelBeat' },
    { dt: 0.25, call: 'getLevelBeat' },
    { dt: 1, call: 'getLevelBeat' }
  ]
));

// --- G. Музыка V2 выключена / ctx не создан --------------------------------
scenarios.push(scenario(
  'musicV2-off/getLevelBeat-null',
  'getLevelBeat',
  { musicV2: false, bpm: 128, audio: { readyState: 4, duration: 100, currentTime: 5, paused: false } },
  [
    { dt: 1 / 60, call: 'getLevelBeat' },
    { dt: 1 / 60, call: 'getLevelBeat' }
  ]
));
scenarios.push(scenario(
  'musicV2-off/getBeatFloat-zero-no-ctx',
  'getBeatFloat',
  { musicV2: false, bpm: 128, audio: { readyState: 4, duration: 100, currentTime: 5, paused: false } },
  [
    { call: 'getBeatFloat' },
    { call: 'getBeatFloat' }
  ]
));
scenarios.push(scenario(
  'ctx-clock/no-audio/isPlaying-true',
  'getBeatFloat',
  { musicV2: true, bpm: 128, noAudio: true },
  [
    { ctxTime: 0, call: 'getBeatFloat' },
    { ctxTime: 0.5, call: 'getBeatFloat' },
    { ctxTime: 1, call: 'getBeatFloat' },
    { ctxTime: 2.5, call: 'getBeatFloat' }
  ],
  { ctxClock: true }
));
scenarios.push(scenario(
  'ctx-clock/no-ctx-returns-zero',
  'getBeatFloat',
  { musicV2: true, bpm: 128, noAudio: true },
  [
    { call: 'getBeatFloat' },
    { call: 'getBeatFloat' }
  ]
));

// --- H. levelBpm=null (ensureLevelAudio не звали) — защитный || 128 --------
scenarios.push(scenario(
  'levelBpm-null/fallback-uses-128',
  'getLevelBeat',
  { bpm: 128, noBpm: true, audio: { readyState: 0, duration: 100, currentTime: 0, paused: false } },
  [
    { dt: 1 / 60, call: 'getLevelBeat' },
    { dt: 1 / 60, call: 'getLevelBeat' },
    { dt: 1 / 60, call: 'getLevelBeat' }
  ]
));

// --- I. duration=0 / NaN — ветка не срабатывает --------------------------
scenarios.push(scenario(
  'duration-zero/fallback',
  'getLevelBeat',
  { bpm: 128, audio: { readyState: 4, duration: 0, currentTime: 3, paused: false } },
  [
    { dt: 1 / 60, call: 'getLevelBeat' },
    { dt: 1 / 60, call: 'getLevelBeat' }
  ]
));

// --- J. Длинная сессия: 10000 кадров по 1/60 ------------------------------
scenarios.push(scenario(
  'long-session/10000-frames-1-60',
  'getLevelBeat',
  { bpm: 128, audio: { readyState: 0, duration: 0, currentTime: 0, paused: false } },
  Array.from({ length: 10000 }, () => ({ dt: 1 / 60, call: 'getLevelBeat' })),
  { thin: true } // в эталон писать не все 10000, а control points (но check считает все)
));

// --- K. ensureLevelAudio / stopLevelAudio / pause / resume как сценарии ----
scenarios.push(scenario(
  'ensureLevelAudio/creates-audio-sets-bpm',
  'ensureLevelAudio',
  { bpm: 99, audio: { readyState: 0, duration: 0, currentTime: 0, paused: false } },
  [
    { action: 'ensure', level: { bpm: 99, music: 'lvl.mp3' }, call: 'getLevelBeat' },
    { dt: 1 / 60, call: 'getLevelBeat' }
  ]
));
scenarios.push(scenario(
  'stopLevelAudio/nulls-fields',
  'stopLevelAudio',
  { bpm: 128, audio: { readyState: 4, duration: 100, currentTime: 2, paused: false } },
  [
    { currentTime: 2, dt: 1 / 60, call: 'getLevelBeat' },
    { action: 'stop', call: 'getLevelBeat' },
    { dt: 1 / 60, call: 'getLevelBeat' }
  ]
));
scenarios.push(scenario(
  'pauseLevelAudio-then-getBeatFloat',
  'getBeatFloat',
  { bpm: 128, audio: { readyState: 4, duration: 100, currentTime: 0, paused: false } },
  [
    { currentTime: 1, call: 'getBeatFloat' },
    { action: 'pause', call: 'getBeatFloat' },
    { action: 'resume', currentTime: 1.1, call: 'getBeatFloat' }
  ]
));

// ---------------------------------------------------------------------------
// Прогон сценария
// ---------------------------------------------------------------------------

function runScenario(sc) {
  const { engine, created, warnings, ensureCtx, ensureAudioMeta } = makeEngine(sc.setup);
  const s = sc.setup;

  if (s.noAudio) {
    // levelAudio остаётся null: «<audio> вовсе нет»
  } else if (s.musicV2 === false) {
    // musicV2=off: ensureLevelAudio() не создаёт <audio>. Эмулируем существующий
    // элемент вручную, чтобы проверить, что musicV2=off всё равно выключает часы трека.
    const a = new FakeAudio(s.audio);
    created.push(a);
    engine.levelAudio = a;
    engine.levelBpm = s.bpm;
    engine.gridBpm = s.bpm;
    a.readyState = s.audio.readyState;
    a.duration = s.audio.duration;
    a.paused = s.audio.paused;
  } else if (!s.noBpm) {
    // Обычный путь: ensureLevelAudio(level) создаёт <audio> и выставляет BPM.
    engine.ensureLevelAudio({ bpm: s.bpm, music: 'track.mp3' });
    // Подменяем readyState/duration/paused из setup (созданный audio — в created[0]).
    const a = created[created.length - 1];
    a.readyState = s.audio.readyState;
    a.duration = s.audio.duration;
    a.currentTime = s.audio.currentTime;
    a.paused = s.audio.paused;
    if (s.audio.playError) { /* play() уже был, ошибка проглочена catch */ }
  } else if (s.noBpm) {
    engine.ensureLevelAudio({ bpm: 128, music: 'track.mp3' });
    engine.levelBpm = null; // эмуляция: levelBpm не задан
    engine.gridBpm = null;
    const a = created[created.length - 1];
    a.readyState = s.audio.readyState;
    a.duration = s.audio.duration;
    a.currentTime = s.audio.currentTime;
    a.paused = s.audio.paused;
  }

  if (sc.opts.ctxClock) {
    // Нет <audio>, но ctx создан и isPlaying=true: ветка строки 271-272.
    engine.ctx = new FakeAudioContext({ currentTime: 0 });
    engine.isPlaying = true;
    engine.startTime = 0;
    engine.bpm = s.bpm;
  }

  const beats = [];
  const trace = [];
  for (let i = 0; i < sc.steps.length; i++) {
    const st = sc.steps[i];
    const a = created[created.length - 1];

    if (st.action === 'pause' && a) { engine.pauseLevelAudio(); }
    if (st.action === 'resume' && a) { engine.resumeLevelAudio(); }
    if (st.action === 'stop') { engine.stopLevelAudio(); }
    if (st.action === 'restart') {
      // ровно то, что делает ensureLevelAudio: stop + новый <audio> + fallback=0
      engine.ensureLevelAudio({ bpm: s.bpm, music: 'track.mp3' });
      const na = created[created.length - 1];
      na.readyState = s.audio.readyState;
      na.duration = s.audio.duration;
      na.paused = s.audio.paused;
    }
    if (st.action === 'ensure') {
      engine.ensureLevelAudio(st.level);
      const na = created[created.length - 1];
      na.readyState = s.audio.readyState;
      na.duration = s.audio.duration;
      na.paused = s.audio.paused;
    }
    if (st.ctxTime !== undefined && engine.ctx) engine.ctx.currentTime = st.ctxTime;
    if (st.readyState !== undefined && a) a.readyState = st.readyState;
    if (st.duration !== undefined && a) a.duration = st.duration;
    if (st.currentTime !== undefined && a) a.currentTime = st.currentTime;
    if (st.paused !== undefined && a) a.paused = st.paused;

    // Актуальный audio может измениться после action=restart/ensure — берём снова.
    const act = created[created.length - 1];
    let val;
    if (st.call === 'getLevelBeat') val = engine.getLevelBeat(st.dt === undefined ? 0 : st.dt);
    else if (st.call === 'getBeatFloat') val = engine.getBeatFloat();
    else if (st.call === 'ensureLevelAudio') val = engine.ensureLevelAudio(st.level);
    else if (st.call === 'stopLevelAudio') val = engine.stopLevelAudio();
    else throw new Error('unknown call ' + st.call);

    beats.push(val === undefined ? null : val);
    if (!sc.opts.thin || i % 1000 === 0 || i >= sc.steps.length - 5) {
      trace.push({ i, beat: val === undefined ? null : val });
    }
    void act;
  }

  const a = created[created.length - 1];
  return {
    beats,
    fallbackBeat: engine.fallbackBeat,
    levelBpm: engine.levelBpm,
    gridBpm: engine.gridBpm,
    musicV2: engine.musicV2,
    audioPresent: !!engine.levelAudio,
    audio: a ? {
      readyState: a.readyState, duration: a.duration,
      currentTime: a.currentTime, paused: a.paused,
      playCount: a.playCount, pauseCount: a.pauseCount
    } : null,
    ctxPresent: !!engine.ctx,
    ctxTime: engine.ctx ? engine.ctx.currentTime : null,
    warned: engine.fallbackWarned,
    warnCount: warnings.length,
    trace: sc.opts.thin ? trace : undefined
  };
}

// ---------------------------------------------------------------------------
// Генерация / проверка
// ---------------------------------------------------------------------------

const REF = path.join(__dirname, 'beat-reference.json');
const out = scenarios.map((sc) => ({
  name: sc.name,
  func: sc.func,
  input: {
    setup: sc.setup,
    commands: sc.steps,
    commandCount: sc.steps.length
  },
  expected: runScenario(sc)
}));

if (process.argv[2] === '--check') {
  const ref = JSON.parse(fs.readFileSync(REF, 'utf8'));
  let fail = 0, checked = 0;
  if (ref.length !== out.length) {
    console.error(`FAIL: scenarios count ref=${ref.length} actual=${out.length}`);
    fail++;
  }
  const max = Math.max(ref.length, out.length);
  for (let i = 0; i < max; i++) {
    const r = ref[i], a = out[i];
    if (!r || !a) { console.error(`FAIL: missing scenario #${i}`); fail++; continue; }
    const rn = r.name, an = a.name;
    if (rn !== an) {
      console.error(`FAIL: name mismatch #${i}: ${rn} != ${an}`); fail++; continue;
    }
    const rj = JSON.stringify(r.expected), aj = JSON.stringify(a.expected);
    if (rj !== aj) {
      console.error(`FAIL: ${rn}`);
      // показать первое расхождение побитно
      const rb = r.expected.beats || [], ab = a.expected.beats || [];
      for (let k = 0; k < Math.max(rb.length, ab.length); k++) {
        if (rb[k] !== ab[k]) {
          console.error(`  beat[${k}]: ref=${rb[k]} actual=${ab[k]}`);
          break;
        }
      }
      fail++;
    } else {
      checked++;
    }
  }
  console.log(`CHECK: scenarios=${out.length}, ok=${checked}, fail=${fail}`);
  process.exit(fail ? 1 : 0);
} else {
  fs.writeFileSync(REF, JSON.stringify(out, null, 2) + '\n');
  console.log(`WROTE ${REF}: ${out.length} scenarios, ` +
    `${out.reduce((s, x) => s + x.input.commandCount, 0)} frame checks`);
}
