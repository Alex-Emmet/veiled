import assert from 'node:assert/strict';
import { test } from 'node:test';

test('water interface opacity composes Fresnel reflection with tinted transmission', () => {
    const reflectance = (cosine, incident, transmitted) => {
        if (incident === transmitted) return 0;
        const eta = incident / transmitted;
        const sinSquared = eta * eta * (1 - cosine * cosine);
        if (sinSquared >= 1) return 1;
        const ct = Math.sqrt(1 - sinSquared);
        const s = (incident * cosine - transmitted * ct) / (incident * cosine + transmitted * ct);
        const p = (transmitted * cosine - incident * ct) / (transmitted * cosine + incident * ct);
        return (s * s + p * p) / 2;
    };
    const water = 1.333;
    assert.equal(reflectance(0, water, water), 0);
    assert.equal(reflectance(0, 1, water), 1);
    assert.equal(reflectance(0.5, water, 1), 1);
    const normal = ((water - 1) / (water + 1)) ** 2;
    assert.ok(Math.abs(reflectance(1, water, 1) - normal) < Number.EPSILON);
    const cosine = 0.8;
    const exitCosine = Math.sqrt(1 - (1 - cosine * cosine) / (water * water));
    const fresnel = reflectance(cosine, 1, water);
    assert.ok(Math.abs(fresnel - reflectance(exitCosine, water, 1)) < Number.EPSILON);

    const waterOpacity = 0.35;
    const layer = 0.6;
    const reflected = 2;
    const diffuseCoverage = (1 - fresnel) * waterOpacity;
    const opacity = fresnel + diffuseCoverage;
    const straightColor = (diffuseCoverage * layer + fresnel * reflected) / opacity;
    for (const background of [0, 0.2, 1, 6]) {
        const composite = opacity * straightColor + (1 - opacity) * background;
        const expected = fresnel * reflected + (1 - fresnel) * (waterOpacity * layer + (1 - waterOpacity) * background);
        assert.ok(Math.abs(composite - expected) < 1e-12);
    }
});

test('carried reflection leaves base-only history after fog and forward blending', () => {
    const base = 1.2;
    const reflection = 0.6;
    const airTransmission = 0.7;
    const airRadiance = 0.2;
    const waterColor = 0.35;
    const waterOpacity = 0.4;
    const additive = 0.13;
    const trueBase = (1 - waterOpacity) * (airRadiance + airTransmission * base) + waterOpacity * waterColor + additive;
    const scene = (1 - waterOpacity) * (airRadiance + airTransmission * (base + reflection))
        + waterOpacity * waterColor + additive;
    const carried = (1 - waterOpacity) * airTransmission * reflection;
    assert.ok(Math.abs(scene - carried - trueBase) < 1e-12);
});
test('reflection moments accumulate only complete samples from the same receiver and scene', () => {
    const integrate = (sample, receiver, serial, old) => {
        if (sample === null) return null;
        if (old?.receiver !== receiver || old.serial !== serial) {
            return { receiver, serial, mean: sample, secondMoment: sample ** 2, age: 1 };
        }
        const age = Math.min(1 + old.age, 12);
        return {
            receiver, serial, age,
            mean: old.mean + (sample - old.mean) / age,
            secondMoment: old.secondMoment + (sample ** 2 - old.secondMoment) / age
        };
    };

    let estimate = null;
    for (let frame = 0; frame < 20; frame++) estimate = integrate(3, 'iron', 0, estimate);
    assert.equal(estimate.age, 12);
    assert.equal(estimate.secondMoment - estimate.mean ** 2, 0);

    estimate = integrate(2, 'iron', 1, estimate);
    assert.equal(estimate.age, 1);
    estimate = integrate(4, 'iron', 1, estimate);
    assert.equal(estimate.mean, 3);
    assert.equal(estimate.secondMoment - estimate.mean ** 2, 1);
    estimate = integrate(null, 'iron', 1, estimate);
    assert.equal(estimate, null);
    estimate = integrate(5, 'iron', 1, estimate);
    assert.equal(estimate.age, 1);
    assert.equal(integrate(4, 'gold', 1, estimate).age, 1);
});

const reflectionFlags = { complete: 1, history: 2, hit: 4, planar: 8, environment: 16, spatial: 64 };
const reflectionReuse = reflectionFlags.history | reflectionFlags.spatial;
const reflectionGuide = { rough: 1 << 16, planar: 2 << 16, hit: 4 << 16 };

function splitReflectionKey(key) {
    return [Math.fround(key & 0xffff), Math.fround(key >>> 16)];
}

function validReflectionGuide(flags, guide, path) {
    if (![...guide, ...path].every(Number.isFinite) || !Number.isInteger(guide[0])
            || guide[0] < 0 || guide[0] > 0x7ffff) return false;
    const mode = guide[0] & (reflectionGuide.rough | reflectionGuide.planar);
    const hasHit = Boolean(guide[0] & reflectionGuide.hit);
    if (hasHit !== Boolean(flags & reflectionFlags.hit)) return false;
    if (mode === reflectionGuide.planar) {
        return hasHit && Boolean(flags & reflectionFlags.planar) && Boolean(flags & reflectionFlags.history)
            && !(flags & (reflectionFlags.spatial | reflectionFlags.environment));
    }
    if (mode !== reflectionGuide.rough || flags & reflectionFlags.planar || guide[1] < 0) return false;
    const [, kind, low, high] = path;
    const emptyKey = low === 0 && high === 0;
    const environment = Boolean(flags & reflectionFlags.environment);
    if (environment && flags & reflectionFlags.history) return false;
    if (!hasHit) return guide[2] === 0 && emptyKey && kind === (environment ? 3 : 0);
    if (guide[2] <= 0) return false;
    if (kind === 1) {
        return !(flags & reflectionFlags.history) && !emptyKey
            && [low, high].every(half => Number.isInteger(half) && half >= 0 && half <= 0xffff);
    }
    return emptyKey && (kind === 0 || kind === 2);
}

