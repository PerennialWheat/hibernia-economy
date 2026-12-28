package io.paradaux.business.chat;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import io.paradaux.business.Business;
import io.paradaux.business.internal.model.Firm;
import io.paradaux.business.mappers.FirmStaffMapper;
import io.paradaux.business.platform.BusinessPermissions;
import io.paradaux.business.services.FirmService;
import io.paradaux.business.services.FirmStaffService;
import io.paradaux.business.threading.MainThreadAccess;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.ServerChatEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.server.ServerLifecycleHooks;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * NeoForge firm chat: intercepts {@link ServerChatEvent} for players with an
 * active firm selection and delivers the message to the firm's tuned-in online
 * members and chat spies. Membership and spy entitlements are re-validated with
 * fresh membership reads and delivery-time spy permission checks.
 */
@Singleton
public class FirmChatServiceImpl implements FirmChatService {

    static final long MEMBERSHIP_TTL_MS = 10_000L;
    static final String SPY_PERMISSION = "business.admin.chatspy";
    private static final long STALE = Long.MIN_VALUE;

    private final FirmService firms;
    private final FirmStaffService staff;
    private final FirmStaffMapper roster;
    private final ExecutorService messages;
    private final Logger log;
    private final LongSupplier clock;
    private final Predicate<UUID> spyPermitted;
    private final MainThreadAccess mainThread;

    private final Map<UUID, Selection> activeFirm = new ConcurrentHashMap<>();
    private final Set<UUID> globalSpies = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Set<Integer>> firmSpies = new ConcurrentHashMap<>();
    private volatile boolean registered;

