// Disposable 1.21.1 world only. Interact with the actual Elements container menus.
import assert from 'node:assert/strict';
import { on, once } from 'node:events';
import minecraftData from 'minecraft-data';

const items = minecraftData('1.21.1').items;

// Follow only the window opened by this action. Click against the server's state
// and let its menu handler decide the result, without predicting inventory changes.
async function menu(client, action, icons) {
  const signal = AbortSignal.timeout(10000);
  const opened = once(client, 'open_window', { signal });
  // Both packets can arrive in a single socket read.
  const updates = on(client, 'window_items', { signal });
  let windowId, content;
  try {
    action();
    [{ windowId }] = await opened;
    for await (const [packet] of updates) {
      if (packet.windowId === windowId) {
        content = packet;
        break;
      }
    }
  } finally {
    await updates.return();
  }
  for (const [slot, name] of Object.entries(icons)) {
    assert.equal(items[content.items[slot]?.itemId]?.name, name, 'Expected ' + name + ' in slot ' + slot);
  }
  return {
    click(slot) {
      client.write('window_click', {
        windowId, stateId: content.stateId, slot, mouseButton: 0, mode: 0,
        changedSlots: [], cursorItem: { itemCount: 0 }
      });
    },
    close() { client.write('close_window', { windowId }); }
  };
}

// Listen before creation. The sign can arrive while the owner is still pricing the offer.
async function createDisplayedShop(owner) {
  const entities = minecraftData('1.21.1').entitiesByName;
  const missing = new Set([entities.item_display.id, entities.text_display.id]);
  const spawns = on(owner.client, 'spawn_entity', { signal: AbortSignal.timeout(15000) });
  try {
    await priceShop(owner);
    for await (const [packet] of spawns) {
      if (packet.x === 33.5 && packet.z === 34.5 && packet.y >= 202 && packet.y < 204) {
        missing.delete(packet.type);
        if (missing.size === 0) return;
      }
    }
  } finally {
    await spawns.return();
  }
}

async function priceShop(owner) {
  await owner.command('/shop create buy', /Buy shop created/);
  const client = owner.client;
  const manage = await menu(client, () => owner.send('/shop manage'), { 1: 'diamond', 7: 'writable_book' });
  const pricing = await menu(client, () => manage.click(7), { 4: 'diamond', 10: 'gold_ingot' });
  const anvil = await menu(client, () => pricing.click(10), { 0: 'paper', 2: 'paper' });
  const enabled = await menu(client, () => {
    client.write('name_item', { name: '10' });
    anvil.click(2);
  }, { 4: 'diamond', 22: 'lime_dye' });
  enabled.close();
}

async function openShop(client, sequence = 1) {
  return menu(client, () => client.write('block_place', {
    hand: 0, location: { x: 33, y: 201, z: 34 }, direction: 2,
    cursorX: 0.5, cursorY: 0.5, cursorZ: 0, insideBlock: false, sequence
  }), { 1: 'diamond', 7: 'lime_concrete' });
}

async function confirmPurchase(client, shop) {
  return menu(client, () => shop.click(7), { 11: 'lime_stained_glass_pane', 13: 'diamond' });
}

async function compete(a, b, c, shop) {
  const other = await openShop(c.client);
  const [buyer, rival] = await Promise.all([
    confirmPurchase(b.client, shop), confirmPurchase(c.client, other)
  ]);
  await a.command('SMOKE_LOCK', /SMOKE_LOCK_READY/);
  rival.click(11);
  await a.expect(/SMOKE_BLOCKED/);
  const [, reopened] = await Promise.all([
    b.expect(/Trade in progress/),
    menu(b.client, () => buyer.click(11), { 1: 'diamond', 7: 'lime_concrete' })
  ]);
  reopened.close();
  // Drop the blocked buyer before Treasury can reserve any stock.
  await c.disconnect();
  await a.command('SMOKE_RELEASE', /SMOKE_ROLLBACK_OK/);
  console.log('Competing confirmation refused and interrupted purchase rolled back');
  return openShop(b.client, 2);
}