test('reflection bootstrap replaces retained estimates before temporal validation', () => {
    const { complete, hit, history, planar, spatial } = reflectionFlags;
    const roughGuide = [reflectionGuide.rough | reflectionGuide.hit | 7, 0.3, 5, -1];
    const actorPath = [0, 1, ...splitReflectionKey(0x01000001)];
    const actor = { flags: complete | hit | spatial, radiance: 4, guide: roughGuide, path: actorPath };
    const stale = { radiance: 99, age: 12, moments: [99, 99 ** 2, 14, 8] };
    const bootstrap = ({ flags, radiance, guide, path }, retained, serial, sequence, canReuse) => {
        if (!(flags & complete) || !(flags & reflectionReuse) || !Number.isFinite(radiance)
                || !validReflectionGuide(flags, guide, path)) return null;
        const historySequence = flags & history ? sequence : -1;
        const current = { radiance, age: 1, moments: [radiance, radiance ** 2, historySequence, serial], guide, path };
        return historySequence >= 0 && canReuse && retained?.moments[3] === serial ? retained : current;
    };

    assert.deepEqual(bootstrap(actor, stale, 8, 14, true), {
        radiance: 4, age: 1, moments: [4, 16, -1, 8], guide: roughGuide, path: actorPath
    });
    assert.equal(bootstrap({ ...actor, flags: actor.flags | history }, stale, 8, 14, true), null);
    assert.equal(bootstrap({ ...actor, guide: [roughGuide[0] | reflectionGuide.planar, ...roughGuide.slice(1)] },
        stale, 8, 14, true), null);
    assert.equal(bootstrap({ ...actor, path: [0, 1, 1, 65536] }, stale, 8, 14, true), null);
    assert.equal(bootstrap({ ...actor, radiance: NaN }, stale, 8, 14, true), null);
    assert.equal(bootstrap({ ...actor, flags: spatial | hit }, stale, 8, 14, true), null);

    const terrain = { ...actor, flags: actor.flags | history, path: [5, 0, 0, 0] };
    assert.equal(bootstrap(terrain, stale, 8, 14, true), stale);
    assert.deepEqual(bootstrap(terrain, stale, 8, 14, false).moments, [4, 16, 14, 8]);
    assert.deepEqual(bootstrap(terrain, stale, 9, 14, true).moments, [4, 16, 14, 9]);
    assert.equal(bootstrap(terrain, stale, 8, -1, true).age, 1);

    const mirror = { ...actor, flags: complete | hit | planar | history,
        guide: [reflectionGuide.planar | reflectionGuide.hit | 7, 5, -3, 0], path: [100, 25, -12, 42] };
    assert.equal(bootstrap(mirror, stale, 8, 14, true), stale);
    assert.equal(bootstrap(mirror, stale, 9, 14, true).path, mirror.path);

    const carry = ({ flags, radiance }, estimate) => {
        if (!(flags & complete) || !Number.isFinite(radiance)) return 0;
        return flags & reflectionReuse && estimate?.age >= 1 && Number.isFinite(estimate.radiance)
            ? estimate.radiance : radiance;
    };
    assert.equal(carry(actor, { radiance: 3, age: 1 }), 3);
    assert.equal(carry(actor, { radiance: Infinity, age: 1 }), 4);
    assert.equal(carry(actor, null), 4);
    assert.equal(carry({ ...actor, flags: complete }, stale), 4);
    assert.equal(carry({ ...actor, flags: spatial }, stale), 0);
});

test('rough reflection donors preserve exact actor identity and environment boundaries', () => {
    for (const key of [0, 1, 0x01000001, 0xffffffff]) {
        const [low, high] = splitReflectionKey(key);
        assert.equal(((high << 16) | low) >>> 0, key >>> 0);
    }

    const { complete, hit, history, environment, spatial } = reflectionFlags;
    const guide = [reflectionGuide.rough | reflectionGuide.hit | 7, 0.3, 5, -1];
    const actor = { flags: complete | hit | spatial, guide, path: [0, 1, ...splitReflectionKey(0x01000001)] };
    const admits = (center, donor) => {
        if (!(donor.flags & complete) || !(donor.flags & spatial) || !validReflectionGuide(donor.flags, donor.guide, donor.path)
                || (center.flags ^ donor.flags) & (environment | hit)) return false;
        const distance = Math.abs(center.guide[2] - donor.guide[2]);
        const tolerance = Math.max(0.02, 0.005 * Math.max(center.guide[2], donor.guide[2]));
        return distance <= tolerance && center.path.slice(1).every((part, i) => part === donor.path[i + 1]);
    };
    assert.equal(Math.fround(0x01000000), Math.fround(0x01000001));
    assert.ok(admits(actor, { ...actor, guide: [guide[0], guide[1], 5.02, guide[3]] }));
    assert.ok(!admits(actor, { ...actor, path: [0, 1, ...splitReflectionKey(0x01000000)] }));
    assert.ok(!admits(actor, { ...actor, path: [0, 1, ...splitReflectionKey(1)] }));
    assert.ok(!admits(actor, { ...actor, guide: [guide[0], guide[1], 5.03, guide[3]] }));
    assert.ok(!admits(actor, { ...actor, flags: complete | hit }));
    const terrain = { flags: complete | hit | spatial | history, guide, path: [0, 0, 0, 0] };
    const continuation = { ...terrain, flags: complete | hit | spatial | environment };
    assert.ok(admits(terrain, terrain));
    assert.ok(!admits(actor, terrain));
    assert.ok(admits(continuation, continuation));
    assert.ok(!admits(terrain, continuation));
    const sky = { flags: complete | spatial | environment, guide: [reflectionGuide.rough | 7, 0.3, 0, -1],
        path: [0, 3, 0, 0] };
    assert.ok(admits(sky, sky));
    assert.ok(!admits(sky, { ...sky, path: terrain.path }));
    assert.ok(!admits(sky, continuation));
});

