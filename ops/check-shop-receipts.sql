-- V73+ Elements receipts. Match by UUID, never by adjacent transaction IDs or time.
SELECT 'issue', 'shop settlement evidence', s.sale_id
FROM chestshop_sale s
LEFT JOIN ledger_txns p ON p.client_dedup_key =
    UNHEX(SHA2(CONCAT('chestshop:settle:', LOWER(bin_to_uuid(s.elements_trade_id))), 256))
LEFT JOIN ledger_postings seller ON seller.txn_id = p.txn_id AND seller.amount > 0
LEFT JOIN ledger_txns t ON t.client_dedup_key =
    UNHEX(SHA2(CONCAT('chestshop:tax:', LOWER(bin_to_uuid(s.elements_trade_id))), 256))
LEFT JOIN ledger_postings debit ON debit.txn_id = t.txn_id AND debit.account_id = seller.account_id
WHERE s.elements_trade_id IS NOT NULL AND (
    (s.total_price > 0 AND (p.txn_id IS NULL OR NOT (p.txn_id <=> s.txn_id)
        OR NOT (p.plugin_system <=> 'ChestShop') OR NOT (seller.amount <=> s.total_price)))
    OR (s.total_price = 0 AND (p.txn_id IS NOT NULL OR s.tax_amount <> 0))
    OR (s.tax_amount = 0 AND t.txn_id IS NOT NULL)
    OR (s.tax_amount > 0 AND (NOT (debit.amount <=> -s.tax_amount)
        OR NOT (t.plugin_system <=> 'ChestShop') OR NOT (t.tax_kind <=> 'sales')))
    OR s.tax_amount < 0
);
