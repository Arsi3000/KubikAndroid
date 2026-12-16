'use strict';
// Run against the original source, without evaluating its DOM initialization.
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const root = path.resolve(__dirname, '../..');
const src = process.env.KUBIL_SRC || '/home/agent/.openclaw/workspace/GD/gd-core/src';
const read = p => fs.readFileSync(path.join(src, p), 'utf8');
const state = read('02-dom-state/02-dom-state.js');
function declaration(text, name) {
    const start = text.indexOf(`const ${name} = [`);
    if (start < 0) throw Error(`Missing ${name}`);
    const end = text.indexOf('\n];', start);
    if (end < 0) throw Error(`Unterminated ${name}`);
    return text.slice(start, end + 3);
}
const fx = read('03-fx/03-fx.js');
const gen = read('11-levelgen/11-levelgen.js').split('function generateIntoEditor(')[0];
const bpm = state.match(/\bBPM:\s*(\d+)/)?.[1];
if (!bpm) throw Error('Missing BPM');
const context = vm.createContext({});
vm.runInContext(`const CONFIG = { BPM: ${bpm} };\n${declaration(state, 'ARTIFACTS')}\n${declaration(state, 'RELICS')}\n${declaration(fx, 'LOCATION_PRESETS')}\nlet currentLevelData = {};\n${gen}`, context);
function mulberry32(a) {
    return function () {
        a |= 0; a = a + 0x6D2B79F5 | 0;
        var t = Math.imul(a ^ a >>> 15, 1 | a);
        t = t + Math.imul(t ^ t >>> 7, 61 | t) ^ t;
        return ((t ^ t >>> 14) >>> 0) / 4294967296;
    };
}
const original = vm.runInContext('Math.random', context);
const cases = [];
for (let seed = 1; seed <= 25; seed++) {
    context.rndSource = mulberry32(seed);
    let level;
    try {
        vm.runInContext('Math.random = rndSource', context);
        level = vm.runInContext('generateLevelData(64)', context);
    } finally {
        context.originalRandom = original;
        vm.runInContext('Math.random = originalRandom', context);
    }
    const rounded = JSON.parse(JSON.stringify(level, (_, v) => typeof v === 'number' ? Math.round(v * 1e4) / 1e4 : v));
    cases.push({ seed, count: rounded.objects.length, ...rounded });
    console.log(`seed=${seed} objects=${rounded.objects.length} beatSum=${rounded.objects.reduce((s, o) => s + o.beat, 0)}`);
}
const output = { beats: 64, cases };
fs.writeFileSync(path.join(root, 'core/src/test/resources/levelgen-reference.json'), JSON.stringify(output, null, 2) + '\n');
