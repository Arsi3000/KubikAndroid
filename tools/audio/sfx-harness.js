#!/usr/bin/env node
'use strict';
/*
 * sfx-harness.js — снятие эталона звуковых эффектов из оригинального 01-music.js.
 *
 * Принцип (docs/ГРАБЛИ-И-ОШИБКИ.md §4.1): эталон снимается ИСПОЛНЕНИЕМ настоящего JS
 * через node:vm, а не переписыванием формул руками. Подменяется только WebAudio:
 * AudioContext -> заглушка, которая пишет журнал событий автоматизации параметра.
 * Журнал -> PCM (44100 Гц) -> прореженный массив чисел в sfx-reference.json.
 *
 * Запуск:
 *   node tools/audio/sfx-harness.js                  # пересоздать эталон
 *   node tools/audio/sfx-harness.js --check           # сверить с эталоном
 *   node tools/audio/sfx-harness.js --check FILE      # сверить с произвольным файлом
 *   node tools/audio/sfx-harness.js --src DIR         # где лежит src/(original GD)
 *
 * Gradle/java НЕ запускаются. Ничего в src/ не меняется.
 */

const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const SCRIPT_DIR = __dirname;
const DEFAULT_SRC = '/home/agent/.openclaw/workspace/GD/gd-core/src';
const REF_PATH = path.join(SCRIPT_DIR, 'sfx-reference.json');
const SAMPLE_RATE = 44100;
const TARGET_POINTS = 2000;
const TAU = Math.PI * 2;

const round6 = (x) => Math.round(x * 1e6) / 1e6;

// ---------------------------------------------------------------------------
// 1. Загрузка НАСТОЯЩЕГО MusicEngine через vm + подстановка RELIC_SCALE из исходника
// ---------------------------------------------------------------------------
function loadMusicEngine(srcDir) {
  const musicPath = path.join(srcDir, '01-music', '01-music.js');
  const domPath = path.join(srcDir, '02-dom-state', '02-dom-state.js');
  const musicSrc = fs.readFileSync(musicPath, 'utf8')
    .replace(/^\s*'use strict';\s*\n/, ''); // как build.py: снятие директивы
  const domSrc = fs.readFileSync(domPath, 'utf8');
  const m = domSrc.match(/const\s+RELIC_SCALE\s*=\s*(\[[^\]]*\])\s*;/);
  if (!m) throw new Error('RELIC_SCALE не найден в 02-dom-state.js');
  const relicDecl = `const RELIC_SCALE = ${m[1]};`;

  // Журнал пишется в заглушке; vm получает толькоconsole и свои intrinsics (Math и т.д.).
  const context = vm.createContext({ console });
  const combined = relicDecl + '\n' + musicSrc +
    '\n;globalThis.__Harness = { MusicEngine, RELIC_SCALE };';
  vm.runInContext(combined, context, { filename: 'gd-core-sfx.js' });
  if (!context.__Harness || typeof context.__Harness.MusicEngine !== 'function') {
    throw new Error('MusicEngine не экспортировался из vm');
  }
  return context.__Harness;
}

// ---------------------------------------------------------------------------
// 2. WebAudio-заглушка: каждый вызов автоматизации -> запись в ctx.journal
// ---------------------------------------------------------------------------
class FakeParam {
  constructor(ctx, nodeId, name, initial) {
    this.ctx = ctx; this.nodeId = nodeId; this.name = name; this._value = initial;
  }
  get value() { return this._value; }
  set value(v) {
    this._value = v;
    // В WebAudio `param.value = x` равносильно setValueAtTime(x, currentTime).
    // Все частоты в mode/coin/relic/artifact задаются именно так -> time = 0.
    this.ctx.journal.push({ node: this.nodeId, param: this.name, type: 'set', time: 0, value: v });
  }
  setValueAtTime(v, t) {
    this._value = v;
    this.ctx.journal.push({ node: this.nodeId, param: this.name, type: 'set', time: t, value: v });
    return this;
  }
  linearRampToValueAtTime(v, t) {
    this._value = v;
    this.ctx.journal.push({ node: this.nodeId, param: this.name, type: 'lin', time: t, value: v });
    return this;
  }
  exponentialRampToValueAtTime(v, t) {
    this._value = v;
    this.ctx.journal.push({ node: this.nodeId, param: this.name, type: 'exp', time: t, value: v });
    return this;
  }
}

