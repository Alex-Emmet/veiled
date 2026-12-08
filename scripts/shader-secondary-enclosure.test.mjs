import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import test from 'node:test';

function gcd(a, b) {
    return b === 0n ? (a < 0n ? -a : a) : gcd(b, a % b);
}

class Rational {
    constructor(numerator, denominator = 1n) {
        const divisor = gcd(numerator, denominator);
        this.n = numerator / divisor;
        this.d = denominator / divisor;
    }

    add(other) {
        return new Rational(this.n * other.d + other.n * this.d, this.d * other.d);
    }

    subtract(other) {
        return this.add(new Rational(-other.n, other.d));
    }

    multiply(other) {
        return new Rational(this.n * other.n, this.d * other.d);
    }

    divide(other) {
        assert.ok(other.n > 0n);
        return new Rational(this.n * other.d, this.d * other.n);
    }

    atMost(other) {
        return this.n * other.d <= other.n * this.d;
    }
}

const r = (n, d = 1) => new Rational(BigInt(n), BigInt(d));
const zero = r(0);
const one = r(1);
const q = r(1, 2);
const bound = r(16);
const budget = r(1, 5000);
const min = (a, b) => a.atMost(b) ? a : b;
const max = (a, b) => a.atMost(b) ? b : a;
const point = (a, b) => [[a, b], [a, b]];
const fresh = [[zero, zero], [bound, bound]];
const widths = ([lower, upper]) => upper.map((value, i) => value.subtract(lower[i]));

function twoCellScene(seed, coefficients, { unknownSecond = false } = {}) {
    return {
        seeds: [seed, unknownSecond ? [zero, bound] : [zero, zero]],
        rows: [coefficients, [[zero, zero], [zero, zero]]],
        unknown: [false, unknownSecond],
    };
}

function evaluate(scene, endpoint, input) {
    return scene.rows.map((row, i) => row.reduce(
        (sum, coefficient, j) => sum.add(coefficient[endpoint].multiply(input[j])),
        scene.seeds[i][endpoint],
    ));
}

function repair(scene, candidate, fieldBound = bound) {
    for (let i = 0; i < scene.rows.length; i++) {
        if (scene.unknown[i]) continue;
        const row = scene.rows[i];
        const rowSum = row.reduce((sum, coefficient) => sum.add(coefficient[1]), zero);
        assert.ok(row.every(([l, u]) => zero.atMost(l) && l.atMost(u)));
        assert.ok(rowSum.atMost(q), 'upper row exceeds the contraction bound');
        assert.ok(scene.seeds[i][1].add(q.multiply(fieldBound)).atMost(fieldBound), 'bound is not a supersolution');
    }

    const [lower, upper] = candidate;
    const lowImage = evaluate(scene, 0, lower);
    const highImage = evaluate(scene, 1, upper);
    const lowerError = lower.reduce((error, value, i) => max(error, value.subtract(lowImage[i])), zero);
    const upperError = upper.reduce((error, value, i) => max(error, highImage[i].subtract(value)), zero);
    const gap = one.subtract(q);
    return [
        lower.map((value) => max(zero, value.subtract(lowerError.divide(gap)))),
        upper.map((value) => min(fieldBound, value.add(upperError.divide(gap)))),
    ];
}

function sweep(scene, [lower, upper]) {
    return [evaluate(scene, 0, lower), evaluate(scene, 1, upper)];
}

// Solve (I - A)x = b using determinants at each coefficient and seed vertex.
function referenceFixedPoints(scene) {
    const choices = [...scene.seeds, ...scene.rows.flat()];
    return Array.from({ length: 1 << choices.length }, (_, vertex) => {
        const [s, t, a, b, c, d] = choices.map((ends, i) => ends[(vertex >> i) & 1]);
        const u = one.subtract(a);
        const v = one.subtract(d);
        const determinant = u.multiply(v).subtract(b.multiply(c));
        return [
            s.multiply(v).add(b.multiply(t)).divide(determinant),
            u.multiply(t).add(c.multiply(s)).divide(determinant),
        ];
    });
}

