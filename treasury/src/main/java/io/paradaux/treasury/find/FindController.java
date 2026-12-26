package io.paradaux.treasury.find;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import io.paradaux.hibernia.framework.i18n.Message;
import io.paradaux.hibernia.framework.platform.MinecraftText;
import io.paradaux.treasury.elements.ShopMessages;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/** Owns the /find flow: opens screens and runs async searches, reopening results on the server thread. */
@Singleton
public final class FindController {

    private static final Logger log = LoggerFactory.getLogger(FindController.class);

    private final FindSearchService finder;
    private final FindPresentation presentation;
    private final FindAliases aliases;
    private final Message message;
    private final AtomicLong searchIds = new AtomicLong();
    private final Map<UUID, Long> latestSearch = new ConcurrentHashMap<>();

    @Inject
    public FindController(FindSearchService finder, FindPresentation presentation, FindAliases aliases, Message message) {
        this.finder = finder;
        this.presentation = presentation;
        this.aliases = aliases;
        this.message = message;
    }

    public FindSearchService finder() {
        return finder;
    }

    public FindPresentation presentation() {
        return presentation;
    }

    public FindAliases aliases() {
        return aliases;
    }

    Component text(String key, Object... pairs) {
        return MinecraftText.toMinecraft(message.componentOr(key, FindMessages.fallback(key),
                ShopMessages.withPrefix(message, key, pairs)));
    }

    Component menuText(String key, Object... pairs) {
        return FindIcons.plain(text(key, pairs));
    }

    String plain(String key, Object... pairs) {
        return text(key, pairs).getString();
    }

    public void send(ServerPlayer player, String key, Object... pairs) {
        Component message = text(key, pairs);
        if (!message.getString().isEmpty()) player.sendSystemMessage(message);
    }

    public void cancelPending(ServerPlayer player) {
        latestSearch.remove(player.getUUID());
    }

    public <T> void prepare(ServerPlayer player, java.util.function.Supplier<T> read,
                            java.util.function.Consumer<T> apply) {
        long searchId = searchIds.incrementAndGet();
        UUID id = player.getUUID();
        latestSearch.put(id, searchId);
        var menu = player.containerMenu;
        java.util.concurrent.CompletableFuture.supplyAsync(read).whenCompleteAsync((value, failure) -> {
            if (!latestSearch.remove(id, searchId) || player.hasDisconnected() || player.containerMenu != menu) return;
            if (failure == null) apply.accept(value);
            else {
                log.warn("Shop lookup failed", failure);
                send(player, "find.no-search");
            }
        }, player.server);
    }

    public void openMain(ServerPlayer player, FindState state) {
        new FindMainMenu(player, state, this).open(player);
    }

    void openFilters(ServerPlayer player, FindState state) {
        new FindFiltersMenu(player, state, this).open(player);
    }

    void openSort(ServerPlayer player, FindState state) {
        new FindSortMenu(player, state, this).open(player);
    }

    void openResults(ServerPlayer player, FindState state, int page) {
        new FindResultsMenu(player, state, page, this).open(player);
    }

    void openPreview(ServerPlayer player, FindState state, int resultsPage, ItemStack preview) {
        new FindPreviewMenu(player, state, resultsPage, preview, this).open(player);
    }

    void search(ServerPlayer player, FindState state) {
        if (!finder.available()) {
            send(player, "find.no-search");
            return;
        }
        MinecraftServer server = player.server;
        long searchId = searchIds.incrementAndGet();
        latestSearch.put(player.getUUID(), searchId);
        player.closeContainer();
        send(player, "find.querying-chat");
        finder.find(state).whenComplete((results, error) -> {
            if (server == null) return;
            server.execute(() -> {
                if (!latestSearch.remove(player.getUUID(), searchId)) return;
                if (player.hasDisconnected()) return;
                if (error != null) {
                    log.warn("Shop search failed for {}", player.getGameProfile().getName(), error);
                    send(player, "find.no-search");
                    return;
                }
                state.setResults(results);
                if (results.isEmpty()) {
                    send(player, "find.empty");
                    return;
                }
                openResults(player, state, 0);
            });
        });
    }
}
