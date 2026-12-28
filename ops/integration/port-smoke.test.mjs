import test from 'node:test';
import assert from 'node:assert/strict';
import { metrics } from './port-smoke.mjs';

const args = '-Dhibernia.traceServerSql=true';
const log = [
  '[Server] B6_SQL_BEGIN',
  'Average time per tick: 1.2ms (Target: 50.0ms)',
  'Percentiles: P50: 1.1ms P95: 1.5ms P99: 1.6ms, sample: 100',
  '[Server] B6_SQL_END',
].join('\r\n');

test('compares like-sized samples in the traced window', () => {
  assert.equal(metrics(log, args, { p99: 1.4, samples: 100 }).p99DeltaMs, 0.2);
  assert.throws(() => metrics(log, args, { p99: 5, samples: 10 }), /baseline/);
});

test('rejects missing trace, SQL, short samples and statistics outside the window', () => {
  assert.throws(() => metrics(log, ''));
  assert.throws(() => metrics(log.replace('Average', 'Server thread database checkout\nAverage'), args));
  assert.throws(() => metrics(log.replace('sample: 100', 'sample: 10'), args));
  assert.throws(() => metrics(log.replace('Percentiles:', 'unexpected:') + '\n' + log.split('\n')[2], args));
});