class FakeNode {
  constructor(ctx, kind) { this.ctx = ctx; this.id = ++ctx.nodeSeq; this.kind = kind; }
  connect(dest) {
    this.ctx.journal.push({ node: this.id, param: 'connect', type: 'link', destNode: dest.id, time: 0 });
    return dest; // WebAudio: connect() возвращает узел-приёмник
  }
  disconnect() { return this; }
}

class FakeOscillator extends FakeNode {
  constructor(ctx) {
    super(ctx, 'oscillator');
    this.frequency = new FakeParam(ctx, this.id, 'frequency', 440);
    this.detune = new FakeParam(ctx, this.id, 'detune', 0);
    this._type = 'sine';
  }
  get type() { return this._type; }
  set type(v) {
    this._type = v;
    this.ctx.journal.push({ node: this.id, param: 'type', type: 'set', value: v, time: 0 });
  }
  start(t) {
    const tt = (t === undefined ? this.ctx.currentTime : t);
    this.ctx.journal.push({ node: this.id, param: 'start', type: 'start', time: tt });
  }
  stop(t) {
    const tt = (t === undefined ? this.ctx.currentTime : t);
    this.ctx.journal.push({ node: this.id, param: 'stop', type: 'stop', time: tt });
  }
}

class FakeGain extends FakeNode {
  constructor(ctx) { super(ctx, 'gain'); this.gain = new FakeParam(ctx, this.id, 'gain', 1); }
}

class FakeBufferSource extends FakeNode {
  constructor(ctx) {
    super(ctx, 'bufferSource');
    this.buffer = null;
    this.playbackRate = new FakeParam(ctx, this.id, 'playbackRate', 1);
  }
  start(t) { this.ctx.journal.push({ node: this.id, param: 'start', type: 'start', time: t || 0 }); }
  stop(t) { this.ctx.journal.push({ node: this.id, param: 'stop', type: 'stop', time: t || 0 }); }
}

class FakeAudioContext {
  constructor() {
    this.currentTime = 0; this.sampleRate = SAMPLE_RATE;
    this.journal = []; this.nodeSeq = 0;
  }
  createOscillator() { return new FakeOscillator(this); }
  createGain() { return new FakeGain(this); }
  createBufferSource() { return new FakeBufferSource(this); }
}

// ---------------------------------------------------------------------------
// 3. Журнал -> параметры голоса -> PCM
// ---------------------------------------------------------------------------
// Значение AudioParam в момент t по правилам WebAudio:
//   между двумя событиями значение ИНТЕРПОЛИРУЕТСЯ от значения предыдущего события
//   к значению следующего — это касается и lin, и exp; `set` держит значение до
//   момента следующего события и меняется скачком.
//
// ВАЖНО: предыдущая версия этой функции возвращала значение последнего прошедшего
// события, если оно было `set`. Из-за этого jump звучал как «ровно 0.12, потом
// скачок», а exp-рампы считались с u > 1 (огибающая проваливалась ниже целевого
// значения). Эталон был снят с этим багом; тест на Kotlin его поймал.
function paramValueAt(events, t) {
  if (!events || !events.length) return 1;
  // до первого события — его значение (set@0 в оригинале есть всегда)
  if (t <= events[0].time) return events[0].value;
  let prev = events[0];
  for (let i = 1; i < events.length; i++) {
    const e = events[i];
    if (t < e.time) return interpolate(prev, e, t);
    prev = e;
  }
  // после последнего события держим последнее значение
  return events[events.length - 1].value;
}

function interpolate(prev, next, t) {
  const t0 = prev.time, v0 = prev.value;
  const t1 = next.time, v1 = next.value;
  if (next.type === 'set') return v0;
  if (t1 <= t0) return v1;
  const u = (t - t0) / (t1 - t0);
  if (next.type === 'lin') return v0 + (v1 - v0) * u;
  if (next.type === 'exp') {
    if (v0 > 0 && v1 > 0) return v0 * Math.pow(v1 / v0, u);
    return v0 + (v1 - v0) * u; // exp требует положительных значений
  }
  return v1;
}

