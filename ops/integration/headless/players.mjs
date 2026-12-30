// Disposable loopback server only. No account tokens, launcher or installed client.
import assert from 'node:assert/strict';
import { EventEmitter, once } from 'node:events';
import { readFileSync } from 'node:fs';
import { setTimeout as sleep } from 'node:timers/promises';
import { crashPurchase, market } from './market.mjs';
import protocol from 'minecraft-protocol';

const port = Number(process.argv[2]);
const phase = process.argv[3];
assert(Number.isInteger(port) && port > 1023 && port <= 65535);
assert(['fresh', 'restart', 'crash', 'recover', 'government', 'apps', 'confirm'].includes(phase));
const whitelist = JSON.parse(readFileSync('whitelist.json', 'utf8'));
assert.deepEqual(whitelist.map(p => p.name), ['apps', 'confirm'].includes(phase)
  ? ['AppD', 'AppR', 'AppC', 'AppT', 'AppO'] : ['SmokeAda', 'SmokeBo', 'SmokeCy']);

// NBT chat components can put a bare string under the empty key.
function text(component) {
  if (typeof component === 'string') return component;
  if (Array.isArray(component)) return component.map(text).join('');
  return (component.text ?? component[''] ?? component.translate ?? '') + text(component.extra ?? []);
}

const clients = new Set();
const failure = Promise.withResolvers();

function player({ name, uuid }) {
  const client = protocol.createClient({
    host: '127.0.0.1', port, version: '1.21.1', auth: 'offline', username: name,
    // The vanilla recipe decoder misreads modded recipe ingredients. Keep just
    // this unused packet opaque. This driver does not validate crafting.
    customPackets: { '1.21': { play: { toClient: { types: { packet_declare_recipes: 'restBuffer' } } } } }
  });
  clients.add(client);
  const messages = new EventEmitter();
  const recent = [];
  client.on('error', failure.reject);
  let leaving = false;
  client.on('end', reason => {
    clients.delete(client);
    if (!leaving) failure.reject(new Error(name + ' disconnected: ' + reason));
  });
  for (const packet of ['disconnect', 'kick_disconnect']) {
    client.on(packet, data => failure.reject(new Error(name + ' rejected: ' + JSON.stringify(data.reason).slice(0, 500))));
  }
  // NeoForge waits for this response before completing configuration.
  client.on('ping', ({ id }) => client.write('pong', { id }));
  let appsVisible;
  client.on('declare_commands', ({ nodes, rootIndex }) => {
    const api = nodes[rootIndex].children.map(index => nodes[index])
      .find(node => node.extraNodeData?.name === 'treasuryapi');
    if (api) appsVisible = api.children.some(index => nodes[index].extraNodeData?.name === 'apps');
  });
  // Entity tracking starts only after the client has received the shop chunk.
  client.on('chunk_batch_finished', () => client.write('chunk_batch_received', { chunksPerTick: 10 }));
  client.on('position', data => {
    client.write('teleport_confirm', { teleportId: data.teleportId });
    client.write('position_look', { ...data, onGround: true });
  });
  client.on('systemChat', packet => {
    const line = text(JSON.parse(packet.formattedMessage));
    // Keep bearer credentials out of assertion failures and CI logs.
    recent.push(/token|[\w-]{12,}\.[\w-]+\.[\w-]+/i.test(line) ? '[redacted]' : line);
    if (recent.length > 6) recent.shift();
    messages.emit('system', line);
  });
  client.on('playerChat', packet => messages.emit('chat', packet));

  function expect(pattern) {
    return new Promise((resolve, reject) => {
      const timer = setTimeout(() => {
        messages.off('system', listener);
        reject(new Error(name + ' expected ' + pattern + ' got ' + JSON.stringify(recent)));
      }, 15000);
      timer.unref();
      function listener(line) {
        if (!pattern.test(line)) return;
        clearTimeout(timer);
        messages.off('system', listener);
        resolve(line);
      }
      messages.on('system', listener);
    });
  }
  let nextCommand = 0;
  return {
    async disconnect() {
      const ended = once(client, 'end');
      leaving = true;
      client.end('Interrupted purchase');
      await ended;
    },
    appsVisible: () => appsVisible,
    client, name, uuid, expect, messages, send: message => client.chat(message),
    ready: once(client, 'position').then(() => assert.equal(client.uuid, uuid)),
    async command(command, pattern) {
      // Vanilla charges 20 spam ticks per command. Keep ordinary players below the limit.
      await sleep(Math.max(0, nextCommand - performance.now()));
      nextCommand = performance.now() + 1100;
      const reply = expect(pattern);
      client.chat(command);
      return reply;
    }
  };
}

