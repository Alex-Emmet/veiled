import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { test } from 'node:test';

function boxEntry(origin, direction, min, max, lower, upper) {
    for (let axis = 0; axis < 3; axis++) {
        if (direction[axis] === 0) {
            if (origin[axis] < lower[axis] || origin[axis] > upper[axis]) return Infinity;
            continue;
        }
        const a = (lower[axis] - origin[axis]) / direction[axis];
        const b = (upper[axis] - origin[axis]) / direction[axis];
        min = Math.max(min, Math.min(a, b));
        max = Math.min(max, Math.max(a, b));
    }
    return min <= max ? min : Infinity;
}

function traceScene(origin, direction, min, max, {
    actors = [], actorWork = Infinity, terrainWork = Infinity, missing = [], planes = []
} = {}) {
    const clear = distance => ({ status: 'clear', distance });
    const incomplete = result => result.status === 'unknown' || result.status === 'budget';
    const nearest = (a, b) => b.status !== 'clear' && (a.status === 'clear' || b.distance < a.distance
        || (b.distance === a.distance && incomplete(b) && !incomplete(a))) ? b : a;

    let actor = clear(max);
    for (const { lower, upper, status } of actors) {
        if (actorWork-- <= 0) {
            actor = nearest(actor, { status: 'budget', distance: min });
            break;
        }
        const distance = boxEntry(origin, direction, min, actor.distance, lower, upper);
        if (Number.isFinite(distance)) actor = nearest(actor, { status, distance });
    }

    // Enumerate all intersected cells independently of the shader's stepping order.
    const end = actor.distance;
    const ranges = origin.map((value, axis) => {
        const a = value + min * direction[axis];
        const b = value + end * direction[axis];
        const first = Math.ceil(Math.min(a, b)) - 1;
        const last = Math.floor(Math.max(a, b));
        return Array.from({ length: last - first + 1 }, (_, index) => first + index);
    });
    const cells = ranges[0].flatMap(x => ranges[1].flatMap(y => ranges[2].map(z => {
        const lower = [x, y, z];
        const upper = lower.map(axis => axis + 1);
        return { lower, upper, distance: boxEntry(origin, direction, min, end, lower, upper) };
    }))).filter(cell => Number.isFinite(cell.distance)).sort((a, b) => a.distance - b.distance);

    let result = actor;
    for (const { lower, upper, distance } of cells) {
        if (distance > result.distance) break;
        if (terrainWork-- <= 0) return nearest(result, { status: 'budget', distance });
        if (lower.some(axis => axis < 0 || axis >= 4) || missing.includes(lower.join())) {
            result = nearest(result, { status: 'unknown', distance });
            continue;
        }
        for (const plane of planes) {
            if (plane.lower.some((value, axis) => value < lower[axis] || plane.upper[axis] > upper[axis])) continue;
            const hit = boxEntry(origin, direction, min, end, plane.lower, plane.upper);
            if (Number.isFinite(hit)) result = nearest(result, { status: 'hit', distance: hit });
        }
    }
    return result;
}

test('a clear scene segment covers zero through the exact requested endpoint', () => {
    const origin = [1.5, 1.5, 1.5], direction = [1, 1, 0];
    assert.deepEqual(traceScene(origin, direction, 0, 0.5), { status: 'clear', distance: 0.5 });
    assert.deepEqual(traceScene(origin, direction, 0, 0), { status: 'clear', distance: 0 });

    for (const cell of ['1,1,1', '1,2,1', '2,1,1', '2,2,1']) {
        const options = { missing: [cell] };
        assert.deepEqual(traceScene(origin, direction, 0, 0.5, options),
            { status: 'unknown', distance: cell === '1,1,1' ? 0 : 0.5 });
    }
    assert.deepEqual(traceScene([2, 1.5, 1.5], direction, 0, 0.25, { missing: ['1,1,1'] }),
        { status: 'unknown', distance: 0 });
    assert.deepEqual(traceScene([1.5, 2, 1.5], [1, 0, 0], 0, 0.75, { missing: ['2,1,1'] }),
        { status: 'unknown', distance: 0.5 });
});

