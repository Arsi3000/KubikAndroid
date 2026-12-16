'use strict';
/**
 * Снимает эталон с НАСТОЯЩЕГО normalizeObject из игры (src/03-fx/03-fx.js).
 *
 * Принцип тот же, что у physics/harness.js и levelgen/harness.js: логику не переписываем,
 * а исполняем исходник игры через node:vm, подставив минимальное окружение.
 * Поэтому эталон не может разойтись с игрой из-за чужого пересказа кода.
 *
 * Входы лежат отдельно, в geometry-inputs.json: 90 объектов, покрывающих все ветки switch
 * (все типы, все крайние случаи, приоритет v над y, неизвестный тип).
 *
 * Запуск:
 *   node tools/levelgen/geometry-harness.js            # пересчитать эталон
 *   node tools/levelgen/geometry-harness.js --check    # только сравнить с текущим, не записывая
 *
 * Путь к исходникам игры: переменная KUBIL_SRC, по умолчанию —
 * /home/agent/.openclaw/workspace/GD/gd-core/src
 */

const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const crypto = require('node:crypto');

const here = __dirname;
const root = path.resolve(here, '../..');
const src = process.env.KUBIL_SRC || '/home/agent/.openclaw/workspace/GD/gd-core/src';
const refPath = path.join(root, 'core/src/test/resources/geometry-reference.json');
const inputsPath = path.join(here, 'geometry-inputs.json');
const checkOnly = process.argv.includes('--check');

const CONFIG = {
    BPM: 128, pixelsPerBeat: 200, gravity: 2400, jumpImpulse: 780,
    groundHeight: 100, blockUnit: 44, worldBlocksHigh: 14,
};

/** Достаёт из исходника объявление const NAME = ...; вместе с закрывающей скобкой. */
function declaration(text, name, closer) {
    const start = text.indexOf(`const ${name} = `);
    if (start < 0) throw Error(`в исходнике нет ${name}`);
    const end = text.indexOf(closer, start);
    if (end < 0) throw Error(`не найден конец ${name}`);
    return text.slice(start, end + closer.length);
}

function loadGame() {
    const fx = fs.readFileSync(path.join(src, '03-fx/03-fx.js'), 'utf8');
    const state = fs.readFileSync(path.join(src, '02-dom-state/02-dom-state.js'), 'utf8');

    // normalizeObject выбираем целиком: от объявления до следующей функции верхнего уровня
    const start = fx.indexOf('function normalizeObject(');
    if (start < 0) throw Error('в 03-fx.js нет normalizeObject');
    const after = fx.indexOf('\nfunction ', start + 10);
    const body = fx.slice(start, after < 0 ? undefined : after);

    // Высота «окна» нужна типу gravity (yBottom считается от неё). Фиксируем 900 px —
    // это и есть viewportHeight из метаданных эталона.
    const ctx = vm.createContext({ Math, Number, JSON, console, window: { innerHeight: 900 }, document: {} });
    vm.runInContext(
        `const CONFIG = ${JSON.stringify(CONFIG)};
${declaration(state, 'BLOCK_LETTERS', '};')}
const worldPx = () => CONFIG.worldBlocksHigh * CONFIG.blockUnit;
let uidCounter = 0;
${body}
globalThis.__normalize = normalizeObject;`,
        ctx
    );
    return (raw) => vm.runInContext('__normalize', ctx)(raw);
}

const round4 = (v) => (typeof v === 'number' && Number.isFinite(v) ? Math.round(v * 1e4) / 1e4 : v);

function canonical(result, fields) {
    // Поля в том же порядке, что в эталоне (по алфавиту), без uid.
    // undefined приводим к null: в JSON поля с undefined исчезают, а эталон должен
    // перечислять ВСЕ поля объекта, иначе «нет поля» и «поле пустое» не различить.
    // Список полей берём из прежнего эталона: Object.keys пропускает поля со значением
    // undefined, а тогда «поля нет» и «поле пустое» становились бы неразличимы.
    const keys = (fields && fields.length ? fields : Object.keys(result).filter((k) => k !== 'uid'))
        .filter((k) => k !== 'uid').slice().sort();
    const out = {};
    keys.forEach((k) => { out[k] = result[k] === undefined ? null : round4(result[k]); });
    return out;
}

function checksum(obj) {
    return crypto.createHash('sha256').update(JSON.stringify(obj)).digest('hex').slice(0, 12);
}

function main() {
    const inputs = JSON.parse(fs.readFileSync(inputsPath, 'utf8')).inputs;
    const normalize = loadGame();

    const previousMeta = fs.existsSync(refPath)
        ? (JSON.parse(fs.readFileSync(refPath, 'utf8')).meta || {})
        : {};
    const fields = previousMeta.fields;

    const cases = inputs.map((input, ordinal) => {
        const result = canonical(normalize(input), fields);
        return { ordinal, input, result, checksum: checksum(result) };
    });

    const previous = fs.existsSync(refPath) ? JSON.parse(fs.readFileSync(refPath, 'utf8')) : null;

    // Сверка с прежним эталоном: доказательство, что харнесс воспроизводит те же числа
    let compared = 0, diffs = 0;
    if (previous) {
        previous.cases.forEach((old, i) => {
            const now = cases[i];
            for (const k of Object.keys(old.result)) {
                compared++;
                const a = old.result[k], b = now.result[k];
                const same = (a === null || b === null) ? a === b
                    : (typeof a === 'number' && typeof b === 'number') ? Math.abs(a - b) < 1e-9
                    : a === b;
                if (!same) {
                    diffs++;
                    if (diffs <= 10) console.log(`  расхождение #${i} ${old.input.type} поле ${k}: было ${a}, стало ${b}`);
                }
            }
        });
        console.log(`сверка с прежним эталоном: полей ${compared}, расхождений ${diffs}`);
    }

    const meta = {
        description: 'normalizeObject (03-fx/03-fx.js) — эталон снят node:vm из исходника',
        config: CONFIG,
        viewportHeight: 900,
        unit: CONFIG.blockUnit,
        pixelsPerBeat: CONFIG.pixelsPerBeat,
        worldHeight: CONFIG.worldBlocksHigh * CONFIG.blockUnit,
        groundHeight: CONFIG.groundHeight,
        caseCount: cases.length,
        fields: Object.keys(cases[0].result),
    };

    if (checkOnly) {
        if (diffs > 0) {
            console.error(`ПРОВЕРКА НЕ ПРОЙДЕНА: ${diffs} расхождений`);
            process.exit(1);
        }
        console.log(`ПРОВЕРКА ПРОЙДЕНА: ${cases.length} входов, ${compared} полей совпали`);
        return;
    }

    fs.writeFileSync(refPath, JSON.stringify({ meta, cases }, null, 1) + '\n');
    console.log(`записано: ${refPath}`);
    console.log(`входов ${cases.length}, полей на вход ${Object.keys(cases[0].result).length}`);
    cases.slice(0, 8).forEach((c) => console.log(`  #${c.ordinal} ${c.input.type}: ${c.checksum}`));
}

main();
