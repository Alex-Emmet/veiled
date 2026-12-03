import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { test } from 'node:test';

const staged = process.env.VEILED_SHADER_DIRECTORY ?? 'build/staged/veiled-shaderpack/shaders';
const read = name => readFileSync(join(staged, name), 'utf8');
const { fields, descriptors } = JSON.parse(read('optical-catalogue.json'));
const blockProperties = new Map(read('block.properties').trim().split('\n').map(line => {
    const [material, ...selectors] = line.replace('=', ' ').split(' ');
    return [Number(material.slice('block.'.length)), selectors];
}));
const select = selector => descriptors.find(descriptor => descriptor.blocks.includes(selector));
const unpack = (word, field) => {
    const [shift, bits] = fields[field];
    return (word >>> shift) & ((1 << bits) - 1);
};

test('generated GLSL, selectors and packed words identify the same descriptors', () => {
    const glsl = read('lib/lpv/catalogue.glsl');
    for (const descriptor of descriptors.filter(value => value.materialId !== null)) {
        assert.deepEqual(blockProperties.get(descriptor.materialId), descriptor.blocks);
        assert.equal(unpack(descriptor.word, 'DescriptorIndex'), descriptor.index);
        assert.match(glsl, new RegExp(`case ${descriptor.materialId}: return ${descriptor.word}u;`));
        assert.ok(descriptor.transmission.every(value => value >= 0 && value <= 1));
        assert.ok(descriptor.reflectance.every(value => value >= 0 && value <= 1));
    }
    assert.equal(select('minecraft:air').word, 0);
    assert.deepEqual(select('minecraft:air').transmission, [1, 1, 1]);
    assert.equal(descriptors[1].supported, false);
    assert.deepEqual(descriptors[1].emissionColor, [0.73, 0.86, 1.02]);
    const withoutLight = select('minecraft:stone').word;
    const torch = select('minecraft:torch').word;
    assert.ok(torch > withoutLight);
    assert.equal(unpack(torch, 'EmissionLevel'), 14);
    assert.equal(select('minecraft:torch').sourceHeight, 0.7);
});

test('optical catalogue preserves generated families and rejects unvalidated topology', () => {
    assert.equal(select('minecraft:oak_door:facing=east:open=false').shape, 'boundaryPlane');
    assert.equal(select('minecraft:oak_trapdoor:open=false:half=top:waterlogged=false').supported, true);
    assert.equal(select('minecraft:oak_trapdoor:open=false:half=top:waterlogged=true').supported, false);
    assert.equal(select('minecraft:oak_slab:type=double:waterlogged=false').shape, 'opaqueCube');
    assert.equal(select('minecraft:oak_slab:type=double:waterlogged=true').supported, false);
    assert.equal(select('minecraft:water').supported, false);
    assert.equal(unpack(select('minecraft:redstone_ore:lit=true').word, 'EmissionLevel'), 9);
    assert.equal(select('minecraft:oak_stairs').supported, false);
    assert.equal(select('minecraft:short_grass').shape, 'crossPlane');
    assert.equal(select('minecraft:tall_grass').supported, false);
    assert.equal(select('minecraft:wheat').supported, false);
    assert.equal(select('minecraft:glass_pane').supported, false);
    for (let level = 0; level < 16; level++) {
        const light = select(`minecraft:light:level=${level}:waterlogged=false`);
        const waterlogged = select(`minecraft:light:level=${level}:waterlogged=true`);
        assert.equal(light.shape, 'invisibleLight');
        assert.equal(unpack(light.word, 'EmissionLevel'), level);
        assert.equal(waterlogged.supported, false);
        assert.equal(unpack(waterlogged.word, 'EmissionLevel'), level);
    }
});

test('interactive Performance and Balanced presets leave traced lighting disabled', () => {
    const properties = read('shaders.properties');
    for (const profile of ['PERFORMANCE', 'BALANCED']) {
        const definition = properties.split('\n').find(line => line.startsWith(`profile.${profile} = `));
        assert.match(definition, /\s!VEILED_DIRECT_BLOCK_LIGHTS(?:\s|$)/);
    }
    assert.doesNotMatch(properties, /^profile\.(DETAILED|CAPTURE)\s*=/m);
});

