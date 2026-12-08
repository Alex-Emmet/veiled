import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { existsSync, readFileSync } from 'node:fs';
import { join } from 'node:path';
import { test } from 'node:test';
import { fileURLToPath } from 'node:url';

const staged = process.env.VEILED_SHADER_DIRECTORY ?? 'build/staged/veiled-shaderpack/shaders';
const read = name => readFileSync(join(staged, name), 'utf8');
const { fields, descriptors, emitterMaximum, emitterRange, defaultEmitterRange, analyticLanternRange } =
    JSON.parse(read('optical-catalogue.json'));
const blockProperties = new Map(read('block.properties').trim().split('\n').map(line => {
    const [material, ...selectors] = line.replace('=', ' ').split(' ');
    return [Number(material.slice('block.'.length)), selectors];
}));
const select = selector => descriptors.find(descriptor => descriptor.blocks.includes(selector));
const unpack = (word, field) => {
    const [shift, bits] = fields[field];
    return (word >>> shift) & ((1 << bits) - 1);
};

test('reflection flags and packed metadata survive their texture formats', () => {
    const fixture = fileURLToPath(new URL('./ReflectionCodecCheck.java', import.meta.url));
    const contract = read('lib/pipeline/generated_contract.glsl');
    const macros = ['FLAG_MASK', 'GUIDE_MASK', 'DEPENDENCY_MASK', 'DEPENDENCY_AXIS_BITS'];
    const values = macros.map(name => contract.match(new RegExp(`^#define VEILED_REFLECTION_${name} (\\d+)u$`, 'm'))[1]);
    execFileSync('java', [fixture, ...values]);
});

