---
title: Shop configuration
order: 13
description: Elements shop trade rules, prices, server shops, Treasury settlement and WorldGuard settings.
---

# Shop configuration

Elements shops are configured by **Elements: Economy** (`config/elements_economy/`), with
settlement, `/find` and the shop registry owned by **Treasury** (`config/treasury/`). The old
ChestShop `plugins/ChestShop/config.yml` and sign files are not used.

> [!IMPORTANT]
> **Elements sets the trade rules; Treasury collects the tax.** Set `elements.tax-amount` and
> `elements.server-tax-amount` in `config/treasury/config.yml` (percentages; `5.0` = 5%). Both
> default to `0`. Treasury's `government.tax-income-account` selects the destination.

## Elements: Economy switches

Treasury always owns `/bal`, `/balance`, `/pay`, `/baltop`, `/eco` and starting
balances when installed. Changing `overlap_guard.force_on` cannot override that.
Keep `/economy` for the supply summary and its distinct Elements administration
subcommands. Use `/transactions` for posted money, including [item auctions](/docs/guides/auctions).

`config/elements_economy/features.toml` has master switches and per-feature children. A feature
turned off disables everything under it; switches marked `(restart)` need a server restart.

### Player shops

| Key | Default | What it does |
|---|---|---|
| `player_shops.enabled` | `true` | Turn player shops on or off. |
| `player_shops.create_buy` / `create_sell` / `create_both` | `true` | Allow `/shop create buy`, `sell` and `both`. |
| `player_shops.manage` / `rename` / `remove` | `true` | Allow owners to manage, rename and remove their shops. |
| `player_shops.protection` | `true` | Only the owner (or staff with `economy.shop.bypass`/`others`) can open or break a shop container. |
| `player_shops.daily_limits` | `true` | Owners can set a per-player daily purchase limit. |
| `player_shops.sale_alerts` | `true` | Tell owners when a shop makes a sale. |
| `player_shops.item_display` / `sign` | `true` | Show the floating item / text sign above shops. |
| `player_shops.claim_check` | `false` | Only allow shops inside the player's own claim (when a claim mod is installed). |
| `player_shops.rank_limits` | `true` | Limit shop count per rank. |

### Trade rules

| Key | Default | What it does |
|---|---|---|
| `trades.partial_fill` | `false` (shipped config often enables it) | Scale a trade down to what stock, space, funds or the shop's spending limit can cover. |
| `trades.block_sell_above_buy` | `true` | Reject a row whose sell price is higher than its buy price. **Keep on.** |
| `trades.allow_free_prices` | `false` | Allow a buy or sell price of `0`. Free trades move items with no ledger entry and no tax. |

### Server shops

| Key | Default | What it does |
|---|---|---|
| `server_shops.enabled` | `true` | Turn server shops on or off. |
| `server_shops.create` / `edit` / `delete` | `true` | Allow staff to create, edit and delete server shops. |
| `server_shops.open_command` | `true` | Allow `/shop open <name>`. |
| `server_shops.npc_hook` / `villager` / `block` | `true` | Allow server shops to open from NPCs, villagers or linked blocks. |
| `server_shops.stock_limits` | `false` | Enable sellable stock limits and refills. Buyback allowance (`wanted`) is separate and defaults to unlimited. |
| `server_shops.rank_prices` | `false` | Allow per-rank price overrides on either side. |

### Stock vaults and API

`stock_vaults.enabled`, `link`, `auto_restock`, `overflow_sales` and `restock_after_sale` control
Create item vaults linked to shops. `api.enabled`, `api.read`, `api.write`, `api.events`,
`api.external_backends` and `api.named_accounts` control the Elements: Vault registry, sale
hooks and account backend.

## Item auctions

In `features.toml` use `[auction_house]` for the master switch and individual actions.
Configure the tax percentage in `config/elements_economy/auction_house.toml` under
`[tax]` and enable `auction_house.sales_tax` in the feature file. Check
`economy.ah.notax` for exemptions. A retained cut is separate from Treasury
shop sales tax. Check outstanding bids and boxes before disabling access.

