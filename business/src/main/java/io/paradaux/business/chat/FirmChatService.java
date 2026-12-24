package io.paradaux.business.chat;

import io.paradaux.business.internal.model.Firm;
import net.minecraft.server.level.ServerPlayer;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Owns firm-chat state. NeoForge port: firm chat is delivered by intercepting
 * {@code ServerChatEvent} instead of a CarbonChat channel.
 */
public interface FirmChatService {

    /** Register the NeoForge chat listener. Call on enable. */
    void initialise();

    /** Unregister the NeoForge chat listener. */
    void shutdown();

    /** Whether firm chat is usable. */
    boolean available();

    /** The firm whose chat the player is currently in, if any. */
    Optional<Integer> activeFirm(UUID uuid);

    /** Signal that a firm's membership changed so selections are re-checked. */
    void membershipChanged(int firmId);

    /** Online recipients for a sender's active firm. */
    List<ServerPlayer> recipients(UUID senderUuid);

    /** Toggle spying on ALL firm chat. Returns the new state (true = now spying). */
    boolean toggleGlobalSpy(UUID uuid);

    /** Toggle spying on a specific firm's chat. Returns the new state (true = now spying). */
    boolean toggleFirmSpy(UUID uuid, int firmId);

    /** Whether the player is spying on the given firm (globally or that firm specifically). */
    boolean isSpyingOn(UUID uuid, Integer firmId);

    /** Whether the player is spying on anything (used to gate hearing on the channel). */
    boolean isAnySpy(UUID uuid);

    /** Display name of a firm by id, for the spy-view prefix (null if unknown/disbanded). */
    String firmName(Integer firmId);

    /** Enter firm chat: set the active firm (explicit firmId, or the player's sole firm when null). */
    Optional<Firm> enterChat(ServerPlayer player, Integer firmId);

    /** Leave firm chat: clear the active firm. */
    void leaveChat(ServerPlayer player);

    /** Drop a player's state (e.g. on quit). */
    void forget(UUID uuid);

    /** Whether the player belongs to more than one firm (so /firm chat needs an explicit firm). */
    boolean inMultipleFirms(UUID uuid);
}
