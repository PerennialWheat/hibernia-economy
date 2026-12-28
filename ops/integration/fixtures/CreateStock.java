package hibernia.fixture;

import com.tac5studios.elementseconomy.shop.Shop;
import com.tac5studios.elementseconomy.shop.Shops;
import com.tac5studios.elementseconomy.shop.StockVaults;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Only installed in a disposable copy. Create requires a modded client, so bind the
 * real vault using the same Elements calls as /shop vault link and /shop vault add. */
@Mod("hibernia_stock_probe")
public final class CreateStock {
    private static final BlockPos BARREL = new BlockPos(33, 201, 34);
    private static final BlockPos VAULT = new BlockPos(37, 201, 34);
    private boolean ready;

    public CreateStock() {
        NeoForge.EVENT_BUS.addListener(this::tick);
    }

    private void tick(ServerTickEvent.Post event) {
        if (ready) return;
        var level = event.getServer().overworld();
        if (!level.isLoaded(VAULT) || !level.isLoaded(BARREL)) return;
        var block = level.getBlockState(VAULT).getBlock();
        if (!BuiltInRegistries.BLOCK.getKey(block).toString().equals("create:item_vault")) return;
        Shop shop = Shops.at(level, BARREL);
        if (shop == null) return;
        if (shop.vault == null) {
            if (!StockVaults.link(level, VAULT, shop.owner)) return;
            shop.vault = VAULT;
            Shops.save(shop);
            System.out.println("SMOKE_CREATE_LINKED");
        } else {
            if (!VAULT.equals(shop.vault) || !StockVaults.linked(shop)) return;
            System.out.println("SMOKE_CREATE_RESTORED");
        }
        ready = true;
    }
}
