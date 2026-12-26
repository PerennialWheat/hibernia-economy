-- Only NeoForge writes these identifiers. Existing and imported rows remain untouched.
ALTER TABLE chestshop_sale
    ADD COLUMN elements_trade_id BINARY(16) NULL,
    ADD UNIQUE KEY uq_elements_trade_id (elements_trade_id);

-- Each structural upsert replaces the token. Delayed stock writes cannot touch a replacement.
ALTER TABLE chestshop_shop
    ADD COLUMN stock_token BINARY(16) NULL,
    ADD UNIQUE KEY uq_elements_stock_token (stock_token);
