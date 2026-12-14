#!/usr/bin/env node
'use strict';
/*
 * original-runtime.js — загрузчик НАСТОЯЩИХ функций порталов из оригинального JS через node:vm.
 *
 * Ничего не переписывается руками: из исходников вырезаются тексты функций
 * checkPortals / checkTriggers / findTriggerTargets / applyTrigger (06-physics.js),
 * setMode / applyPlayerSize (03-fx.js), а также объявления SPEED_STEPS и speedState.
 * Заглушками подменяются только DOM/звук/эффекты (они не влияют на состояние игрока).
 *
 * Используется и генератором (gen-reference.js), и проверятором (portals-harness.js).
 * Никаких npm-пакетов,.gradle и браузера.
 */

'use strict';

const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const crypto = require('node:crypto');

const DEFAULT_SRC = '/home/agent/.openclaw/workspace/GD/gd-core/src';

// ---------------------------------------------------------------------------
// Вырезание блока по открывающей скобке с учётом строк/комментариев/шаблонов
// ---------------------------------------------------------------------------
function findMatching(src, openIdx, openChar, closeChar) {
  let depth = 0;
  let state = 'code'; // code | sq | dq | template | lineComment | blockComment
  for (let i = openIdx; i < src.length; i++) {
    const c = src[i];
    const n = src[i + 1];
    if (state === 'code') {
      if (c === '/' && n === '/') { state = 'lineComment'; i++; continue; }
      if (c === '/' && n === '*') { state = 'blockComment'; i++; continue; }
      if (c === "'") { state = 'sq'; continue; }
      if (c === '"') { state = 'dq'; continue; }
      if (c === '`') { state = 'template'; continue; }
      if (c === openChar) { depth++; continue; }
      if (c === closeChar) { depth--; if (depth === 0) return i; continue; }
    } else if (state === 'sq') {
      if (c === '\\') { i++; continue; }
      if (c === "'") state = 'code';
    } else if (state === 'dq') {
      if (c === '\\') { i++; continue; }
      if (c === '"') state = 'code';
    } else if (state === 'lineComment') {
      if (c === '\n') state = 'code';
    } else if (state === 'blockComment') {
      if (c === '*' && n === '/') { state = 'code'; i++; }
    } else if (state === 'template') {
      if (c === '\\') { i++; continue; }
      if (c === '`') { state = 'code'; continue; }
      if (c === '$' && n === '{') {
        // Внутри ${...} может быть что угодно, включая вложенные шаблоны.
        i = findMatching(src, i + 1, '{', '}');
        continue;
      }
    }
  }
  throw new Error(`Не найдена закрывающая "${closeChar}" для "${openChar}" от ${openIdx}`);
}

function extractFunction(src, name) {
  const re = new RegExp('(?:^|\\n)[ \\t]*(?:async[ \\t]+)?function[ \\t]+' + name + '[ \\t]*\\(');
  const m = re.exec(src);
  if (!m) throw new Error(`Функция ${name} не найдена в исходнике`);
  const open = src.indexOf('{', m.index + m[0].length - 1);
  if (open < 0) throw new Error(`Функция ${name}: нет теда`);
  const close = findMatching(src, open, '{', '}');
  return src.slice(m.index, close + 1);
}

function extractStatement(src, decl) {
  const m = src.indexOf(decl);
  if (m < 0) throw new Error(`Объявление не найдено: ${decl}`);
  const open = src.indexOf('[', m) >= 0 && decl.includes('[') ? src.indexOf('[', m) : src.indexOf('{', m);
  const close = findMatching(src, open, decl.includes('[') ? '[' : '{', decl.includes('[') ? ']' : '}');
  return src.slice(m, close + 1) + ';';
}

