import { describe, it, expect, afterEach, vi } from 'vitest';
import { itemIconUrl } from '@/lib/itemIcon';

afterEach(() => vi.unstubAllEnvs());

describe('itemIconUrl', () => {
  it('maps a Bukkit material to a lowercased texture url', () => {
    expect(itemIconUrl('DIAMOND_SWORD')).toBe('https://static.minecraftitemids.com/64/diamond_sword.png');
    expect(itemIconUrl('GRASS_BLOCK')).toBe('https://static.minecraftitemids.com/64/grass_block.png');
  });

  it('keeps the base texture for custom variants of vanilla items', () => {
    expect(itemIconUrl('DIAMOND', 1)).toBe('https://static.minecraftitemids.com/64/diamond.png');
    expect(itemIconUrl('DIAMOND_SWORD#a1b2c3')).toBe('https://static.minecraftitemids.com/64/diamond_sword.png');
  });

  it('maps modded item ids to namespace/path textures', () => {
    expect(itemIconUrl('create:andesite_alloy', 1)).toBe('https://static.minecraftitemids.com/64/create/andesite_alloy.png');
    expect(itemIconUrl('minecraft:diamond_sword')).toBe('https://static.minecraftitemids.com/64/diamond_sword.png');
    expect(itemIconUrl('create:andesite_alloy#deadbeef')).toBe('https://static.minecraftitemids.com/64/create/andesite_alloy.png');
  });

  it('returns null for missing or malformed materials', () => {
    expect(itemIconUrl(null)).toBeNull();
    expect(itemIconUrl(undefined)).toBeNull();
    expect(itemIconUrl('has space')).toBeNull();
    expect(itemIconUrl('bad:id!')).toBeNull();
    expect(itemIconUrl('mod:../secret')).toBeNull();
  });

  it('honours the ITEM_ICON_BASE override and normalises the trailing slash', () => {
    vi.stubEnv('ITEM_ICON_BASE', 'https://cdn.example/sprites'); // no trailing slash
    expect(itemIconUrl('STONE')).toBe('https://cdn.example/sprites/stone.png');
    expect(itemIconUrl('create:andesite_alloy')).toBe('https://cdn.example/sprites/create/andesite_alloy.png');
  });
  it.each(['http://cdn.example/icons', '//cdn.example/icons', 'https://user:pass@cdn.example/icons', 'javascript:alert(1)', 'https://cdn.example/icons?x=1', 'https://cdn.example/icons#x'])('falls back for an unsafe mirror (%s)', (base) => {
    vi.stubEnv('ITEM_ICON_BASE', base);
    expect(itemIconUrl('STONE')).toBe('https://static.minecraftitemids.com/64/stone.png');
  });

});
