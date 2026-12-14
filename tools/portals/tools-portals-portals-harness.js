#!/usr/bin/env node
'use strict';
/*
 * portals-harness.js — проверятор эталона порталов.
 *
 * Читает portals-reference.json и прогоном той же логики (настоящие функции
 * оригинального JS через node:vm) сверяет ожидаемые поля с полученными. Печатает
 * PASS/FAIL по каждому сценарию и итог.
 *
 * Дополнительно сверяет sha256 исходников с записанными при генерации —
 * если оригинальный код изменился, эталон считается устаревшим (DRIFT).
 *
 *   node tools/portals/portals-harness.js              # основной прогон
 *   node tools/portals/portals-harness.js --quiet      # только итог и FAIL
 *   node tools/portals/portals-harness.js --src DIR    # другой каталог исходников
 */

const fs = require('node:fs');
const path = require('node:path');
const crypto = require('node:crypto');
const { loadOriginal, DEFAULT_SRC } = require('./original-runtime.js');

const REF_PATH = path.join(__dirname, 'portals-reference.json');

function sha256(p) {
  return crypto.createHash('sha256').update(fs.readFileSync(p)).digest('hex');
}

function parseArgs(argv) {
  const args = { quiet: false, src: DEFAULT_SRC };
  for (let i = 0; i < argv.length; i++) {
    if (argv[i] === '--quiet') args.quiet = true;
    else if (argv[i] === '--src' && argv[i + 1]) args.src = argv[++i];
  }
  return args;
}

function compare(actual, expected) {
  const diffs = [];
  for (const key of Object.keys(expected)) {
    const a = actual[key];
    const e = expected[key];
    if (JSON.stringify(a) !== JSON.stringify(e)) {
      diffs.push(`${key}: ожидалось ${JSON.stringify(e)}, получено ${JSON.stringify(a)}`);
    }
  }
  return diffs;
}

function main() {
  const args = parseArgs(process.argv.slice(2));
  const ref = JSON.parse(fs.readFileSync(REF_PATH, 'utf8'));
  if (!Array.isArray(ref.scenarios) || ref.scenarios.length === 0) {
    console.error('Эталон пуст или повреждён: ' + REF_PATH);
    process.exit(2);
  }

  // Проверка дрейфа исходников: эталон привязан к конкретным sha256.
  const drift = [];
  const saved = ref.generation && ref.generation.source && ref.generation.source.files;
  if (saved && args.src === (ref.generation.source.srcDir || DEFAULT_SRC)) {
    for (const f of saved) {
      let now;
      try { now = sha256(f.path); } catch (e) { now = '<отсутствует>'; }
      if (now !== f.sha256) {
        drift.push(`${path.basename(f.path)}: было ${f.sha256.slice(0, 12)}, стало ${now.slice(0, 12)}`);
      }
    }
  }

  const { run } = loadOriginal(args.src);
  let pass = 0, fail = 0;
  const failures = [];

  for (const sc of ref.scenarios) {
    const input = Object.assign({}, sc.input, { id: sc.id });
    let actual;
    try {
      actual = run(input);
    } catch (e) {
      fail++;
      failures.push({ id: sc.id, reason: 'исключение при прогоне: ' + (e && e.message ? e.message : String(e)) });
      if (!args.quiet) console.log(`FAIL ${sc.id} — ${sc.desc}: исключение: ${e.message}`);
      continue;
    }
    const diffs = compare(actual, sc.expected);
    if (diffs.length === 0) {
      pass++;
      if (!args.quiet) console.log(`PASS ${sc.id} — ${sc.desc}`);
    } else {
      fail++;
      failures.push({ id: sc.id, reason: diffs.join('; ') });
      if (!args.quiet) console.log(`FAIL ${sc.id} — ${sc.desc}\n      ${diffs.join('\n      ')}`);
    }
  }

  console.log('');
  console.log('─'.repeat(60));
  console.log(`ЭТАЛОН: ${ref.scenarios.length} сценариев · PASS ${pass} · FAIL ${fail}`);
  if (drift.length) {
    console.log('⚠ DRIFT: исходники изменились с момента генерации эталона:');
    for (const d of drift) console.log('   ' + d);
    console.log('   Пересоздайте эталон: node tools/portals/gen-reference.js');
  } else {
    console.log('Исходники: без изменений (sha256 совпадают).');
  }
  console.log('─'.repeat(60));

  if (fail > 0) {
    console.log('\nПровалы:');
    for (const f of failures) console.log(`  ${f.id}: ${f.reason}`);
  }

  // Код 0 — все сценарии совпали. Код 1 — есть FAIL. Код 2 — дрейф исходников.
  process.exit(fail > 0 ? 1 : drift.length > 0 ? 2 : 0);
}

if (require.main === module) main();
module.exports = { main, compare, REF_PATH };
