---
title: Using shops
order: 5
description: Create a container shop with Elements commands, set buy and sell prices, and trade with other players even while offline.
---

# Using shops

An **Elements shop** is a chest, barrel or other supported container that buys and/or sells
items automatically. Once set up, other players trade with it through a chest menu and you get
paid (or stocked) even while you're offline. Sales settle through
[Treasury](/docs/reference/treasury).

## What you need

- A **container** — a chest, barrel or another supported storage block.
- The items you want to sell, or space to buy items into.
- The block must be somewhere you're allowed to create a shop (inside your claim if claim
  checking is on, and inside a WorldGuard region if the server gates shops).

## Create the shop

Look at the container and run:

```text
/shop create buy     # customers buy from you
/shop create sell    # customers sell to you
/shop create both    # both directions
```

The creation mode is only a starting point — in the owner screen each item row can have a buy
price, a sell price, or both. You can rename it with `/shop rename <name>` and open the owner
screen again later with `/shop manage` while looking at the container.

## Add items and set prices

Run `/shop manage` while looking at your shop.

- **BUY and BOTH shops** pick up item types already in the container (and linked stock vault)
  as unpriced rows.
- To add a specific item, hold it and click **Add items**, or shift-click it in your
  inventory.
- Click **Edit** on a row to open its pricing screen.

The pricing screen has separate controls:

| Control | What it means |
|---|---|
| **Buy price** | What a customer pays you. Clear it to stop selling that item. |
| **Sell price** | What you pay a customer. Clear it to stop buying that item. |
| **Bundle size** | How many items one price quote covers, e.g. 64. |
| **Daily limit** | Most one player may buy per day; `0` means no limit. |
| **Wanted** | How many more you will buy. New rows default to **Unlimited**; enter `-` for unlimited or a number to cap it. |
| **On/off** | Temporarily hide the row from customers. |

Enter `-` to clear a price side. If staff enabled free prices (`trades.allow_free_prices`),
enter `0` to make that side free.

> [!NOTE]
> If `trades.block_sell_above_buy` is on (the default), your sell price can't be higher than
> your buy price — that would let players buy from you and immediately sell back for a profit.

### Getting paid

Money moves straight between the customer and your account through Treasury. If you want the
shop to pay a company or government account instead of you, see
**[Shops for your firm](/docs/guides/chestshop-business)**. With the default settings, sales tax
is set by Treasury's `elements.tax-amount`; the owner receives the sale minus tax.

## Partial trades

A trade isn't all-or-nothing. With `trades.partial_fill` on, if a shop can't cover the whole
amount it serves **as much as it can** and charges or pays only for that amount:

- A customer tries to buy 64 items but the chest has only 12 left → they get **12** and pay for
  12.
- A customer wants 64 items but only has enough money for **20** → they get **20**.
- Someone tries to sell you 64 items but your chest has room for only **30** → you take **30**
  and pay for 30.

A side stops completely only when it hits zero — no stock, no room, no money, or no buyback
allowance left.

## Shopping at someone's shop

Right-click a shop container to open its customer screen. Each row with both prices appears
twice: once with a **Buy** button (you pay the shop) and once with a **Sell** button (the shop
pays you). Choose an amount, review the confirmation, and confirm. Closing the screen cancels.

If you can't afford the full amount, the partial-trade rule gives you as many items as your
balance covers. If stock, price, or access changes before you confirm, the trade is rejected —
open the shop again for a fresh quote.

## Finding shops with /find

Run `/find` while holding an item, or `/find <item>` with a readable potion/book name, registry
id, material name, alias or stored item key:

```text
/find
/find diamond
/find minecraft:diamond
/find create:andesite_alloy
/find Pot Healing
/find Bk Mending
```

The **Find Shops** menu opens:

- **Buy — cheapest**, **Buy — nearest** and **Sell — best price** apply the matching filters
  and sort and search immediately.
- **Fuzzy** includes similar item keys; matches that aren't the exact item show a glint.
- **Filters** limits results to Buy, Sell or Both shops, and whether empty/full shops appear.
- **Sorting** chooses up to eight attributes with Off/Ascending/Descending and a priority from
  0 to 100.
- **Search** runs the query.

Results are scoped to your current world. With the stock settings and no
`compass` command, left-click shows coordinates and right-click previews the
item. With a compass integration, the default actions request transit and GPS.
A blank right-click command opens the preview.
Staff can change these commands and the result icons/templates in
`config/treasury/find.yml` (including `shop-preview-scale` and `shop-preview-default-visibility`);
see the [Elements shops reference](/docs/reference/chestshop#find-chest-finder).

Sell offers the shop account cannot afford are hidden, so a shop that both buys and sells may
appear as BUY when its balance is too low to buy from you. A new search checks the balance
again.

## Selling custom items

Custom items from other mods trade just like vanilla ones. Hold the exact item when creating a
row or running `/find`; the item's registry id and data components are its identity. Two stacks
with different components (different enchantments, names or contents) are separate listings.

## Potions and enchanted books

Potions, enchanted books and other component-heavy items are ordinary items to Elements: their
stored components are their identity. You can hold the exact item for `/find`, or type a
readable name for plain potions and single-enchant books such as `Pot Healing`, `Spl Healing II`
or `Bk Mending` / `Bk Sharpness V`; `/find` then includes every stored item key that goes by
that name. Renamed potions and multi-enchant or over-levelled books stay separate listings.

## Check a shop

Look at a container and run `/shop manage` (owner) to see stock, prices and trade totals. Use
`/shop toggle visibility false` to hide a shop from `/find` and the Explorer, or
`/shop toggle hologram false` to hide the floating item/sign display above it. Customers can
hide all floating displays for themselves with `/shop toggle preview false`.

## Want the shop to pay your company or a government account?

A player shop normally pays the player who built it. To route sales to a **firm or government
account**, see **[Shops for your firm](/docs/guides/chestshop-business)**. Server shops can be
pointed at a government account with `/chestshop server-account <shop> <account>`.

## Where to go next

- Route sales to a business: **[Shops for your firm](/docs/guides/chestshop-business)**.
- Every shop command, permission and config key: the **[Elements shops reference](/docs/reference/chestshop)**.
- Server shop and WorldGuard settings: **[Shop configuration](/docs/admin/config-chestshop)**.
