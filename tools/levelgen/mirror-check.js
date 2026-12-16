'use strict';
/**
 * Compares the Kotlin-port mirror against the REAL normalizeObject on the full
 * input table from geometry-harness.js. Requirement: 0 mismatches.
 * Usage: node tools/levelgen/mirror-check.js
 */
const { cases, config, canonical, checksum, normalizeObject } = require('./geometry-harness.js');
const { normalizeObjectMirror } = require('./port-mirror.js');
// Geometry defaults from CONFIG; worldHeight/window are recorded in the reference.
const ref = require('../../core/src/test/resources/geometry-reference.json');
const opts = {
    unit: config.blockUnit,
    pixelsPerBeat: config.pixelsPerBeat,
    worldHeight: ref.meta.worldHeight,
    viewportHeight: ref.meta.viewportHeight,
    groundHeight: config.groundHeight,
};
const allFields = ref.meta.fields;

/** Uniform 50-field schema (null = undefined/absent in the JS original). */
function uniform(result) {
    const out = canonical(result);
    delete out.uid;
    for (const field of allFields) if (!(field in out)) out[field] = null;
    return out;
}

function shortSum(value) {
    return checksum(value);
}

let mismatches = 0;
let fieldChecks = 0;
const report = [];

for (let i = 0; i < cases.length; i++) {
    const raw = cases[i];
    const original = normalizeObject(raw);
    const mirror = normalizeObjectMirror(raw, opts.unit, opts.pixelsPerBeat, opts.worldHeight,
                                         opts.viewportHeight, opts.groundHeight, original.uid);
    const A = uniform(original);
    const B = uniform(mirror);
    const keys = new Set(allFields);
    const diffs = [];
    for (const key of keys) {
        fieldChecks++;
        const av = A[key], bv = B[key];
        const equal = typeof av === 'number' && typeof bv === 'number'
            ? Math.abs(av - bv) <= 1e-9
            : JSON.stringify(av) === JSON.stringify(bv);
        if (!equal) diffs.push(`${key}: original=${JSON.stringify(av)} mirror=${JSON.stringify(bv)}`);
    }
    const stored = ref.cases[i].checksum;
    const storedFromResult = shortSum({ ordinal: i, result: A });
    if (stored !== storedFromResult) diffs.push(`checksum: stored=${stored} recomputed=${storedFromResult}`);
    if (diffs.length) {
        mismatches++;
        report.push(`#${i} ${raw.type}: ${diffs.join(' | ')}`);
    }
}

console.log(`Inputs: ${cases.length}; field comparisons: ${fieldChecks}`);
console.log('Periodic checksum samples:');
for (const i of [0, 4, 13, 43, 60, 82, 86, cases.length - 1]) {
    const c = ref.cases[i];
    console.log(`  #${i} ${c.input.type.padEnd(16)} ${c.checksum}`);
}
if (mismatches) {
    console.error(`\nMISMATCHES: ${mismatches}`);
    for (const line of report) console.error(line);
    process.exit(1);
}
console.log('\nРАСХОЖДЕНИЙ 0 — зеркало порта совпадает с оригиналом на всей таблице входов.');
