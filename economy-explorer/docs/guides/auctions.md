---
title: Trading at auction
order: 18
description: List items, bid, collect refunds and check the Treasury ledger on NeoForge.
---

# Trading at auction

Use `/ah` for **items**. For land, use [Realty auctions](/docs/reference/realty#auctions).
A server can disable the item auction house or individual actions.

## List your items

1. Hold the stack you want to sell. Put aside any items you want to keep before opening `/ah sell`.
2. Choose **Buy now** or **Auction**. Check the listing duration and click the price to edit it.
3. For **Buy now**, enter the price per item. Three diamonds at $4 each cost the buyer $12.
   For **Auction**, enter the opening bid for the whole lot. A $5 opening bid covers all three.
4. Review the listing and select **List it**. Use `/ah listings` to check your listings.
   You cannot cancel an auction after someone bids.

## Buy or bid

Open `/ah`, choose a listing and review the confirmation. Leave room for the full stack.
Confirm before the listing ends. An open menu does not reserve the item or extend
the deadline. If several auctions end together, winning items may take a few
seconds to appear in the collection box.

A bid holds the full amount immediately. If you raise your own bid, you need enough
for the new bid before collecting the old one. An outbid amount goes to your
collection box. Losing an auction does not automatically put the credit back in `/bal`.

## Collect and check payment

Click **Collection box** to take an individual entry or run `/ah collect` to collect
available money and items that fit. A winning bidder collects the lot after expiry.
The seller collects proceeds after any auction tax. For example, at 5% a $3 sale
leaves $2.85. Your server's rate and exemptions may differ.

Use `/transactions` for Treasury payments. The bid and its later refund have separate
transaction IDs. Moving credit into the box does not itself deposit it into your wallet.
One collection can include multiple credits. Keep the listing ID, amount, time and
transaction number if you need help. If the server requests administrator review,
stop and report it before trying to pay again.
