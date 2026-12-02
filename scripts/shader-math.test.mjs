import assert from 'node:assert/strict';
import { test } from 'node:test';

const near = (actual, expected) => assert.ok(Math.abs(actual - expected) < 1e-10, `${actual} != ${expected}`);
const add = (a, b) => a.map((value, i) => value + b[i]);
const subtract = (a, b) => a.map((value, i) => value - b[i]);
const scale = (a, factor) => a.map(value => value * factor);
const dot = (a, b) => a.reduce((sum, value, i) => sum + value * b[i], 0);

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
  const weights = [];
  for (let y = -1; y <= 1; y++) {
    for (let x = -1; x <= 1; x++) {
      weights.push((x === 0 ? 2 : 1) * (y === 0 ? 2 : 1) / 16);
    }
  }
  near(weights.reduce((sum, weight) => sum + weight, 0), 1);
  for (const value of [0, 0.01, 1, 16]) {
    near(weights.reduce((sum, weight) => sum + weight * value, 0), value);
    for (const coarseWeight of [0, 0.25, 0.5, 1]) {
      near(value * (1 - coarseWeight) + value * coarseWeight, value);
    }
  }
});

test('area extraction preserves every source impulse across the bloom grid', () => {
    for (const [source, destination] of [[3840, 512], [2160, 256], [855, 512], [1, 512]]) {
        const extent = source / destination;
        const weights = Array(source).fill(0);
        for (let pixel = 0; pixel < destination; pixel++) {
            const lo = pixel * extent;
            const hi = Math.min(lo + extent, source);
            for (let sample = Math.floor(lo); sample < Math.ceil(hi); sample++) {
                weights[sample] += Math.max(0, Math.min(hi, sample + 1) - Math.max(lo, sample));
            }
        }
        for (const weight of weights) near(weight, 1);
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
