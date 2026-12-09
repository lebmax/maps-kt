'use strict';

const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { chromium } = require('playwright');
const [url, output] = process.argv.slice(2);

const sourceIds = ['west', 'east'];
const stationIds = ['north', 'south'];
const rowIds = sourceIds.flatMap(source => stationIds.map(station => `${source}:${station}`));
const roles = ['marker', 'label'];
const initialTargetKeys = [
    ...sourceIds.flatMap(source => [
        ...stationIds.flatMap(station => roles.map(role => `${role}:${source}:${station}`)),
        ...stationIds.map(station => `row:${source}:${station}`),
        `toggle:${source}`,
        `sample:${source}`,
    ]),
];

function pointDistance(a, b) {
    return Math.hypot(a.x - b.x, a.y - b.y);
}

function assertPointNear(actual, expected, message) {
    assert.ok(pointDistance(actual, expected) <= 0.5, message);
}

function northClickPoint(state, role) {
    const west = state.targets['marker:west:north'];
    const east = state.targets['marker:east:north'];
    assertPointNear(west, east, 'West and East north markers must share one point');
    // Both labels start 14 px from the anchor; 24 px avoids the marker and stays inside either label.
    return role === 'marker' ? east : { x: east.x + 24, y: east.y };
}

async function verify(page, width) {
    await page.goto(url);
    await page.waitForFunction(() => window.__mapsPrototype?.vehicles > 0);
    await page.mouse.click(width * 5 / 6, 24); // Third tab on the Wasm canvas.
    await page.waitForFunction(() => window.__mapsPrototype?.targets?.['row:east:south']);
    const read = () => page.evaluate(() => window.__mapsPrototype);
    const clickAt = ({ x, y }) => page.mouse.click(x, y);
    const click = async key => clickAt((await read()).targets[key]);

    async function selected(key, timeout = 5000) {
        await page.waitForFunction(([expected, ids]) => {
            const rows = window.__mapsPrototype?.rows;
            return rows && Object.keys(rows).length === ids.length &&
                ids.every(id => rows[id] === (id === expected));
        }, [key, rowIds], { timeout });
    }
    async function selectAt(point, expected) {
        const deadline = Date.now() + 15000;
        while (Date.now() < deadline) {
            await clickAt(point);
            try {
                await selected(expected, 350);
                return;
            } catch (error) {
                if (error.name !== 'TimeoutError') throw error;
            }
            await page.waitForTimeout(100);
        }
        throw new Error(`Timed out selecting ${expected}; last diagnostics: ${JSON.stringify(await read())}`);
    }
    async function pickRow(row) {
        await click(`row:${row}`);
        await selected(row);
    }
    async function toggle(source, show) {
        await click(`toggle:${source}`);
        await page.waitForFunction(([source, show, roles, stationIds]) => {
            const { targets, visible } = window.__mapsPrototype;
            return visible[source] === show && roles.every(role => stationIds.every(station =>
                Object.hasOwn(targets, `${role}:${source}:${station}`) === show));
        }, [source, show, roles, stationIds], { timeout: 15000 });
        return read();
    }

    await selected(null);
    const initial = await read();
    assert.deepEqual(initial.visible, { west: true, east: true });
    assert.deepEqual(Object.keys(initial.rows).sort(), rowIds.slice().sort());
    for (const key of initialTargetKeys) assert.ok(Object.hasOwn(initial.targets, key), `Missing initial target ${key}`);

    const northPoints = Object.fromEntries(roles.map(role => [role, northClickPoint(initial, role)]));
    const westSouth = initial.targets['marker:west:south'];
    const eastSouth = initial.targets['marker:east:south'];
    assert.ok(pointDistance(westSouth, eastSouth) > 16, 'West and East south markers must remain separate');

    // Each source's south marker and label remains independently pickable while East is visible.
    for (const role of roles) {
        for (const source of sourceIds) {
            await pickRow(`${source}:north`);
            await selectAt(initial.targets[`${role}:${source}:south`], `${source}:south`);
        }
    }

    for (const [role, startingRow] of [['marker', 'west:north'], ['label', 'east:south']]) {
        await pickRow(startingRow);
        await selectAt(northPoints[role], 'east:north');

        const eastHidden = await toggle('east', false);
        assertPointNear(eastHidden.targets['marker:west:north'], initial.targets['marker:east:north'],
            'West north marker moved when East was hidden');
        await selectAt(northPoints[role], 'west:north');

        const eastShown = await toggle('east', true);
        assertPointNear(eastShown.targets['marker:west:north'], initial.targets['marker:east:north'],
            'West north marker moved when East was shown');
        assertPointNear(eastShown.targets['marker:east:north'], initial.targets['marker:east:north'],
            'East north marker moved when East was shown');
        await selectAt(northPoints[role], 'east:north');
        await selectAt(initial.targets[`${role}:west:south`], 'west:south');
    }

    for (const [hidden, other] of [['west', 'east'], ['east', 'west']]) {
        const before = await read();
        const hiddenState = await toggle(hidden, false);
        for (const station of stationIds) {
            assert.ok(Object.hasOwn(hiddenState.targets, `row:${hidden}:${station}`),
                `Hidden ${hidden} row ${station} disappeared from the list`);
        }
        assert.ok(Object.hasOwn(hiddenState.targets, `toggle:${hidden}`));
        assert.ok(Object.hasOwn(hiddenState.targets, `sample:${hidden}`));

        for (const row of rowIds) await pickRow(row);
        for (const role of roles) {
            await pickRow(`${hidden}:south`);
            await selectAt(before.targets[`${role}:${hidden}:south`], null);
            await selectAt(before.targets[`${role}:${other}:south`], `${other}:south`);
        }

        const readingKey = `${hidden}:north`;
        const expected = before.readings[readingKey] + 0.5;
        await click(`sample:${hidden}`);
        await page.waitForFunction(([key, expected]) => window.__mapsPrototype.readings[key] === expected,
            [readingKey, expected]);
        const after = await read();
        assert.equal(after.readings[`${other}:north`], before.readings[`${other}:north`]);
        assert.equal(after.visible[hidden], false);
        if (output) await page.screenshot({ path: path.join(output, width + '-' + hidden + '-hidden.png') });

        await toggle(hidden, true);
        await selectAt(before.targets[`label:${hidden}:south`], `${hidden}:south`);
    }
}

async function main() {
    assert.ok(url, 'Usage: node verify-sources.cjs <demo-url> [screenshot-directory]');
    if (output) fs.mkdirSync(output, { recursive: true });
    const browser = await chromium.launch({ channel: process.env.CHROMIUM_CHANNEL || 'chrome' });
    try {
        for (const [width, height] of [[1100, 780], [390, 760]]) {
            const page = await browser.newPage({ viewport: { width, height } });
            try {
                await verify(page, width);
                console.log(JSON.stringify({ width, height, status: 'passed' }));
            } finally {
                await page.close();
            }
        }
    } finally {
        await browser.close();
    }
}

main().catch(error => { console.error(error); process.exitCode = 1; });
