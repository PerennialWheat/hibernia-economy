package io.paradaux.treasury.find;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.EnumMap;
import java.util.List;

/** The /find sorting screen. Direction and priority edit a draft; Save applies it, Back discards it. */
final class FindSortMenu extends FindMenu {

    private static final int PER_PAGE = 5;

    private static final class Draft {
        SortDirection direction;
        int weight;

        Draft(SortDirection direction, int weight) {
            this.direction = direction;
            this.weight = weight;
        }
    }

    private final ServerPlayer player;
    private final FindState state;
    private final FindController controller;
    private final EnumMap<ShopAttribute, Draft> draft = new EnumMap<>(ShopAttribute.class);
    private int page;

    FindSortMenu(ServerPlayer player, FindState state, FindController controller) {
        super(6, controller.text("find.sort.title"));
        this.player = player;
        this.state = state;
        this.controller = controller;
        for (ShopAttribute attr : ShopAttribute.values()) {
            FindState.SortMeta meta = state.sortMeta(attr);
            draft.put(attr, meta == null ? new Draft(null, 0) : new Draft(meta.direction(), meta.weight()));
        }
    }

    private static Item attributeIcon(ShopAttribute attr) {
        return switch (attr) {
            case BUY_PRICE -> Items.GOLD_INGOT;
            case SELL_PRICE -> Items.EMERALD;
            case UNIT_BUY_PRICE -> Items.GOLD_NUGGET;
            case UNIT_SELL_PRICE -> Items.EMERALD;
            case STOCK -> Items.CHEST;
            case REMAINING_CAPACITY -> Items.HOPPER;
            case QUANTITY -> Items.PAPER;
            case DISTANCE -> Items.COMPASS;
        };
    }

    @Override
    protected void draw() {
        fill(FindIcons.filler());
        ShopAttribute[] attrs = ShopAttribute.values();
        int pages = Math.max(1, (attrs.length + PER_PAGE - 1) / PER_PAGE);
        page = Math.max(0, Math.min(page, pages - 1));
        int start = page * PER_PAGE;
        for (int i = 0; i < PER_PAGE && start + i < attrs.length; i++) {
            ShopAttribute attr = attrs[start + i];
            Draft d = draft.get(attr);
            int row = i + (PER_PAGE - Math.min(PER_PAGE, attrs.length - start)) / 2;

            // Four controls spread symmetrically around the center column (1, 3, 5, 7).
            set(row, 1, FindIcons.named(attributeIcon(attr), controller.menuText(attr.displayName())));
            set(row, 3, directionButton(attr, d));
            set(row, 5, priorityButton(attr, d));
            set(row, 7, FindButton.of(FindIcons.named(Items.BARRIER, controller.menuText("find.sort.reset")),
                    (p, click) -> {
                        d.direction = null;
                        d.weight = 0;
                        refresh();
                    }));
        }

        if (page > 0) {
            set(45, FindButton.of(FindIcons.named(Items.ARROW, controller.menuText("find.button.prev")),
                    (p, click) -> {
                        page--;
                        refresh();
                    }));
        }
        set(50, FindButton.of(FindIcons.named(Items.LIME_CONCRETE, controller.menuText("find.button.save")),
                (p, click) -> {
                    for (ShopAttribute attr : ShopAttribute.values()) {
                        Draft d = draft.get(attr);
                        if (d.direction == null) state.deselect(attr);
                        else state.select(attr, d.direction, d.weight);
                    }
                    controller.openMain(p, state);
                }));
        set(49, FindIcons.named(Items.PAPER, controller.menuText("find.sort.page", "page", page + 1, "pages", pages)));
        set(48, FindButton.of(FindIcons.named(Items.ARROW, controller.menuText("find.button.back")),
                (p, click) -> controller.openMain(p, state)));
        if (page < pages - 1) {
            set(53, FindButton.of(FindIcons.named(Items.ARROW, controller.menuText("find.button.next")),
                    (p, click) -> {
                        page++;
                        refresh();
                    }));
        }
    }

    private FindButton directionButton(ShopAttribute attr, Draft d) {
        Item icon = d.direction == null ? Items.GRAY_DYE
                : d.direction == SortDirection.ASCENDING ? Items.LIME_DYE : Items.RED_DYE;
        String key = d.direction == null ? "find.sort.off"
                : d.direction == SortDirection.ASCENDING ? "find.sort.asc" : "find.sort.desc";
        ItemStack stack = FindIcons.named(icon, controller.menuText("find.sort.direction", "value", controller.plain(key)));
        return FindButton.of(stack, (p, click) -> {
            d.direction = nextDirection(d.direction, click.isRight());
            refresh();
        });
    }

    private static SortDirection nextDirection(SortDirection current, boolean backward) {
        if (!backward) {
            if (current == null) return SortDirection.ASCENDING;
            if (current == SortDirection.ASCENDING) return SortDirection.DESCENDING;
            return null;
        }
        if (current == null) return SortDirection.DESCENDING;
        if (current == SortDirection.DESCENDING) return SortDirection.ASCENDING;
        return null;
    }

    private FindButton priorityButton(ShopAttribute attr, Draft d) {
        ItemStack stack = FindIcons.named(Items.CLOCK,
                controller.menuText("find.sort.priority", "attr", attr.displayName()),
                List.of(controller.menuText("find.sort.weight", "weight", d.weight),
                        controller.menuText("find.sort.priority-hint")));
        return FindButton.of(stack, (p, click) -> {
            int step = click.isShift() ? 10 : 5;
            int delta = click.isRight() ? -step : step;
            d.weight = Math.max(0, Math.min(100, d.weight + delta));
            refresh();
        });
    }
}