const near = (actual, expected) => assert.ok(Math.abs(actual - expected) < 1e-10, `${actual} != ${expected}`);
const add = (a, b) => a.map((value, i) => value + b[i]);
const subtract = (a, b) => a.map((value, i) => value - b[i]);
const scale = (a, factor) => a.map(value => value * factor);
const dot = (a, b) => a.reduce((sum, value, i) => sum + value * b[i], 0);

test('physical primary terms survive incomplete reflection and only mixed samples become reactive', () => {
    const retainedDiffuse = 0.7;
    const contact = 0.2 * retainedDiffuse;
    const primary = 0.6 * retainedDiffuse + 0.03 + 0.05 + 0.02;
    const sample = (status, contribution, reconstruct, historyEligible = true) => {
        const complete = ['hit', 'environment'].includes(status) && Number.isFinite(contribution);
        return {
            base: primary + (complete && !reconstruct ? contribution : 0),
            carried: complete && reconstruct ? contribution : 0,
            complete,
            contact,
            history: reconstruct && complete && historyEligible,
            reactive: !reconstruct
        };
    };
    for (const reconstruct of [false, true]) {
        for (const [status, radiance] of [['unknown', 0.4], ['budget', 1], ['clear', 0.2], ['hit', Infinity]]) {
            assert.deepEqual(sample(status, radiance, reconstruct), {
                base: primary, carried: 0, complete: false, contact, history: false, reactive: !reconstruct
            });
        }
        const absorbed = sample('hit', 0, reconstruct);
        assert.equal(absorbed.base, primary);
        assert.equal(absorbed.complete, true);
        assert.equal(absorbed.history, reconstruct);
    }

    assert.deepEqual(sample('hit', 0.4, true, false), {
        base: primary, carried: 0.4, complete: true, contact, history: false, reactive: false
    });
    near(sample('hit', 0.4, false).base, primary + 0.4);
});

test('water preserves each admitted branch and reserves Fresnel energy across misses', () => {
    const background = 0.8;
    const layer = 0.3;
    const opacity = 0.4;
    const fresnel = 0.2;
    const reflection = 0.12;
    const transmission = 0.5;
    const compose = (f, reflected, hit) => {
        const diffuseCoverage = opacity * (1 - f);
        const coverage = hit ? 1 : diffuseCoverage + f;
        const premultiplied = reflected + (hit ? (1 - f) * transmission : diffuseCoverage * layer);
        return [premultiplied + (1 - coverage) * background, coverage];
    };

    for (const admitted of [0, reflection]) {
        const [hit, hitOpacity] = compose(fresnel, admitted, true);
        near(hit, admitted + (1 - fresnel) * transmission);
        assert.equal(hitOpacity, 1);
        const [fallback, fallbackOpacity] = compose(fresnel, admitted, false);
        near(fallback, admitted + (1 - fresnel) * (opacity * layer + (1 - opacity) * background));
        near(fallbackOpacity, opacity * (1 - fresnel) + fresnel);
        assert.deepEqual(compose(1, admitted, false), [admitted, 1]);
    }
});

test('captured UV orientation determines the shading normal', () => {
    const normal = [0, 0, 1];
    const normalMap = [0.6, 0.2];
    const cross = ([x, y, z], [u, v, w]) => [y * w - z * v, z * u - x * w, x * v - y * u];
    const mapped = (edgeU, edgeV, [u, v], [s, t]) => {
        const determinant = u * t - s * v;
        if (Math.abs(determinant) < 1e-14) return normal;
        let tangent = scale(subtract(scale(edgeU, t), scale(edgeV, v)), 1 / determinant);
        tangent = subtract(tangent, scale(normal, dot(tangent, normal)));
        tangent = scale(tangent, 1 / Math.hypot(...tangent));
        const perpendicular = cross(normal, tangent);
        const uvV = scale(subtract(scale(edgeV, u), scale(edgeU, s)), 1 / determinant);
        const bitangent = scale(perpendicular, Math.sign(dot(perpendicular, uvV)));
        return add(add(scale(tangent, normalMap[0]), scale(bitangent, normalMap[1])),
            scale(normal, Math.sqrt(1 - dot(normalMap, normalMap))));
    };
    const x = [1, 0, 0];
    const y = [0, 1, 0];
    const up = Math.sqrt(0.6);
    const cases = [
        [x, y, [0, -1], [1, 0], [-0.2, 0.6, up]],
        [x, y, [-1, 0], [0, 1], [-0.6, 0.2, up]],
        [scale(y, 3), scale(x, -2), [1, 0], [0, 1], [-0.2, 0.6, up]],
        [x, y, [0, 0], [1, 0], normal]
    ];
    for (const [edgeU, edgeV, uvU, uvV, expected] of cases) {
        mapped(edgeU, edgeV, uvU, uvV).forEach((value, i) => near(value, expected[i]));
    }
});

