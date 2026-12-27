import { sql, type SqlBool } from 'kysely';

// Keep public listings and counts aligned with Treasury /find. Ownerless admin
// offers are valid. An unresolved reference is different from an absent one.
export const shopOwners = sql`
  LEFT JOIN firm f ON f.firm_id = s.shop_firm_id
  LEFT JOIN accounts a ON a.account_id = s.shop_account_id`;

export const publicShop = sql<SqlBool>`s.active = 1 AND s.visible = 1
  AND (s.shop_account_id IS NULL OR a.is_archived = 0)
  AND (s.shop_firm_id IS NULL OR f.is_archived = 0)`;
