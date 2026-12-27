---
title: Elements shops
order: 3
description: Container shops, pricing screens, server shops, /find and every /shop command.
---

# Elements shops

**Elements: Economy** provides automatic shops on containers. You create a shop on a chest,
barrel or other supported container with `/shop create`, set a **buy price** and/or a **sell
price** in the shop's pricing screen, and customers trade through a vanilla chest menu. Sales
settle through [Treasury](/docs/reference/treasury), so a shop can pay a player or a
[business account](/docs/guides/chestshop-business) even while the owner is offline.

This page is the full command, permission and configuration reference; for a walkthrough, see
**[Using shops](/docs/guides/chestshop-basics)**.

## Creating a shop

Look at a container and run one of:

```text
/shop create buy     # customers buy from the shop (the shop sells)
/shop create sell    # customers sell to the shop (the shop buys)
/shop create both    # both directions are available
```

The shop's creation mode is only the starting point. In the owner screen, each item row can
have a **buy price**, a **sell price**, or both. A shop's type shown to `/find` and the Explorer
is derived from its listed offers: BUY, SELL, or BOTH.

Only the container's owner (or staff with `economy.shop.others`) can manage it. Breaking a shop
container removes the shop; its till is paid to the owning account first.

## Prices and trade rules

The pricing screen for a row has separate controls for each side:

| Control | Meaning |
|---|---|
| **Buy price** | What a customer pays the shop. Leave it cleared to stop selling that item. |
| **Sell price** | What the shop pays a customer. Leave it cleared to stop buying that item. |
| **Bundle size** | How many items move per price quote (`per`). |
| **Daily limit** | Most one player may buy per day, `0` = none. |
| **Wanted** | Most items a shop will still buy. New SELL/BOTH rows default to **Unlimited**; enter `-` for unlimited or a number to cap it. |
| **On/off** | Temporarily hides the row from customers without deleting its prices. |

Prices are entered in the server's primary currency. Enter `-` to clear a side. Free prices are
disabled by default; when `trades.allow_free_prices` is on, entering `0` makes that side free.
A free trade moves items with no ledger entry and no tax.

### Partial trades

A trade isn't all-or-nothing. With `trades.partial_fill` on, if the shop can't cover the full
quantity, it serves **as much as it can** and charges or pays only for that amount: stock left
in the chest, free space, the customer's balance, or the shop account's spending limit. A side
stops only when it reaches zero.

### Anti-arbitrage guard

When `trades.block_sell_above_buy` is on (default), a row cannot have a sell price higher than
its buy price; that would let players buy and instantly sell back for a profit. The pricing
screen rejects the change.

### Shop account and tax

Paid trades move money between the customer and the shop's settlement account.
Player wallets follow active government redirects. Business and government shop
identities select the linked account. A free trade does not require a payment. Tax is configured in Treasury's `elements.tax-amount` and
`elements.server-tax-amount` (percentages; `0` by default) and is deducted from the money
recipient. The `ChestShop.notax.buy` permission exempts the initiating player. Server shops use
a per-shop assigned government account when one is set with
`/chestshop server-account <shop> <account>`, then `elements.server-economy-account` (with
`elements.server-economy-account-uuid` as fallback), otherwise the shared system account.
A per-shop government assignment behaves like a ChestShop `G:` shop: it uses the normal
`elements.tax-amount` rate and the government account's own balance; the configured server
economy account uses `elements.server-tax-amount`. A shared SYSTEM shop does not pay tax on customer purchases. Sales to that shop can tax the customer at the server rate. An assigned
account that is later archived or blocked fails closed instead of falling back to SYSTEM.
Government accounts listed in `elements.government-shop-blocked-accounts` (by default
`starting-balances`, `GovernmentFines` and `TreasuryIngest`) can never back a shop. Archived
shop accounts cannot trade and are excluded from shop spending power.

## Commands