function warp(point, strength) {
    return scale(point, 1 / (1 - strength + strength * Math.hypot(...point)));
}

function unwarp(point, strength) {
    const denominator = 1 - strength * Math.hypot(...point);
    if (denominator <= 0) return null;

    const raw = scale(point, (1 - strength) / denominator);
    return raw.every(value => Math.abs(value) <= 1 + 1e-12) ? raw : null;
}

test('shadow warp round trips within the original frustum', () => {
    for (const strength of [0, 0.6, 0.85]) {
        for (const x of [-1, -0.5, 0, 0.5, 1]) {
            for (const y of [-1, -0.5, 0, 0.5, 1]) {
                const warped = warp([x, y], strength);
                if (strength === 0) assert.deepEqual(warped, [x, y]);

                const raw = unwarp(warped, strength);
                near(raw[0], x);
                near(raw[1], y);
            }
        }
    }
    assert.equal(unwarp([1, 1], 0.85), null);
});

test('shadow gradient reconstructs the warped triangle at every comparison center', () => {
    const vertices = [[-0.8, -0.6, 0.1], [0.7, -0.4, 0.3], [-0.1, 0.8, 0.6]]
        .map(([x, y, z]) => [...warp([x, y], 0.6), z]);
    const dx = subtract(vertices[1], vertices[0]);
    const dy = subtract(vertices[2], vertices[0]);
    const determinant = dx[0] * dy[1] - dx[1] * dy[0];
    const gradient = [(dx[2] * dy[1] - dy[2] * dx[1]) / determinant,
        (dx[0] * dy[2] - dy[0] * dx[2]) / determinant];

    for (const a of [0, 0.2, 0.4]) {
        for (const b of [0, 0.35, 0.6]) {
            const point = add(vertices[0], add(scale(dx, a), scale(dy, b)));
            near(vertices[0][2] + dot(gradient, subtract(point, vertices[0])), point[2]);
        }
    }

    for (let subpixel = 0; subpixel < 1; subpixel += 0.01) {
        const anchorX = subpixel + 0.25;
        const anchorDepth = anchorX - 0.1;
        for (const offset of [-0.7, 0.7]) {
            const center = Math.floor(anchorX + offset) + 0.5;
            assert.ok(anchorDepth + (center - anchorX) <= center);
        }
    }
});

test('full-block insets stay on the receiver face and stop at its center', () => {
    for (const normal of [[1, 0, 0], [0, -1, 0], [0, 0, 1]]) {
        const toCenter = subtract([0.47, -0.44, 0.49], scale(normal, 0.5));
        const tangent = subtract(toCenter, scale(normal, dot(normal, toCenter)));
        const inset = scale(tangent, Math.min(0.03 / Math.hypot(...tangent), 1));
        near(dot(inset, normal), 0);
        assert.ok(dot(subtract(tangent, inset), tangent) >= 0);
    }
});

test('LPV cell coordinates survive fractional motion and negative origin shifts', () => {
    const world = [-3.5, 2.1, 6.9];
    const cell = camera => world.map((value, i) =>
        Math.floor(value - camera[i] + (camera[i] - Math.floor(camera[i])) + 32));
    for (const [oldCamera, camera] of [
        [[-3.97, 0.2, 3.2], [-3.01, 0.8, 3.8]],
        [[-0.01, -2.3, 7.1], [1.1, -4.6, 6.9]]
    ]) {
        const delta = subtract(camera.map(Math.floor), oldCamera.map(Math.floor));
        assert.deepEqual(add(cell(camera), delta), cell(oldCamera));
    }
});

test('six-neighbor propagation superposes and source-free transport contracts', () => {
    const gain = 0.85;
    const side = 7;
    const count = side ** 3;
    const index = (x, y, z) => x + side * (y + side * z);
    const offsets = [[1, 0, 0], [-1, 0, 0], [0, 1, 0], [0, -1, 0], [0, 0, 1], [0, 0, -1]];
    function update(previous, sources) {
        return sources.map((source, cell) => {
            const xyz = [cell % side, Math.floor(cell / side) % side, Math.floor(cell / side ** 2)];
            const incoming = offsets.reduce((sum, offset) => {
                const donor = add(xyz, offset);
                return donor.every(axis => axis >= 0 && axis < side) ? sum + previous[index(...donor)] : sum;
            }, 0);
            return source + gain * incoming / 6;
        });
    }

    const zero = Array(count).fill(0);
    const sourceA = [...zero];
    const sourceB = [...zero];
    sourceA[index(2, 3, 3)] = 1;
    sourceB[index(4, 3, 3)] = 0.5;
    const combined = add(sourceA, sourceB);
    const converge = source => Array.from({ length: 12 }).reduce(previous => update(previous, source), zero);
    const field = converge(combined);
    const sum = add(converge(sourceA), converge(sourceB));
    field.forEach((value, cell) => near(value, sum[cell]));

    const residual = update(field, zero);
    assert.ok(Math.max(...residual) <= gain * Math.max(...field));
});