test('reflection targets share the generated raw flags and consume them before forward blending', () => {
    const flags = [...read('lib/pipeline/generated_contract.glsl').matchAll(
        /^#define VEILED_REFLECTION_(SAMPLE_COMPLETE|HISTORY_ELIGIBLE|HAS_FIRST_HIT|PLANAR_VALID|ENVIRONMENT|TERMINAL_APPROXIMATION|SPATIAL_ELIGIBLE) (\d+)u$/gm
    )].map(match => Number(match[2]));
    assert.deepEqual(flags, [1, 2, 4, 8, 16, 32, 64]);
    assert.ok(flags.reduce((all, bit) => all | bit, 0) <= 2048);
    const geometry = read('lib/geometry.fsh');
    assert.ok(geometry.indexOf('radiance * retainedDiffuse + terms.emission + terms.directSpecular')
        < geometry.indexOf('reflectiveReceiver = veiledReceiverReflection('));
    assert.match(geometry, /reflection\.hasFirstHit \? length/);
    assert.match(geometry, /veiledEncodeReflectionActorKey\(reflection\.roughActorKey\)/);
    const trace = read('lib/reflection/trace.glsl');
    assert.match(trace, /firstActorSegment = actor && bounce == 0/);
    assert.match(trace, /roughSpatial && result\.roughActorKey == 0u/);
    assert.match(read('lib/reflection/reconstruction.glsl'), /all\(equal\(path\.yzw, otherPath\.yzw\)\)/);
    assert.match(read('program/reflection_temporal.glsl'), /veiledReflectionHistoryEligible\(raw.a\)/);
    assert.match(read('lib/reflection/reconstruction.glsl'), /veiledReflectionSpatialEligible\(raw.a\)/);
    assert.match(read('program/reflection_spatial.glsl'), /veiledReflectionSpatialEligible\(texelFetch\(colortex25/);
    assert.match(read('program/reflection_composite.glsl'), /flags & VEILED_REFLECTION_SAMPLE_COMPLETE/);
    assert.doesNotMatch(read('program/taa_resolve.glsl'), /veiledReflectionSampleFlags/);
});

test('direct material variants leave the public presets and scene sampler requirements alone', () => {
    const properties = read('shaders.properties');
    const host = /^#define VEILED_HOST_BUILD 1$/m.test(read('lib/pipeline/generated_contract.glsl'));
    assert.equal(/^screen\.LIGHTING = .*\bVEILED_DIRECT_MATERIALS\b/m.test(properties), host);
    assert.doesNotMatch(properties, /^profile\..*VEILED_DIRECT_MATERIALS/m);
    const features = read('lib/pipeline/generated_features.glsl');
    assert.match(features, /defined\(VEILED_REFLECTIONS_ACTIVE\) \|\| defined\(VEILED_DIRECT_MATERIALS_ACTIVE\)/);
    assert.doesNotMatch(read('lib/reflection/surface.glsl'), /lib\/scene\/(?:trace|terrain|actors)\.glsl/);
    assert.match(read('lib/reflection/surface.glsl'), /all\(equal\(texelFetch\(veiledSurfaceControls, ivec2\(0\), 0\), veiledSurfaceCatalogueStamp\)\)/);
});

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
    const standalone = read('lib/pipeline/generated_contract.glsl').includes('flavor=standalone');
    for (const profile of ['PERFORMANCE', 'BALANCED']) {
        const definition = properties.split('\n').find(line => line.startsWith(`profile.${profile} = `));
        assert.ok(definition);
        if (standalone) assert.doesNotMatch(definition, /\bVEILED_DIRECT_BLOCK_LIGHTS\b/);
        else assert.match(definition, /\s!VEILED_DIRECT_BLOCK_LIGHTS(?:\s|$)/);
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

function injection(descriptor, irradiance, reflectance) {
    const emitting = unpack(descriptor.word ?? 0, 'EmissionLevel') > 0;
    const admitsFace = descriptor.reflectance.some(channel => channel > 0);
    return reflectance.map(channel => emitting || !admitsFace ? 0 : channel * irradiance / (Math.PI * 6));
}

function patchReflectance(width, height, uv, base, overlay, tint, materialCoverage) {
    const linear = encoded => encoded <= 0.04045 ? encoded / 12.92 : ((encoded + 0.055) / 1.055) ** 2.4;
    const rgb = [0, 0, 0];
    for (const y of [0.25, 0.75]) {
        for (const x of [0.25, 0.75]) {
            const u = uv[0] + x * (uv[2] - uv[0]);
            const v = uv[1] + y * (uv[3] - uv[1]);
            const pixel = Math.floor(v * height) * width + Math.floor(u * width);
            const covered = overlay && overlay[pixel][3] > 0.5;
            const sample = covered ? overlay[pixel] : base[pixel];
            const coverage = materialCoverage?.[pixel] ?? 0;
            for (let channel = 0; channel < 3; channel++) {
                rgb[channel] += linear(sample[channel] * (covered ? tint[channel] : 1)) * (1 - coverage) / 4;
            }
        }
    }
    return rgb;
}

test('only illuminated nonemissive faces inject their effective patch reflectance', () => {
    const full = [0, 0, 1, 1];
    const white = [1, 1, 1, 1], black = [0, 0, 0, 1];
    const checker = [white, black, black, white];
    const matte = patchReflectance(2, 2, full, checker);
    assert.deepEqual(matte, [0.5, 0.5, 0.5]);
    assert.deepEqual(patchReflectance(2, 2, [0, 0, 0.5, 0.5], checker), [1, 1, 1]);
    assert.deepEqual(patchReflectance(2, 2, full, checker, null, null, [1, 0, 0, 1]), [0, 0, 0]);
    assert.deepEqual(patchReflectance(2, 2, full, checker, null, null, [0, 1, 1, 0]), matte);
    const overlay = [[1, 1, 1, 128 / 255], [1, 1, 1, 127 / 255], black, black];
    const tinted = patchReflectance(2, 2, full, checker, overlay, [0.5, 0.25, 1]);
    assert.ok(Math.abs(tinted[0] - 0.21404114048223255 / 4) < 1e-12);
    assert.ok(Math.abs(tinted[1] - 0.05087608817155679 / 4) < 1e-12);
    assert.equal(tinted[2], 0.25);
    assert.deepEqual(injection(select('minecraft:glass'), 3, matte), [0, 0, 0]);
    assert.deepEqual(injection(select('minecraft:glowstone'), 3, matte), [0, 0, 0]);
    assert.deepEqual(injection(select('minecraft:stone'), directIrradiance([]).irradiance, matte), [0, 0, 0]);
    assert.ok(injection(select('minecraft:stone'), 3, matte).every(channel => channel > 0));
});

test('the mapped GGX averages integrate the same interpolated rows as the directional lookup', () => {
    const catalogue = read('lib/reflection/surface_catalogue.glsl');
    const rows = catalogue.match(/const vec2 rows\[\d+\] = vec2\[\d+\]\((.+)\);/)[1];
    const averages = [...rows.matchAll(/vec2\(([\d.]+), ([\d.]+)\)/g)]
        .map(([, zero, one]) => [Number(zero), Number(one)]);
    const binary = readFileSync(join(staged, '..', 'surface-data', 'roughness-basis.bin'));
    const width = binary.readInt32BE(0);
    const height = binary.readInt32BE(4);
    assert.equal(averages.length, height);
    const steps = 32768;
    for (let row = 0; row < height; row++) {
        const sum = [0, 0];
        const value = (column, channel) => binary.readFloatBE(8 + 4 * (2 * (row * width + column) + channel));
        for (let step = 0; step < steps; step++) {
            const mu = (step + 0.5) / steps;
            const index = Math.cbrt(mu) * (width - 1);
            const lower = Math.floor(index);
            const fraction = index - lower;
            for (let channel = 0; channel < 2; channel++) {
                sum[channel] += 2 * mu * ((1 - fraction) * value(lower, channel)
                    + fraction * value(lower + 1, channel)) / steps;
            }
        }
        for (let channel = 0; channel < 2; channel++) {
            assert.ok(Math.abs(sum[channel] - averages[row][channel]) < 1e-6);
        }
    }
});

test('packed source bins keep admitted and uncertain sources disjoint across origin changes', () => {
    const contract = read('lib/pipeline/generated_contract.glsl');
    const size = Number(contract.match(/#define VEILED_LPV_LIGHT_BIN_SIZE (\d+)u/)[1]);
    const occupancyWords = Number(contract.match(/#define VEILED_LPV_LIGHT_SOURCE_OCCUPANCY_WORDS (\d+)u/)[1]);
    const maskStart = Number(contract.match(/#define VEILED_LPV_LIGHT_SOURCE_MASK_START (\d+)u/)[1]);
    const sourceWords = Number(contract.match(/#define VEILED_LPV_LIGHT_SOURCE_WORDS (\d+)u/)[1]);
    const uncertaintyOffset = Number(contract.match(/#define VEILED_LPV_LIGHT_SOURCE_UNCERTAINTY_OFFSET (\d+)u/)[1]);
    const rowWidth = Number(contract.match(/#define VEILED_LPV_LIGHT_SOURCE_ROW_WIDTH (\d+)u/)[1]);
    assert.equal(maskStart, 1 + occupancyWords);
    assert.equal(sourceWords * 32, size ** 3);
    assert.equal(uncertaintyOffset, occupancyWords + sourceWords);
    const summaryStart = Number(contract.match(/#define VEILED_LPV_LIGHT_SOURCE_SUMMARY_START (\d+)u/)[1]);
    assert.equal(summaryStart, 1 + 2 * uncertaintyOffset);
    assert.equal(rowWidth, summaryStart + 8);

    for (const origin of [[-9, -17, -33], [-8, -15, -29], [17, 7, 9]]) {
        const offset = origin.map(coordinate => coordinate & (size - 1));
        const bin = [2, 1, 3];
        const toCell = index => [
            index % size,
            Math.floor(index / size) % size,
            Math.floor(index / (size * size))
        ].map((axis, i) => bin[i] * size + axis - offset[i]);

        for (const stride of [1, 97]) {
            const row = new Uint32Array(rowWidth);
            row[0] = 4;
            const expected = [new Set(), new Set()];
            for (let index = 0; index < size ** 3; index += stride) {
                const cell = toCell(index);
                const [x, y, z] = cell.map((axis, i) => (axis + offset[i]) & (size - 1));
                const bit = x + size * (y + size * z);
                assert.equal(bit, index);
                const word = bit >>> 5;
                const reason = index & 1;
                const base = reason * uncertaintyOffset;
                row[base + maskStart + word] |= 1 << (bit & 31);
                row[base + 1 + (word >>> 5)] |= 1 << (word & 31);
                expected[reason].add(cell.join(','));
            }
            for (let reason = 0; reason < expected.length; reason++) {
                const base = reason * uncertaintyOffset;
                const decoded = new Set();
                for (let word = 0; word < sourceWords; word++) {
                    if (!(row[base + 1 + (word >>> 5)] & (1 << (word & 31)))) continue;
                    for (let bit = 0; bit < 32; bit++) {
                        if (row[base + maskStart + word] & (1 << bit)) {
                            decoded.add(toCell(word * 32 + bit).join(','));
                        }
                    }
                }
                assert.deepEqual(decoded, expected[reason]);
            }
            assert.equal(row[0], 4);
        }
    }
});

test('uncertain emitter support remains conservative at FP32 influence boundaries', () => {
    const f32 = Math.fround;
    const bits = new Uint32Array(1);
    const value = new Float32Array(bits.buffer);
    const adjacent = (number, direction) => {
        value[0] = number;
        bits[0] += direction;
        return value[0];
    };
    const sum = values => f32(f32(values[0] + values[1]) + values[2]);
    const excluded = (lower, upper, origin, normal) => {
        const nearest = origin.map((axis, i) => f32(Math.max(lower[i], Math.min(axis, upper[i])) - axis));
        const distance = sum(nearest.map(axis => f32(axis * axis)));
        const radiusSquared = 36;
        const radiusAllowance = f32((16 / 16777216) * radiusSquared);
        const low = lower.map((axis, i) => f32(axis - origin[i]));
        const high = upper.map((axis, i) => f32(axis - origin[i]));
        const projection = sum(normal.map((axis, i) => f32(axis * (axis >= 0 ? high[i] : low[i]))));
        const magnitude = sum(normal.map((axis, i) => f32(Math.abs(axis) * Math.max(Math.abs(low[i]), Math.abs(high[i])))));
        const tolerance = 2 * f32(f32((16 / 16777216) * magnitude) + 1e-36);
        return distance > f32(radiusSquared + radiusAllowance) || projection < -tolerance;
    };
    const query = (point, normal) => excluded(point, point, [0, 0, 0], normal);
    assert.equal(query([adjacent(6, -1), 0, 0], [1, 0, 0]), false);
    assert.equal(query([adjacent(6, 1), 0, 0], [1, 0, 0]), false);
    assert.equal(query([6.001, 0, 0], [1, 0, 0]), true);
    assert.equal(query([1, adjacent(1, -1), 0], [1, -1, 0]), false);
    assert.equal(query([1, adjacent(1, 1), 0], [1, -1, 0]), false);
    assert.equal(query([1, 1.001, 0], [1, -1, 0]), true);

    const admitted = directIrradiance([openRay]);
    assert.deepEqual(directIrradiance([openRay], !query([6.001, 0, 0], [1, 0, 0])), admitted);
    assert.equal(directIrradiance([openRay], !query([adjacent(6, -1), 0, 0], [1, 0, 0])).complete, false);
});

test('bounded source uncertainty requires current geometry and retains the secondary gate', () => {
    const registration = read('program/lpv_sources.glsl');
    const support = read('lib/lpv/emitter_bounds.glsl');
    const receiver = read('lib/lpv/block_shadow.glsl');
    assert.match(registration, /boundedUncertainty = flags == 0u && !bakedEmitterHasVolume/);
    assert.match(registration, /if \(boundedUncertainty\) \{\s*registerLpvLightSource\(cell, true\);\s*\} else if \(flags != 0u\) \{\s*flagLpvLightBin\(bin, flags, outer\);/);
    assert.match(read('lib/lpv/light_sources.glsl'), /imageAtomicAdd\(veiledLightSources, ivec2\(lpvLightSourceCount, row\), 1u\)/);
    assert.match(support, /if \(record\.b != generation\) return directGenerationMismatch/);
    assert.match(receiver, /if \(!opticalCellKnown\(cell\)\) return directGenerationMismatch/);
    assert.match(receiver, /origin, normal, materialEmitterRange\(material\)\)\) continue;\s*#ifdef DIRECT_STATUS_WRITE\s*return directIncompleteRay;/);
    assert.match(read('lib/lpv/secondary_domain.glsl'), /readDirectStatus\(directSourceFlags\) == 0u/);
});

test('bounded unknown emitters fit the secondary seed and transport intervals', () => {
    const tolerance = 1e-10;
    const sky = 0.6;
    const knownEmitters = 1;
    const uncertainEmitters = 2;
    const possibleCount = knownEmitters + uncertainEmitters;
    const seedBound = Math.ceil(possibleCount * emitterMaximum + sky);
    const fieldBound = Math.ceil(seedBound / 0.14899);
    const coefficient = 0.85 / 6;

    for (const selector of ['minecraft:wall_torch', 'minecraft:soul_wall_torch', 'minecraft:redstone_wall_torch:lit=true']) {
        assert.ok(select(selector).emissionColor.every(channel => 3.6 * channel <= emitterMaximum));
    }

    let lower = [0, 0, 0];
    let upper = [fieldBound, fieldBound, fieldBound];
    const intervalStep = (field, seed) => [
        seed[0] + coefficient * field[1],
        seed[1] + coefficient * field[0],
        seed[2]
    ];
    for (let step = 0; step < 32; step++) {
        lower = intervalStep(lower, [0, 0, 0.25]);
        upper = intervalStep(upper, [seedBound, seedBound, 0.25]);
    }
    const contributions = [0, 0.5 * emitterMaximum, emitterMaximum];
    for (const admitted of contributions) {
        for (const first of contributions) {
            for (const second of contributions) {
                const seed = [admitted + first + second + sky, 0, 0.25];
                assert.ok(seed[0] <= seedBound);
                const exact = [seed[0] / (1 - coefficient ** 2),
                    coefficient * seed[0] / (1 - coefficient ** 2), seed[2]];
                assert.ok(exact.every((value, i) => value >= lower[i] - tolerance && value <= upper[i] + tolerance));
            }
        }
    }
    assert.ok(emitterMaximum * possibleCount + sky > Math.ceil(emitterMaximum * knownEmitters + sky));
    assert.equal(lower[2], upper[2]);
    assert.match(read('lib/lpv/secondary_domain.glsl'), /directPossibleEmitterCount\)\) \* opticalEmitterMaximum/);
    assert.match(read('program/lpv_direct_publish.glsl'), /writeDirectStatus\(directPossibleEmitterCount, emitters\)/);
});

test('generated light support derives the guard, fade and described full-weight width once', () => {
    const support = read('lib/lpv/generated_support.glsl');
    const value = name => Number(support.match(new RegExp(`const float ${name} = ([.\\d]+);`))[1]);
    const contract = read('lib/pipeline/generated_contract.glsl');
    const codec = name => Number(contract.match(new RegExp(`^#define VEILED_${name} (\\d+)u$`, 'm'))[1]);
    const discovery = emitterRange + value('cutoutOverhang') + value('lightReceiverOffset');
    const guard = codec('LPV_DIRECT_SUPPORT_HALO');
    assert.equal(Math.fround(value('directDiscoveryRadius')), Math.fround(discovery));
    assert.ok(guard >= discovery && guard < discovery + 2.0);
    assert.ok(emitterRange >= defaultEmitterRange);
    assert.ok(descriptors.every(descriptor => descriptor.emitterRange > 0 && descriptor.emitterRange <= emitterRange));
    assert.equal(select('veiled:lantern').emitterRange, analyticLanternRange);
    assert.equal(select('minecraft:light:level=15:waterlogged=false').emitterRange, analyticLanternRange);
    assert.match(read('lib/lpv/catalogue.glsl'), /float materialEmitterRange\(uint word\)/);
    assert.match(read('lib/lpv/block_shadow.glsl'), /radius = opticalAnalyticLanternRange;/);
    const solveHalo = codec('LPV_SECONDARY_SOLVE_HALO');
    const sampleHalo = codec('LPV_SECONDARY_SAMPLE_HALO');
    assert.ok(solveHalo >= guard);
    assert.equal(sampleHalo, solveHalo + codec('LPV_SECONDARY_INTERPOLATION_HALO'));
    assert.ok(codec('LPV_DIRECT_DDA_EVENTS') >= Math.ceil(Math.sqrt(3) * emitterRange) + 4);
    assert.match(read('lib/lpv/block_shadow.glsl'), /i < int\(VEILED_LPV_DIRECT_DDA_EVENTS\)/);
    assert.match(read('lib/lighting/local_query.glsl'), /smoothstep\(directFadeStart, directFadeEnd, directCoverageMargin/);
    const fadeEnd = codec('LPV_DIRECT_FADE_END');
    const fadeDivisor = codec('LPV_DIRECT_FADE_DIVISOR');
    assert.match(support, new RegExp(`const float directFadeEnd = float\\(max\\(${fadeEnd}, LPV_SIZE / ${fadeDivisor}\\)\\);`));
    const lang = read('lang/en_us.lang');
    const sizes = [...lang.matchAll(/^value\.LPV_SIZE\.(\d+)=\1 blocks, (\d+) at full traced light$/gm)];
    assert.ok(sizes.length > 0);
    for (const [, size, width] of sizes) {
        const inset = guard + Math.max(fadeEnd, Math.floor(Number(size) / fadeDivisor));
        assert.equal(Number(width), Math.max(0, Number(size) - 2 * inset));
    }
});

test('padded world bins and receiver addresses round trip across negative origins and region shifts', () => {
    const contract = read('lib/pipeline/generated_contract.glsl');
    const constant = name => Number(contract.match(new RegExp(`^#define VEILED_${name} (\\d+)u$`, 'm'))[1]);
    const binSize = constant('LPV_LIGHT_BIN_SIZE');
    const extra = constant('WIDE_LOCAL_CAPTURE_EXTRA');
    const offset = -extra / 2;
    const extent = 80 + extra;
    const bins = extent / binSize + 1;
    const modulo = (value, period) => ((value % period) + period) % period;

    for (const origin of [-513, -33, -17, -16, -15, -1, 0, 1, 257]) {
        const domain = origin + offset;
        const alignment = modulo(domain, binSize);
        const firstWorldBin = Math.floor(domain / binSize);
        const slots = new Map();
        for (let cell = offset; cell < offset + extent; cell++) {
            const world = origin + cell;
            const bin = Math.floor((cell - offset + alignment) / binSize);
            const withinBin = modulo(cell - offset + alignment, binSize);
            const worldBin = firstWorldBin + bin;
            const slot = modulo(worldBin, bins);
            assert.equal(worldBin, Math.floor(world / binSize));
            assert.equal(worldBin * binSize + withinBin, world);
            assert.equal(offset + ((modulo(world, 256) - origin - offset) & 255), cell);
            assert.equal(slots.get(slot) ?? worldBin, worldBin, 'two live bins alias a row');
            slots.set(slot, worldBin);
        }
    }

    const sources = read('lib/lpv/light_sources.glsl');
    assert.match(sources, /near != previousNear/);
    assert.match(sources, /!opticalBoundsChanged\(clippedFirst, clippedLast\)/);
    assert.match(read('lib/lpv/receiver_sources.glsl'), /lpvLightSourceFirstCell\s*\+[^;]*&\s*(?:ivec3\()?255/);
});

test('the wide sparse walk falls back on uncertain bins and keeps lantern proxies in raw terrain', () => {
    const producer = read('program/lpv_sources.glsl');
    const near = read('lib/lpv/block_shadow.glsl');
    const wide = read('program/wide_local/build.glsl');
    assert.doesNotMatch(producer, /veiledLanternReplacesProxy/);
    assert.match(near, /veiledLanternReplacesProxy\(source\.cell, selection\.lanternCount\)\) continue/);
    assert.doesNotMatch(wide, /veiledLanternReplacesProxy/);
    assert.match(wide, /if \(!wideSourceBinCertified\(bin, row\)\) \{[^}]*traceWideCells/);
    assert.match(wide, /!lpvLightBinMatches\(bin, row\) \|\| lpvLightSourceDomainFlags\(row\) != 0u/);
    assert.match(wide, /lpvLightSourceOccupancy\(row, group, true\) != 0u/);
    assert.match(wide, /if \(\+\+candidates > directSourceBudget\) return false/);
});

test('a terminal DDA tie enters its endpoint cell without crossing a completed axis', () => {
    const shader = read('lib/lpv/block_shadow.glsl');
    assert.match(shader, /next = mix\(abs\(boundary - origin\) \* delta, vec3\(1e10\), equal\(cell, source\)\)/);
    assert.match(shader, /next = mix\(next \+ delta \* vec3\(crossedAxes\), vec3\(1e10\), equal\(cell, source\)\)/);
    const d = [-3, -3, 1];
    const delta = d.map(value => Math.fround(1 / Math.abs(value)));
    for (const origin of [-63, -1, 0, 63]) {
        const cell = [origin, origin, origin];
        const source = d.map(value => origin + value);
        const next = [0, 0, 1];
        for (let i = 0; i < 4; i++) {
            const time = Math.min(...next);
            for (let axis = 0; axis < 3; axis++) {
                if (next[axis] !== time) continue;
                cell[axis] += Math.sign(d[axis]);
                next[axis] = cell[axis] === source[axis] ? 1e10 : Math.fround(next[axis] + delta[axis]);
            }
        }
        assert.deepEqual(cell, source);
    }
});

test('receiver source lists keep the reference candidates and order for every receiver in a region', () => {
    const contract = read('lib/pipeline/generated_contract.glsl');
    const codec = name => Number(contract.match(new RegExp(`^#define VEILED_${name} (\\d+)u$`, 'm'))[1]);
    const edge = codec('LPV_RECEIVER_REGION_EDGE'), binSize = codec('LPV_LIGHT_BIN_SIZE');
    const support = read('lib/lpv/generated_support.glsl');
    const value = name => Number(support.match(new RegExp(`const float ${name} = ([.\\d]+);`))[1]);
    const discovery = emitterRange + value('cutoutOverhang') + value('lightReceiverOffset');
    const size = 48, offset = [3, 5, 6];
    const bin = cell => cell.map((v, i) => Math.floor((v + offset[i]) / binSize));
    let seed = 11;
    const random = () => (seed = (seed * 1103515245 + 12345) % 2147483648) / 2147483648;
    const sources = [];
    for (let i = 0; i < 400; i++) sources.push([0, 1, 2].map(() => Math.floor(random() * size)));
    // Reference order: bins in z, y, x order, then the in-bin index order.
    const key = s => { const b = bin(s); const l = s.map((v, i) => (v + offset[i]) & (binSize - 1));
        return [b[2], b[1], b[0], l[2], l[1], l[0]]; };
    const ordered = [...new Map(sources.map(s => [s.join(), s])).values()].sort((a, b) => {
        const ka = key(a), kb = key(b);
        for (let i = 0; i < ka.length; i++) if (ka[i] !== kb[i]) return ka[i] - kb[i];
        return 0;
    });
    const sourceRadius = s => ((s[0] + s[1] + s[2]) & 1) === 0 ? emitterRange : emitterRange * 0.625;
    const passes = (origin, s) => {
        const nearest = s.map((v, i) => Math.fround(Math.min(Math.max(origin[i], v), v + 1) - origin[i]));
        return Math.fround(nearest.reduce((sum, v) => sum + Math.fround(v * v), 0)) < sourceRadius(s) ** 2;
    };
    let compared = 0;
    for (let region = 0; region < 200; region++) {
        const lower = [0, 1, 2].map(() => edge * Math.floor(random() * (size / edge)));
        const upper = lower.map(v => v + edge);
        if (lower.some(v => Math.floor(v - discovery) < 0) || upper.some(v => Math.floor(v + discovery) >= size)) continue;
        const list = ordered.filter(s => {
            const gap = s.map((v, i) => Math.max(lower[i] - v - 1, v - upper[i], 0));
            return gap.reduce((sum, v) => sum + v * v, 0) < sourceRadius(s) ** 2;
        });
        for (let sample = 0; sample < 20; sample++) {
            const origin = lower.map(v => Math.fround(v + random() * edge * 0.999999));
            const first = bin(origin.map(v => Math.floor(v - discovery)));
            const last = bin(origin.map(v => Math.floor(v + discovery)));
            const reference = ordered.filter(s => bin(s).every((b, i) => b >= first[i] && b <= last[i]) && passes(origin, s));
            assert.deepEqual(list.filter(s => passes(origin, s)), reference);
            compared++;
        }
    }
    assert.ok(compared > 100);
    const computePasses = [...read('shaders.properties').matchAll(/^program\.((?:shadowcomp|prepare)\d*)\.enabled=/gm)]
        .map(match => match[1]).filter(name => existsSync(join(staged, `${name}.csh`)));
    const slot = body => {
        const name = computePasses.find(pass => read(`${pass}.csh`).includes(`program/${body}.glsl`));
        assert.ok(name, body);
        const index = Number(name.replace(/^\D+/, '') || 0);
        return name.startsWith('prepare') ? 100 + index : index;
    };
    const order = ['lpv_sources', 'lpv_receiver_count', 'lpv_receiver_fill', 'lpv_receiver_publish',
        'lpv_cutout_occupancy', 'lpv_direct_publish', 'secondary/seed', 'secondary/certify', 'wide_local/build', 'wide_local/publish'].map(slot);
    assert.deepEqual([...order].sort((a, b) => a - b), order);
    assert.ok(slot('secondary/seed') > 101, 'seeding follows the prepare1 cloud-transmission pass');
    const shadow = read('lib/lpv/block_shadow.glsl');
    const producer = read('lib/lpv/receiver_sources.glsl');
    assert.match(producer, /float radius = materialEmitterRange\(opticalMaterial\(source\)\);/);
    const scan = producer.slice(producer.indexOf('uint scanReceiverRegion'));
    assert.ok(scan.indexOf('lightSourceBinOutsideReach(') < scan.indexOf('lpvLightSourceFlags('));
    const iterator = shadow.slice(shadow.indexOf('bool nextDirectBinSource'));
    assert.ok(iterator.indexOf('lightSourceBinOutsideReach(') < iterator.indexOf('lpvLightSourceFlags('));
        const selection = shadow.slice(shadow.indexOf('bool nextDirectSource'));
    const evaluator = shadow.slice(shadow.indexOf('DirectLightingResult evaluateDirectLighting'));
    assert.match(selection, /receiverListSource\(selection\.listOffset, selection\.terrainIndex\+\+\)/);
    assert.match(selection, /nextDirectBinSource\(selection\.bins, origin, normal, selection\.uncertaintyWork, source\.cell\)/);
    assert.equal(evaluator.match(/veiledSampleDirectEmitter\(/g)?.length, 1);
});

test('dirty seed reuse excludes every cell that can receive an affected baked emitter', () => {
    const source = read('lib/lpv/emitter_bounds.glsl');
    const padding = 2 * Number(source.match(/const float bakedEmitterFaceOffset = ([.\d]+);/)[1]);
    const support = read('lib/lpv/generated_support.glsl');
    const overhang = Number(support.match(/const float cutoutOverhang = ([.\d]+);/)[1]);
    const receiverOffset = Number(support.match(/const float lightReceiverOffset = ([.\d]+);/)[1]);
    const seedGuard = Math.ceil(emitterRange + overhang + receiverOffset) + 2;
    const radiusAllowance = (16 / 16777216) * emitterRange ** 2;
    const conservativeRadius = Math.sqrt(emitterRange ** 2 + radiusAllowance);
    const seed = read('program/secondary/seed.glsl');
    assert.match(read('lib/lpv/secondary_domain.glsl'), /const int secondarySeedDependencyGuard = int\(directCaptureHalo\) \+ 2;/);
    assert.match(seed, /vec3 offset = vec3\(0\.5\) \+ 0\.5 \* normal;/);
    assert.match(seed, /vec3\(solid\) \+ offset \+ lightReceiverOffset \* normal/);
    for (const worldOrigin of [-29_999_998, -7, 0, 29_999_997]) {
        for (const offset of [-seedGuard - 1, seedGuard + 1]) {
            const lower = worldOrigin + offset - padding;
            const upper = worldOrigin + offset + 1 + padding;
            const receiverLow = worldOrigin + receiverOffset;
            const receiverHigh = worldOrigin + 1 - receiverOffset;
            const gap = Math.max(lower - receiverHigh, receiverLow - upper, 0);
            assert.ok(gap > conservativeRadius);
        }
    }
    assert.match(read('program/secondary/clear.glsl'), /previousGeneration == generation/);
    assert.match(seed, /inPreviousSolve && outsideChanges && !cutoutDependent/);
    assert.match(seed, /refreshChangedFootprint = inPreviousSolve && !outsideChanges/);
    assert.match(seed, /pending = !attempted && !refreshChangedFootprint/);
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
    for (const name of ['veiledLightingData', 'veiledSecondaryA', 'veiledSecondaryB']) {
        assert.match(read('shaders.properties'), new RegExp(`image.${name}=\\S+ rgba rgba32f float `));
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
    const bricks = 80 / edge + 1;
    const occupancy = Number(contract.match(/#define VEILED_LPV_CUTOUT_OCCUPANCY_ROW (\d+)u/)[1]);
    const certificates = occupancy + bricks ** 2;
    const origin = [-102, 79, -85].map(cell => Math.floor(cell / edge));
    const address = ([x, y, z], parity) => {
        const mod = value => ((value % bricks) + bricks) % bricks;
        return [mod(x) * texels, certificates + mod(y) + bricks * (mod(z) + bricks * parity)].join(',');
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

test('secondary certification keeps staggered cell ages independent', () => {
    const ageAt = (word, cell) => (word >>> (4 * cell)) & 15;
    const advance = (previous, covered) => {
        let word = 0;
        for (let cell = 0; cell < 8; ++cell) {
            if ((covered & (1 << cell)) !== 0) word |= Math.min(ageAt(previous, cell) + 1, 7) << (4 * cell);
        }
        return word;
    };
    let ages = 0;
    for (let frame = 0; frame < 8; ++frame) ages = advance(ages, 1);
    ages = advance(ages, 0b10000001);
    ages = advance(ages, 0b10000011);
    assert.deepEqual([ageAt(ages, 0), ageAt(ages, 1), ageAt(ages, 7)], [7, 1, 2]);
    ages = advance(advance(ages, 0b10000010), 0b10000011);
    assert.deepEqual([ageAt(ages, 0), ageAt(ages, 1), ageAt(ages, 7)], [1, 3, 4]);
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

test('softened box emitter samples stay on clear receiver segments across face boundaries', () => {
    const source = read('lib/lpv/block_shadow.glsl');
    assert.match(source, /vec3 softenedBoxEmitterPoint\(/);
    assert.match(source, /materialEmission\(candidate\.material\) \/ float\(terrainSamples\)/);
    const signs = [[1, 1, 1], [1, -1, -1], [-1, 1, -1], [-1, -1, 1]];
    function quadrature(lower, upper, toReceiver, offset = 1e-4) {
        const center = lower.map((value, i) => (value + upper[i]) / 2);
        const half = lower.map((value, i) => (upper[i] - value) / 2);
        return signs.map(sign => {
            const start = center.map((value, i) => value + sign[i] * half[i] / Math.sqrt(3));
            const segment = center.map((value, i) => value + toReceiver[i] - start[i]);
            const bound = center.map((value, i) => value + (segment[i] >= 0 ? half[i] : -half[i]));
            const exit = Math.min(...segment.map((value, i) => value === 0 ? Infinity : (bound[i] - start[i]) / value));
            const time = exit + Math.min(offset / Math.hypot(...segment), (1 - exit) / 2);
            assert.ok(time > exit && time < 1);
            return start.map((value, i) => value + segment[i] * time);
        });
    }
    const lower = [0.2, 0.3, 0.4], upper = [0.6, 0.75, 0.65];
    for (const axis of [0, 1, 2]) {
        for (const sign of [-1, 1]) {
            const direction = [0, 0, 0];
            direction[axis] = sign;
            const points = quadrature(lower, upper, direction);
            const u = (axis + 1) % 3, v = (axis + 2) % 3;
            const corners = new Set(points.map(point => [u, v].map(i => Math.sign(point[i] - (lower[i] + upper[i]) / 2)).join()));
            assert.equal(corners.size, 4);
            for (const point of points) {
                assert.ok(point.every(value => value > 0 && value < 1));
                assert.ok(sign < 0 ? point[axis] < lower[axis] : point[axis] > upper[axis]);
            }
        }
    }
    let previous = null;
    for (let step = 0; step <= 40000; step++) {
        const angle = step / 40000 * 2 * Math.PI;
        const points = quadrature(lower, upper, [Math.cos(angle), 0.3 * Math.sin(3 * angle), Math.sin(angle)]);
        for (const point of points) {
            const inside = point.every((value, i) => value > lower[i] && value < upper[i]);
            assert.ok(!inside);
        }
        if (previous) {
            for (let i = 0; i < 4; i++) {
                const jump = Math.hypot(...points[i].map((value, axis) => value - previous[i][axis]));
                assert.ok(jump < 6e-4, `sample ${i} jumps ${jump} at step ${step}`);
            }
        }
        previous = points;
    }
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

test('visibility returns after the first covered mesh hit and shading still searches for the nearest face', () => {
    const terrain = read('lib/scene/terrain.glsl');
    assert.ok(terrain.indexOf('continue;', terrain.indexOf('veiledCoveredByCutout')) < terrain.indexOf('if (anyHit) return 1;'));
    assert.match(read('lib/lpv/block_shadow.glsl'), /axes, 1\.0, 0\.0, false, true, work/);
    assert.match(read('lib/scene/trace.glsl'), /footprint, spread, true, false, work/);
});

test('cutout summaries cannot certify an unknown owner or a cross-plane with a missing record', () => {
    const owner = (known, plane, captured) => !known ? 2 : plane ? captured ? 1 : 5 : 0;
    const occupancy = cells => cells.reduce((flags, cell) => flags | owner(...cell), 0);
    const clear = [true, false, false];
    assert.equal(occupancy([clear, clear]), 0);
    assert.notEqual(occupancy([clear, [false, false, false]]), 0);
    assert.notEqual(occupancy([clear, [true, true, false]]), 0);
    assert.notEqual(occupancy([clear, [true, true, true]]), 0);

    const producer = read('program/lpv_cutout_occupancy.glsl');
    assert.match(producer, /!opticalCellKnown\(cell\)[^}]*cutoutBrickUnknown/);
    assert.match(producer, /!blockCutoutRecordUsable\(cell\)[^}]*cutoutBrickMissingRecord/);
    assert.match(read('lib/lpv/cutout_occupancy.glsl'), /if \(!summaryCurrent\) return false/);
});

test('world-relative receiver list entries survive near-window moves including wrapped negative coordinates', () => {
    const pack = position => position.reduce((bits, value, axis) => bits | ((value & 255) << (axis * 8)), 0);
    const unpack = (bits, origin, firstCell) => origin.map(
        (value, axis) => firstCell + (((bits >>> (axis * 8)) - value - firstCell) & 255));
    const coordinate = [-256, 257, -1];
    const packed = pack(coordinate);
    for (const origin of [[-262, 251, -15], [-258, 256, -8], [-260, 253, -2]]) {
        assert.deepEqual(unpack(packed, origin, 0), coordinate.map((value, axis) => value - origin[axis]));
    }
    for (const origin of [[-247, 264, 10], [-261, 261, -15], [-256, 257, -1]]) {
        assert.deepEqual(unpack(packed, origin, -16), coordinate.map((value, axis) => value - origin[axis]));
    }
    const lists = read('lib/lpv/receiver_sources.glsl');
    assert.match(lists, /!receiverHeaderMatches/);
    assert.match(lists, /lpvLightSourceDirty/);
});

test('reflection clock limbs distinguish signed days and adjacent days beyond float integer precision', () => {
    const limbs = value => [Math.fround(value & 65535), Math.fround(value >>> 16)];
    for (const value of [-2147483648, -16777217, -1, 0, 1, 16777216, 16777217, 2147483647]) {
        const [low, high] = limbs(value);
        assert.equal(high << 16 | low, value);
        assert.notDeepEqual(limbs(value), limbs(value + 1));
    }
    const descriptor = read('lib/reflection/environment_descriptor.glsl');
    assert.match(descriptor, /vec4\(veiledExactClockLimbs\(worldDay\), veiledExactClockLimbs\(worldTime\)\)/);
});

test('direct publication owns its descriptor while secondary reprojection retains the previous origin', () => {
    const direct = read('lib/lpv/direct_publication.glsl');
    const secondary = read('lib/lpv/secondary_publication.glsl');
    assert.match(direct, /VEILED_LPV_DIRECT_DESCRIPTOR_ROW/);
    assert.match(secondary, /VEILED_LPV_SECONDARY_DESCRIPTOR_ROW/);
    assert.match(read('program/secondary/reproject.glsl'), /cell \+ cameraPositionInt - previousSecondaryOrigin\(\)/);
    assert.match(secondary, /currentSecondary\(secondaryPendingSeeds\) == 0u/);
});

test('directional probes preserve axis response and reproduce a constant field on a diagonal', () => {
    const reconstruct = (response, normal) => normal.reduce(
        (result, value, axis) => result + response[2 * axis + Number(value < 0)] * value ** 2, 0);
    const response = [3, 5, 7, 11, 13, 17];
    for (let axis = 0; axis < 3; axis++) {
        const normal = [0, 0, 0];
        normal[axis] = 1;
        assert.equal(reconstruct(response, normal), response[2 * axis]);
        normal[axis] = -1;
        assert.equal(reconstruct(response, normal), response[2 * axis + 1]);
    }
    const diagonal = [1, -1, 1].map(value => value / Math.sqrt(3));
    assert.ok(Math.abs(reconstruct(Array(6).fill(2), diagonal) - 2) < 1e-12);
    assert.match(read('lib/lighting/wide_field.glsl'), /path.flags != 0u/);
});
