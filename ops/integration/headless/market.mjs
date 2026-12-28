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

async function openShop(client) {
  return menu(client, () => client.write('block_place', {
    hand: 0, location: { x: 33, y: 201, z: 34 }, direction: 2,
    cursorX: 0.5, cursorY: 0.5, cursorZ: 0, insideBlock: false, sequence: 1
  }), { 1: 'diamond', 7: 'lime_concrete' });
}

export async function market(a, b, fresh) {
  // Fixed chat markers synchronize the console fixture with the two clients.
  if (fresh) {
    await a.command('SMOKE_SELECTION', /SMOKE_SELECT_READY/);
    await a.command('//pos1 40,200,40', /First position set to/);
    await a.command('//pos2 45,206,45', /Second position set to/);
    await a.command('/realty create freehold testplot --authority gov:GovSecurity --titleholder SmokeAda --price 100',
      /Created region testplot and registered it as freehold/);
  }
  await a.command('SMOKE_MARKET', /SMOKE_MARKET_READY/);
  await a.command('/realty delete testplot', /do not have permission to delete regions/);
  if (fresh) await priceShop(a);
  await b.command('/shop remove', /not your shop/);
  const shop = await openShop(b.client);
  if (fresh) {
    const confirm = await menu(b.client, () => shop.click(7), { 11: 'lime_stained_glass_pane', 13: 'diamond' });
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
  }
  await b.command('/realty info testplot', /Bought by SmokeBo[\s\S]*Purchase price: \$100\.00/);
  await b.command('SMOKE_STOCK', /SMOKE_INVENTORY_OK/);
  console.log('Elements shop, physical inventory and Realty title verified');
}