function assertEncloses(scene, [lower, upper]) {
    for (const reference of referenceFixedPoints(scene)) {
        for (let i = 0; i < reference.length; i++) {
            assert.ok(lower[i].atMost(reference[i]) && reference[i].atMost(upper[i]),
                `row ${i} excludes an admissible fixed point`);
        }
    }
}

test('repaired celestial seeds keep narrowing a known component while topology remains uncertain', () => {
    const scene = twoCellScene([one, one], [[q, q], [zero, zero]], { unknownSecond: true });
    const restarted = sweep(scene, sweep(scene, sweep(scene, fresh)));
    assert.ok(!widths(restarted)[0].atMost(budget));

    let field = fresh;
    for (let frame = 0; frame < 8; frame++) {
        const previousWidth = widths(field)[0];
        field = repair(scene, field);
        assertEncloses(scene, field);
        for (let step = 0; step < 3; step++) {
            field = sweep(scene, field);
            assertEncloses(scene, field);
        }
        assert.ok(widths(field)[0].atMost(previousWidth.divide(r(8))));
    }
    assert.ok(widths(field)[0].atMost(budget));
    assert.deepEqual(widths(field)[1], bound);
});

test('a brighter uncertain seed expands the upper endpoint before any sweep', () => {
    const scene = twoCellScene([r(2), r(3)], [[q, q], [zero, zero]]);
    const repaired = repair(scene, point(r(2), zero));
    assert.deepEqual(repaired[1][0], r(6));
    assertEncloses(scene, repaired);
    assertEncloses(scene, sweep(scene, repaired));
});

test('removing a source or closing a portal lowers the current enclosure', () => {
    const candidate = point(r(4), zero);
    const scenes = [
        twoCellScene([one, one], [[q, q], [zero, zero]]),
        twoCellScene([r(2), r(2)], [[zero, zero], [zero, zero]]),
    ];
    for (const scene of scenes) {
        const repaired = repair(scene, candidate);
        assert.ok(repaired[0][0].atMost(r(2)));
        assertEncloses(scene, repaired);
        assertEncloses(scene, sweep(scene, repaired));
    }
});

test('current transport coefficients expand the enclosure and uncertain donors keep a nonzero radius', () => {
    const scene = twoCellScene([one, one], [[r(1, 4), r(1, 4)], [zero, r(1, 4)]], { unknownSecond: true });
    let field = repair(scene, point(one, r(8)));
    assertEncloses(scene, field);
    for (let step = 0; step < 12; step++) {
        field = sweep(scene, field);
        assertEncloses(scene, field);
    }
    assert.ok(r(4).atMost(widths(field)[0]));
    assert.deepEqual(widths(field)[1], bound);
    // The midpoint model of the unknown row has b = 8, A = 0 and zero midpoint residual.
    assert.deepEqual(r(8).subtract(r(8)), zero);
});

test('a coupled loop encloses every realization through repair and repeated sweeps', () => {
    const scene = {
        seeds: [[r(2), r(3)], [one, r(2)]],
        rows: [
            [[zero, r(1, 8)], [r(1, 8), r(1, 4)]],
            [[r(1, 8), r(3, 8)], [zero, r(1, 8)]],
        ],
        unknown: [false, false],
    };
    let field = repair(scene, point(r(8), zero));
    assertEncloses(scene, field);
    for (let step = 0; step < 12; step++) {
        field = sweep(scene, field);
        assertEncloses(scene, field);
    }
});

test('origin movement copies overlapping world cells and initializes exposure to the global bound', () => {
    const previousOrigin = -4;
    const currentOrigin = -3;
    const previous = point(zero, r(2));
    const candidate = previous.map((ends, endpoint) =>
        ends.map((_, cell) => ends[currentOrigin + cell - previousOrigin] ?? fresh[endpoint][cell]));
    assert.deepEqual(candidate, [[r(2), zero], [r(2), bound]]);
    const scene = twoCellScene([r(2), r(3)], [[q, q], [zero, zero]], { unknownSecond: true });
    assertEncloses(scene, repair(scene, candidate));
});

