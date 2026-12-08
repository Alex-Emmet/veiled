import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { test } from 'node:test';

const staged = process.env.VEILED_SHADER_DIRECTORY ?? 'build/staged/veiled-shaderpack/shaders';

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
    const eta = 1.333;
    const incidentRadiance = 0.5;
    const transmission = eta ** 2 * incidentRadiance;
    const compose = (f, reflected, status) => {
        const hit = status === 'hit' || status === 'environment';
        const diffuseCoverage = opacity * (1 - f);
        const coverage = hit ? 1 : diffuseCoverage + f;
        const premultiplied = reflected + (hit ? (1 - f) * transmission : diffuseCoverage * layer);
        return [premultiplied + (1 - coverage) * background, coverage];
    };

    for (const admitted of [0, reflection]) {
        for (const status of ['hit', 'environment']) {
            const [hit, hitOpacity] = compose(fresnel, admitted, status);
            near(hit, admitted + (1 - fresnel) * eta ** 2 * incidentRadiance);
            assert.equal(hitOpacity, 1);
        }
        for (const status of ['unknown', 'no-screen-hit', 'budget']) {
            const [fallback, fallbackOpacity] = compose(fresnel, admitted, status);
            near(fallback, admitted + (1 - fresnel) * (opacity * layer + (1 - opacity) * background));
            near(fallbackOpacity, opacity * (1 - fresnel) + fresnel);
        }
        assert.deepEqual(compose(1, admitted, 'total-internal-reflection'), [admitted, 1]);
    }
});

test('certified exterior radiance uses disjoint medium intervals and one owner per emitter', () => {
    const airSource = 0.3;
    const fog = distance => {
        const transmission = Math.exp(-0.02 * distance);
        return scene => airSource * (1 - transmission) + transmission * scene;
    };
    const sky = 0.4;
    for (const endOfPrefix of [4, 17, 26]) {
        near(fog(endOfPrefix)(fog(80 - endOfPrefix)(sky)), fog(80)(sky));
    }

    const lobe = 0.4;
    const emitters = [0.8, 0.12];
    for (const analytical of [0, 1, 2, 3]) {
        const analytic = emitters.reduce((sum, value, index) => sum + ((analytical & (1 << index)) ? value : 0), 0);
        const sampled = emitters.reduce((sum, value, index) => sum + ((analytical & (1 << index)) ? 0 : value), sky);
        near(lobe * (sampled + analytic), lobe * (sky + emitters[0] + emitters[1]));
    }
});

test('direct diffuse bounds retain known irradiance and charge unresolved source samples', () => {
    const bits = new DataView(new ArrayBuffer(4));
    const up = value => {
        if (value === 0) return 0;
        bits.setFloat32(0, value);
        bits.setUint32(0, bits.getUint32(0) + 1);
        return bits.getFloat32(0);
    };
    const exact = 0.1;
    const sourceUpper = [0.2, 0.3].reduce((sum, value) => up(sum + up(value)), 0);
    assert.ok(sourceUpper >= 0.5);
    const totalUpper = up(sourceUpper + up(exact / 8192));
    assert.ok(totalUpper > sourceUpper);
    const canAccept = (upperKnown, upper, budget) => upperKnown && Number.isFinite(upper) && upper <= budget;
    assert.equal(canAccept(true, totalUpper, 0), false);
    assert.equal(canAccept(false, 0, 0), false);
    assert.equal(canAccept(true, 0, 0), true);
    assert.equal(canAccept(true, totalUpper, 0.51), true);
    assert.equal(exact, 0.1);
});

