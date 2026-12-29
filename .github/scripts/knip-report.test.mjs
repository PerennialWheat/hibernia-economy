import assert from 'node:assert/strict';
import test from 'node:test';
import { summary } from './knip-report.mjs';

const item = (name, line = 1) => ({ name, line });
const report = (...exports) => ({ issues: [{ file: 'lib/example.ts', exports }] });

test('same totals still expose a new symbol, ignoring line movement', () => {
  const result = summary('abc', report(item('a'), item('b')), report(item('b', 4), item('c')));
  assert.match(result, /1 new.*1 removed/);
  assert.match(result, /exports  lib\/example.ts  c/);
  assert.doesNotMatch(result, /example.ts  b/);
});

test('duplicate aliases are unordered and issue multiplicity matters', () => {
  const aliases = { issues: [{ file: 'x', duplicates: [[item('a'), item('b')]] }] };
  const reversed = { issues: [{ file: 'x', duplicates: [[item('b'), item('a')]] }] };
  assert.match(summary('abc', aliases, reversed), /0 new/);
  assert.match(summary('abc', report(item('x')), report(item('x'), item('x'))), /1 new/);
});

test('missing reports and malformed issues fail the step', () => {
  assert.throws(() => summary('abc', report(), {}));
  assert.throws(() => summary('abc', report(), report({})), /Unexpected Knip/);
});