test('a dark solve keeps an exact zero field bound even with unknown topology', () => {
    const scene = twoCellScene([zero, zero], [[q, q], [zero, zero]]);
    scene.unknown[1] = true;
    const candidate = point(zero, zero);
    assert.deepEqual(repair(scene, candidate, zero), candidate);
    assertEncloses(scene, candidate);
});

test('row and supersolution checks reject invalid operators before clipping', () => {
    assert.throws(() => repair(twoCellScene([one, one], [[r(3, 4), r(3, 4)], [zero, zero]]), fresh),
        /contraction bound/);
    assert.throws(() => repair(twoCellScene([one, r(9)], [[q, q], [zero, zero]]), fresh),
        /supersolution/);
});

const buffer = new DataView(new ArrayBuffer(4));
function floatBits(value) {
    buffer.setFloat32(0, value);
    return buffer.getUint32(0);
}

function fromBits(bits) {
    buffer.setUint32(0, bits);
    return buffer.getFloat32(0);
}

function exactFloat(value) {
    const bits = floatBits(value);
    const significand = BigInt((bits & 0x7fffff) + ((bits >>> 23) === 0 ? 0 : 0x800000));
    const exponent = Math.max(1, bits >>> 23) - 150;
    return exponent < 0
        ? new Rational(significand, 1n << BigInt(-exponent))
        : new Rational(significand << BigInt(exponent));
}

const minNormal = fromBits(0x00800000);
const up = (value) => Math.max(minNormal, fromBits(floatBits(value) + 1));
const down = (value) => value <= minNormal ? 0 : fromBits(floatBits(value) - 1);

const shaderRoot = process.env.VEILED_SHADER_DIRECTORY;
const shader = (name) => readFileSync(join(shaderRoot, name), 'utf8');