| Command | What it does |
|---|---|
| `/shop create buy\|sell\|both` | Create a shop on the container you are looking at. |
| `/shop manage` | Open the owner screen for the shop you are looking at. |
| `/shop rename <name>` | Rename your shop. |
| `/shop remove` | Remove the shop (the container stays). |
| `/shop owner <uuid> [display name...]` | Staff: transfer a player shop to a supported owner UUID (including a firm/government account). An untouched default name follows the new owner; custom names are kept. |
| `/shop admin <true\|false>` | Staff with `economy.shop.admin`: turn the container shop you are looking at into an admin shop (unlimited stock and server-account payments), or back into a normal container shop. |
| `/shop vault link` | Register the Create stock vault you are looking at. |
| `/shop vault add` | Link the registered vault to the shop you are looking at. |
| `/shop vault remove` | Unlink the shop's vault. |
| `/shop toggle visibility <true\|false>` | Show or hide your shop in `/find` and the Explorer. |
| `/shop toggle hologram <true\|false>` | Show or hide the floating item display above your shop (the text sign stays). |
| `/shop toggle preview <true\|false>` | Show or hide floating item displays for yourself (the text sign stays). |
| `/find [item]` | Browse available offers or search directly. One shop can have several results. |
| `/find toggle visibility\|hologram\|preview <true\|false>` | Treasury's aliases for the display controls. |
| `/chestshop toggle visibility\|hologram\|preview <true\|false>` | Compatibility aliases for the `/shop toggle` controls. When Treasury is installed both command families share ownership rules and `SHOP »` messages; linked server shops can be toggled with `/chestshop toggle`. |
| `/shop server-account <shop> <account\|clear>` | Assign a government account or clear an assignment. Also available as `/chestshop server-account` and `/cs server-account`. |
| `/economy shop create buy\|sell\|both <name>` | Staff: create a server shop. |
| `/economy shop edit <name>` | Staff: open the server shop editor. |
| `/economy shop list` | Staff: list server shops. |
| `/economy shop delete <name>` | Staff: delete a server shop. |
| `/economy shop link <name> npc\|villager\|block` | Staff: make a server shop open from an NPC, villager or block. |
| `/economy shop unlink <name>` | Staff: remove a server shop link. |
| `/shop open <name>` | Open a server shop by name (when enabled). |

## Server shops

Server shops are staff-run, have no container and no till, and can be opened from a command,
an NPC, a generated villager or a linked block. Create one with
`/economy shop create buy|sell|both <name>` and add items in the editor (hold an item and click
the hopper, or shift-click from your inventory).

Each server shop row has independent buy and sell prices, bundle size, on/off state and
optional rank prices per side. With `server_shops.stock_limits` on, the **stock limit** caps the
items the server sells and refills on its timer; the **wanted** cap is the separate buyback
allowance and defaults to unlimited. With stock limits off, both sides are unlimited.

Server shops normally settle against the configured server economy account or the shared
`ChestShop System` SYSTEM account. To make one server shop pay from or into a government
account instead, run `/chestshop server-account <shop> <account>` (for example
`/chestshop server-account testserver TestDept`). The account must be a live, non-blocked
GOVERNMENT account; use `clear` to remove the assignment. Assigning or clearing an account
requires `ChestShop.admin`, `economy.shop.others`, OP, `ChestShop.government.*`, or (for
clearing) the permission for the currently assigned account. An assigned shop is recorded like
a ChestShop government-owned shop (`is_admin_shop = 0`, owner fields = the government account);
its `/find` owner name and ledger memo use the government account name. Unassigned server shops
remain admin shops (`is_admin_shop = 1`, owner `Admin Shop`). Linked server shops sync finite
stock limits to the registry and sale rows; unlimited server shops record stock as `NULL`.

## Admin container shops

A container shop can be explicitly marked as an **admin shop** by staff with `economy.shop.admin`
(or OP 2). Look at the container shop and run `/shop admin true`; `/shop admin false` returns it
to a normal container shop. The container stays the physical shop block, so its position is used
by `/find`, the Explorer, `/chestshop toggle`, WorldGuard checks and region flags, and container
protection still applies.

While admin mode is on:

