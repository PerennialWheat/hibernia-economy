-- Per-shop Treasury account assignments for Elements server shops (the government-account
-- equivalent of ChestShop's G: shop owner). A server shop with no row routes to the configured
-- server economy account, or the shared SYSTEM account when none is configured.
CREATE TABLE elements_server_shop_account (
    shop_id    VARCHAR(190) NOT NULL,
    account_id INT UNSIGNED NOT NULL,
    updated_at TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (shop_id),
    KEY idx_elements_server_shop_account (account_id),
    CONSTRAINT fk_elements_server_shop_account
        FOREIGN KEY (account_id) REFERENCES accounts (account_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
