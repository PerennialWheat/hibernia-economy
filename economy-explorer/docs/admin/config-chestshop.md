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
| `system-account-name` | `ChestShop System` | Display name of the shared SYSTEM account. |
| `allow-free-prices` | `false` | Mirror of `trades.allow_free_prices`: syncs zero-price offers and shows them in `/find`. |
| `government-shop-blocked-accounts` | `[starting-balances, GovernmentFines, TreasuryIngest]` | Government accounts that can never own or back a shop (case-insensitive). |

Server shops can also be assigned a live government account individually with
`/chestshop server-account <shop> <account>` (or `clear`); the assignment is stored in
`elements_server_shop_account` and takes precedence over the configured server economy account.
See [Elements shops](/docs/reference/chestshop#server-shops) for permissions and settlement rules.

Treasury records every trade in `chestshop_sale` and keeps the live shop registry in
`chestshop_shop`; the Explorer reads those tables. Each shop row carries a deterministic
`world_uuid` derived from the dimension key (`UUID.nameUUIDFromBytes("elements_economy:dimension:" +
dimensionKey)`), so two worlds with the same legacy name never mix in `/find` or previews.

## /find presentation

`config/treasury/find.yml` controls result icons, names, lore and click commands, and
`config/treasury/find-aliases.yml` maps typed aliases to item codes (importing a legacy
`config/ChestShopDatabase/item-code-groupings.yml` once when the new file does not exist). Both
files are re-read when `/find` runs. `/find` also resolves readable potion and single-enchant
book names (`Pot Healing`, `Spl Healing II`, `Bk Mending`, `Bk Sharpness V`) and searches every
stored key for the same plain item. Floating display scale and default preview visibility are
Elements settings in `config/elements_economy/shops.toml` (`display.item_scale`,
`display.preview_default_visible`). See the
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
lacks WorldGuard build or chest-access permission there; region bypass still works.
`%region-name%` in `find.yml` uses the highest-priority non-global region id. The `allow-shop`
flag is registered through WorldGuard's flag-registration event, and when LuckPerms is installed
Treasury installs a LuckPerms-backed region permission resolver so bypass nodes, OP permissions
and group-based region owners/members behave as on Paper.

## Permissions

Elements nodes use the `economy.` prefix and go through NeoForge's permission API. The main
shop nodes are `economy.shop.create.buy`, `economy.shop.create.sell`,
`economy.shop.create.both`, `economy.shop.manage`, `economy.shop.rename`,
`economy.shop.remove`, `economy.shop.others`, `economy.shop.bypass`,
`economy.shop.nolimit`, and `economy.servershop.use`/`create`/`edit`/`delete`.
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
