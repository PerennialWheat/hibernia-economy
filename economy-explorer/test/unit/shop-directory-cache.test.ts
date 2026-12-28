import { beforeEach, expect, it, vi } from 'vitest';
import { parseTableState } from '@/lib/tables/core';
import { shopsTable } from '@/lib/tables/shops';
import { getShopDirectory, unguardedShopCount } from '@/lib/services/market';

const { count, list, entries } = vi.hoisted(() => ({
  count: vi.fn(), list: vi.fn(), entries: new Map<string, Promise<unknown>>(),
}));
vi.mock('@/lib/auth/linked', () => ({ requireLinkedViewer: vi.fn() }));
vi.mock('@/lib/sql/market', () => ({ countShopDirectory: count, listShopDirectory: list }));
vi.mock('@/lib/cache', () => ({
  memo: (key: string, _window: number, load: () => Promise<unknown>) => {
    if (!entries.has(key)) entries.set(key, load());
    return entries.get(key);
  },
}));

beforeEach(() => {
  entries.clear();
  vi.clearAllMocks();
  list.mockResolvedValue([]);
  count.mockResolvedValue(51);
});

it('shares counts across pages and cards and bounds the offset and row cache', async () => {
  const state = parseTableState({}, shopsTable);
  await getShopDirectory(state);
  await getShopDirectory({ ...state, page: 100000 });
  await getShopDirectory({ ...state, page: 3 });
  expect(await unguardedShopCount()).toBe(51);
  expect(count).toHaveBeenCalledOnce();
  expect(list).toHaveBeenCalledTimes(2);
  expect(list).toHaveBeenLastCalledWith(expect.anything(), 25, 50);
});

it('keeps quick filter counts separate and arbitrary searches uncached', async () => {
  const state = parseTableState({}, shopsTable);
  await getShopDirectory(state);
  await getShopDirectory(parseTableState({ f: 'direction:in:sell' }, shopsTable));
  expect(count).toHaveBeenCalledTimes(2);
  const size = entries.size;
  await getShopDirectory({ ...state, q: 'Bread' });
  await getShopDirectory({ ...state, q: 'Bread' });
  expect(count).toHaveBeenCalledTimes(4);
  expect(entries.size).toBe(size);
});
