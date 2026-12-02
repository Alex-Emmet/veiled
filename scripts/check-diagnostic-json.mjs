import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';

const directory = process.argv[2];
const correlation = JSON.parse(fs.readFileSync(path.join(directory, 'correlation.json'), 'utf8'));
assert.equal(correlation.context.operation_id, '00000000-0000-0000-0000-000000000064');
assert.equal(correlation.context.parent_operation_id, '00000000-0000-0000-0000-0000000000c8');
assert.equal(correlation.context.connection_generation, '42');
assert.equal(correlation.context.configuration_revision, '7');
const escaped = JSON.parse(fs.readFileSync(path.join(directory, 'escaped.json'), 'utf8'));
assert.equal(escaped.schema_version, 3);
assert.equal(escaped.kind, 'MANUAL');
assert.equal(escaped.failure, null);
assert.equal(escaped.context.release, 'quote:" backslash:\\ newline:  tab:  control: ');
assert.equal(escaped.context.gpu_name, 'Unicode Ω 中 🧪 lone:\ud800');
assert.equal(escaped.context.build, '\u2028\u2029');
assert.deepEqual(escaped.application_frames, [{ start_offset_nanos: -25, interval_nanos: 25, workload: 'WORLD' }]);
// The work_spans spelling distinguishes wall duration from CPU execution time.
assert.deepEqual(escaped.work_spans, [{ stage: 'VOICE_CAPTURE', start_offset_nanos: -15, wall_duration_nanos: 7, work_units: 4 }]);
assert.equal(Object.hasOwn(escaped, 'cpu_spans'), false);

const privateBytes = fs.readFileSync(path.join(directory, 'private.json'), 'utf8');
const failure = JSON.parse(privateBytes);
assert.equal(failure.kind, 'ERROR');
assert.deepEqual(failure.context, {});
assert.equal(failure.failure.causes[0].frames[0].file, 'Safe.java');
assert.equal(failure.failure.causes[0].frames[0].line, 17);
assert.equal(privateBytes.includes('PRIVATE_MESSAGE_TOKEN_93f17'), false);
assert.equal(privateBytes.includes('PRIVATE_HOME_TOKEN_54c82'), false);
assert.match(failure.fingerprint, /^[a-f0-9]{64}$/);
assert.equal(Object.hasOwn(failure, 'trigger_nanos'), false);
assert.equal(Object.hasOwn(failure.failure.causes[0], 'message'), false);

const bounded = JSON.parse(fs.readFileSync(path.join(directory, 'bounded.json'), 'utf8'));
assert.equal(bounded.failure.truncated, true);
assert.equal(bounded.failure.causes[0].frames.length, 48);
console.log('Diagnostic JSON parsed and verified with Node');