function readSources(srcDir) {
  const physPath = path.join(srcDir, '06-physics', '06-physics.js');
  const fxPath = path.join(srcDir, '03-fx', '03-fx.js');
  const domPath = path.join(srcDir, '02-dom-state', '02-dom-state.js');
  const phys = fs.readFileSync(physPath, 'utf8');
  const fx = fs.readFileSync(fxPath, 'utf8');
  const dom = fs.readFileSync(domPath, 'utf8');

  const parts = [
    extractStatement(fx, 'const SPEED_STEPS = ['),
    extractStatement(fx, 'let speedState = {'),
    phys.match(/let portalThisFrame = false;/)[0],
    extractFunction(phys, 'checkPortals'),
    extractFunction(phys, 'checkTriggers'),
    extractFunction(phys, 'findTriggerTargets'),
    extractFunction(phys, 'applyTrigger'),
    extractFunction(fx, 'applyPlayerSize'),
    extractFunction(fx, 'setMode'),
  ];

  // CONFIG.speed в оригинале = pixelsPerBeat * BPM / 60 (03-fx.js:251, 02-dom-state.js:142)
  const ppb = Number(/pixelsPerBeat:\s*([\d.]+)/.exec(dom)[1]);
  const bpm = Number(/BPM:\s*([\d.]+)/.exec(dom)[1]);

  return {
    code: parts.join('\n\n'),
    sourceInfo: {
      srcDir,
      files: [physPath, fxPath, domPath].map((p) => ({
        path: p,
        sha256: crypto.createHash('sha256').update(fs.readFileSync(p)).digest('hex'),
        bytes: fs.statSync(p).size,
      })),
      config: { pixelsPerBeat: ppb, BPM: bpm, speed: ppb * bpm / 60 },
      extracted: {
        '06-physics.js': ['checkPortals', 'checkTriggers', 'findTriggerTargets', 'applyTrigger', 'portalThisFrame'],
        '03-fx.js': ['SPEED_STEPS', 'speedState', 'applyPlayerSize', 'setMode'],
      },
    },
  };
}

// ---------------------------------------------------------------------------
// Среда выполнения: подменяем только то, что не влияет на состояние игрока
// ---------------------------------------------------------------------------
function makeContext(sources, sc) {
  const events = { sfx: [], status: [], explode: 0, gravityIndicator: 0, modeIndicator: [] };
  const sandbox = {
    console: { log() {}, warn() {}, error() {} },

    CONFIG: {
      speed: sources.sourceInfo.config.speed,
      pixelsPerBeat: sources.sourceInfo.config.pixelsPerBeat,
      playerSize: 44,
      miniScale: 0.6,
      groundHeight: 100,
    },

    level: sc.portals.map((o, i) => ({
      uid: o.uid != null ? o.uid : i + 1,
      type: o.type || 'portal',
      x: o.x,
      y: o.y || 0,
      w: o.w || 30,
      h: o.h || 30,
      mode: o.mode != null ? o.mode : null,
      speed: o.speed != null ? o.speed : null,
      beat: o.beat != null ? o.beat : 0,
      target: o.target != null ? o.target : null,
      action: o.action != null ? o.action : null,
      value: o.value != null ? o.value : null,
      dx: o.dx, dy: o.dy,
      id: o.id,
      groupId: o.groupId,
      rotation: o.rotation,
      color: o.color,
      visible: o.visible,
      _fired: false,
      implemented: o.implemented !== false,
    })),

    player: (() => {
      const p = sc.player || {};
      const arr = (v) => (typeof v === 'number' ? new Array(v).fill({ active: true }) : Array.isArray(v) ? v.slice() : []);
      return {
        x: sc.x, y: p.y || 0, vy: p.vy || 0,
        w: p.w || 44, h: p.h || 44,
        mode: p.mode || 'cube',
        gravityDir: p.gravityDir != null ? p.gravityDir : 1,
        gravityTarget: p.gravityTarget != null ? p.gravityTarget : 1,
        holding: !!p.holding,
        grounded: p.grounded !== false,
        alive: p.alive !== false,
        dual: !!p.dual,
        invulnUntil: 0, slowUntil: 0, slowCharged: false,
        activeBuffs: {},
        trail: arr(p.trail),
        snakeTrail: arr(p.snakeTrail),
        rotation: p.rotation || 0,
        visualRotation: p.visualRotation || 0,
        comboJumps: 0,
        holdStart: p.holdStart || 0,
        holdElapsed: p.holdElapsed || 0,
        waveElapsed: p.waveElapsed || 0,
        spiderLock: p.spiderLock || 0,
        mini: !!p.mini,
        waveBase: p.waveBase === undefined ? null : p.waveBase,
        coyoteUntil: 0,
        modeTransition: p.modeTransition || 0,
      };
    })(),

    window: { innerHeight: 700, innerWidth: 1000, devicePixelRatio: 1 },
    cameraX: 0, cameraY: 0, screenShake: 0,
    music: { sfx(name) { events.sfx.push(name); }, pulseLayer() {} },
    explode() { events.explode++; },
    showStatus(msg) { events.status.push(String(msg)); },
    updateGravityIndicator() { events.gravityIndicator++; },
    updateModeIndicator(mode) { events.modeIndicator.push(mode); },
    updateLevelGeometry() {},
    __events: events,
  };

  vm.createContext(sandbox);
  const bootstrap = sources.code + '\n;globalThis.__api = {' +
    'checkPortals, checkTriggers, findTriggerTargets, applyTrigger, setMode, applyPlayerSize, SPEED_STEPS,' +
    'getSpeedState: () => speedState,' +
    'getPortalThisFrame: () => portalThisFrame' +
    '};';
  vm.runInContext(bootstrap, sandbox, { filename: 'gd-core-portals-original.js' });
  return sandbox;
}

