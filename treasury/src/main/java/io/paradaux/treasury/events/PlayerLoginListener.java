package io.paradaux.treasury.events;

import com.google.inject.Inject;
import io.paradaux.common.NameReservationErrors;
import io.paradaux.hibernia.framework.platform.HiberniaMod;
import io.paradaux.hibernia.framework.platform.HiberniaScheduler;
import io.paradaux.treasury.internal.model.config.BalanceTaxConfiguration;
import io.paradaux.treasury.services.BalanceTaxService;
import io.paradaux.treasury.services.PlayerDirectoryService;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;

import java.time.Instant;
import java.util.UUID;

/** NeoForge port: records the player's login and collects the prorated balance tax. */
public class PlayerLoginListener {

    private final HiberniaMod mod;
    private final HiberniaScheduler scheduler;
    private final PlayerDirectoryService playerDirectory;
    private final BalanceTaxService balanceTaxService;
    private final BalanceTaxConfiguration taxConfig;

    @Inject
    public PlayerLoginListener(
            HiberniaMod mod,
            HiberniaScheduler scheduler,
            PlayerDirectoryService playerDirectory,
            BalanceTaxService balanceTaxService,
            BalanceTaxConfiguration taxConfig) {
        this.mod = mod;
        this.scheduler = scheduler;
        this.playerDirectory = playerDirectory;
        this.balanceTaxService = balanceTaxService;
        this.taxConfig = taxConfig;
    }

    @SubscribeEvent
    public void onJoin(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        UUID playerUuid = player.getUUID();
        String name = player.getGameProfile().getName();
        long loginEpochSecs = Instant.now().getEpochSecond();

        scheduler.runAsync(() -> {
            try {
                Long previousLoginEpoch = playerDirectory.recordLogin(playerUuid, name, loginEpochSecs);
                if (taxConfig.isEnabled()) {
                    balanceTaxService.collect(playerUuid, previousLoginEpoch, loginEpochSecs);
                }
            } catch (RuntimeException e) {
                NameReservationErrors.userMessage(e).ifPresent(message ->
                        scheduler.runSync(() -> {
                            ServerPlayer online = net.neoforged.neoforge.server.ServerLifecycleHooks
                                    .getCurrentServer().getPlayerList().getPlayer(playerUuid);
                            if (online != null) {
                                online.sendSystemMessage(Component.literal(
                                        "Economy name registration failed: " + message
                                                + " Your wallet has not been reassigned."));
                            }
                        }));
                mod.logger().warning("Failed to process login for " + name + " (" + playerUuid + "): " + e);
            }
        });
    }
}