- **Unlimited stock and space.** Customers can buy any quantity the shop lists (items are spawned
  for them) and sell any quantity the shop accepts (items are voided). The chest contents, stock
  vaults and hopper restocks are ignored; the chest can still be opened by staff as storage.
- **No till.** Existing till money is paid to the shop's Elements owner before admin mode turns on.
  The owner screen shows an admin-shop note instead of earnings/funds controls.
- **Server-account payments.** Trades follow the server shop account rules: a per-shop government
  account assigned with `/chestshop server-account` (or `/shop server-account`) `<shop name|id> <account>`, then
  `elements.server-economy-account` (and its UUID fallback), otherwise the shared SYSTEM account.
  Buying from players is limited only by the paying account's balance and overdraft rules (the
  shared SYSTEM account is unlimited). An assigned account behaves like a `G:` shop (normal
  `elements.tax-amount` and account name in `/find` and ledger memos); unassigned/configured
  server accounts use `elements.server-tax-amount` and show `Admin Shop`. An assigned account that
  is archived or blocked fails closed.
- **Registry and sales.** Trades are recorded like server shop sales. Unassigned admin container
  shops are recorded as admin shops (`is_admin_shop = 1`, owner `Admin Shop`); assigned ones record
  the government account as owner. Unlimited stock/capacity is stored as `NULL` in
  `chestshop_shop` and `chestshop_sale` (shown as unlimited/infinite in `/find`).
- **Management.** `/shop owner` only changes the Elements manager/display name for an admin
  container shop; account routing is controlled by `/chestshop server-account`. Row prices,
  bundle sizes, daily limits and wanted caps stay editable in the owner screen and survive
  switching admin mode off (which restores normal container stock).

## Permissions

Elements uses `economy.` permission nodes through NeoForge's permission API (LuckPerms, Nexus
ranks or plain OP levels when no permission mod is installed). The server shops use
`economy.servershop.*`; the old `ChestShop.find` node gates `/find`.

| Node | Default | Grants |
|---|---|---|
| `economy.shop.create.buy` | everyone | Create a BUY shop. |
| `economy.shop.create.sell` | everyone | Create a SELL shop. |
| `economy.shop.create.both` | everyone | Create a BOTH shop. |
| `economy.shop.manage` | everyone | Open the owner screen for your own shop. |
| `economy.shop.rename` | everyone | Rename your shop. |
| `economy.shop.remove` | everyone | Remove your shop. |
| `economy.shop.others` | staff | Manage/transfer any player shop. |
| `economy.shop.bypass` | staff | Open and break shop containers you don't own. |
| `economy.shop.admin` | staff | Mark a container shop as an admin shop with `/shop admin <true\|false>`; also accepted for `/chestshop toggle` and `/chestshop server-account`. |
| `economy.shop.nolimit` | staff | No shop-count limit. |
| `economy.servershop.create` / `.edit` / `.delete` | admin | Create, edit and delete server shops. |
| `economy.servershop.use` | everyone | Trade at server shops. |
| `ChestShop.find` | everyone | Use `/find`. |
| `ChestShop.admin` | op | Use admin shop controls such as `/chestshop toggle` and `/chestshop server-account`. |
| `ChestShop.government.<name>` | op | Run shops backed by that government account (including assigning it to a server shop); `ChestShop.government.*` grants all. |
| `ChestShop.notax.buy` | op | Exempt the initiating player from sales tax. |

## Ownership and account UUIDs

Elements does not require the shop owner to be an online player. A shop's `owner` is any
account UUID the economy backend can resolve. Treasury maps a player's UUID to their default wallet (including active redirects) and synthetic account UUIDs to firm/government accounts. The sale handler resolves the
owner to the right ledger account, and `/shop owner <uuid> [name]` (staff with
`economy.shop.others`) transfers a shop to such an account. If the shop still has its default
`<owner>'s shop` name, the transfer updates it to the new owner's name; a custom name is kept.
Staff can manage account-owned
shops through the same owner screens; `ShopSale` events carry the owning UUID and the
`shop_account_type`/`shop_account_id` fields are mirrored to the Explorer.