test('camera-relative reprojection preserves jitter signs and camera translation', () => {
    const projection = ([x, y, z]) => [0.8 * x / -z + 0.43, 1.2 * y / -z + 0.56];
    const inverse = ([u, v], z) => [(u - 0.43) * -z / 0.8, (v - 0.56) * -z / 1.2, z];
    const currentCamera = [8, 2, 1];
    const previousCamera = [7, 2, 0];
    const world = [9, 3, -8];
    const current = subtract(world, currentCamera);
    const jitter = [0.00012, -0.00037];
    const previousJitter = [-0.00049, 0.00012];
    const displayed = projection(current);
    const raster = add(displayed, jitter);
    const reconstructed = inverse(subtract(raster, jitter), current[2]);
    reconstructed.forEach((value, axis) => near(value, current[axis]));

    const reprojected = add(projection(add(reconstructed, subtract(currentCamera, previousCamera))), previousJitter);
    const expected = add(projection(subtract(world, previousCamera)), previousJitter);
    reprojected.forEach((value, axis) => near(value, expected[axis]));
    assert.deepEqual(add(displayed, jitter), raster);
});

test('current ownership can seed after old history rejects, and reactive overlays clear the guide', () => {
    function policy(active, staticSurface, storedDepth, currentDepth, reactive, descriptorValid) {
        const seed = active && staticSurface && Math.abs(storedDepth - currentDepth) <= 1 / 16777215
            && currentDepth < 1 && reactive <= 0.05;
        return { seed, reuse: seed && descriptorValid };
    }

    assert.deepEqual(policy(true, true, 0.5, 0.5, 0, false), { seed: true, reuse: false });
    assert.deepEqual(policy(true, true, 0.5, 0.5, 1, true), { seed: false, reuse: false });
    assert.deepEqual(policy(true, false, 0.5, 0.5, 0, true), { seed: false, reuse: false });
    assert.deepEqual(policy(true, true, 0.5, 0.4, 0, true), { seed: false, reuse: false });
});

test('normalized bloom filters preserve constant fields', () => {
    const tentWeights = [];
    for (let y = -1; y <= 1; y++) {
        for (let x = -1; x <= 1; x++) {
            tentWeights.push((x === 0 ? 2 : 1) * (y === 0 ? 2 : 1) / 16);
        }
    }

    const mipWeights = [0.18, 0.14, 0.07];
    const mipWeightSum = mipWeights.reduce((sum, weight) => sum + weight, 0);
    for (const weights of [tentWeights, [0.45, 0.55], scale(mipWeights, 1 / mipWeightSum)]) {
        assert.ok(weights.every(weight => weight >= 0));
        near(weights.reduce((sum, weight) => sum + weight, 0), 1);
        for (const value of [0, 0.01, 1, 16]) {
            near(weights.reduce((sum, weight) => sum + weight * value, 0), value);
        }
    }
});

test('area extraction preserves every source impulse across both bloom grids', () => {
    for (const [source, destination] of [
        [3840, 512], [2160, 256], [855, 512], [1, 512],
        [1920, 480], [1919, 479], [1081, 270], [11, 2], [4, 1], [3, 3]
    ]) {
        const extent = source / destination;
        const weights = Array(source).fill(0);
        for (let pixel = 0; pixel < destination; pixel++) {
            const lo = pixel * extent;
            const hi = Math.min(lo + extent, source);
            let constant = 0;
            for (let sample = Math.floor(lo); sample < Math.min(source, Math.ceil(hi)); sample++) {
                const overlap = Math.max(0, Math.min(hi, sample + 1) - Math.max(lo, sample));
                const contribution = overlap / (hi - lo);
                constant += contribution;
                weights[sample] += contribution * (hi - lo);
            }
            near(constant, 1);
        }
        for (const weight of weights) near(weight, 1);
    }
});

test('inexpensive bloom radii use display height and stay inside the allocated mip chain', () => {
    const radii = [0.004, 0.016, 0.064];
    for (const [width, height] of [[1, 1], [2, 4], [4, 2], [480, 270], [1919, 1081]]) {
        const maxLod = Math.floor(Math.log2(Math.max(width, height)));
        assert.equal(Math.max(width, height) >> maxLod, 1);
        assert.equal(Math.max(width, height) >> (maxLod + 1), 0);
        for (const radius of radii) {
            const lod = Math.min(Math.max(Math.log2(2 * radius * height), 0), maxLod);
            assert.ok(lod >= 0 && lod <= maxLod);
            if (lod > 0) near(2 ** lod / height, 2 * radius);
        }
    }
});

