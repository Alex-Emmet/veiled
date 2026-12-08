import assert from 'node:assert/strict';
import { test } from 'node:test';

const AIR = Object.freeze({ faces: 0, emission: 0 });
const SOLID = Object.freeze({ faces: 63, emission: 0 });
const EMITTER = Object.freeze({ faces: 63, emission: 1 });
const key = point => point.join(',');
const faceOpen = (word, face) => (word.faces & (1 << face)) === 0;
const cornerOffset = corner => [corner & 1, (corner >> 1) & 1, (corner >> 2) & 1];

function cornerVisibility(words, origin, fraction = [0.5, 0.5, 0.5], allowOpaqueEmission = true) {
    const support = words.map((_, index) => cornerOffset(index).reduce((value, high, axis) =>
        value * Math.min(2 * (high ? fraction[axis] : 1 - fraction[axis]), 1), 1));
    const reached = Array(8).fill(0);
    const visible = Array(8).fill(0);
    const visited = new Set();
    reached[origin] = support[origin];
    visible[origin] = support[origin];

    for (;;) {
        let corner = 0;
        let strength = 0;
        for (let i = 0; i < 8; i++) {
            if (!visited.has(i) && reached[i] > strength) {
                corner = i;
                strength = reached[i];
            }
        }
        if (strength <= 0) break;

        visited.add(corner);
        for (let axis = 0; axis < 3; axis++) {
            const side = 1 << axis;
            const donor = corner ^ side;
            const face = 2 * axis + ((corner & side) === 0 ? 0 : 1);
            if (!faceOpen(words[corner], face)) continue;

            const route = Math.min(strength, support[donor]);
            if (faceOpen(words[donor], face ^ 1)) {
                reached[donor] = Math.max(reached[donor], route);
                visible[donor] = Math.max(visible[donor], route);
            } else if (allowOpaqueEmission && words[donor].emission > 0) {
                visible[donor] = Math.max(visible[donor], route);
            }
        }
    }
    return visible.map((value, index) => {
        const unobstructed = Math.min(support[origin], support[index]);
        return unobstructed > 0 ? value / unobstructed : 0;
    });
}

const connectedCorners = (words, origin) =>
    cornerVisibility(words, origin).flatMap((weight, corner) => weight > 0 ? [corner] : []);

function secondaryStencilComplete(words, origin, fraction) {
    if (!words[origin] || words[origin].faces === 63) return false;

    const optimistic = words.map(word => word ?? AIR);
    const visibility = cornerVisibility(optimistic, origin, fraction, false);
    return words.every((word, corner) => word || visibility[corner] === 0);
}

function sample(query, field, materials = new Map()) {
    const first = query.map(value => Math.floor(value - 0.5));
    const fraction = query.map((value, axis) => value - 0.5 - first[axis]);
    const receiver = query.map((value, axis) => Math.floor(value) - first[axis]);
    const origin = receiver[0] + 2 * receiver[1] + 4 * receiver[2];
    const cells = Array.from({ length: 8 }, (_, index) =>
        cornerOffset(index).map((offset, axis) => first[axis] + offset));
    const words = cells.map(cell => materials.get(key(cell)) ?? AIR);
    if (words[origin].faces === 63) return { value: 0, weights: 0 };

    const visibility = cornerVisibility(words, origin, fraction);

    let sum = 0;
    let weights = 0;
    for (let index = 0; index < 8; index++) {
        const weight = cornerOffset(index).reduce((value, high, axis) =>
            value * (high ? fraction[axis] : 1 - fraction[axis]), visibility[index]);
        sum += field(cells[index]) * weight;
        weights += weight;
    }
    return { value: sum / weights, weights };
}

const near = (actual, expected) => assert.ok(Math.abs(actual - expected) < 1e-10,
    `${actual} != ${expected}`);

test('the reproduced affine discontinuities are corrected', () => {
    for (const query of [[0.8, 0.8, 0.5], [0.8001, 0.8, 0.5], [1, 1, 0.5], [1.0001, 1, 0.5]]) {
        const result = sample(query, cell => cell[0] + cell[1]);
        near(result.value, query[0] + query[1] - 1);
        near(result.weights, 1);
    }
});

