import { EntityLink } from '@democracycraft/design-system/next';
import { Player } from '@/components/Player';
import { firmHref, previewHref } from '@/lib/entityLinks';
import type { MarketShopRow } from '@/lib/sql/market';

/** Who runs a shop: an admin shop, a firm (linked), a government account, or a player (linked, with head). */
export function ShopOwner({ shop }: { shop: Pick<MarketShopRow, 'admin_shop' | 'shop_account_type' | 'shop_firm_id' | 'owner_name' | 'shop_owner_uuid'> }) {
  if (shop.admin_shop && !shop.shop_firm_id && shop.shop_account_type !== 'GOVERNMENT') {
    return <span className="muted">Admin shop</span>;
  }
  if (shop.shop_firm_id) {
    return shop.owner_name
      ? <EntityLink kind="firm" href={firmHref(shop.owner_name)} name={shop.owner_name} preview={previewHref('firm', shop.shop_firm_id)} />
      : <span>Firm #{shop.shop_firm_id}</span>;
  }
  if (shop.shop_account_type === 'GOVERNMENT') {
    return <span>{shop.owner_name ?? 'Government shop'}</span>;
  }
  if (shop.shop_account_type === 'BUSINESS' && shop.owner_name) {
    return <span>{shop.owner_name}</span>;
  }
  return <Player name={shop.owner_name} uuid={shop.shop_owner_uuid} />;
}