test('bloom response preserves bright saturated radiance and treats shaft light separately', () => {
    const smoothstep = (lo, hi, value) => {
        const t = Math.min(Math.max((value - lo) / (hi - lo), 0), 1);
        return t * t * (3 - 2 * t);
    };
    const extract = (radiance, signedShaft, gaze) => {
        const color = radiance.map(value => Math.max(value, 0));
        const brightness = dot(color, [0.2126, 0.7152, 0.0722]);
        const threshold = 0.72 * (1 - 0.55 * gaze);
        const knee = 0.24;
        const soft = Math.min(Math.max(brightness - threshold + knee, 0), 2 * knee);
        const excess = Math.max(brightness - threshold, soft ** 2 / (4 * knee));
        const light = Math.abs(signedShaft);
        const shaft = signedShaft < 0
            ? 0.32 * light * smoothstep(0.0002, 0.005, light)
            : Math.min(light, 1) * smoothstep(0.012, 0.15, light);
        return [...scale(color, excess / Math.max(brightness, 1e-6)), shaft];
    };
    const compose = (response, [r, g, b, shaft]) =>
        add(response, scale(add([r, g, b], scale([0.87, 0.94, 1], 0.32 * shaft)), 0.32));

    const response = [0.4, 0.3, 0.2];
    const emitters = [[50, 0, 0], [0, 50, 0], [0, 0, 100]];
    for (const [channel, radiance] of emitters.entries()) {
        for (const gaze of [0, 0.5, 1]) {
            const extracted = extract(radiance, 0, gaze);
            const brightness = dot(radiance, [0.2126, 0.7152, 0.0722]);
            near(extracted[channel], radiance[channel] * (1 - 0.72 * (1 - 0.55 * gaze) / brightness));
            const result = compose(response, extracted);
            for (const [i, value] of result.entries()) {
                near(value, response[i] + (i === channel ? 0.32 * extracted[channel] : 0));
            }
        }
    }

    const shafts = [extract([0, 0, 0], 2, 0), extract([0, 0, 0], -2, 1)];
    assert.deepEqual(shafts, [[0, 0, 0, 1], [0, 0, 0, 0.64]]);
    for (const extracted of shafts) {
        const gain = subtract(compose(response, extracted), response);
        gain.forEach((value, i) => near(value, [0.87, 0.94, 1][i] * extracted[3] * 0.32 ** 2));
    }
});

test('atmosphere reconstruction brackets the selected full-resolution texels', () => {
    const source = (index, full, reduced) => Math.floor(
        (index * full + Math.floor(full / 2)) / reduced
    );
    for (const [full, reduced] of [[1, 1], [11, 1], [17, 17], [16, 8], [17, 9], [213, 73], [1919, 959]]) {
        const samples = Array.from({ length: reduced }, (_, i) => source(i, full, reduced));
        samples.forEach((sample, i) => {
            const exact = (BigInt(2 * i + 1) * BigInt(full)) / BigInt(2 * reduced);
            assert.equal(sample, Number(exact));
        });

        for (let pixel = 0; pixel < full; pixel++) {
            if (pixel <= samples[0] || pixel >= samples.at(-1)) continue;
            const lower = Math.floor(((pixel + 1) * reduced - 1 - Math.floor(full / 2)) / full);
            const upper = lower + 1;
            assert.equal(lower, samples.findLastIndex(sample => sample <= pixel));
            const a = samples[lower];
            const b = samples[upper];
            const fraction = (pixel - a) / (b - a);
            const affine = index => 0.25 * index + 0.5;
            near(affine(a) * (1 - fraction) + affine(b) * fraction, affine(pixel));
        }
    }
});

test('cloud composition matches independent near and far medium segments', () => {
    const nearRadiance = 0.2;
    const nearTransmission = 0.4;
    const farRadiance = 0.1;
    const farTransmission = 0.3;
    const cloudRadiance = 0.8;
    const background = 1.1;
    const endRadiance = nearRadiance + nearTransmission * farRadiance;
    const endTransmission = nearTransmission * farTransmission;

    for (const opacity of [0, 0.4, 1]) {
        const through = 1 - opacity;
        const radiance = through * endRadiance + opacity * nearRadiance
            + nearTransmission * opacity * cloudRadiance;
        const transmission = through * endTransmission;
        near(radiance + transmission * background,
            nearRadiance + nearTransmission * (opacity * cloudRadiance
                + through * (farRadiance + farTransmission * background)));
    }
});

test('joint atmosphere splits extinction-weighted scattering and retains signed shafts', () => {
    const extinction = 0.2;
    const intervals = [[0, 3, 0.7, -0.02], [3, 8, 0.4, -0.09]];
    const transmission = distance => Math.exp(-extinction * distance);
    for (const prefix of [0, 1, 3, 5, 8]) {
        let radiance = 0;
        let signedShaft = 0;
        let fullShaft = 0;
        let referenceRadiance = 0;
        for (const [start, end, source, shaft] of intervals) {
            const remaining = transmission(start);
            const next = transmission(end);
            const fraction = Math.max(remaining - Math.max(next, transmission(prefix)), 0);
            radiance += fraction * source;
            signedShaft += fraction * shaft;
            fullShaft += (remaining - next) * shaft;

            const prefixLength = Math.max(Math.min(prefix, end) - start, 0);
            referenceRadiance += remaining * -Math.expm1(-extinction * prefixLength) * source;
        }
        near(radiance, referenceRadiance);
        for (const opacity of [0, 0.25, 1]) {
            const insertedShaft = (1 - opacity) * fullShaft + opacity * signedShaft;
            assert.ok(insertedShaft <= 0);
            if (opacity === 0) near(insertedShaft, fullShaft);
            if (opacity === 1) near(insertedShaft, signedShaft);
        }
    }
});

test('constant-source absorption is accurate for optically thin air', () => {
    const f32 = Math.fround;
    const depths = [0, ...Array.from({ length: 401 }, (_, i) => 10 ** (-10 + 0.03 * i))];
    for (const referenceDepth of depths) {
        const depth = f32(referenceDepth);
        const absorbed = depth < 1e-3
            ? f32(depth * f32(1 - f32(depth * f32(0.5 - f32(depth / 6)))))
            : f32(1 - f32(Math.exp(-depth)));
        const exact = -Math.expm1(-referenceDepth);
        assert.ok(Math.abs(absorbed - exact) <= 4e-5 * exact, `depth ${referenceDepth}: ${absorbed} != ${exact}`);
    }
});