test('all-air trilinear sampling preserves affine fields across signs, ties and cell boundaries', () => {
    const coordinates = [-1.0001, -1, -0.9999, -0.8, -0.5, -0.0001, 0, 0.0001, 0.5, 0.8, 0.9999, 1, 1.0001];
    for (const x of coordinates) for (const y of coordinates) for (const z of coordinates) {
        const result = sample([x, y, z], cell => 2 * (cell[0] + 0.5) - 3 * (cell[1] + 0.5) + 4 * (cell[2] + 0.5) + 7);
        near(result.value, 2 * x - 3 * y + 4 * z + 7);
        near(result.weights, 1);
    }
});

test('constant radiance is preserved after conservative donor rejection', () => {
    const materials = new Map([['1,0,0', SOLID]]);
    const result = sample([0.8, 0.8, 0.5], () => 5, materials);
    near(result.value, 5);
    assert.ok(result.weights > 0 && result.weights < 1);
});

test('a single opaque corner does not toggle a donor when the receiver stays in open air', () => {
    const wall = new Map([['1,0,0', SOLID], ['1,0,1', SOLID]]);
    const field = cell => cell[0] === 1 && cell[1] === 1 ? 1 : 0;
    for (const y of [0.79, 0.8, 0.81]) {
        const fy = y - 0.5;
        near(sample([0.8, y, 0.55], field, wall).value, 0.3 * fy / (1 - 0.3 * (1 - fy)));
    }
});

test('a sealed diagonal and a complete face barrier block light', () => {
    const diagonal = [AIR, SOLID, SOLID, AIR, AIR, SOLID, SOLID, AIR];
    assert.deepEqual([...connectedCorners(diagonal, 0)].sort(), [0, 4]);

    const wall = Array.from({ length: 8 }, (_, index) => index & 1 ? AIR : { faces: 1, emission: 0 });
    assert.ok([...connectedCorners(wall, 0)].every(corner => (corner & 1) === 0));
    assert.ok([...connectedCorners(wall, 1)].every(corner => (corner & 1) === 1));
});

test('opaque emitters contribute without opening a path through their cells', () => {
    const words = [AIR, EMITTER, SOLID, AIR, AIR, EMITTER, SOLID, AIR];
    assert.deepEqual([...connectedCorners(words, 0)].sort(), [0, 1, 4, 5]);
});

test('a donor loses contribution smoothly as its only route leaves the stencil', () => {
    const wall = new Map([['0,1,0', SOLID], ['0,0,1', SOLID]]);
    const field = ([x, y, z]) => x === 0 && y === 1 && z === 1 ? 1 : 0;
    const approach = x => sample([x, 0.8, 0.8], field, wall).value;
    assert.ok(approach(0.49) > 0);
    assert.ok(approach(0.4999) < approach(0.49) / 20);
    near(approach(0.5), 0);
});

test('a closed receiver cannot contribute its own emissive radiance', () => {
    assert.deepEqual(sample([0.8, 0.8, 0.8], () => 5, new Map([['0,0,0', EMITTER]])),
        { value: 0, weights: 0 });
});

test('secondary interpolation accepts unknown cells behind a known face barrier', () => {
    const closedPositiveX = { faces: 1, emission: 0 };
    const words = Array.from({ length: 8 }, (_, corner) => corner & 1 ? null : closedPositiveX);
    assert.equal(secondaryStencilComplete(words, 0, [0.25, 0.25, 0.25]), true);
    assert.equal(secondaryStencilComplete(words, 1, [0.75, 0.25, 0.25]), false);
});

test('secondary interpolation rejects an unknown donor reachable around a closed face', () => {
    const words = [{ faces: 1, emission: 0 }, SOLID, AIR, null, AIR, AIR, AIR, AIR];
    assert.equal(secondaryStencilComplete(words, 0, [0.25, 0.25, 0.25]), false);
    assert.equal(secondaryStencilComplete(words, 0, [0.25, 0, 0]), true);
});

test('secondary interpolation ignores zero support and retains arbitrarily small positive support', () => {
    const words = [AIR, null, AIR, AIR, AIR, AIR, AIR, AIR];
    assert.equal(secondaryStencilComplete(words, 0, [0, 0.25, 0.25]), true);
    assert.equal(secondaryStencilComplete(words, 0, [2 ** -24, 0.25, 0.25]), false);
});