Staff can remove a listing with `/ah remove <id>`. Review the returned items
and the bidder's collection box. Use `/ah blacklist list` or hold the item for
`/ah blacklist add` and `/ah blacklist remove`. Use `/ah link block`,
`/ah link npc` or `/ah link villager` for an access point and `/ah unlink`
to remove the link. See [payment recovery](/docs/admin/financial-recovery)
if an action is suspended.

## Elements: Economy shop settings

`config/elements_economy/shops.toml`:

| Key | Default | What it does |
|---|---|---|
| `player_shops.default_limit` | `5` | Shops each player can own (`-1` = no limit). |
| `player_shops.rank_limits` | `[]` | Per-rank limits, e.g. `vip=10`. |
| `player_shops.create_fee` | `100` | Cost to create a shop when `create_fee` is enabled. |
| `player_shops.name_max_length` | `32` | Longest shop name. |
| `player_shops.use_distance` | `8` | How far a player can move from a shop before its screen closes. |
| `display.*` | — | Floating item/sign scale, cycle time, name/background and default preview visibility. |
| `items.excluded_item_attributes` | `[]` | Item components ignored when deciding whether two items are the same for shop trading, e.g. `minecraft:repair_cost` (or `repair-cost`). `repair_cost` lets anvil-combined items trade as their plain equivalents and share their readable `/find` shorthand. |
| `stock_vaults.vault_range` | `64` | Furthest linked shop from its vault. |
| `stock_vaults.restock_below` | `16` | Refill a shop item below this count. |
| `stock_vaults.restock_seconds` | `10` | Seconds between restock checks. |

## Treasury settings

`config/treasury/config.yml`, under `elements:`:

| Key | Default | What it does |
|---|---|---|
| `tax-amount` | `0` | Sales-tax percentage on player shop sales. |
| `server-tax-amount` | `0` | Sales-tax percentage on server shop sales. |
| `server-economy-account` | `""` | Account funding/receiving server shop trades (player name, government account name, `#<base36 id>`, `account:<id>` or a UUID). Empty uses the shared system account. |
| `server-economy-account-uuid` | `00000000-0000-0000-0000-000000000000` | UUID fallback when `server-economy-account` is set but does not resolve by name. |
| `system-account-name` | `ChestShop System` | Display name of the shared SYSTEM account. The account is identified by its fixed owner UUID, so renaming it renames the existing account instead of creating a new one. |
| `government-shop-blocked-accounts` | `[starting-balances, GovernmentFines, TreasuryIngest]` | Government accounts that can never own or back a shop (case-insensitive). Defaults apply even when the key is missing from an older config. |

