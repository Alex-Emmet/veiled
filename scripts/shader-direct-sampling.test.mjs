import assert from 'node:assert/strict';
import test from 'node:test';

test('cyclic emitter subsets preserve every basis contribution', () => {
    for (const count of [1, 2, 4]) {
        for (let rotation = 0; rotation < 4; rotation++) {
            for (let basisPoint = 0; basisPoint < 4; basisPoint++) {
                let phaseMean = 0;
                for (let phase = 0; phase < 4; phase++) {
                    let estimate = 0;
                    for (let ordinal = 0; ordinal < count; ordinal++) {
                        const point = count === 4 ? ordinal : (phase + rotation + ordinal) & 3;
                        if (point === basisPoint) estimate += 1 / count;
                    }
                    phaseMean += estimate / 4;
                }
                assert.equal(phaseMean, 1 / 4);
            }
        }
    }
});

test('receiver allowances and pooled sample grants never exceed invocation actor work', () => {
    const share = (total, count, ordinal) => Math.floor(total / count) + Number(ordinal < total % count);
    for (const work of [32, 64, 96, 128, 192]) {
        for (let bounces = 0; bounces <= 4; bounces++) {
            const reflected = bounces === 0 ? 0 : Math.floor(work / 4);
            const receivers = [work - reflected, ...Array.from({ length: bounces }, (_, bounce) =>
                share(reflected, bounces, bounce))];
            assert.equal(receivers.reduce((sum, allowance) => sum + allowance, 0), work);
            for (const lights of [1, 2, 17, 128]) {
                for (const samples of [1, 2, 4]) {
                    for (const allowance of receivers) {
                        // Every sample may spend its whole grant; the pooled grants still fit the receiver allowance.
                        let pool = allowance;
                        let remaining = lights * samples;
                        for (let sample = 0; sample < lights * samples; sample++) {
                            const grant = Math.min(pool, Math.max(Math.floor(pool / Math.max(remaining--, 1)), 24));
                            assert.ok(grant >= 0);
                            pool -= grant;
                        }
                        assert.ok(pool >= 0);
                    }
                }
            }
        }
    }
});

test('local half-float scratch stores exact flags and bounds finite radiance', () => {
    const stored = new Float16Array(1);
    for (let flags = 0; flags < 64; flags++) {
        stored[0] = flags;
        assert.equal(stored[0], flags);
    }

    const maxFinite = 65504;
    for (const radiance of [0, 2 ** -24, 0.00005, 0.013, 1.2345, 200, maxFinite]) {
        stored[0] = radiance;
        assert.ok(Number.isFinite(stored[0]));
        assert.ok(Math.abs(stored[0] - radiance) <= radiance * 2 ** -11 + 2 ** -25);
    }
    stored[0] = 65536;
    assert.equal(stored[0], Infinity);
});