test('traced lighting defaults to disabled and uses the optical scene sources', () => {
    assert.match(read('lib/pipeline/generated_options.glsl'), /^\s*\/\/#define VEILED_DIRECT_BLOCK_LIGHTS\b/m);
    assert.doesNotMatch(read('lib/geometry.fsh'), /shadeBlockLights|VEILED_LPV_REPLACE/);
    assert.doesNotMatch(read('lib/lpv/propagate.glsl'), /registerLpvLightSource/);
});

function directIrradiance(rays, overflow = false) {
    if (overflow || rays.some(ray => !ray.complete)) return { complete: false, irradiance: 0 };
    return { complete: true, irradiance: rays.reduce((sum, ray) => sum + ray.energy * ray.transmission, 0) };
}

function compose(fallback, direct, secondary, converged, weight, ambient) {
    if (!direct.complete) return fallback + ambient;
    const indirectIrradiance = converged ? Math.PI * secondary : 0;
    return fallback * (1 - weight) + (direct.irradiance + indirectIrradiance) * weight + ambient;
}

const openRay = { complete: true, energy: 4, transmission: 0.5 };
const blockedRay = { complete: true, energy: 100, transmission: 0 };

test('blocked sources cannot reduce independent lighting or ambient', () => {
    const withoutBlocker = compose(5, directIrradiance([openRay]), 0.25, true, 0.75, 3);
    const withBlocker = compose(5, directIrradiance([blockedRay, openRay]), 0.25, true, 0.75, 3);
    assert.equal(withBlocker, withoutBlocker);
});

test('transition endpoints select exactly one local-light solution', () => {
    const direct = directIrradiance([openRay]);
    assert.equal(compose(16, direct, 1, true, 0, 3), 19);
    assert.equal(compose(16, direct, 1, true, 1, 3), 2 + Math.PI + 3);
});

test('incomplete queries fall back and uncertified secondary leaves direct lighting intact', () => {
    const incomplete = directIrradiance([openRay, { complete: false }]);
    assert.equal(incomplete.irradiance, 0);
    assert.equal(compose(5, incomplete, 10, true, 1, 2), 7);
    assert.equal(compose(5, directIrradiance([openRay], true), 10, true, 1, 2), 7);
    assert.equal(compose(5, directIrradiance([openRay]), 10, false, 1, 2), 4);
});

function injection(descriptor, irradiance) {
    const emitting = unpack(descriptor.word ?? 0, 'EmissionLevel') > 0;
    return descriptor.reflectance.map(channel => emitting ? 0 : channel * irradiance / (Math.PI * 6));
}

test('only illuminated nonemissive reflecting faces seed the secondary field', () => {
    assert.deepEqual(injection(select('minecraft:glass'), 3), [0, 0, 0]);
    assert.deepEqual(injection(select('minecraft:glowstone'), 3), [0, 0, 0]);
    assert.deepEqual(injection(select('minecraft:stone'), directIrradiance([]).irradiance), [0, 0, 0]);
    assert.ok(injection(select('minecraft:stone'), 3).every(channel => channel > 0));
});

test('packed source bins retain every source across a negative world origin', () => {
    const contract = read('lib/pipeline/generated_contract.glsl');
    const size = Number(contract.match(/#define VEILED_LPV_LIGHT_BIN_SIZE (\d+)u/)[1]);
    const occupancyWords = Number(contract.match(/#define VEILED_LPV_LIGHT_SOURCE_OCCUPANCY_WORDS (\d+)u/)[1]);
    const maskStart = Number(contract.match(/#define VEILED_LPV_LIGHT_SOURCE_MASK_START (\d+)u/)[1]);
    const rowWidth = Number(contract.match(/#define VEILED_LPV_LIGHT_SOURCE_ROW_WIDTH (\d+)u/)[1]);
    assert.equal(maskStart, 1 + occupancyWords);
    assert.equal((rowWidth - maskStart) * 32, size ** 3);

    const offset = [-9, -17, -33].map(coordinate => coordinate & (size - 1));
    const bin = [2, 1, 3];
    const toCell = index => [
        index % size,
        Math.floor(index / size) % size,
        Math.floor(index / (size * size))
    ].map((axis, i) => bin[i] * size + axis - offset[i]);

    for (const stride of [1, 97]) {
        const row = new Uint32Array(rowWidth);
        const expected = new Set();
        row[0] = 4;
        for (let index = 0; index < size ** 3; index += stride) {
            const cell = toCell(index);
            const [x, y, z] = cell.map((axis, i) => (axis + offset[i]) & (size - 1));
            const bit = x + size * (y + size * z);
            assert.equal(bit, index);
            const word = bit >>> 5;
            row[maskStart + word] |= 1 << (bit & 31);
            row[1 + (word >>> 5)] |= 1 << (word & 31);
            expected.add(cell.join(','));
        }
        const decoded = new Set();
        for (let word = 0; word < rowWidth - maskStart; word++) {
            if (!(row[1 + (word >>> 5)] & (1 << (word & 31)))) continue;
            for (let bit = 0; bit < 32; bit++) {
                if (row[maskStart + word] & (1 << bit)) {
                    decoded.add(toCell(word * 32 + bit).join(','));
                }
            }
        }
        assert.deepEqual(decoded, expected);
        assert.equal(row[0], 4);
    }
});

function halfPositive(value) {
    if (value === 0) return 0;
    const step = 2 ** Math.max(-24, Math.floor(Math.log2(value)) - 10);
    const scaled = value / step;
    const integral = Math.floor(scaled);
    const fraction = scaled - integral;
    return (integral + Number(fraction > 0.5 || (fraction === 0.5 && (integral & 1)))) * step;
}

test('FP32 storage meets the irradiance bound where the FP16 fixed point stalls', () => {
    const f32 = Math.fround;
    const seed = halfPositive(0.0307);
    const q = f32(0.85);
    const k = f32(q / 6);
    const budget = 0.0002;
    const iterate = field => [f32(seed + f32(k * field[1])), f32(k * field[0])];

    function fixedPoint(store) {
        let field = [0, 0];
        for (let step = 0; step < 100; step++) {
            const next = iterate(field).map(store);
            if (next.every((value, i) => value === field[i])) return next;
            field = next;
        }
        assert.fail('Failed to reach a storage fixed point');
    }

    const maxDelta = (a, b) => Math.max(...a.map((value, i) => Math.abs(value - b[i])));
    const half = fixedPoint(halfPositive);
    assert.equal(maxDelta(iterate(half).map(halfPositive), half), 0);
    assert.ok(Math.PI * maxDelta(iterate(half), half) / (1 - q) > budget);

    const full = fixedPoint(f32);
    const residual = maxDelta([seed + k * full[1], k * full[0]], full);
    const errorBound = residual / (1 - q);
    const exact = [seed / (1 - k * k), k * seed / (1 - k * k)];
    assert.ok(maxDelta(exact, full) <= errorBound);
    assert.ok(Math.PI * errorBound <= budget);
    for (const name of ['Seed', 'A', 'B']) {
        assert.match(read('shaders.properties'), new RegExp(`image.veiledSecondary${name}=\\S+ rgba rgba32f float `));
    }
});

test('the connected secondary operator obeys its residual bound and closed boundary', () => {
    const q = 0.85;
    const k = q / 6;
    const step = field => [1 + k * field[1], k * field[0], 0];
    const exact = [1 / (1 - k * k), k / (1 - k * k), 0];
    let field = [0, 0, 0];
    let previousResidual = Infinity;
    for (let count = 0; count < 12; count++) {
        const next = step(field);
        const residual = Math.max(...field.map((value, i) => Math.abs(value - next[i])));
        const error = Math.max(...field.map((value, i) => Math.abs(value - exact[i])));
        assert.ok(error <= residual / (1 - q));
        assert.ok(residual < previousResidual);
        assert.equal(field[2], 0);
        field = next;
        previousResidual = residual;
    }
    assert.ok(previousResidual < 1e-8);
});

test('bounded unknown transport leaves disconnected lighting certifiable', () => {
    const q = 0.851;
    const coefficient = 0.85 / 6;
    const budget = 0.0002;
    const seedMaximum = 1;
    const bound = seedMaximum / (1 - q);
    const seed = [0.75, 0.1, 0.25, 0];
    const certainNeighbors = [[1], [0], [], []];
    const possibleNeighbor = [[1], [0], [3], []];
    let lower = Array(4).fill(0);
    let upper = Array(4).fill(bound);

    for (let step = 0; step < 20; step++) {
        lower = lower.map((_, cell) => cell === 3 ? 0
            : seed[cell] + coefficient * certainNeighbors[cell].reduce((sum, neighbor) => sum + lower[neighbor], 0));
        upper = upper.map((_, cell) => cell === 3 ? bound
            : seed[cell] + coefficient * possibleNeighbor[cell].reduce((sum, neighbor) => sum + upper[neighbor], 0));
    }

    const exact = (seed[0] + coefficient * seed[1]) / (1 - coefficient * coefficient);
    assert.ok(lower[0] <= exact + Number.EPSILON && upper[0] >= exact - Number.EPSILON);
    assert.ok((upper[0] - lower[0]) / 2 < budget);
    assert.ok(lower[2] <= seed[2] && upper[2] >= seed[2] + coefficient * bound);
    assert.ok((upper[2] - lower[2]) / 2 > budget);
});

test('negative world bricks map without collisions across the active grid and frame parities', () => {
    const contract = read('lib/pipeline/generated_contract.glsl');
    const edge = Number(contract.match(/#define VEILED_LPV_BRICK_EDGE (\d+)u/)[1]);
    const texels = Number(contract.match(/#define VEILED_LPV_BRICK_FIELDS (\d+)u/)[1]);
    const bricks = 64 / edge + 1;
    const origin = [-102, 79, -85].map(cell => Math.floor(cell / edge));
    const address = ([x, y, z], parity) => {
        const mod = value => ((value % bricks) + bricks) % bricks;
        return [mod(x) * texels, 1 + mod(y) + bricks * (mod(z) + bricks * parity)].join(',');
    };
    const addresses = new Set();
    for (const parity of [0, 1]) {
        for (let z = 0; z < bricks; z++) {
            for (let y = 0; y < bricks; y++) {
                for (let x = 0; x < bricks; x++) {
                    addresses.add(address([origin[0] + x, origin[1] + y, origin[2] + z], parity));
                }
            }
        }
    }
    assert.equal(addresses.size, 2 * bricks ** 3);
    assert.notEqual(address(origin, 0), address(origin, 1));
});

test('wall torches register bounded quadrature without admitting transport or mixed-row emitters', () => {
    const catalogue = read('lib/lpv/catalogue.glsl');
    const encoding = catalogue.match(/const uint OPTICAL_EMITTER_GEOMETRY_BAKED_BOUNDS = (\d+u);/)[1];
    const geometry = catalogue.split('uint materialEmitterGeometry(uint word) {')[1].split('}')[0];
    for (const [selector, level] of [
        ['minecraft:wall_torch', 14],
        ['minecraft:soul_wall_torch', 10],
        ['minecraft:redstone_wall_torch:lit=true', 7]
    ]) {
        const descriptor = select(selector);
        assert.equal(descriptor.visibilityKind, 'baked');
        assert.equal(descriptor.transportKind, 'unknown');
        assert.equal(descriptor.emitterKind, 'quadrature');
        assert.equal(descriptor.emitterGeometry, 'bakedBounds');
        assert.equal(unpack(descriptor.word, 'EmissionLevel'), level);
        assert.match(geometry.split(`case ${descriptor.index}u:`)[1], new RegExp(`^[\\s\\S]*?return ${encoding};`));
    }
    for (const selector of [
        'minecraft:soul_lantern:waterlogged=true', 'minecraft:soul_fire', 'minecraft:redstone_torch:lit=true'
    ]) assert.equal(select(selector).emitterKind, 'unknown');
});

test('baked emitter quadrature preserves weight and stays outside the mesh for rotated bounds', () => {
    function quadrature(lower, upper, axis, sign) {
        const center = lower.map((value, i) => (value + upper[i]) / 2);
        center[axis] = sign < 0 ? lower[axis] - 1e-4 : upper[axis] + 1e-4;
        const u = (axis + 1) % 3, v = (axis + 2) % 3;
        return Array.from({ length: 4 }, (_, index) => {
            const point = [...center];
            point[u] += (index & 1 ? -1 : 1) * (upper[u] - lower[u]) / (2 * Math.sqrt(3));
            point[v] += (index & 2 ? -1 : 1) * (upper[v] - lower[v]) / (2 * Math.sqrt(3));
            return point;
        });
    }
    const lower = [0.2, 0.3, 0.4], upper = [0.6, 0.75, 0.65];
    for (const axis of [0, 1, 2]) {
        for (const sign of [-1, 1]) {
            const points = quadrature(lower, upper, axis, sign);
            assert.equal(points.reduce(weight => weight + 0.25, 0), 1);
            for (const point of points) {
                assert.ok(point.every(value => value > 0 && value < 1));
                assert.ok(sign < 0 ? point[axis] < lower[axis] : point[axis] > upper[axis]);
            }
        }
    }
    assert.ok(quadrature(lower, [1, ...upper.slice(1)], 0, 1).some(point => point[0] > 1));
});

test('receiver hemisphere culling preserves every possibly facing sample', () => {
    const f32 = Math.fround;
    const add = values => f32(f32(values[0] + values[1]) + values[2]);
    let culled = 0;
    for (let i = 0; i < 128; i++) {
        const origin = [i / 9 - 8, 2 - i / 13, Math.sin(i) * 10].map(f32);
        const normal = [Math.cos(i), Math.sin(i), Math.sin(i * 5)].map(f32);
        const lower = origin.map(value => f32(-value));
        const upper = origin.map(value => f32(1 - value));
        const projected = normal.map((value, axis) => f32(value * (value < 0 ? lower[axis] : upper[axis])));
        const magnitude = normal.map((value, axis) => f32(Math.abs(value) * Math.max(Math.abs(lower[axis]), Math.abs(upper[axis]))));
        if (add(projected) >= -(16 / 2 ** 24) * add(magnitude) - 1e-36) continue;

        culled++;
        for (let corner = 0; corner < 8; corner++) {
            const facing = normal.map((value, axis) => f32(value * f32(((corner >> axis) & 1) - origin[axis])));
            assert.ok(add(facing) <= 0);
        }
    }
    assert.ok(culled > 0);
});

test('stored exact seed components respond to sky changes even after a dark frame', () => {
    const f32 = Math.fround;
    const faces = [
        { albedo: 0.18, irradiance: 0.02, up: 0, openSky: true },
        { albedo: 0.8, irradiance: 0.04, up: 1, openSky: true },
        { albedo: 0.45, irradiance: 0, up: 0, openSky: true },
        { albedo: 0.55, irradiance: 0.4, up: 0, openSky: false }
    ];
    let local = 0, skyWeight = 0;
    for (const { albedo, irradiance, up, openSky } of faces) {
        local = f32(local + f32(albedo * irradiance / (Math.PI * 6)));
        if (openSky) skyWeight = f32(skyWeight + f32(albedo * (0.5 + 0.5 * up) / 6));
    }
    for (const sky of [0, 1e-6, 0.01, 0.25, 1, 16]) {
        const reference = faces.reduce((seed, { albedo, irradiance, up, openSky }) =>
            seed + albedo * (irradiance + (openSky ? (0.5 + 0.5 * up) * Math.PI * sky : 0)) / (Math.PI * 6), 0);
        const actual = f32(local + f32(skyWeight * sky));
        assert.ok(Math.abs(reference - actual) <= reference * 16 / 2 ** 24);
    }
    assert.ok(skyWeight > 0);
});

test('terrain coverage tests the filtered alpha against the strict Iris cutoff', () => {
    const covered = (a, b, weight) => {
        const alpha = a * (1 - weight) + b * weight;
        return alpha > 0.5;
    };
    assert.equal(covered(0.1, 0.9, 0.47), false);
    assert.equal(covered(0.2, 0.8, 0.5), false);
    assert.equal(covered(0.1, 0.9, 0.53), true);
    assert.equal(covered(0, 0, 0.5), false);
});

test('a covered coplanar overlay wins over its solid face in either sight-ray order', () => {
    const base = { cutout: false, distance: 4.0, alpha: 1.0 };
    const overlay = { cutout: true, distance: 4.0, alpha: 0.6 };
    function choose(quads) {
        let hit;
        for (const quad of quads) {
            if (quad.cutout && quad.alpha <= 0.5) continue;
            const coplanarLayers = hit && hit.cutout !== quad.cutout && hit.distance === quad.distance;
            if (!hit || (coplanarLayers ? quad.cutout : quad.distance < hit.distance)) hit = quad;
        }
        return hit;
    }

    assert.equal(choose([base, overlay]), overlay);
    assert.equal(choose([overlay, base]), overlay);
    assert.equal(choose([base, { ...overlay, alpha: 0.49 }]), base);
    assert.equal(choose([base, { ...overlay, distance: 5.0 }]), base);
});