// Стандартные (не band-limited) формулы осцилляторов. phase — в циклах: phase = ∫f dt.
const WAVEFORM_FORMULAS = {
  sine: 'sin(2*pi*phase)',
  square: 'phase%1 < 0.5 ? 1 : -1',
  sawtooth: '2*(phase%1) - 1',
  triangle: '(2/pi)*asin(sin(2*pi*phase))'
};
function oscSample(type, phase) {
  switch (type) {
    case 'sine': return Math.sin(TAU * phase);
    case 'square': return (phase % 1) < 0.5 ? 1 : -1;
    case 'sawtooth': return 2 * (phase % 1) - 1;
    case 'triangle': return (2 / Math.PI) * Math.asin(Math.sin(TAU * phase));
    default: return 0;
  }
}

function buildVoices(ctx) {
  const byNode = new Map();
  for (const e of ctx.journal) {
    if (!byNode.has(e.node)) byNode.set(e.node, []);
    byNode.get(e.node).push(e);
  }
  const voices = [];
  for (const [id, evs] of byNode) {
    const startE = evs.find((e) => e.param === 'start');
    if (!startE) continue; // не осциллятор
    const typeE = evs.find((e) => e.param === 'type');
    const stopE = evs.find((e) => e.param === 'stop');
    const connE = evs.find((e) => e.param === 'connect');
    const freqEvents = evs
      .filter((e) => e.param === 'frequency' && ['set', 'lin', 'exp'].includes(e.type))
      .sort((a, b) => a.time - b.time);
    let gainEvents = [];
    if (connE && byNode.has(connE.destNode)) {
      gainEvents = byNode.get(connE.destNode)
        .filter((e) => e.param === 'gain' && ['set', 'lin', 'exp'].includes(e.type))
        .sort((a, b) => a.time - b.time);
    }
    voices.push({
      id,
      waveform: typeE ? typeE.value : 'sine',
      frequencyEvents: freqEvents.map((e) => ({ type: e.type, time: e.time, value: e.value })),
      gainEvents: gainEvents.map((e) => ({ type: e.type, time: e.time, value: e.value })),
      start: startE.time,
      stop: stopE ? stopE.time : null
    });
  }
  voices.sort((a, b) => a.id - b.id); // порядок создания осцилляторов = порядок в sfx()
  return voices;
}

function renderPcm(voices, sampleRate, duration) {
  const n = Math.round(duration * sampleRate);
  const out = new Float64Array(n);
  for (const v of voices) {
    let phase = 0;
    const stop = v.stop === null ? duration : v.stop;
    for (let i = 0; i < n; i++) {
      const t = i / sampleRate;
      if (t < v.start || t >= stop) continue;
      const f = paramValueAt(v.frequencyEvents, t);
      const g = paramValueAt(v.gainEvents, t);
      out[i] += oscSample(v.waveform, phase) * g;
      phase += f / sampleRate; // фаза = интеграл частоты; шаг = 1/sampleRate
    }
  }
  return Array.from(out, round6);
}

function decimate(pcm, target) {
  const n = pcm.length;
  if (n <= target) return { indices: pcm.map((_, i) => i), values: pcm.slice() };
  const indices = [];
  for (let k = 0; k < target; k++) indices.push(Math.floor((k * (n - 1)) / (target - 1)));
  return { indices, values: indices.map((i) => pcm[i]) };
}

// ---------------------------------------------------------------------------
// 4. Рендер одного эффекта через настоящий sfx()
// ---------------------------------------------------------------------------
function renderEffect(harness, type, arg) {
  const { MusicEngine } = harness;
  const ctx = new FakeAudioContext();
  const music = new MusicEngine();
  music.ctx = ctx;
  music.master = ctx.createGain(); // как в init(); общий gromkost' сюда НЕ входит
  music.sfx(type, arg);            // present in original, errors inside are swallowed by sfx()

  const voices = buildVoices(ctx);
  if (!voices.length) throw new Error(`нет осцилляторов для ${type}/${arg}`);
  const duration = Math.max.apply(null, voices.map((v) => v.stop));
  const fullPcm = renderPcm(voices, SAMPLE_RATE, duration);
  const dec = decimate(fullPcm, TARGET_POINTS);
  return {
    name: type,
    type,
    arg,
    sampleRate: SAMPLE_RATE,
    duration,
    decimation: {
      method: 'evenIndices',
      originalLength: fullPcm.length,
      storedLength: dec.values.length,
      indexFormula: 'index(k) = floor(k*(originalLength-1)/(storedLength-1)), k=0..storedLength-1',
      note: 'Kotlin должен сгенерировать полный PCM и взять те же индексы'
    },
    waveformFormulas: WAVEFORM_FORMULAS,
    voices,
    eventCount: ctx.journal.length,
    pcm: dec.values.map(round6)
  };
}