## Selling custom items

Elements identifies every item by its registry id plus its data components, so vanilla and
modded items trade the same way. The shop stores a stable item key and the serialized item
components; `/find` accepts a registry id (`minecraft:diamond`, `create:andesite_alloy`), a
Bukkit-style material name (`DIAMOND`), an alias from `find-aliases.yml`, or a stored shop
item key. Custom-named or component-bearing stacks are separate listings unless they share the
same item key.

## Modded items and textures

Modded items need no special syntax: hold the item for `/find` or pick it from the shop screen.
The Explorer shows vanilla textures and, when `ITEM_ICON_BASE` mirrors them, modded textures at
`<namespace>/<path>.png`; missing icons fall back to a lettered tile.

## Potions and enchanted books

Potions, enchanted books and other component-heavy items are ordinary items to Elements: their
stored components are part of their identity. For `/find`, plain potions and single-enchant
books also have readable names in the old ChestShop style: `Pot`/`Spl`/`Lin`/`Arr`, the effect,
then `Ext` or `II` for extended/strong variants (for example `Pot Healing`, `Spl Healing II`,
`Arr Swiftness Ext`), and `Bk`, the enchantment, then its level when it has more than one
(`Bk Mending`, `Bk Sharpness V`). Searching one of these names finds every stored item key whose
plain item goes by that name (for example books with and without an anvil repair cost). Renamed
potions and multi-enchant or over-levelled books stay separate listings. Sign syntax is not used
by Elements.

## /find chest finder

`/find` opens a vanilla chest-menu finder. With no argument it searches the item in your main
hand; `/find <item>` resolves a readable potion/book shorthand (`Pot Healing`, `Bk Mending`), a
registry id (`create:andesite_alloy`), a material name (`DIAMOND`), an alias or a stored item
key.

- **Main screen**: searched item preview, **Buy — cheapest**, **Buy — nearest**, **Sell — best
  price**, **Fuzzy** toggle, **Filters**, **Sorting**, **Search** and **Close**.
- **Filters**: Buy / Sell / Both shop types, show empty shops, show full shops. Save applies;
  Back discards.
- **Sorting**: eight attributes — Buy Price, Sell Price, Unit Buy Price, Unit Sell Price,
  Stock, Remaining Capacity, Quantity and Distance. Each has a direction (Off / Ascending /
  Descending) and a priority from 0 to 100; higher weights sort first, ties keep attribute
  order. Save applies; Back discards.
- **Results** show offers. Without a compass integration the stock left click shows coordinates and right click previews the item. With one installed, the default commands request transit and GPS.
  Previous/Next page, Back, and a summary item sit in the bottom row.
- **Preview**: the stored item in the middle slot; Back or closing returns to the same results
  page.

Search is scoped to your current dimension using the deterministic dimension UUID, so two
worlds with the same legacy name never mix. Results hide SELL offers the paying account cannot
afford (a BOTH shop then appears as BUY). Fuzzy matches on the item key are shown with an
enchantment glint.

### find.yml templates

`config/treasury/find.yml` controls icons, names, lore and click commands.
On a server without `compass`, the two stock commands below fall back to
coordinates on the left and an item preview on the right. A blank right-click
command opens the preview. Custom commands execute as the player.

```yaml
shop-icon-left-click-command: "compass transit <x> <y> <z>"
shop-icon-right-click-command: "compass <x> <y> <z>"
shop-preview-scale: 0.5
shop-preview-default-visibility: true

shop-template-buy:
  material: CHEST
  display-name: "<aqua>%owner%</aqua>"
  lore:
    - "Buy: %buy-price% (%buy-price-unit%/ea) | Sell: %sell-price% (%sell-price-unit%/ea)"
    - "Quantity: %quantity% | Stock: %stock% | Remaining capacity: %capacity%"
    - "%world%: %x%, %y%, %z%"
shop-template-sell: ...
shop-template-both: ...
```