async function lease(a, b, fresh) {
  if (fresh) {
    await b.command('/realty rent testlease', /now leasing region testlease/);
    // Paper's conditional renewal update also returns UPDATE_FAILED for a non-tenant.
    await a.command('/realty extend testlease', /Failed to extend lease for region testlease/);
    await b.command('/realty extend testlease', /successfully extended your lease/);
  }
  await b.command('/realty info testlease', /Leased by SmokeBo/);
  // Both the combined and filtered lists must resolve the lease and render its remaining time.
  for (const command of ['/realty list', '/realty list rented']) {
    await b.command(command, /Rented[\s\S]*testlease \([^)]+\)/);
  }
}

export async function crashPurchase(buyer, recovering) {
  await buyer.command('SMOKE_CRASH_READY', /SMOKE_CRASH_GO/);
  const shop = await openShop(buyer.client);
  const confirm = await confirmPurchase(buyer.client, shop);
  if (recovering) {
    const held = buyer.expect(/Trade unavailable or shop changed/);
    confirm.click(11);
    await held;
    await buyer.command('SMOKE_HELD', /SMOKE_NO_REPLAY/);
  } else {
    confirm.click(11);
    // The test runner stops this process when the disposable server hits the breakpoint.
    await buyer.expect(/Bought 1x Diamond/);
    assert.fail('Unexpected delivery before forced shutdown');
  }
}

export async function market(a, b, c, fresh) {
  // Fixed chat markers synchronize the console fixture with the two clients.
  if (fresh) {
    await a.command('SMOKE_SELECTION', /SMOKE_SELECT_READY/);
    await a.command('/shop deliveries status', /Market payments \d+\/128, previews \d+\/128/);
    await a.command('//pos1 40,200,40', /First position set to/);
    await a.command('//pos2 45,206,45', /Second position set to/);
    await a.command('/realty create freehold testplot --authority gov:GovSecurity --titleholder SmokeAda --price 100',
      /Created region testplot and registered it as freehold/);
    await a.command('//pos1 50,200,40', /First position set to/);
    await a.command('//pos2 55,206,45', /Second position set to/);
    await a.command('/realty create leasehold testlease --landlord SmokeAda --price 5 --duration 1d --maxrenewals 2',
      /Created region testlease and registered it as a rental/);
  }
  await a.command('SMOKE_MARKET', /SMOKE_MARKET_READY/);
  await a.command('/realty delete testplot', /do not have permission to delete regions/);
  if (fresh) {
    await createDisplayedShop(a);
    await a.command('SMOKE_VAULT', /SMOKE_VAULT_READY/);
    await a.command('/shop vault link', /Stock vault ready/);
    await a.command('SMOKE_BARREL', /SMOKE_BARREL_READY/);
    await a.command('/shop vault add', /Stock vault linked/);
  }
  await b.command('/shop remove', /not your shop/);
  const shop = await openShop(b.client);
  if (fresh) {
    const retry = await compete(a, b, c, shop);
    const confirm = await confirmPurchase(b.client, retry);
    const [, , reopened] = await Promise.all([
      a.expect(/SmokeBo bought 1x Diamond .* for \$10\.00/),
      b.expect(/Bought 1x Diamond for \$10\.00/),
      menu(b.client, () => confirm.click(11), { 1: 'diamond', 7: 'lime_concrete', 81: 'diamond' })
    ]);
    reopened.close();
    await b.command('/realty delete testplot', /do not have permission to delete regions/);
    await b.command('/realty info testplot', /Asking price is \$100\.00[\s\S]*Current owner: SmokeAda/);
    await Promise.all([
      a.expect(/SmokeBo bought testplot for \$100\.00/),
      b.command('/realty buy testplot', /You bought region testplot for 100\.00/)
    ]);
  } else {
    shop.close();
    // Removal succeeds only if the saved shop still has its link after restart.
    await a.command('/shop vault remove', /Stock vault unlinked from/);
  }
  await b.command('/realty info testplot', /Bought by SmokeBo[\s\S]*Purchase price: \$100\.00/);
  await lease(a, b, fresh);
  await b.command('SMOKE_STOCK', /SMOKE_INVENTORY_OK/);
  console.log('Elements shop, physical inventory and Realty title verified');
}