test('thin terrain and unknown actor envelopes can occupy either offset interval', () => {
    const point = [1.25, 1.25, 1.25];
    const offset = 0.125;
    const origin = [1.25, 1.375, 1.25];
    const normal = [0, 1, 0], outgoing = [1, 0, 0];
    const normalPlane = { lower: [1.2, 1.3125, 1.2], upper: [1.3, 1.3125, 1.3] };
    const outgoingPlane = { lower: [1.3125, 1.35, 1.2], upper: [1.3125, 1.4, 1.3] };
    const normalEnvelope = { ...normalPlane, upper: [1.3, 1.34375, 1.3], status: 'unknown' };
    const outgoingEnvelope = { ...outgoingPlane, upper: [1.34375, 1.4, 1.3], status: 'unknown' };

    for (const [status, normalObstruction, outgoingObstruction] of [
        ['hit', { planes: [normalPlane] }, { planes: [outgoingPlane] }],
        ['unknown', { actors: [normalEnvelope] }, { actors: [outgoingEnvelope] }]
    ]) {
        const expected = { status, distance: 0.0625 };
        assert.deepEqual(traceScene(point, normal, 0, offset, normalObstruction), expected);
        assert.deepEqual(traceScene(origin, outgoing, 0, 1, outgoingObstruction), expected);
        assert.deepEqual(traceScene(origin, outgoing, offset, 1, outgoingObstruction),
            { status: 'clear', distance: 1 });
    }
});

test('bounded actor traversal and terrain uncertainty retain their distance and status', () => {
    const origin = [1.5, 1.5, 1.5], direction = [1, 0, 0];
    const leaf = (x, status) => ({ lower: [x, 1, 1], upper: [x + 0.125, 2, 2], status });
    assert.deepEqual(traceScene(origin, direction, 0, 0.5, { actors: [leaf(2.125, 'unknown')] }),
        { status: 'clear', distance: 0.5 });
    assert.deepEqual(traceScene(origin, direction, 0, 0.5, { actors: [leaf(2, 'unknown')] }),
        { status: 'unknown', distance: 0.5 });
    assert.deepEqual(traceScene(origin, direction, 0, 1, { actors: [leaf(2.125, 'hit')], missing: ['2,1,1'] }),
        { status: 'unknown', distance: 0.5 });
    assert.deepEqual(traceScene(origin, direction, 0, 0.5, { actors: [leaf(2, 'hit')], missing: ['2,1,1'] }),
        { status: 'unknown', distance: 0.5 });
    assert.deepEqual(traceScene(origin, direction, 0, 0.5, { actors: [leaf(2, 'hit')], terrainWork: 1 }),
        { status: 'budget', distance: 0.5 });
    assert.deepEqual(traceScene(origin, direction, 0, 1, { actors: [leaf(2.125, 'hit')], actorWork: 0 }),
        { status: 'budget', distance: 0 });
    assert.deepEqual(traceScene(origin, direction, 0, 3), { status: 'unknown', distance: 2.5 });
});

test('a rounded crossing past the endpoint still requires boundary coverage', () => {
    const trace = readFileSync(join(process.env.VEILED_SHADER_DIRECTORY
        ?? 'shaderpacks/veiled-low-light/shaders', 'lib/scene/trace.glsl'), 'utf8');
    const origin = [0.25, 1.5, 1.5], direction = [Math.fround(85 / 213), 0, 0];
    const crossing = 0.75 / direction[0];
    const endpoint = Math.fround(crossing);
    const roundedCrossing = Math.fround(0.75 * Math.fround(1 / direction[0]));
    assert.ok(crossing <= endpoint && endpoint < roundedCrossing);
    assert.deepEqual(traceScene(origin, direction, 0, endpoint, { missing: ['1,1,1'] }),
        { status: 'unknown', distance: crossing });
    assert.match(trace, /veiledTraceActors\(origin, direction, minDistance, maxDistance,/);
    assert.match(trace, /actor\.status == VEILED_TRACE_CLEAR_SEGMENT && terrainEnd != maxDistance/);
    assert.match(trace, /if \(cellEventLowerTime\(entryTime\) > upper\) continue;\s*float entry = min\(entryTime, upper\);/);
    assert.doesNotMatch(trace, /if \(crossing > (maxDistance|terrainEnd)\)/);
});

test('a late endpoint contact cannot drift past the boundary tolerance', () => {
    const origin = 0.6808509826660156;
    const direction = 0.978723406791687;
    const minimum = 0.002;
    const maximum = 32;
    const exactCrossing = (32 - origin) / direction;
    assert.equal(exactCrossing, maximum);

    const stride = Math.fround(1 / direction);
    const start = Math.fround(origin + Math.fround(direction * Math.fround(minimum)));
    let accumulated = Math.fround(Math.fround(1 - start) * stride);
    for (let cell = 1; cell < 32; cell++) accumulated = Math.fround(accumulated + stride);
    assert.ok(accumulated + minimum > maximum);
    assert.equal(Math.fround(Math.fround(32 - origin) / direction), maximum);

    const trace = readFileSync(join(process.env.VEILED_SHADER_DIRECTORY
        ?? 'shaderpacks/veiled-low-light/shaders', 'lib/scene/trace.glsl'), 'utf8');
    assert.equal(trace.match(/next = veiledBoundaryTimes\(cell, steps, opticalOrigin, direction, minDistance\);/g)?.length, 2);
    assert.doesNotMatch(trace, /next \+=/);
});
