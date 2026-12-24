-- Elements shops can list several offers on one container block. Keep one row per shop offer
-- (item) instead of one row per location, and widen material for modded registry ids.
ALTER TABLE chestshop_shop
    DROP INDEX uq_shop_location,
    ADD UNIQUE KEY uq_shop_offer (world, sign_x, sign_y, sign_z, item_key),
    MODIFY COLUMN material VARCHAR(190) NOT NULL;

ALTER TABLE chestshop_sale
    MODIFY COLUMN material VARCHAR(190) NOT NULL;