test('a water side splits the air and water intervals at the rendered face', () => {
    const inset = 0.001;
    const face = 6 + inset;
    const origin = 2.5;
    const receiver = 9;
    const outside = face - origin;
    const inside = receiver - face;
    near(outside + inside, receiver - origin);
    assert.ok(outside > 3.5);
    assert.ok(inside < 3);
    const airExtinction = 0.045;
    const waterExtinction = 0.4;
    const transmittance = Math.exp(-outside * airExtinction) * Math.exp(-inside * waterExtinction);
    near(transmittance, Math.exp(-outside * airExtinction - inside * waterExtinction));
    assert.ok(transmittance > Math.exp(-(receiver - origin) * waterExtinction));
    assert.ok(transmittance < Math.exp(-(receiver - origin) * airExtinction));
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

test('cloud advection preserves world positions across signed wrap and midnight', () => {
    const period = 768;
    const wrap = index => {
        const magnitude = index < 0 ? -(index + 1) + 1 : index;
        const remainder = magnitude % period;
        return index < 0 && remainder !== 0 ? period - remainder : remainder;
    };
    const sampledPosition = (camera, point, day, tick) => {
        const block = Math.floor(camera);
        const phase = wrap(day) * 720 % period;
        return (wrap(block) + (camera - block) + point + phase + tick * 0.03) / period;
    };
    const worldPosition = (camera, point, day, tick) => {
        const world = BigInt(Math.round((camera + point) * 100)) + BigInt(day) * 72_000n + BigInt(tick) * 3n;
        const repeat = BigInt(period * 100);
        return Number((world % repeat + repeat) % repeat) / Number(repeat);
    };

    for (const boundary of [-29_999_232, -768, 0, 768, 29_999_232]) {
        for (const [day, tick] of [[-2, 23999], [-1, 0], [1, 23999], [2, 0]]) {
            for (const camera of [boundary - 0.25, boundary + 0.25]) {
                const point = boundary + 7.5 - camera;
                const fieldPosition = sampledPosition(camera, point, day, tick);
                near(fieldPosition - Math.floor(fieldPosition), worldPosition(camera, point, day, tick));
            }
        }
    }
});

test('cloud history accepts ordinary midnight drift and rejects wrapped time jumps', () => {
    const cloud = readFileSync(join(staged, 'lib/clouds.glsl'), 'utf8');
    const history = readFileSync(join(staged, 'program/cloud_integrate.glsl'), 'utf8');
    const tickDrift = Number(cloud.match(/const float cloudDriftPerTick = ([.\d]+);/)[1]);
    const valid = (previousDay, previousTick, day, tick) => {
        const elapsed = (day - previousDay) * 24_000 + tick - previousTick;
        return elapsed >= 0 && elapsed * tickDrift <= 1;
    };
    assert.equal(valid(-1, 23_999, 0, 0), true);
    assert.equal(valid(0, 23_999, 1, 32), true);
    assert.equal(valid(0, 23_999, 1, 33), false);
    assert.equal(valid(1, 0, 0, 23_999), false);
    assert.equal((16 * 720) % 768, 0);
    assert.equal(valid(0, 0, 16, 0), false);
    assert.equal(Math.fround(16_777_217), 16_777_216);
    assert.match(readFileSync(join(staged, 'program/taa_state.glsl'), 'utf8'), /cloudHistoryClockValid\(worldDay, worldTime\)/);
    assert.match(history, /!cloudHistoryClockValid\(worldDay, worldTime\)/);
    assert.match(history, /elapsedDays = worldDay - int\(previous\.z\)/);
    assert.match(history, /if \(elapsedTicks < 0 \|\| drift > 1\.0\) return cloud/);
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

const f32 = Math.fround;
const waterTint = [0.05, 0.17, 0.25];
const absorbedFraction = tau => f32(tau < 1e-3 ? tau * (1 - tau * (0.5 - tau / 6)) : 1 - Math.exp(-tau));
const waterSegment = (distance, extinction, incident) => {
    const tau = f32(Math.max(distance, 0) * Math.max(extinction, 0));
    const absorbed = absorbedFraction(tau);
    return { radiance: incident.map((light, i) => f32(waterTint[i] * Math.max(light, 0) * absorbed)), transmittance: f32(Math.exp(-tau)) };
};
const composeFog = (near, far) => ({
    radiance: near.radiance.map((value, i) => f32(value + f32(near.transmittance * far.radiance[i]))),
    transmittance: f32(near.transmittance * far.transmittance),
});
const clearFog = () => ({ radiance: [0, 0, 0], transmittance: 1 });
// Each float32 operation in the segment and composition chain contributes at most one half-ulp.
const float32Bound = (operations, magnitude) => operations * 2 ** -24 * Math.max(1, magnitude);

test('water segments scatter only incident light and compose homogeneous splits', () => {
    const lit = [0.4, 0.9, 1.3];
    assert.deepEqual(waterSegment(6, 0.3, [0, 0, 0]).radiance, [0, 0, 0]);
    for (const segment of [waterSegment(0, 0.3, lit), waterSegment(5, 0, lit)]) {
        assert.deepEqual(segment, clearFog());
    }

    for (const [distance, extinction, parts] of [[0.002, 0.3, 2], [3, 0.3, 4], [24, 0.45, 7]]) {
        const whole = waterSegment(distance, extinction, lit);
        let split = clearFog();
        for (let i = 0; i < parts; i++) split = composeFog(split, waterSegment(distance / parts, extinction, lit));
        const bound = float32Bound(12 * parts, 1);
        assert.ok(Math.abs(split.transmittance - whole.transmittance) <= bound);
        split.radiance.forEach((value, i) => assert.ok(Math.abs(value - whole.radiance[i]) <= bound * lit[i]));
    }
});

test('primary, nonlayered and sampled water share one source for equal light and length', () => {
    const extinction = 0.3;
    const length = 5.5;
    const sky = [0.2, 0.25, 0.32];
    const incident = ([block, skyLevel], held) => sky.map((value, i) =>
        value * skyLevel * skyLevel + 1.3 * block ** 3.5 * [0.73, 0.86, 1.02][i] + held[i]);
    const levels = [0.4, 0.8];
    const held = [0.1, 0.12, 0.14];
    const light = incident(levels, held);
    const primary = waterSegment(length, extinction, light);
    const nonlayered = waterSegment(length, extinction, light);
    let sampled = clearFog();
    for (const cell of [0.7, 1, 1, 1, 1, 0.8]) sampled = composeFog(sampled, waterSegment(cell, extinction, light));
    const bound = float32Bound(72, 1);
    assert.deepEqual(primary, nonlayered);
    assert.ok(Math.abs(sampled.transmittance - primary.transmittance) <= bound);
    sampled.radiance.forEach((value, i) => assert.ok(Math.abs(value - primary.radiance[i]) <= bound * light[i]));

    // A held-light change moves every path by the same adapter delta; no path adds a second lantern term.
    const brighter = incident(levels, held.map(value => 2 * value));
    const delta = waterSegment(length, extinction, brighter).radiance.map((value, i) => value - primary.radiance[i]);
    const expected = held.map((value, i) => f32(waterTint[i] * value * absorbedFraction(f32(length * extinction))));
    delta.forEach((value, i) => assert.ok(Math.abs(value - expected[i]) <= float32Bound(8, brighter[i])));
});

test('water coverage transitions mix fallback and resolved terms in premultiplied form', () => {
    const HIT = 1;
    const UNKNOWN = 0;
    const compose = (layer, opacity, fresnel, transmission, reflection) => {
        const f = Math.min(Math.max(fresnel, 0), 1);
        const diffuseCoverage = Math.min(Math.max(opacity, 0), 1) * (1 - f);
        const fallbackCoverage = diffuseCoverage + f;
        const fallback = diffuseCoverage * layer + reflection;
        const weight = transmission.status === HIT ? Math.min(Math.max(transmission.weight, 0), 1) : 0;
        const resolved = (1 - f) * transmission.radiance + reflection;
        const coverage = fallbackCoverage + (1 - fallbackCoverage) * weight;
        const premultiplied = fallback + (resolved - fallback) * weight;
        return { color: coverage > 0 ? premultiplied / coverage : 0, alpha: coverage };
    };
    const over = (result, background) => result.alpha * result.color + (1 - result.alpha) * background;
    const layer = 0.6;
    const opacity = 0.35;
    const fresnel = 0.08;
    const reflection = fresnel * 2;
    const radiance = 0.9;
    const background = 0.3;

    const fallback = (1 - fresnel) * opacity;
    const fallbackExpected = reflection + fallback * layer + (1 - fallback - fresnel) * background;
    const resolvedExpected = (1 - fresnel) * radiance + reflection;
    for (const weight of [0, 0.25, 0.5, 1]) {
        const result = over(compose(layer, opacity, fresnel, { status: HIT, weight, radiance }, reflection), background);
        const expected = fallbackExpected + (resolvedExpected - fallbackExpected) * weight;
        assert.ok(Math.abs(result - expected) < 1e-12);
    }
    assert.ok(Math.abs(over(compose(layer, opacity, fresnel, { status: HIT, weight: 0, radiance }, reflection), background)
        - fallbackExpected) < 1e-12);
    assert.ok(Math.abs(over(compose(layer, opacity, fresnel, { status: HIT, weight: 1, radiance }, reflection), background)
        - resolvedExpected) < 1e-12);

    // Total internal reflection gives full coverage, so neither background nor retained radiance leaks through.
    for (const weight of [0, 0.3, 1]) {
        const tir = compose(layer, opacity, 1, { status: HIT, weight, radiance: 50 }, 1.7);
        assert.equal(tir.alpha, 1);
        assert.ok(Math.abs(tir.color - 1.7) < 1e-12);
    }

    const unknown = compose(layer, opacity, fresnel, { status: UNKNOWN, weight: 1, radiance: 1e6 }, reflection);
    const fallbackOnly = compose(layer, opacity, fresnel, { status: HIT, weight: 0, radiance }, reflection);
    assert.deepEqual(unknown, fallbackOnly);
});

const moonCoefficients = [0.0, 1.0, 0.0, 0.0, 0.21, 1.0, 0.10, 0.42, -0.35, 0.29, 0.17, 1.0, 0.08, 0.34, 0.29, 0.24,
    0.16, 1.0, 0.05, 0.28, 0.03, -0.21, 0.11, 1.0, 0.02, 0.08, -0.28, -0.48, 0.0017, 1.0, 0.24, 0.65, 1.0];
const moonSmoothstep = (lo, hi, value) => {
    const t = Math.max(0, Math.min(1, (value - lo) / (hi - lo)));
    return t * t * (3 - 2 * t);
};
const moonProfile = (phaseIndex, x, y) => {
    const phase = phaseIndex * 0.78539816;
    const fraction = phaseIndex === 4 ? 0 : 0.5 + 0.5 * Math.cos(phase);
    const z = Math.sqrt(Math.max(0, 1 - x * x - y * y));
    const incidence = Math.max(-x * Math.sin(phase) + z * Math.cos(phase), 0);
    const spot = (cx, cy, inner, outer, weight) => weight * (1 - moonSmoothstep(inner, outer, Math.hypot(x - cx, y - cy)));
    const maria = spot(-0.35, 0.29, 0.10, 0.42, 0.21) + spot(0.29, 0.24, 0.08, 0.34, 0.17) + spot(0.03, -0.21, 0.05, 0.28, 0.16);
    const crater = spot(-0.28, -0.48, 0.02, 0.08, 0.11);
    return (0.24 * incidence ** 0.65 + 0.0017 * (1 - fraction)) * (1 - maria - crater);
};
// Composite 8-point Gauss-Legendre panels over r = sin(phi) and angle, independent of the generator's midpoint rule.
const gauss = [[0.1834346424956498, 0.3626837833783620], [0.5255324099163290, 0.3137066458778873],
    [0.7966664774136267, 0.2223810344533745], [0.9602898564975363, 0.1012285362903763]];
const moonIntegral = (phaseIndex, panels) => {
    const s2 = Math.sin(2.7 * Math.PI / 180) ** 2;
    const nodes = count => {
        const result = [];
        for (let panel = 0; panel < count; panel++) {
            for (const [x, w] of gauss) {
                for (const sign of [-1, 1]) result.push([(panel + 0.5 + 0.5 * sign * x) / count, w / (2 * count)]);
            }
        }
        return result;
    };
    let sum = 0;
    const radial = nodes(panels);
    const angular = nodes(4 * panels);
    for (const [t, wt] of radial) {
        const phi = 0.5 * Math.PI * t;
        const r = Math.sin(phi);
        const wr = wt * 0.5 * Math.PI * Math.cos(phi);
        const jacobian = r * s2 / Math.sqrt(1 - s2 * r * r);
        for (const [u, wu] of angular) {
            const theta = 2 * Math.PI * u;
            sum += wr * wu * jacobian * moonProfile(phaseIndex, r * Math.cos(theta), r * Math.sin(theta));
        }
    }
    return sum * 2 * Math.PI;
};

test('shared moon profile keeps the authored coefficients', () => {
    const source = readFileSync(join(staged, 'lib/moon.glsl'), 'utf8');
    const body = source.slice(source.indexOf('float veiledMoonProfile('), source.indexOf('vec4 roundMoon('));
    const literals = body.replace(/vec[234]/g, '').match(/-?\d+\.\d+/g).map(Number);
    assert.deepEqual(literals, moonCoefficients);
});

test('generated moon profile integrals match an independent quadrature for every phase', () => {
    const header = readFileSync(join(staged, 'lib/moon_profile_integral.glsl'), 'utf8');
    const generated = header.match(/float\[8\]\(([^)]*)\)/)[1].split(',').map(Number);
    const generatorErrors = header.match(/per phase: ([^\n]*)/)[1].trim().split(/\s+/).map(Number);
    assert.equal(generated.length, 8);
    generated.forEach((value, phase) => {
        const coarse = moonIntegral(phase, 32);
        const fine = moonIntegral(phase, 64);
        // Both estimates carry their own convergence error; the literal adds one float32 rounding.
        const bound = Math.abs(fine - coarse) + generatorErrors[phase] + float32Bound(1, 0) * value;
        assert.ok(value > 0);
        assert.ok(Math.abs(value - fine) <= bound, `phase ${phase}: ${value} vs ${fine} within ${bound}`);
    });
});
