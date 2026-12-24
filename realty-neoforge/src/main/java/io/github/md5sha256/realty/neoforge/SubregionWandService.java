package io.github.md5sha256.realty.neoforge;

import com.sk89q.worldedit.math.BlockVector2;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.neoforge.NeoForgeAdapter;
import com.sk89q.worldedit.regions.CuboidRegion;
import com.sk89q.worldedit.regions.Polygonal2DRegion;
import com.sk89q.worldedit.regions.Region;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Holds each player's in-progress subregion wand selection (footprint points plus an optional
 * vertical span) and creates the wand item. Main thread only.
 */
public final class SubregionWandService {

    public static final String WAND_NAME = "Realty Subregion Wand";

    public static final class Selection {
        private final ServerLevel level;
        private final List<BlockVector3> points = new ArrayList<>();
        private Integer floorY;
        private Integer ceilingY;

        Selection(@NotNull ServerLevel level) {
            this.level = level;
        }

        public @NotNull ServerLevel level() {
            return level;
        }

        public @NotNull List<BlockVector3> points() {
            return List.copyOf(points);
        }

        public int size() {
            return points.size();
        }

        public boolean isComplete() {
            return points.size() >= 2;
        }

        public boolean isPolygon() {
            return points.size() >= 3;
        }

        void addPoint(@NotNull BlockVector3 point) {
            points.add(point);
        }

        boolean removeLastPoint() {
            if (points.isEmpty()) {
                return false;
            }
            points.remove(points.size() - 1);
            return true;
        }

        public int minPointY() {
            int min = Integer.MAX_VALUE;
            for (BlockVector3 point : points) {
                min = Math.min(min, point.y());
            }
            return min == Integer.MAX_VALUE ? 0 : min;
        }

        public int maxPointY() {
            int max = Integer.MIN_VALUE;
            for (BlockVector3 point : points) {
                max = Math.max(max, point.y());
            }
            return max == Integer.MIN_VALUE ? 0 : max;
        }

        /** Builds the WorldEdit selection with the given vertical span. */
        public @NotNull Region toRegion(int floor, int ceiling) {
            int minY = Math.min(floor, ceiling);
            int maxY = Math.max(floor, ceiling);
            com.sk89q.worldedit.world.World weWorld = NeoForgeAdapter.adapt(level);
            if (points.size() == 2) {
                BlockVector3 a = points.get(0);
                BlockVector3 b = points.get(1);
                BlockVector3 min = BlockVector3.at(Math.min(a.x(), b.x()), minY, Math.min(a.z(), b.z()));
                BlockVector3 max = BlockVector3.at(Math.max(a.x(), b.x()), maxY, Math.max(a.z(), b.z()));
                return new CuboidRegion(weWorld, min, max);
            }
            List<BlockVector2> footprint = new ArrayList<>(points.size());
            for (BlockVector3 point : points) {
                footprint.add(BlockVector2.at(point.x(), point.z()));
            }
            return new Polygonal2DRegion(weWorld, footprint, minY, maxY);
        }
    }

    private final Map<UUID, Selection> selections = new HashMap<>();

    public @NotNull ItemStack createWand() {
        ItemStack stack = new ItemStack(Items.GOLDEN_AXE);
        stack.set(DataComponents.CUSTOM_NAME, Component.literal(WAND_NAME).withStyle(ChatFormatting.GOLD));
        return stack;
    }

    public boolean isWand(@Nullable ItemStack stack) {
        return stack != null && stack.is(Items.GOLDEN_AXE)
                && WAND_NAME.equals(stack.getHoverName().getString());
    }

    public @NotNull Selection addPoint(@NotNull UUID playerId, @NotNull ServerLevel level, @NotNull BlockVector3 point) {
        Selection selection = selections.get(playerId);
        if (selection == null || selection.level() != level) {
            selection = new Selection(level);
            selections.put(playerId, selection);
        }
        selection.addPoint(point);
        return selection;
    }

    public @Nullable Selection removeLastPoint(@NotNull UUID playerId) {
        Selection selection = selections.get(playerId);
        if (selection == null || !selection.removeLastPoint()) {
            return null;
        }
        return selection;
    }

    public @Nullable Selection get(@NotNull UUID playerId) {
        return selections.get(playerId);
    }

    public void clear(@NotNull UUID playerId) {
        selections.remove(playerId);
    }
}