async function api(token, path, status, body) {
  const port = Number(process.env.REST_PORT);
  assert.ok(Number.isInteger(port) && port > 0 && port <= 65535);
  const response = await fetch('http://127.0.0.1:' + port + '/api/v1/' + path, {
    method: body ? 'POST' : 'GET', redirect: 'error', signal: AbortSignal.timeout(8000),
    headers: { Authorization: 'Bearer ' + token, 'Content-Type': 'application/json' },
    body: body && JSON.stringify(body),
  });
  assert.equal(response.status, status, path + ' returned ' + response.status + ', expected ' + status);
  if (status === 200) return response.json();
  await response.body?.cancel();
}

async function keys(a, b, business, firmAccount, unrelated) {
  const kind = business ? 'Business' : 'Personal';
  const base = '/treasuryapi ' + kind.toLowerCase();
  const issue = base + ' issue' + (business ? ' MapleWorks' : '');
  if (business) {
    await b.command(issue, /Only the proprietor/);
  } else {
    await a.command(base + ' list', /not issued any personal API keys/);
  }
  const issued = await a.command(issue, new RegExp(kind + ' API key #([0-9]+) issued'));
  const id = issued.match(/#(\d+)/)[1];
  const token = line => line.match(/(?:^|\s)([\w-]+\.[\w-]+\.[\w-]+)(?:\s|$)/)?.[1];
  assert.ok(token(issued), 'Missing issued credential');
  const account = firmAccount ?? issued.match(/account (\d+)/)[1];
  const path = 'accounts/' + account;
  const balance = await api(token(issued), path + '/balance', 200);
  assert.equal(String(balance.accountId), account);
  assert.equal(Number(balance.balance), business ? 50 : 9987.66);
  const history = await api(token(issued), path + '/transactions', 200);
  assert.equal(String(history.accountId), account);
  assert.ok(history.items.some(row => row.message?.includes(business ? 'Invoice 42' : 'Test11C')),
    'Missing gameplay posting in REST history');
  if (unrelated) await api(token(issued), 'accounts/' + unrelated + '/transactions', 403);
  await api(token(issued), 'webhooks', 200);
  await api(token(issued), 'webhooks', 400, { url: 'http://127.0.0.1/' });
  await a.command(base + ' list', new RegExp('#' + id + (business ? ' Firm #.*all accounts' : ' Account .*') + '.*Active'));
  await b.command(base + (business ? ' revoke ' : ' reissue ') + id,
    business ? /not a proprietor/ : /do not own that API key/);
  const rotate = base + ' reissue ' + id;
  const rotated = await a.command(rotate, new RegExp(kind + ' key #' + id + ' reissued'));
  assert.ok(token(rotated) && token(rotated) !== token(issued), 'Expected credential rotation');
  await api(token(issued), path + '/transactions', 401);
  await api(token(rotated), path + '/transactions', 200);
  await a.command(base + ' revoke ' + id, new RegExp(kind + ' API key #' + id + ' has been revoked'));
  await api(token(rotated), path + '/transactions', 401);
  await a.command(rotate, /has been revoked and cannot be reissued/);
  console.log(kind, 'key ownership, rotation and revocation verified');
}

async function corporateAccount(player, firm) {
  const line = await player.command('/business account list ' + firm,
    new RegExp('[0-9]+\\. ' + firm + ' Corporate Account \\[DEFAULT\\]'));
  return line.match(/(\d+)\. /)[1];
}

async function firmChat(owner, member, outsider) {
  await outsider.command('/firm chat MapleWorks', /not a member of that firm/);
  await owner.command('/firm chat MapleWorks', /now chatting in MapleWorks/);
  await member.command('/firm chat MapleWorks', /now chatting in MapleWorks/);
  const marker = 'MaplePrivate11M';
  const leaks = [];
  const system = line => { if (line.includes(marker)) leaks.push('system'); };
  const chat = packet => { if (packet.plainMessage === marker) leaks.push('chat'); };
  outsider.messages.on('system', system);
  outsider.messages.on('chat', chat);
  try {
    await Promise.all([
      member.expect(/\[Firm\] SmokeAda: MaplePrivate11M/),
      owner.command(marker, /\[Firm\] SmokeAda: MaplePrivate11M/)
    ]);
    await owner.command('/firm chat off', /left firm chat/);
    await member.command('/firm chat off', /left firm chat/);
    // Flush the observer's connection after both deliveries before checking privacy.
    await outsider.command('/bal', /Your balance:/);
    assert.deepEqual(leaks, []);
  } finally {
    outsider.messages.off('system', system);
    outsider.messages.off('chat', chat);
  }
}

async function business(a, b, c) {
  await a.command('/business create MapleWorks', /Successfully created a firm name MapleWorks/);
  await b.command('/business create PineWorks', /Successfully created a firm name PineWorks/);
  const account = await corporateAccount(a, 'MapleWorks');
  const other = await corporateAccount(b, 'PineWorks');
  await a.command('/business account create MapleWorks Reserve', /Successfully created account Reserve/);
  await a.command('/business account deposit MapleWorks ' + other + ' 5', /doesn't belong to this firm/);
  await a.command('/business account deposit MapleWorks ' + account + ' 75 Invoice 42', /Deposited \$75\.00/);
  await a.command('/business account withdraw MapleWorks ' + account + ' 25', /Withdrew \$25\.00/);
  await Promise.all([
    b.expect(/received a job offer to join MapleWorks from SmokeAda/),
    a.command('/business offer MapleWorks SmokeBo', /sent to SmokeBo to join MapleWorks/)
  ]);
  await b.command('/business offer accept MapleWorks', /You have accepted a job offer to join MapleWorks/);
  await a.command('/business staff list MapleWorks', /SmokeBo .* Employee joined/);
  await firmChat(a, b, c);
  await b.command('/business withdraw MapleWorks 1', /do not have permission/);
  await keys(a, b, true, account, other);
  await a.command('/business staff promote MapleWorks SmokeBo', /SmokeBo has been promoted to Supervisor/);
  await a.command('/business staff demote MapleWorks SmokeBo', /SmokeBo has been demoted to Employee/);
  await b.command('/firm chat MapleWorks', /now chatting in MapleWorks/);
  await a.command('/business fire MapleWorks SmokeBo', /SmokeBo has been fired from MapleWorks/);
  await b.command('Dismissed11M', /Firm message not sent.*no longer a member/);
  console.log('Firm account isolation, staff transitions and employee permissions verified');
}

async function government(a, b) {
  await Promise.all([a.ready, b.ready]);
  await b.command('SMOKE_WITNESS', /SMOKE_WITNESS_OK/);
  const account = process.env.GOV_ACCOUNT;
  const issue = '/treasuryapi government issue ' + account;
  await a.command(issue, /permission|access|command\.unknown/);
  await a.command('SMOKE_PERMISSION', /SMOKE_GRANTED/);
  await a.command(issue, /must be a member or authorizer/);
  await a.command('SMOKE_JOIN', /SMOKE_JOIN_OK/);
  const line = await a.command(issue, /Government API key #\d+ issued/);
  const id = line.match(/#(\d+)/)[1];
  const token = line.match(/(?:^|\s)([\w-]+\.[\w-]+\.[\w-]+)(?:\s|$)/)?.[1];
  assert.ok(token);
  const path = 'accounts/' + account + '/transactions';
  await api(token, path, 200);
  await api(token, 'accounts/' + process.env.OTHER_ACCOUNT + '/transactions', 403);
  await a.command('SMOKE_LEAVE', /SMOKE_LEAVE_OK/);
  await api(token, path, 403);
  // Upstream treats a completely empty sync as stale. Explicit revocation must still win.
  await a.command('SMOKE_EMPTY', /SMOKE_EMPTY_OK/);
  await api(token, path, 200);
  await api(token, 'accounts/' + process.env.OTHER_ACCOUNT + '/transactions', 403);
  await a.command('/treasuryapi government revoke ' + id, /has been revoked/);
  await api(token, path, 401);
  assert.equal(a.appsVisible(), true, 'Preview holder did not receive the apps branch');
  assert.equal(b.appsVisible(), false, 'Ordinary player was offered developer apps');
  const base = '/treasuryapi apps';
  await a.command(base, /Smoke Bot.*Confirm.*Decline/s);
  const suffix = ' 00000000-0000-4000-8000-00000000000';
  await a.command(base + ' decline' + suffix + '1', /Declined the request from Smoke Bot/);
  await a.command(base + ' confirm' + suffix + '1', /already declined/);
  await a.command(base + ' confirm' + suffix + '2', /Confirmed.*Smoke Bot/);
  await a.command(base + ' confirm' + suffix + '2', /already confirmed/);
  await a.command(base, /No app requests are waiting/);
  console.log('Developer app visibility, decline, approval and replay verified');
  console.log('Government permission, group sync, REST isolation, membership loss and revocation verified');
}

async function exercise() {
  if (phase === 'apps') {
    for (const profile of whitelist) {
      const p = player(profile);
      await p.ready;
      await p.command('/balance', /Your balance: \$10,000\.00$/);
      await p.disconnect();
    }
    return;
  }
  if (phase === 'confirm') {
    const [name, ready, reply, command] = process.argv.slice(4);
    assert.equal(name, 'AppC');
    assert.match(command, /^\/treasuryapi apps confirm [0-9a-f-]{36}$/);
    const p = player(whitelist.find(profile => profile.name === name));
    await Promise.all([p.ready, p.expect(new RegExp(ready))]);
    await p.command(command, new RegExp(reply));
    return;
  }
  if (phase === 'government') return government(player(whitelist[0]), player(whitelist[1]));
  if (phase === 'crash' || phase === 'recover') {
    const buyer = player(whitelist[1]);
    await buyer.ready;
    return crashPurchase(buyer, phase === 'recover');
  }
  const [a, b, c] = whitelist.map(player);
  await Promise.all([a.ready, b.ready, c.ready]);
  const heard = once(b.messages, 'chat');
  const greeting = 'Hibernia ' + phase;
  a.send(greeting);
  const [packet] = await heard;
  assert.equal(packet.sender, a.uuid);
  assert.equal(packet.plainMessage, greeting);
  console.log(phase, 'Three players joined and chat was delivered');

  if (phase === 'fresh') {
    await Promise.all([a, b].map(p => p.command('/bal', /Your balance: \$10,000\.00$/)));
    await a.command('/gov account create SmokeForbidden', /command\.unknown\.command|You do not have access/);
    await a.command('/pay SmokeAda 1', /You cannot pay yourself\./);
    await b.command('/pay SmokeAda 10001', /Insufficient funds\. Your balance: \$10,000\.00$/);
    await Promise.all([
      b.expect(/Received \$12\.34 from SmokeAda$/),
      a.command('/pay SmokeBo 12.34 Test11C', /Paid SmokeBo \$12\.34$/)
    ]);
    await a.command('/transactions', /-\$12\.34 .*Test11C/);
    for (const amount of ['0', '-50', '1.234']) {
      await b.command('/pay SmokeAda ' + amount, /Amount must be greater than zero/);
    }
    await b.command('/pay MissingEleven 1', /never joined this server/);
    console.log('Denied unauthorized creation, self-payment and overdraft. Verified both payment receipts.');
    await a.command('/balance', /Your balance: \$9,987\.66$/);
    await keys(a, b, false);
    await business(a, b, c);
  }
  const account = await corporateAccount(a, 'MapleWorks');
  await Promise.all([
    a.expect(/-\$25\.00 Business withdrawal/),
    a.command('/business account transactions MapleWorks ' + account, /\+\$75\.00 Business deposit: Invoice 42/),
  ]);
  await c.command('/balance', /Your balance: \$10,000\.00$/);
  await market(a, b, c, phase === 'fresh');
  await Promise.all([
    a.command('/balance', /Your balance: \$10,057\.66$/),
    b.command('/balance', /Your balance: \$9,892\.34$/)
  ]);
  console.log(phase, 'All balances match');
}

const timeout = setTimeout(() => failure.reject(new Error('Headless session exceeded 210 seconds')), 210000);
try {
  await Promise.race([failure.promise, exercise()]);
} finally {
  clearTimeout(timeout);
  for (const client of clients) client.end('Smoke complete');
}