function mediumSegment(tau, sourceRadiance, signedShaftSource = 0) {
    tau = Math.max(tau, 0);
    const transmission = Math.exp(-tau);
    const absorbed = tau < 1e-3 ? tau * (1 - tau * (0.5 - tau / 6)) : 1 - transmission;
    return [sourceRadiance * absorbed, transmission, signedShaftSource * absorbed];
}

function composeMedium([nearRadiance, nearTransmission, nearShaft], [farRadiance, farTransmission, farShaft]) {
    return [nearRadiance + nearTransmission * farRadiance, nearTransmission * farTransmission,
        nearShaft + nearTransmission * farShaft];
}

test('homogeneous medium agrees for a primary interval and reflected cell splits with the same source', () => {
    const sameTransfer = (actual, expected) => actual.forEach((value, i) => {
        assert.ok(Math.abs(value - expected[i]) <= 1e-10 * Math.abs(expected[i]), `${value} != ${expected[i]}`);
    });

    for (const tau of [0, 1e-10, 0.0009, 0.001, 0.7, 30]) {
        const primary = mediumSegment(tau, 0.73);
        const reflected = [0.2, 0.3, 0.5].map(fraction => mediumSegment(tau * fraction, 0.73))
            .reduce(composeMedium);
        sameTransfer(reflected, primary);

        const fullPrefix = mediumSegment(tau, 0.73, -0.29);
        const splitPrefix = composeMedium(mediumSegment(0.7 * tau, 0.73, -0.29),
            mediumSegment(0.3 * tau, 0.73, -0.29));
        sameTransfer(splitPrefix, fullPrefix);
        if (tau > 0) assert.ok(splitPrefix[2] < 0);
    }
});

test('known water and air intervals compose in ray order', () => {
    const surface = 5 / 9;
    const airTau = (0.9 - surface) * 0.025;
    const waterTau = (surface - 0.1) * 0.065;
    const airSource = 0.72;
    const waterSource = 0.16;
    const water = mediumSegment(waterTau, waterSource);
    const air = mediumSegment(airTau, airSource);
    const upward = composeMedium(water, air);
    const downward = composeMedium(air, water);
    const background = 1.4;
    const apply = ([radiance, transmission]) => radiance + transmission * background;
    const through = (tau, source, far) => -Math.expm1(-tau) * source + Math.exp(-tau) * far;
    near(apply(upward), through(waterTau, waterSource, through(airTau, airSource, background)));
    near(apply(downward), through(airTau, airSource, through(waterTau, waterSource, background)));
    near(upward[1], downward[1]);
    assert.ok(upward[0] < downward[0]);
});

test('fog prefixes recover partial homogeneous slices using optical depth', () => {
    const source = 0.73;
    const shaft = -0.29;
    const absorb = tau => -Math.expm1(-tau);
    for (const [prefixTau, sliceTau] of [[0, 0.001], [1.4, 0.7], [18, 30]]) {
        const nearTransmission = Math.exp(-prefixTau);
        const nearRadiance = source * absorb(prefixTau);
        const nearShaft = shaft * absorb(prefixTau);
        const endRadiance = nearRadiance + nearTransmission * source * absorb(sliceTau);
        const endShaft = nearShaft + nearTransmission * shaft * absorb(sliceTau);
        for (const fraction of [0, 0.12, 0.5, 0.92, 1]) {
            const blend = absorb(sliceTau * fraction) / absorb(sliceTau);
            const tau = prefixTau + sliceTau * fraction;
            near(nearRadiance + blend * (endRadiance - nearRadiance), source * absorb(tau));
            near(nearShaft + blend * (endShaft - nearShaft), shaft * absorb(tau));
            near(Math.exp(-tau), nearTransmission * Math.exp(-sliceTau * fraction));
        }
    }
});

test('incompatible depth taps do not contaminate the signed shaft reconstruction', () => {
    const reconstruct = taps => {
        let support = 0;
        let total = 0;
        let value = 0;
        for (const [kernelWeight, depthError, sameClass, shaft] of taps) {
            if (!sameClass || depthError > 0.015) continue;

            support += kernelWeight;
            const weight = kernelWeight * (1 - 0.5 * (depthError / 0.015));
            total += weight;
            value += weight * shaft;
        }
        return support >= 0.55 && total >= 0.70 * support ? value / total : null;
    };

    near(reconstruct([[0.60, 0.002, true, -0.2], [0.40, 0.02, true, 10]]), -0.2);
    assert.equal(reconstruct([[0.5, 0, true, -0.2], [0.5, 0, false, 10]]), null);
    assert.equal(reconstruct([[1, 0.014, true, -0.2]]), null);
});

test('large-origin camera displacement and cloud drift preserve relative coordinates', () => {
    const currentCamera = 29_999_999.125;
    const previousCamera = 29_999_999.375;
    assert.equal(Math.fround(currentCamera) - Math.fround(previousCamera), 0);
    near(Math.fround(currentCamera - previousCamera), -0.25);

    const period = 768;
    const drift = (day, time) => (day % period) * 720 % period + time * 0.03;
    const currentDrift = drift(2, 0);
    const previousDrift = drift(1, 23999);
    const difference = currentDrift - previousDrift;
    const wrapped = difference - Math.round(difference / period) * period;
    near(wrapped, 0.03);

    const visiblePoint = 14.5;
    const previousPoint = visiblePoint + (currentCamera - previousCamera) + wrapped;
    const wrap = value => (value % period + period) % period;
    near(wrap(visiblePoint + currentCamera + currentDrift),
        wrap(previousPoint + previousCamera + previousDrift));
});

