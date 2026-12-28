// Two connected MCPFabric clients and a disposable live_bridge.py server.
import { readdirSync, readFileSync, writeFileSync } from 'node:fs';
import { homedir } from 'node:os';
import { join } from 'node:path';
import { pathToFileURL } from 'node:url';
import { parseArgs } from 'node:util';
import { randomUUID } from 'node:crypto';
import { setTimeout as sleep } from 'node:timers/promises';
import { checkServerSql } from '../../.github/scripts/check-server-sql.mjs';

export function metrics(log, args, baseline) {
  checkServerSql(log, args);
  const window = log.split(/\[Server\] B6_SQL_BEGIN\s*\r?\n/).at(-1).split('[Server] B6_SQL_END')[0];
  const match = /Average time per tick: ([\d.]+)ms[^\n]*\n[^\n]*Percentiles: P50: ([\d.]+)ms P95: ([\d.]+)ms P99: ([\d.]+)ms, sample: (\d+)/.exec(window);
  if (!match) throw Error('Missing tick query in SQL window');
  const [mean, p50, p95, p99, samples] = match.slice(1).map(Number);
  if (![mean, p50, p95, p99, samples].every(Number.isFinite) || samples < 100) throw Error('Incomplete tick sample');
  const report = { mean, p50, p95, p99, samples, serverThreadCheckouts: 0 };
  if (baseline) {
    if (!Number.isFinite(baseline.p99) || samples !== baseline.samples) throw Error('Incompatible baseline');
    report.p99DeltaMs = Number((p99 - baseline.p99).toFixed(2));
  }
  return report;
}

async function waitFor(read, label) {
  const end = Date.now() + 15000;
  do {
    const value = await read();
    if (value) return value;
    await sleep(100);
  } while (Date.now() < end);
  throw Error('Timed out waiting for ' + label);
}

// The bridge files belong to MCPFabric. Never send their credentials off loopback.
function connect() {
  const dir = join(homedir(), '.mcpfabric', 'bridges');
  const clients = new Map();
  for (const name of readdirSync(dir)) {
    if (!name.endsWith('.json')) continue;
    const bridge = JSON.parse(readFileSync(join(dir, name), 'utf8'));
    if (bridge.side !== 'client' || !['client1', 'client2'].includes(bridge.name)) continue;
    if (clients.has(bridge.name)) throw Error('Duplicate bridge for ' + bridge.name);
    const url = new URL(bridge.url);
    if (url.protocol !== 'http:' || url.hostname !== '127.0.0.1') throw Error('Expected local MCPFabric bridge');
    clients.set(bridge.name, bridge);
  }
  return async (id, method, params = {}) => {
    const bridge = clients.get(id);
    if (!bridge) throw Error('Missing MCPFabric bridge for ' + id);
    const response = await fetch(new URL('/rpc', bridge.url), {
      method: 'POST', redirect: 'error', signal: AbortSignal.timeout(5000),
      headers: { 'content-type': 'application/json', authorization: 'Bearer ' + bridge.token },
      body: JSON.stringify({ method, params }),
    });
    const body = await response.json();
    if (!body.ok) throw Error(id + ' ' + method + ' failed: ' + body.error?.code);
    return body.result;
  };
}

async function main() {
  const { values: opts } = parseArgs({ options: {
    server: { type: 'string' }, region: { type: 'string' },
    payments: { type: 'boolean' }, report: { type: 'string' }, baseline: { type: 'string' },
    'max-p99': { type: 'string' }, 'report-only': { type: 'boolean' },
  } });
  if (!opts.server) throw Error('Supply --server <disposable live_bridge.py directory>');
  const file = name => join(opts.server, name);
  const log = () => readFileSync(file('realty-live-test.log'), 'utf8');
  const args = readFileSync(file('user_jvm_args.txt'), 'utf8');
  const baseline = opts.baseline && JSON.parse(readFileSync(opts.baseline, 'utf8'));
  const limit = Number(opts['max-p99'] ?? 50);
  if (!(limit > 0 && Number.isFinite(limit))) throw Error('Invalid p99 ceiling');
  if (!opts['report-only']) {
    if (opts.region && !/^[\w.-]+$/.test(opts.region)) throw Error('Invalid region');
    if (!/^server-ip=127\.0\.0\.1\s*$/m.test(readFileSync(file('server.properties'), 'utf8'))
        || !/^-Dhibernia\.traceServerSql=true\s*$/m.test(args)
        || log().includes('B6_SQL_BEGIN')) throw Error('Need a fresh loopback server log and SQL tracing');
    const rpc = connect();
    const both = fn => Promise.all(['client1', 'client2'].map(fn));
    const consoleCommand = text => writeFileSync(file('console_inbox.txt'), text + '\n', { flag: 'wx', encoding: 'ascii' });
    const recent = async id => (await rpc(id, 'chat.getRecent', { limit: 35 })).messages;
    async function exchange(id, command, pattern) {
      const last = Math.max(0, ...(await recent(id)).map(m => m.id));
      await rpc(id, 'chat.send', { message: command });
      return waitFor(async () => {
        for (const m of await recent(id)) {
          if (m.id > last && pattern.test(m.data.text)) return m.data.text;
        }
      }, id + ' ' + command);
    }
    const players = await both(async id => (await rpc(id, 'session.info')).player);
    if (new Set(players).size !== 2 || players.some(p => !/^\w{1,16}$/.test(p))) throw Error('Need two distinct players');
    const nonce = 'smoke-' + randomUUID();
    consoleCommand('say B6_SQL_BEGIN\nsay ' + nonce);
    try {
      // The proof must come from the same local console that owns this log.
      await both(id => waitFor(async () => (await recent(id)).some(m => m.data.text.includes('[Server] ' + nonce)), id));
      const balances = () => both(async id => {
        const reply = await exchange(id, '/bal', /Your balance: \$[\d,]+\.\d\d/);
        return Number(reply.match(/\$([\d,]+\.\d\d)/)[1].replace(/[,.]/g, ''));
      });
      const before = await balances();
      await both(id => exchange(id, '/business help', /\/db account balance/));
      if (opts.region) await both(id => exchange(id, '/realty info ' + opts.region,
        new RegExp('Information for ' + opts.region.replaceAll('.', '\\.') + '\\s', 'i')));
      if (opts.payments) {
        if (before.some(cents => cents < 100)) throw Error('Both test players need $1');
        await both((id, i) => exchange(id, '/pay ' + players[1-i] + ' 1 ' + nonce,
          new RegExp('Paid ' + players[1-i] + ' \\$1\\.00')));
        const after = await balances();
        if (after.some((value, i) => value !== before[i])) throw Error('Unexpected balance after reciprocal payments');
      }
      // tick query covers the latest 100 ticks, including this read workload.
      for (let i = 0; i < 5; i++) {
        await sleep(1100);
        await balances();
      }
    } finally {
      consoleCommand('tick query\nsay B6_SQL_END');
      await waitFor(() => log().includes('[Server] B6_SQL_END'), 'end marker');
    }
  }
  const report = metrics(log(), args, baseline);
  const json = JSON.stringify({ ...report, maxP99Ms: limit, passed: report.p99 <= limit }, null, 2);
  console.log(json);
  if (opts.report) writeFileSync(opts.report, json + '\n', { flag: 'wx' });
  if (report.p99 > limit) process.exitCode = 1;
}

if (process.argv[1] && pathToFileURL(process.argv[1]).href === import.meta.url) {
  main().catch(error => { console.error(error.message); process.exitCode = 1; });
}