Templates are selected by derived shop type (`buy`, `sell`, `both`). Supported placeholders are
`%owner%`, `%quantity%`, `%stock%`, `%capacity%`, `%buy-price%`, `%sell-price%`,
`%buy-price-unit%`, `%sell-price-unit%`, `%account-balance%`, `%affordable-batches%`,
`%affordable-items%`, `%distance%`, `%world%`, `%x%`, `%y%`, `%z%` and `%region-name%`.
Missing stock/capacity/distance shows `∞`; missing prices show `—`; prices are formatted as
`$0.00` (including free prices); unlimited funds or affordability show `Unlimited`.
`%account-balance%` is the shop account's spendable balance and
`%affordable-batches%`/`%affordable-items%` show how much that account can still buy from you.
When a result has a sell side (SELL or BOTH), account-balance and affordability lines are
appended automatically if custom lore omits them. Templates and values are parsed as
MiniMessage, with values escaped so names can't inject formatting or placeholders.

`shop-preview-scale` (0 < scale <= 4, default `0.5`) and
`shop-preview-default-visibility` (default `true`) control the floating item preview and the
default per-player preview preference. They override Elements' own
`display.item_scale` / `display.preview_default_visible` in
`config/elements_economy/shops.toml`, which remain the fallback when Treasury is absent.

Navigation commands run with the player's own permissions, only when the shop is in the same
world, with a leading `/` stripped and line breaks rejected. Both `find.yml` and
`find-aliases.yml` are re-read whenever `/find` opens a search.

### find-aliases.yml

`config/treasury/find-aliases.yml` maps typed aliases to item codes:

```yaml
groupings:
  - item-code: DIAMOND
    aliases: [diamonds, diamond_gem]
```

Aliases are case-insensitive and affect typed searches only; they do not change stored item
keys. When `find-aliases.yml` does not exist yet, a legacy
`config/ChestShopDatabase/item-code-groupings.yml` (or `plugins/ChestShopDatabase/item-code-groupings.yml`)
is imported once as the starting file. Invalid groupings or conflicting aliases stop loading with
an error and leave the original files untouched.

## WorldGuard companion

When WorldGuard NeoForge is installed, Treasury can gate shop creation and use through the
`allow-shop` region flag and standard region protection. Configure it in
`config/treasury/config.yml`:

```yaml
elements:
  worldguard:
    enabled: false          # gate shop creation on regions
    only-in-region: true    # require any non-global region
    use-flag: false         # require allow-shop: allow instead of just any region
    use-protection: true    # respect WorldGuard build / chest-access protection on shop use
```

With `enabled: true` and `use-flag: false`, `only-in-region: true` requires a region; set it to
`false` to allow shops outside regions while denying regions flagged `allow-shop: deny`. With
`use-flag: true`, a region must explicitly grant `allow-shop: allow`; a missing region manager
cannot grant it. `use-protection: true` denies opening, trading with, managing or breaking a
shop when the player lacks WorldGuard build or the relevant access flag at the shop block
(`CHEST_ACCESS` for containers, `USE` for non-container linked blocks; bypassing region
protection still works). Shop creation checks every block of a multi-block shop.
`%region-name%` in `find.yml` uses the highest-priority non-global region id at the shop,
breaking ties by alphabetical id. Shop interactions are decided and messaged through Elements'
access hook, so denials use Treasury's `SHOP »` messages.

The `allow-shop` flag is registered through WorldGuard's flag-registration event. When LuckPerms
is installed, Treasury also installs a WorldGuard region permission resolver backed by LuckPerms,
so bypass nodes (`worldguard.region.bypass.<world>` or the port's
`worldguard.region.bypass.<namespace:path>`, and `worldguard.build.*`), OP permissions and
group-based region owners/members work as on Paper; without LuckPerms WorldGuard's default
resolver stays in place.

## Legacy command compatibility

`/chestshop toggle visibility|hologram|preview <true|false>` remains as an alias for the same
shop display controls. Other old ChestShop sign commands and sign syntax are not part of
Elements.
