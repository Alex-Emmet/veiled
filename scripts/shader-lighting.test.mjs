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

test('packaged profiles leave direct and secondary passes behind the independent option', () => {
    const properties = read('shaders.properties');
    for (const line of properties.split('\n').filter(value => value.startsWith('profile.'))) {
        assert.doesNotMatch(line, /(?:^|\s)VEILED_DIRECT_BLOCK_LIGHTS(?:\s|$)/);
    }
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
    const wordCount = Number(contract.match(/#define VEILED_LPV_LIGHT_SOURCE_WORDS (\d+)u/)[1]);

    const offset = [-9, -17, -33].map(coordinate => coordinate & (size - 1));
    const bin = [2, 1, 3];
    const toCell = index => [
        index % size,
        Math.floor(index / size) % size,
        Math.floor(index / (size * size))
    ].map((axis, i) => bin[i] * size + axis - offset[i]);

    const words = new Uint32Array(wordCount);
    for (let index = 0; index < size ** 3; index++) {
        const [x, y, z] = toCell(index).map((axis, i) => (axis + offset[i]) & (size - 1));
        const bit = x + size * (y + size * z);
        assert.equal(bit, index);
        words[bit >>> 5] |= 1 << (bit & 31);
    }

    assert.equal(words.length * 32, size ** 3);
    assert.ok(words.every(word => word === 0xffffffff));
    const decoded = new Set();
    for (let index = 0; index < words.length * 32; index++) {
        if (words[index >>> 5] & (1 << (index & 31))) decoded.add(toCell(index).join(','));
    }
    assert.equal(decoded.size, size ** 3);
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