test('bare-hand motion projects the previous arm pose in HUD space', () => {
    const localPoint = [0.14, 0.06, -0.07];
    const currentPoseOffset = [0.31, -0.23, -0.46];
    const previousPoseOffset = [0.29, -0.20, -0.50];
    const currentView = add(localPoint, currentPoseOffset);
    const previousView = add(currentView, subtract(previousPoseOffset, currentPoseOffset));
    const previousHudProjection = [0.72, 1.28];
    const previousJitter = [-0.0001, 0.0002];

    const cameraUv = ([x, y, z]) => [0.5 + 0.5 * x / -z, 0.5 + 0.5 * y / -z];
    const hudUv = ([x, y, z]) => add(
        [x, y].map((value, i) => 0.5 + 0.5 * previousHudProjection[i] * value / -z),
        previousJitter
    );
    const expected = hudUv(add(localPoint, previousPoseOffset));
    hudUv(previousView).forEach((value, axis) => near(value, expected[axis]));
    assert.notDeepEqual(cameraUv(previousView), expected);

    for (const [x, y] of [[0, 0], [512, 291], [1023, 1023]]) {
        const metadata = Math.fround(-2 - (x + (y << 10)));
        const decoded = -2 - metadata;
        assert.deepEqual([decoded & 1023, decoded >>> 10], [x, y]);
    }
});

test('water screen search accepts a behind-water hit and rejects uncertain depth or forward coverage', () => {
    const start = 0.02;
    const limit = 8;
    const waterDepth = -2;
    const sample = (distance, depth) => {
        if (depth === 'outside') return { status: 'outside' };
        if (!Number.isFinite(depth) || depth >= waterDepth - start) return { status: 'unknown' };
        return { status: 'opaque', gap: depth - (waterDepth - distance) };
    };
    const screenSearch = (at) => {
        let lower = start;
        const initial = at(lower, 0);
        if (initial.status === 'unknown' || initial.status === 'layer') return 'unknown';
        if (initial.status === 'outside' || initial.gap >= 0) return 'miss';

        for (let step = 1; step <= 24; step++) {
            let upper = start + step / 24 * (limit - start);
            let accepted = at(upper, lower);
            if (accepted.status === 'unknown' || accepted.status === 'layer') return 'unknown';
            if (accepted.status === 'outside') return 'miss';
            if (accepted.status === 'sky' || accepted.gap < 0) {
                lower = upper;
                continue;
            }

            for (let refine = 0; refine < 6; refine++) {
                const middle = (lower + upper) * 0.5;
                const midpoint = at(middle, lower);
                if (midpoint.status === 'unknown' || midpoint.status === 'layer') return 'unknown';
                if (midpoint.status === 'outside') return 'miss';
                if (midpoint.status === 'sky' || midpoint.gap < 0) lower = middle;
                else {
                    upper = middle;
                    accepted = midpoint;
                }
            }
            return accepted.gap < 0.08 ? 'hit' : 'miss';
        }
        return 'miss';
    };

    const behindWater = (distance) => sample(distance, -3);
    const sky = { status: 'sky' };
    assert.equal(screenSearch(behindWater), 'hit');
    assert.equal(screenSearch((distance) => distance < 0.5 ? sky : behindWater(distance)), 'hit');
    assert.equal(screenSearch(() => sky), 'miss');
    assert.equal(screenSearch((distance) => sample(distance, -1.5)), 'unknown');
    assert.equal(screenSearch((distance) => sample(distance, Number.NaN)), 'unknown');
    assert.equal(screenSearch((distance) => sample(distance, 'outside')), 'miss');
    assert.equal(screenSearch((distance) => distance > 0.5 && distance < 0.8
        ? sample(distance, -1.5) : behindWater(distance)), 'unknown');
    assert.equal(screenSearch((distance) => distance > 0.85 && distance < 0.86
        ? sample(distance, Number.NaN) : behindWater(distance)), 'unknown');

    // A one-dimensional section through the mask still rejects coverage between march samples.
    const withText = (lower, upper) => (distance, previous) => distance >= lower && previous <= upper
        ? { status: 'layer' } : behindWater(distance);
    assert.equal(screenSearch(withText(0, 0.005)), 'unknown');
    assert.equal(screenSearch(withText(0.25, 0.26)), 'unknown');
    assert.equal(screenSearch(withText(2.0, 2.1)), 'hit');
});

test('low-light softening skips depth work at fully rejected contrast', () => {
    const smoothstep = (lo, hi, value) => {
        const t = Math.max(0, Math.min(1, (value - lo) / (hi - lo)));
        return t * t * (3 - 2 * t);
    };
    const light = 0.01;
    const depths = [0.002, 0.03, 0.045, 0.007, 2.0, 0.1];
    const neighbors = [0.01, 0.017, 0.025, 0.03, 0.009, 0.012];
    const run = (skipRejected) => {
        let sum = light * 2;
        let weights = 2;
        let reads = 0;
        for (const [index, neighbor] of neighbors.entries()) {
            const contrastWeight = 1 - smoothstep(0.55, 1.5, Math.abs(neighbor - light) / light);
            if (skipRejected && contrastWeight <= 0) continue;
            const depthWeight = 1 - smoothstep(0.015, 0.09, depths[index]);
            reads++;
            const weight = depthWeight * contrastWeight;
            sum += neighbor * weight;
            weights += weight;
        }
        return { result: sum / weights, reads };
    };
    const reference = run(false);
    const filtered = run(true);
    assert.equal(filtered.result, reference.result);
    assert.equal(filtered.reads, reference.reads - 2);
});