    @Inject
    public FirmChatServiceImpl(FirmService firms, FirmStaffService staff, Business plugin,
            MainThreadAccess mainThread, FirmStaffMapper roster) {
        this(
                firms,
                staff,
                plugin.logger(),
                System::currentTimeMillis,
                uuid -> mainThread.read(() -> holdsSpyPermission(uuid)),
                mainThread,
                roster,
                new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(64),
                        Thread.ofPlatform().daemon().name("business-firm-chat").factory()));
    }

    FirmChatServiceImpl(
            FirmService firms,
            FirmStaffService staff,
            Logger log,
            LongSupplier clock,
            Predicate<UUID> spyPermitted,
            MainThreadAccess mainThread,
            FirmStaffMapper roster,
            ExecutorService messages) {
        this.roster = roster;
        this.messages = messages;
        this.firms = firms;
        this.staff = staff;
        this.log = log;
        this.clock = clock;
        this.spyPermitted = spyPermitted;
        this.mainThread = mainThread;
    }

    private static boolean holdsSpyPermission(UUID uuid) {
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        ServerPlayer player = server == null ? null : server.getPlayerList().getPlayer(uuid);
        return player == null || BusinessPermissions.has(player, SPY_PERMISSION);
    }

    @Override
    public void initialise() {
        if (!registered) {
            NeoForge.EVENT_BUS.register(this);
            registered = true;
        }
        log.info("Registered the firm chat listener.");
    }

    @Override
    public void shutdown() {
        activeFirm.clear();
        globalSpies.clear();
        firmSpies.clear();
        messages.shutdownNow();
        if (registered) {
            NeoForge.EVENT_BUS.unregister(this);
            registered = false;
        }
    }

    @Override
    public boolean available() {
        return registered;
    }

    @SubscribeEvent
    public void onChat(ServerChatEvent event) {
        ServerPlayer sender = event.getPlayer();
        UUID senderUuid = sender.getUUID();
        Selection channel = activeFirm.get(senderUuid);
        if (channel == null) return;
        // Claim the event before queuing. A failed or rejected lookup must never fall through to public chat.
        event.setCanceled(true);
        Component body = event.getMessage().copy();
        Map<UUID, Selection> listeners = new LinkedHashMap<>();
        activeFirm.forEach((id, selection) -> {
            if (selection.firmId() == channel.firmId()) listeners.put(id, selection);
        });
        Set<UUID> spies = new LinkedHashSet<>(globalSpies);
        firmSpies.forEach((id, watched) -> {
            if (watched.contains(channel.firmId())) spies.add(id);
        });
        try {
            messages.execute(() -> {
                if (activeFirm.get(senderUuid) != channel) return;
                Audience audience;
                try {
                    audience = audience(channel.firmId(), listeners.keySet());
                } catch (RuntimeException failure) {
                    log.log(Level.WARNING, "Could not verify firm chat membership", failure);
                    mainThread.execute(() -> {
                        if (activeFirm.get(senderUuid) == channel) sender.sendSystemMessage(Component.literal(
                                "Firm message not sent. Could not verify your membership."));
                    });
                    return;
                }
                mainThread.execute(() -> deliver(sender, senderUuid, channel, listeners, spies, audience, body));
            });
        } catch (RejectedExecutionException busy) {
            sender.sendSystemMessage(Component.literal("Firm chat is busy. Message not sent."));
        }
    }

    private record Audience(String name, Set<UUID> members) {}

    // One active firm and one roster read, regardless of the number of online recipients.
    private Audience audience(int firmId, Set<UUID> listeners) {
        Firm firm = firms.getFirmById(firmId);
        if (firm == null || Boolean.TRUE.equals(firm.getArchived())) return new Audience("", Set.of());
        Set<UUID> members = new LinkedHashSet<>();
        members.add(UUID.fromString(firm.getProprietorUuid()));
        List<String> candidates = listeners.stream().filter(id -> !members.contains(id)).map(UUID::toString).toList();
        if (!candidates.isEmpty()) {
            roster.currentEmployeeIds(firmId, candidates).forEach(id -> members.add(UUID.fromString(id)));
        }
        return new Audience(firm.getDisplayName(), members);
    }

    private void deliver(ServerPlayer sender, UUID senderId, Selection channel, Map<UUID, Selection> listeners,
            Set<UUID> spies, Audience audience, Component body) {
        // Identity matters: leaving and rejoining the same firm starts a different selection.
        if (activeFirm.get(senderId) != channel || sender.isRemoved()) return;
        if (!audience.members().contains(senderId)) {
            activeFirm.remove(senderId, channel);
            sender.sendSystemMessage(Component.literal(
                    "Firm message not sent. You left firm chat because you are no longer a member."));
            return;
        }
        Map<UUID, ServerPlayer> recipients = new LinkedHashMap<>();
        recipients.put(senderId, sender);
        listeners.forEach((id, selection) -> {
            if (activeFirm.get(id) == selection && audience.members().contains(id)) addOnline(recipients, id);
        });
        Component message = Component.literal("[Firm] " + sender.getGameProfile().getName() + ": ").append(body);
        for (ServerPlayer recipient : recipients.values()) recipient.sendSystemMessage(message);
        for (UUID spy : spies) {
            if (recipients.containsKey(spy) || !isSpyingOn(spy, channel.firmId())) continue;
            addOnline(recipients, spy);
            ServerPlayer observer = recipients.get(spy);
            if (observer != null) observer.sendSystemMessage(Component.literal(
                    "[Firm Spy] " + audience.name() + " " + sender.getGameProfile().getName() + ": ").append(body));
        }
    }

    @SubscribeEvent
    public void onQuit(PlayerEvent.PlayerLoggedOutEvent event) {
        forget(event.getEntity().getUUID());
    }

    @Override
    public Optional<Integer> activeFirm(UUID uuid) {
        Selection sel = activeFirm.get(uuid);
        if (sel == null) {
            return Optional.empty();
        }
        long now = clock.getAsLong();
        if (sel.validatedAt() != STALE && now - sel.validatedAt() <= MEMBERSHIP_TTL_MS) {
            return Optional.of(sel.firmId());
        }
        boolean member;
        try {
            member = isCurrentMember(uuid, sel.firmId());
        } catch (RuntimeException ex) {
            log.log(Level.WARNING, "Could not re-check firm chat membership for " + uuid, ex);
            return Optional.empty();
        }
        if (member) {
            activeFirm.replace(uuid, sel, new Selection(sel.firmId(), now));
            return Optional.of(sel.firmId());
        }
        activeFirm.remove(uuid, sel);
        return Optional.empty();
    }

    private boolean isCurrentMember(UUID uuid, int firmId) {
        Firm firm = firms.getFirmById(firmId);
        if (firm == null) {
            return false;
        }
        return uuid.toString().equalsIgnoreCase(firm.getProprietorUuid()) || staff.isEmployedBy(firmId, uuid);
    }

    @Override
    public void membershipChanged(int firmId) {
        activeFirm.replaceAll((uuid, sel) -> sel.firmId() == firmId ? new Selection(firmId, STALE) : sel);
    }

    @Override
    public List<ServerPlayer> recipients(UUID senderUuid) {
        Integer firmId = activeFirm(senderUuid).orElse(null);
        if (firmId == null) {
            return List.of();
        }
        Map<UUID, ServerPlayer> out = new LinkedHashMap<>();
        for (ServerPlayer employee : staff.getOnlineEmployees(firmId)) {
            Selection sel = activeFirm.get(employee.getUUID());
            if (sel != null && sel.firmId() == firmId) {
                out.put(employee.getUUID(), employee);
            }
        }
        for (UUID spy : globalSpies) {
            if (stillSpy(spy)) {
                addOnline(out, spy);
            }
        }
        for (Map.Entry<UUID, Set<Integer>> e : firmSpies.entrySet()) {
            if (e.getValue().contains(firmId) && stillSpy(e.getKey())) {
                addOnline(out, e.getKey());
            }
        }
        return new ArrayList<>(out.values());
    }

    private boolean stillSpy(UUID uuid) {
        if (spyPermitted.test(uuid)) {
            return true;
        }
        globalSpies.remove(uuid);
        firmSpies.remove(uuid);
        return false;
    }

    private void addOnline(Map<UUID, ServerPlayer> out, UUID uuid) {
        if (out.containsKey(uuid)) {
            return;
        }
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        ServerPlayer p = server == null ? null : server.getPlayerList().getPlayer(uuid);
        if (p != null) {
            out.put(uuid, p);
        }
    }

    @Override
    public boolean toggleGlobalSpy(UUID uuid) {
        if (globalSpies.add(uuid)) {
            return true;
        }
        globalSpies.remove(uuid);
        return false;
    }

    @Override
    public boolean toggleFirmSpy(UUID uuid, int firmId) {
        Set<Integer> watched = firmSpies.computeIfAbsent(uuid, k -> ConcurrentHashMap.newKeySet());
        boolean nowOn = watched.add(firmId);
        if (!nowOn) {
            watched.remove(firmId);
        }
        if (watched.isEmpty()) {
            firmSpies.remove(uuid, watched);
        }
        return nowOn;
    }

    @Override
    public boolean isSpyingOn(UUID uuid, Integer firmId) {
        Set<Integer> watched = firmSpies.get(uuid);
        boolean spying = globalSpies.contains(uuid) || (firmId != null && watched != null && watched.contains(firmId));
        return spying && stillSpy(uuid);
    }

    @Override
    public boolean isAnySpy(UUID uuid) {
        return (globalSpies.contains(uuid) || firmSpies.containsKey(uuid)) && stillSpy(uuid);
    }

    @Override
    public String firmName(Integer firmId) {
        if (firmId == null) {
            return null;
        }
        Firm firm = firms.getFirmById(firmId);
        return firm == null ? null : firm.getDisplayName();
    }

    @Override
    public Optional<Firm> enterChat(ServerPlayer player, Integer firmId) {
        UUID uuid = player.getUUID();
        Firm firm = resolveMemberFirm(uuid, firmId);
        if (firm == null) {
            return Optional.empty();
        }
        activeFirm.put(uuid, new Selection(firm.getFirmId(), clock.getAsLong()));
        return Optional.of(firm);
    }

    @Override
    public void leaveChat(ServerPlayer player) {
        activeFirm.remove(player.getUUID());
    }

    @Override
    public void forget(UUID uuid) {
        activeFirm.remove(uuid);
        globalSpies.remove(uuid);
        firmSpies.remove(uuid);
    }

    @Override
    public boolean inMultipleFirms(UUID uuid) {
        return activeMemberFirms(uuid).size() > 1;
    }

    private List<Firm> activeMemberFirms(UUID uuid) {
        return firms.listOwnedOrMemberFirms(uuid).stream()
                .filter(f -> !Boolean.TRUE.equals(f.getArchived()))
                .toList();
    }

    private Firm resolveMemberFirm(UUID uuid, Integer firmId) {
        List<Firm> mine = activeMemberFirms(uuid);
        if (mine.isEmpty()) {
            return null;
        }
        if (firmId != null) {
            return mine.stream().filter(f -> f.getFirmId().equals(firmId)).findFirst().orElse(null);
        }
        return mine.size() == 1 ? mine.get(0) : null;
    }

    private record Selection(int firmId, long validatedAt) {}
}