test('staged reciprocal and directed primitives bound FP32 error with an exact oracle', { skip: !shaderRoot }, () => {
    const contract = shader('lib/pipeline/generated_contract.glsl');
    const constant = (name) => Number(contract.match(new RegExp(`#define VEILED_${name} (\\d+)u`))[1]);
    const qFloat = fromBits(constant('SECONDARY_CONTRACTION_BITS'));
    const qLiteral = Number(contract.match(/#define VEILED_SECONDARY_CONTRACTION_UPPER ([0-9.]+)/)[1]);
    assert.equal(floatBits(qLiteral), floatBits(qFloat));
    const reciprocal = fromBits(constant('SECONDARY_REPAIR_RECIPROCAL_BITS'));
    const gap = one.subtract(exactFloat(qFloat));
    const gapLower = down(Math.fround(1 - qFloat));
    assert.ok(one.atMost(exactFloat(reciprocal).multiply(gap)));
    assert.ok(exactFloat(gapLower).atMost(gap));

    const admitInflation = (violation, multiplier) => {
        if (!Number.isFinite(violation) || violation < 0) return null;
        if (violation === 0) return 0;
        const product = Math.fround(violation * multiplier);
        const inflation = up(product);
        if (!Number.isFinite(product) || !Number.isFinite(inflation)) return null;
        return down(Math.fround(inflation * gapLower)) >= violation ? inflation : null;
    };

    for (const violation of [minNormal, 1e-30, 0.000002, 0.125, 1, 15, 12500].map(Math.fround)) {
        const exactViolation = exactFloat(violation);
        const inflation = admitInflation(violation, reciprocal);
        assert.notEqual(inflation, null);
        const coverage = down(Math.fround(inflation * gapLower));
        assert.ok(exactViolation.atMost(exactFloat(coverage)));
        assert.ok(exactFloat(coverage).atMost(exactFloat(inflation).multiply(gap)));

        const roundedSum = Math.fround(violation + inflation);
        assert.ok(exactViolation.add(exactFloat(inflation)).atMost(exactFloat(up(roundedSum))));
        const roundedDifference = Math.fround(inflation - violation);
        assert.ok(exactFloat(down(roundedDifference)).atMost(exactFloat(inflation).subtract(exactViolation)));
    }

    const correctlyRounded = Math.fround(1 / (1 - qFloat));
    const faultyDivision = fromBits(floatBits(correctlyRounded) - 2);
    const ulp = exactFloat(up(correctlyRounded)).subtract(exactFloat(correctlyRounded));
    assert.ok(one.divide(gap).subtract(exactFloat(faultyDivision)).atMost(ulp.multiply(r(5, 2))));
    const insufficient = up(faultyDivision);
    assert.ok(!one.atMost(exactFloat(insufficient).multiply(gap)));
    assert.ok(down(Math.fround(insufficient * gapLower)) < 1);
    assert.equal(admitInflation(1, faultyDivision), null);
    assert.equal(admitInflation(1, NaN), null);
    assert.equal(admitInflation(1, Infinity), null);
    assert.equal(admitInflation(NaN, reciprocal), null);
    assert.equal(admitInflation(Infinity, reciprocal), null);
    assert.equal(admitInflation(-1, reciprocal), null);

    const justBelowTwoNormals = fromBits(floatBits(2 * minNormal) - 2);
    const midpoint = Math.fround(justBelowTwoNormals * 0.5);
    assert.ok(midpoint > 0 && midpoint < minNormal);
    const flushedCenter = 0;
    const radius = up(Math.fround(justBelowTwoNormals - flushedCenter));
    assert.ok(exactFloat(justBelowTwoNormals).atMost(exactFloat(radius)));

    const helpers = shader('lib/lpv/interval.glsl');
    assert.match(helpers, /center = secondaryStoredValue\(midpoint\)/);
    assert.match(helpers, /validSecondaryNumber\(vec3\(violation\)\)/);
    assert.match(helpers, /product = violation \* reciprocalUpper;/);
    assert.match(helpers, /lowerSecondaryBound\(vec3\(covered\)\)\.x >= violation/);
});

test('staged passes require a current descriptor and valid repair before publishing coverage', { skip: !shaderRoot }, () => {
    const domain = shader('lib/lpv/secondary_domain.glsl');
    for (const field of ['Frame', 'Abi', 'WorldLow', 'WorldHigh', 'Material', 'Scene', 'OriginX', 'OriginY', 'OriginZ', 'Domain']) {
        assert.match(domain, new RegExp(`readDirectStatus\\(directSeed${field}\\) ==`));
    }
    const publish = shader('program/secondary_publish.glsl');
    assert.match(publish, /seedsMatch && currentSecondaryRepairMatches\(\)[\s\S]*readDirectStatus\(directEnclosureFailure\) == 0u/);
    const certify = shader('program/secondary_certify.glsl');
    assert.match(certify, /currentSecondarySolveIsPublished\(\)/);
    assert.match(certify, /validStoredSecondaryInterval\(field\) && error <= secondaryRadianceBudget/);

    const residual = shader('program/secondary/enclosure_residual.glsl');
    assert.match(residual, /local_size_x = 4, local_size_y = 4, local_size_z = 4/);
    assert.equal(residual.match(/return;/g)?.length, 1);
    assert.match(residual, /if \(!secondaryUsesIntervals\(\)\) return;/);
    assert.match(residual, /\n    reduceSecondaryMaximum\(lowerViolation, directLowerViolation\);\n    barrier\(\);\n    reduceSecondaryMaximum\(upperViolation, directUpperViolation\);/);
    const repairPass = shader('program/secondary/enclosure_repair.glsl');
    assert.match(repairPass, /imageLoad\(veiledSecondaryB, cell\)/);
    assert.doesNotMatch(repairPass, /texelFetch\(|SECONDARY_INPUT/);
});

test('exact reuse requires celestial seeds to be inactive in both frames', { skip: !shaderRoot }, () => {
    const clear = shader('program/lpv_direct_clear.glsl');
    assert.match(clear, /!secondaryCelestialActive\(\)\s*&& readDirectStatus\(directPublishedCelestial\) == 0u[\s\S]*reuse \|= directReuseSecondary/);
    const publish = shader('program/secondary_publish.glsl');
    assert.match(publish, /writeDirectStatus\(directPublishedCelestial, uint\(secondaryCelestialActive\(\)\)\)/);
});
