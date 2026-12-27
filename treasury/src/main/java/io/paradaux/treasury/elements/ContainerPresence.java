package io.paradaux.treasury.elements;

import com.tac5studios.elementsvault.shop.ShopInfo;
import com.tac5studios.elementsvault.shop.ShopRegistry;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.server.ServerLifecycleHooks;

import java.util.List;
import java.util.function.Function;

/** Reads only resident chunks. A missing inventory capability says nothing about block removal. */
enum ContainerPresence {
    PRESENT, UNKNOWN, MISSING;

    boolean mayPublish(boolean previouslyActive) {
        return this == PRESENT || (this == UNKNOWN && previouslyActive);
    }

    static ContainerPresence inspect(ShopInfo shop, ShopRegistry registry) {
        // Plain server shops link arbitrary blocks. Elements only timestamps physical shops.
        if (shop.server() && shop.created() == null) return PRESENT;
        if (registry.containerReplaced(shop)) return MISSING;
        var server = ServerLifecycleHooks.getCurrentServer();
        if (server == null) return UNKNOWN;
        return inspectParts(shop.positions(), part -> {
            var level = server.getLevel(part.dimension());
            var pos = part.pos();
            if (level == null || level.isOutsideBuildHeight(pos)) return UNKNOWN;
            var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
            if (chunk == null) return UNKNOWN;
            var state = chunk.getBlockState(pos);
            if (state.is(Blocks.AIR) || state.is(Blocks.CAVE_AIR) || state.is(Blocks.VOID_AIR)) return MISSING;
            return state.hasBlockEntity() ? PRESENT : UNKNOWN;
        });
    }

    static <T> ContainerPresence inspectParts(List<T> parts, Function<T, ContainerPresence> probe) {
        if (parts.isEmpty()) return UNKNOWN;
        var result = PRESENT;
        for (T part : parts) {
            var state = probe.apply(part);
            if (state == MISSING) return MISSING;
            if (state == UNKNOWN) result = UNKNOWN;
        }
        return result;
    }
}
