package io.paradaux.treasuryapi.listeners;

import io.paradaux.hibernia.framework.platform.HiberniaScheduler;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.MinecraftServer;
import com.google.inject.Inject;
import com.google.inject.Singleton;
import io.paradaux.hibernia.framework.i18n.Message;
import io.paradaux.treasuryapi.TreasuryAPI;
import io.paradaux.treasuryapi.model.apps.PendingGrant;
import io.paradaux.treasuryapi.model.apps.WaitingGrant;
import io.paradaux.treasuryapi.services.DeveloperGrantService;
import io.paradaux.treasuryapi.services.PendingGrantCache;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

/**
 * Per-session state for developer apps: shows {@code /treasuryapi apps} only to players
 * the feature is open to, and reminds them once of each grant waiting on them. Database
 * work runs on the async scheduler; permissions and command trees change on the server thread.
 */
@Singleton
public class DeveloperAppSessions {

    /** Session-only permission. Operators also need the feature enabled. */
    public static final String PERMISSION = "treasuryapi.apps";

    private static final long POLL_SECONDS = 20;

    private final TreasuryAPI plugin;
    private final DeveloperGrantService grants;
    private final PendingGrantCache cache;
    private final Message message;

    private final HiberniaScheduler scheduler;
    private final Map<UUID, MinecraftServer> online = new ConcurrentHashMap<>();
    private final Map<UUID, Set<String>> reminded = new ConcurrentHashMap<>();
    /** Written on the server thread only. */
    private final Set<UUID> visible = ConcurrentHashMap.newKeySet();

    @Inject
    public DeveloperAppSessions(
            TreasuryAPI plugin, DeveloperGrantService grants, PendingGrantCache cache, Message message, HiberniaScheduler scheduler) {
        this.plugin = plugin;
        this.scheduler = scheduler;
        this.grants = grants;
        this.cache = cache;
        this.message = message;
    }

    public boolean visible(UUID player) {
        return visible.contains(player);
    }

    public void join(ServerPlayer target) {
        UUID player = target.getUUID();
        online.put(player, target.getServer());
        scheduler.runLater(40, () -> welcome(player));
    }

    public void quit(UUID player) {
        online.remove(player);
        reminded.remove(player);
        visible.remove(player);
        cache.remove(player);
    }

    public void schedule() {
        scheduler.runTimer(POLL_SECONDS * 20, POLL_SECONDS * 20, this::poll);
    }

    /** One player, shortly after joining. */
    void welcome(UUID player) {
        if (!online.containsKey(player)) return;
        try {
            boolean available = grants.available(player);
            show(player, available);
            if (!available) return;
            List<String> ids = grants.pending(player).stream()
                    .map(PendingGrant::getPublicId)
                    .toList();
            remind(player, ids);
        } catch (RuntimeException e) {
            plugin.logger().log(Level.WARNING, "Could not check developer app requests", e);
        }
    }

    /** Picks up flag and role changes, and grants created on the web while their approver is online. */
    void poll() {
        try {
            if (online.isEmpty()) return;
            Set<UUID> snapshot = Set.copyOf(online.keySet());
            Set<UUID> open = grants.availableAmong(snapshot);
            snapshot.forEach(player -> show(player, open.contains(player)));
            if (open.isEmpty()) return;
            List<WaitingGrant> waiting = grants.waiting();
            for (UUID player : open) {
                remind(
                        player,
                        waiting.stream()
                                .filter(grant -> grant.getApproverUuid().equals(player))
                                .map(WaitingGrant::getPublicId)
                                .toList());
            }
        } catch (RuntimeException e) {
            plugin.logger().log(Level.WARNING, "Could not check developer app requests", e);
        }
    }

    private void remind(UUID player, List<String> ids) {
        cache.put(player, ids);
        if (ids.isEmpty()) return;
        Set<String> seen = reminded.computeIfAbsent(player, ignored -> ConcurrentHashMap.newKeySet());
        long fresh = ids.stream().filter(seen::add).count();
        if (fresh == 0) return;
        onServerThread(player, online -> message.send(online, "treasuryapi.apps.reminder"));
    }

    private void show(UUID player, boolean available) {
        if (available == visible.contains(player)) return;
        onServerThread(player, target -> {
            if (available ? visible.add(player) : visible.remove(player)) {
                if (!available) cache.remove(player);
                target.getServer().getCommands().sendCommands(target);
            }
        });
    }

    private void onServerThread(UUID player, java.util.function.Consumer<ServerPlayer> action) {
        scheduler.runSync(() -> {
            MinecraftServer server = online.get(player);
            if (server == null) return;
            ServerPlayer target = server.getPlayerList().getPlayer(player);
            if (target != null) action.accept(target);
        });
    }
}
