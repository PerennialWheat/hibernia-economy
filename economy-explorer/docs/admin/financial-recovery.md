---
title: Investigate a missing payment
order: 28
description: Trace shop deliveries, item auction receipts and outstanding credits on NeoForge.
---

# Investigate a missing payment

Record the player UUID, listing or trade ID, amount, direction, approximate time
and any `/transactions` IDs. Check the account that actually paid, including
[wallet redirects](/docs/admin/account-redirects) and server-shop assignments.
Keep the affected trade closed during investigation. Back up the ledger, world,
player data, Elements store and journals together before making changes.

## Container and server shops

1. As a level 4 operator with `treasury.admin.deliveries`, use `/shop deliveries`
   or `/shop deliveries list 1`. Use `/shop deliveries inspect <uuid>` for details.
   Only records loaded at startup are eligible for resolution. The same subcommands are available under `/chestshop deliveries` and `/cs deliveries`.
2. Match the trade UUID to `chestshop_sale.elements_trade_id`. Verify both postings,
   the separate tax leg if applicable, saved customer inventory, shop stock and
   linked storage. A free trade can have a sale row without a ledger payment.
3. Follow the [operator review procedure](https://github.com/PerennialWheat/hibernia-economy/blob/neoforge/NEOFORGE.md#operator-review).
   Only after independently reconciling the delivery, use
   `/shop deliveries resolve <uuid> paid reconciled` or replace `paid` with
   `unpaid` for a verified nonpayment. This archives the decision and releases
   the hold. It does not move items, refund money or repeat the transaction.

## Item auctions

A suspended auction uses a separate journal. Stop the server. Preserve
the entire `elements_economy/auction-audit/` directory with the stopped world,
player files, Elements store and database. For `list` or `withdraw` in
`pending.json`, check `inventory.jsonl`, the saved player, and the listing
deposit or previous box contents. These actions move items only. Never
replay an uncertain transfer. A mixed collection pays money separately.

For financial operations, check `receipts.jsonl`.
Match the operation UUID, actor, listing and amount to the Treasury posting
and check both the bid and collection box. A posted debit alone cannot prove
delivery. Check previous bids and box credits before deciding whether money
is missing. Keep ambiguous cases suspended.

For a matched MariaDB snapshot and the default JSON store, run the read-only
check from the economy checkout with a private client option file.

```sh
python ops/audit-elements.py /backup/elements_economy -- mariadb --defaults-extra-file=/private/audit.cnf treasury
```

Review missing collections, pre-journal balances, outstanding tills, unmatched
sales, tax differences and unexplained escrow separately. The shared SYSTEM
balance includes other shop activity. Balanced postings do not prove that
every intended payout happened. Follow the
[auction recovery procedure](https://github.com/PerennialWheat/hibernia-economy/blob/neoforge/NEOFORGE-DEPLOY.md#auction-recovery)
before reopening. Do not edit ledger history or replay an uncertain payment.