const EFFECTS = [
  { type: 'jump', arg: 0 },
  { type: 'death', arg: 0 },
  { type: 'mode', arg: 0 },
  { type: 'coin', arg: 0 },
  { type: 'relic', arg: 0 },
  { type: 'relic', arg: 1 },
  { type: 'relic', arg: 2 },
  { type: 'relic', arg: 3 },
  { type: 'relic', arg: 4 },
  { type: 'artifact', arg: 0 }
];

function renderAll(srcDir) {
  const harness = loadMusicEngine(srcDir);
  return {
    reference: EFFECTS.map((e) => renderEffect(harness, e.type, e.arg)),
    relicScale: harness.RELIC_SCALE
  };
}

// ---------------------------------------------------------------------------
// 5. --check: повторный рендер против сохранённого эталона
// ---------------------------------------------------------------------------
function check(reference, file) {
  let stored;
  try {
    stored = JSON.parse(fs.readFileSync(file, 'utf8'));
  } catch (e) {
    console.log(`--check: FAIL не могу прочитать ${file}: ${e.message}`);
    return false;
  }
  if (!Array.isArray(stored) || stored.length !== reference.length) {
    console.log(`--check: FAIL число эффектов: файл=${stored && stored.length} новый=${reference.length}`);
    return false;
  }
  for (let e = 0; e < reference.length; e++) {
    const a = reference[e], b = stored[e];
    for (const key of ['name', 'type', 'arg', 'sampleRate', 'duration']) {
      if (a[key] !== b[key]) {
        console.log(`--check: FAIL эффект ${e} (${a.name}/${a.arg}) поле ${key}: файл=${b[key]} новый=${a[key]}`);
        return false;
      }
    }
    if (JSON.stringify(a.decimation) !== JSON.stringify(b.decimation)) {
      console.log(`--check: FAIL ${a.name}/${a.arg} decimation: файл=${JSON.stringify(b.decimation)} новый=${JSON.stringify(a.decimation)}`);
      return false;
    }
    if (JSON.stringify(a.voices) !== JSON.stringify(b.voices)) {
      console.log(`--check: FAIL ${a.name}/${a.arg} voices (осцилляторы/огибающие разошлись)`);
      return false;
    }
    if (!Array.isArray(b.pcm) || b.pcm.length !== a.pcm.length) {
      console.log(`--check: FAIL ${a.name}/${a.arg} длина pcm: файл=${b.pcm && b.pcm.length} новый=${a.pcm.length}`);
      return false;
    }
    for (let i = 0; i < a.pcm.length; i++) {
      if (a.pcm[i] !== b.pcm[i]) {
        console.log(`--check: FAIL ${a.name} arg=${a.arg} сэмпл ${i}: файл=${b.pcm[i]} новый=${a.pcm[i]}`);
        return false;
      }
    }
  }
  console.log('--check: PASS');
  return true;
}

// ---------------------------------------------------------------------------
// 6. CLI
// ---------------------------------------------------------------------------
function main() {
  const argv = process.argv.slice(2);
  let srcDir = DEFAULT_SRC;
  const srcAt = argv.indexOf('--src');
  if (srcAt !== -1) {
    srcDir = argv[srcAt + 1];
    if (!srcDir) throw new Error('--src требует путь');
  }
  const checkAt = argv.indexOf('--check');
  const { reference, relicScale } = renderAll(srcDir);

  if (checkAt !== -1) {
    const file = argv[checkAt + 1] && !argv[checkAt + 1].startsWith('--')
      ? argv[checkAt + 1] : REF_PATH;
    console.log(`--check: эталон=${file}, src=${srcDir}, RELIC_SCALE=[${relicScale.join(', ')}]`);
    process.exitCode = check(reference, file) ? 0 : 1;
    return;
  }

  fs.writeFileSync(REF_PATH, JSON.stringify(reference, null, 1) + '\n', 'utf8');
  console.log(`эталон записан: ${REF_PATH}`);
  console.log(`RELIC_SCALE=[${relicScale.join(', ')}]`);
  for (const r of reference) {
    console.log(
      `  ${r.name.padEnd(9)} arg=${String(r.arg).padStart(1)} ` +
      `голосов=${r.voices.length} событий=${r.eventCount} ` +
      `длит=${r.duration}s полных=${r.decimation.originalLength} сохранено=${r.pcm.length}`
    );
  }
}

main();
