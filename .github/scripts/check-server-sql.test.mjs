import { test } from 'node:test';
import assert from 'node:assert/strict';
import { checkServerSql } from './check-server-sql.mjs';

const args = '-Xmx3G\r\n-Dhibernia.traceServerSql=true\r\n';
const window = '[Server] B6_SQL_BEGIN\r\nclient joined\r\n[Server] B6_SQL_END';
const warning = 'WARNING: Server thread database checkout\n';

test('exclude boot and shutdown checkouts, fail on gameplay SQL', () => {
  checkServerSql(warning + window + '\n' + warning, args);
  assert.throws(() => checkServerSql(window.replace('client', warning + warning), args), /2 server-thread/);
});

test('missing instrumentation, empty or incomplete windows cannot pass', () => {
  for (const flags of ['', '# ' + args.trim().split('\n')[1], args + '-Dhibernia.traceServerSql=false']) {
    assert.throws(() => checkServerSql(window, flags));
  }
  for (const log of ['', window.slice(0, -4), window + '\n' + window, window.replace('client joined\r\n', '')]) {
    assert.throws(() => checkServerSql(log, args));
  }
});
