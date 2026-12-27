// Resolves a Minecraft item identifier to an item-texture URL.
//
// Vanilla materials arrive either as Bukkit-style names ("DIAMOND_SWORD") or as
// namespaced ids ("minecraft:diamond_sword"); both map to <id>.png on the icon
// host. Modded items ("create:andesite_alloy") map to <namespace>/<path>.png so
// a self-hosted ITEM_ICON_BASE mirror can serve modded textures beside vanilla
// ones. Custom/component variants keep their base item's texture; unknown or
// malformed identifiers return null and the UI shows a neutral fallback.
//
// Base host is configurable via ITEM_ICON_BASE (e.g. to point at a self-hosted
// sprite mirror); defaults to the public minecraftitemids 64px renders.
export const DEFAULT_BASE = 'https://static.minecraftitemids.com/64/';

/** Only HTTPS, credential-free mirrors are trusted; bad config uses the default. */
export function itemIconBase(configured: string | undefined = process.env.ITEM_ICON_BASE): URL {
  try {
    const base = new URL(configured || DEFAULT_BASE);
    if (base.protocol === 'https:' && !base.username && !base.password && !base.search && !base.hash) {
      base.pathname = base.pathname.replace(/\/?$/, '/');
      return base;
    }
  } catch { /* Fall back to the public mirror. */ }
  return new URL(DEFAULT_BASE);
}

export function itemIconUrl(material: string | null | undefined, _itemCustom?: number): string | null {
  // Preserve the upstream call signature. Component variants share the base texture.
  void _itemCustom;
  if (!material) return null;
  let id = material.toLowerCase().trim();
  const hash = id.indexOf('#');
  if (hash >= 0) id = id.slice(0, hash);
  if (!id) return null;
  let path: string;
  if (id.includes(':')) {
    const [namespace, ...rest] = id.split(':');
    const name = rest.join(':');
    if (!namespace || !name || !/^[a-z0-9_.-]+$/.test(namespace) || !/^[a-z0-9_./-]+$/.test(name) || name.includes('..')) return null;
    path = namespace === 'minecraft' ? `${name}.png` : `${namespace}/${name}.png`;
  } else {
    if (!/^[a-z0-9_]+$/.test(id)) return null;
    path = `${id}.png`;
  }
  return `${itemIconBase().href}${path}`;
}
