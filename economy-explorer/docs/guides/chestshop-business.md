---
title: Shops for your firm
order: 6
description: Point an Elements shop at a business or government account so sales pay that account.
---

# Shops that pay your firm

By default an Elements shop pays the player who built it. If you run a
[business](/docs/guides/setting-up-a-business), you can point the shop at one of its accounts
so every sale pays the company and every buyback is funded by it.

## How account-owned shops work

Elements stores a shop's owner as an account UUID. Treasury's Elements backend maps:

- a player's UUID to their default wallet, including any active government redirect;
- a synthetic account UUID to a firm or government account in the ledger.

The shop's sale handler resolves that UUID when a trade settles, and the Explorer mirrors the
resolved `shop_account_type` and `shop_account_id` on the shop and sale rows.

## Transfer a shop to an account

Verify the numeric account ID and active status first. The shop integration represents
an account as `new UUID(0xC5B0000000000000L, accountId)`. For example, decimal ID
42 becomes `c5b00000-0000-0000-0000-00000000002a`. Use the actual account ID,
not the firm ID. This identity is for shop ownership only. It cannot be used
as an Elements player wallet. Confirm the new owner and a small test sale before
opening the shop to customers.

Staff with `economy.shop.others` can transfer a player shop to a supported owner UUID:

```text
/shop owner <account-uuid> <display name>
```

Look at the shop container first. The display name is optional; without it the UUID is shown.
For example, a firm's operating account can be set as the owner so sales and buybacks settle
against that account. The shop owner screen and `/shop manage` continue to work for staff with
`economy.shop.others`; the firm's own staff access is controlled by the permissions or
integration that grants that node.

For a government account, access also follows the `ChestShop.government.<name>` permission node
(or `ChestShop.government.*`). Server shops have no owner line; staff can point one at a live
government account with `/chestshop server-account <shop> <account>` and clear it with
`/chestshop server-account <shop> clear`. Government accounts listed in
`elements.government-shop-blocked-accounts` (system faucets/sinks such as `starting-balances`
and `GovernmentFines`) cannot own or back a shop.

Sales tax is collected from the receiving account according to Treasury's
`elements.tax-amount` (or `elements.server-tax-amount` for the shared admin/server account;
a per-shop assigned government account uses `elements.tax-amount`). The
`ChestShop.notax.buy` permission still exempts the initiating player.

> [!NOTE]
> Per-action permissions are being rolled out. Until the **Access** tab appears on your
> firm's page in Explorer, role commands refuse individual action names such as
> `chestshop.create`. Grant the `CHESTSHOP` bundle instead, which covers building,
> stocking and removing shops. See
> [Permissions and roles](/docs/concepts/permissions-and-roles#firm-roles).

## Running shops across several accounts

Because each shop points at one account UUID, you can split your operation however you like:

- A **Wages** account funding a shop that buys raw materials from players.
- A **Storefront** account collecting sales from your retail shops.
- A **Profit** account you sweep money into.

Create the accounts you need in your business, then transfer the relevant shops to each
account's UUID.

## Shop aliases

Elements shops are identified by their shop id and name, not by a sign alias. Business account
aliases belong to the Business plugin and do not change an Elements shop's owner; transfer the
shop with `/shop owner` instead.

## Where to go next

- Manage the money those shops collect: **[Business accounts](/docs/guides/business-accounts)**.
- Commands and permissions in full: the **[Elements shops reference](/docs/reference/chestshop)**.
