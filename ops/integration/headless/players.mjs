// Disposable loopback server only. No account tokens, launcher or installed client.
import assert from 'node:assert/strict';
import { EventEmitter, once } from 'node:events';
import { readFileSync } from 'node:fs';
import protocol from 'minecraft-protocol';

const port = Number(process.argv[2]);
const phase = process.argv[3];
assert(Number.isInteger(port) && port > 1023 && port <= 65535);
assert(['fresh', 'restart'].includes(phase));
const whitelist = JSON.parse(readFileSync('whitelist.json', 'utf8'));
assert.deepEqual(whitelist.map(p => p.name), ['SmokeAda', 'SmokeBo']);

// NBT chat components can put a bare string under the empty key.
function text(component) {
  if (typeof component === 'string') return component;
  if (Array.isArray(component)) return component.map(text).join('');
  return (component.text ?? component[''] ?? component.translate ?? '') + text(component.extra ?? []);
}

const clients = [];
const failure = Promise.withResolvers();

function player({ name, uuid }) {
  const client = protocol.createClient({
    host: '127.0.0.1', port, version: '1.21.1', auth: 'offline', username: name,
    // The vanilla recipe decoder misreads modded recipe ingredients. Keep just
    // this unused packet opaque. This driver does not validate crafting.
    customPackets: { '1.21': { play: { toClient: { types: { packet_declare_recipes: 'restBuffer' } } } } }
  });
  clients.push(client);
  const messages = new EventEmitter();
  const recent = [];
  client.on('error', failure.reject);
  client.on('end', reason => failure.reject(new Error(name + ' disconnected: ' + reason)));
  for (const packet of ['disconnect', 'kick_disconnect']) {
    client.on(packet, data => failure.reject(new Error(name + ' rejected: ' + JSON.stringify(data.reason).slice(0, 500))));
  }
  // NeoForge waits for this response before completing configuration.
  client.on('ping', ({ id }) => client.write('pong', { id }));
  client.on('position', data => {
    client.write('teleport_confirm', { teleportId: data.teleportId });
    client.write('position_look', { ...data, onGround: true });
  });
  client.on('systemChat', packet => {
    const line = text(JSON.parse(packet.formattedMessage));
    recent.push(line);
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
  return {
    name, uuid, expect, messages, send: message => client.chat(message),
    ready: once(client, 'position').then(() => assert.equal(client.uuid, uuid)),
    command(command, pattern) {
      const reply = expect(pattern);
      client.chat(command);
      return reply;
    }
  };
}

async function exercise() {
  const [a, b] = whitelist.map(player);
  await Promise.all([a.ready, b.ready]);
  const heard = once(b.messages, 'chat');
  const greeting = 'Hibernia ' + phase;
  a.send(greeting);
  const [packet] = await heard;
  assert.equal(packet.sender, a.uuid);
  assert.equal(packet.plainMessage, greeting);
  console.log(phase, 'Both players joined and exchanged chat');

  if (phase === 'fresh') {
    await Promise.all([a, b].map(p => p.command('/bal', /Your balance: \$10,000\.00$/)));
    await a.command('/gov account create SmokeForbidden', /command\.unknown\.command|You do not have access/);
    await a.command('/pay SmokeAda 1', /You cannot pay yourself\./);
    await b.command('/pay SmokeAda 10001', /Insufficient funds\. Your balance: \$10,000\.00$/);
    await Promise.all([
      b.expect(/Received \$12\.34 from SmokeAda$/),
      a.command('/pay SmokeBo 12.34 Test11C', /Paid SmokeBo \$12\.34$/)
    ]);
    console.log('Denied unauthorized creation, self-payment and overdraft. Verified both payment receipts.');
  }
  await Promise.all([
    a.command('/balance', /Your balance: \$9,987\.66$/),
    b.command('/balance', /Your balance: \$10,012\.34$/)
  ]);
  console.log(phase, 'Both balances match');
}

const timeout = setTimeout(() => failure.reject(new Error('Headless session exceeded 60 seconds')), 60000);
try {
  await Promise.race([failure.promise, exercise()]);
} finally {
  clearTimeout(timeout);
  for (const client of clients) client.end('Smoke complete');
}