Server shops (and container-backed admin shops marked with `/shop admin true`) can also be
assigned a live government account individually with
`/chestshop server-account <shop> <account>` or `/shop server-account <shop> <account>` (or `clear`); `<shop>` accepts the server shop id or
display name, or an admin container shop's name or id. The assignment is stored in
`elements_server_shop_account` and takes precedence over the configured server economy account.
An assigned government account behaves like a ChestShop `G:` shop (owner shown in `/find`,
government account named in the ledger memo, normal `tax-amount` rate, funds checked against the
account); an unassigned server shop uses the configured server economy account or the shared
SYSTEM admin shop and `server-tax-amount`. An assignment whose account is later archived or
blocked fails closed instead of falling back to SYSTEM. See
[Elements shops](/docs/reference/chestshop#server-shops) for permissions and settlement rules.

Treasury records every trade in `chestshop_sale` and keeps the live shop registry in
`chestshop_shop`; the Explorer reads those tables. Structural changes sync from Elements shop
events. Trades, refills, linked vault changes, guarded hopper inserts, tracked menu
closes and chunk loads queue stock refreshes. The Treasury key
`elements.stock-recovery-seconds` defaults to `300` (range 20 to 86400).
This sweep catches direct slot edits and automation that bypasses inventory hooks.
Unloaded shops retain their last observation. Missing loaded containers can suspend
a listing. Check both halves of a double chest before rebuilding anything.
Each shop row carries a deterministic `world_uuid` derived from the dimension key
(`UUID.nameUUIDFromBytes("elements_economy:dimension:" + dimensionKey)`), so two worlds with the
same legacy name never mix in `/find` or previews.

## /find presentation

`config/treasury/find.yml` controls result icons, names, lore, click commands,
`shop-preview-scale` (0 < scale <= 4) and `shop-preview-default-visibility`, and
`config/treasury/find-aliases.yml` maps typed aliases to item codes (importing a legacy
`config/ChestShopDatabase/item-code-groupings.yml` or `plugins/ChestShopDatabase/item-code-groupings.yml`
once when the new file does not exist). Both files are re-read when `/find` runs. `/find` also
resolves readable potion and single-enchant book names (`Pot Healing`, `Spl Healing II`,
`Bk Mending`, `Bk Sharpness V`) and searches every stored key for the same plain item. The
preview keys in `find.yml` are applied to Elements' display renderer; Elements' own
`display.item_scale` / `display.preview_default_visible` in `shops.toml` are the fallback when
Treasury is not driving the display. See the
[Elements shops reference](/docs/reference/chestshop#find-chest-finder) for every key and
placeholder.

## WorldGuard

When the WorldGuard NeoForge mod is installed, Treasury can gate shop creation and use:

```yaml
elements:
  worldguard:
    enabled: false          # gate shop creation on regions
    only-in-region: true    # require any non-global region
    use-flag: false         # require allow-shop: allow instead of just any region
    use-protection: true    # respect WorldGuard build / chest-access protection on shop use
```

With `enabled: true`, `only-in-region: true` requires a non-global region; set it to `false` to
allow shops outside regions while respecting `allow-shop: deny`. With `use-flag: true`, a region
must explicitly set `allow-shop: allow`; a missing region manager cannot grant it.
`use-protection: true` denies opening, trading, managing or breaking a shop when the player
lacks WorldGuard build or the relevant access flag there (`CHEST_ACCESS` for containers, `USE`
for non-container linked blocks); region bypass still works with either the Paper world-name
node (`worldguard.region.bypass.<world>`) or the NeoForge dimension-key node
(`worldguard.region.bypass.<namespace:path>`). Creation checks every block of a multi-block
shop. `%region-name%` in `find.yml` uses the highest-priority non-global region id. The
`allow-shop` flag is registered through WorldGuard's flag-registration event, and when
LuckPerms is installed Treasury installs a LuckPerms-backed region permission resolver so
bypass nodes, OP permissions and group-based region owners/members behave as on Paper. Shop
interactions are routed through Elements' access hook so denial messages use Treasury's
`SHOP »` messages rather than the WorldGuard port's generic message.

## Permissions

Elements nodes use the `economy.` prefix and go through NeoForge's permission API. The main
shop nodes are `economy.shop.create.buy`, `economy.shop.create.sell`,
`economy.shop.create.both`, `economy.shop.manage`, `economy.shop.rename`,
`economy.shop.remove`, `economy.shop.others`, `economy.shop.bypass`,
`economy.shop.admin`, `economy.shop.nolimit`, and `economy.servershop.use`/`create`/`edit`/`delete`.
`economy.shop.admin` gates `/shop admin <true|false>` (container-backed admin shops) and is
accepted alongside `economy.shop.others` for `/chestshop toggle`, `/chestshop server-account`
and `/shop server-account`.
`ChestShop.find` gates `/find`; `ChestShop.admin` gates admin compatibility commands such as
`/chestshop toggle` and `/chestshop server-account`; `ChestShop.government.<name>` (or
`ChestShop.government.*`) grants control of shops backed by that government account;
`ChestShop.notax.buy` exempts the initiating player from sales tax.

## Custom and modded items

Elements identifies items by registry id plus data components, so modded items and
component-bearing stacks trade without extra configuration. The Explorer's item icons support
vanilla textures out of the box and modded textures at `<namespace>/<path>.png` when
`ITEM_ICON_BASE` points at a mirror that serves them; see
[Service configuration](/docs/admin/config-services). No ChestShop `nexo.yml` or item-code
alias files are required for trading.