// ---------------------------------------------------------------------------
// Прогон одного сценария НАСТОЯЩИМ кодом
// ---------------------------------------------------------------------------
function runScenario(sources, sc) {
  const ctx = makeContext(sources, sc);
  const api = ctx.__api;
  const startMul = sc.startSpeedMul != null ? sc.startSpeedMul : 1;
  api.getSpeedState().mul = startMul;
  api.getSpeedState().segStartElapsed = 0;
  api.getSpeedState().segStartX = 0;
  api.getSpeedState().segments = [];

  // checkPortals сам вычисляет prevX = player.x - CONFIG.speed * mul * dt.
  // Подбираем dt так, чтобы получился ровно prevX из сценария.
  const dt = (sc.x - sc.prevX) / (ctx.CONFIG.speed * startMul);
  api.checkPortals(sc.elapsed || 0, dt);

  const p = ctx.player;
  const fired = ctx.level
    .filter((o) => o.type === 'portal' && o.x > sc.prevX && o.x <= sc.x)
    .map((o) => o.uid);
  const triggered = api.getPortalThisFrame();
  if ((fired.length > 0) !== !!triggered) {
    throw new Error(`${sc.id}: fired/triggered рассинхронизированы (${fired.length} / ${triggered})`);
  }
  const triggersFired = ctx.level.filter((o) => o.type === 'trigger' && o._fired).map((o) => o.uid);

  return {
    mode: p.mode,
    speedMul: api.getSpeedState().mul,
    grounded: p.grounded,
    vy: p.vy,
    gravityDir: p.gravityDir,
    fired,
    triggered: !!triggered,
    // Дополнительные поля — для полноты эталона и для сверки с Kotlin.
    gravityTarget: p.gravityTarget,
    holding: p.holding,
    rotation: p.rotation,
    mini: p.mini,
    holdStart: p.holdStart,
    holdElapsed: p.holdElapsed,
    waveElapsed: p.waveElapsed,
    spiderLock: p.spiderLock,
    dual: p.dual,
    trailLen: p.trail.length,
    snakeTrailLen: p.snakeTrail.length,
    modeTransition: p.modeTransition,
    waveBase: p.waveBase,
    triggersFired,
    sfx: ctx.__events.sfx,
    events: ctx.__events,
  };
}

function loadOriginal(srcDir = DEFAULT_SRC) {
  const sources = readSources(srcDir);
  return { sources, sourceInfo: sources.sourceInfo, run: (sc) => runScenario(sources, sc) };
}

module.exports = { loadOriginal, readSources, runScenario, DEFAULT_SRC, findMatching, extractFunction };
