package io.paradaux.treasury.commands;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import io.paradaux.treasury.commands.resolvers.KnownPlayer;
import io.paradaux.treasury.commands.resolvers.KnownPlayerLookup;
import io.paradaux.treasury.model.economy.Account;
import io.paradaux.treasury.services.AccountService;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import java.util.Locale;
import java.util.function.Consumer;

/**
 * Resolves an explicitly-typed account reference — {@code <type> <token>} where
 * type is one of {@code player | government | business | account} — to a concrete
 * account id. Shared by {@code /treasury admin transfer|balance|info} and
 * {@code /pay-account}.
 */
@Singleton
public final class AccountResolver {

    public record Resolved(int accountId, String label) {}

    private final AccountService accountService;
    private final KnownPlayerLookup knownPlayers;

    @Inject
    public AccountResolver(AccountService accountService, KnownPlayerLookup knownPlayers) {
        this.accountService = accountService;
        this.knownPlayers = knownPlayers;
    }

    public Resolved resolve(CommandSourceStack sender, String side, String type, String token, boolean create) {
        return resolve(msg -> sender.sendSystemMessage(Component.literal(msg).withColor(0xFF5555)),
                side, type, token, create);
    }

    public Resolved resolve(ServerPlayer sender, String side, String type, String token, boolean create) {
        return resolve(msg -> sender.sendSystemMessage(Component.literal(msg).withColor(0xFF5555)),
                side, type, token, create);
    }

    private Resolved resolve(Consumer<String> fail, String side, String type, String token, boolean create) {
        switch (type.toLowerCase(Locale.ROOT)) {
            case "player" -> {
                // Online players first, then the player directory (ADT-252). Callers are @Async.
                KnownPlayer target = knownPlayers.find(token);
                if (target == null) {
                    fail.accept("Unknown player for <" + side + ">: " + token);
                    return null;
                }
                int id;
                if (create) {
                    id = accountService.getOrCreatePersonalAccountId(target.getUniqueId());
                } else {
                    Integer existing = accountService.findPersonalAccountId(target.getUniqueId());
                    if (existing == null) {
                        fail.accept("Player " + target.getName() + " has no Treasury account yet.");
                        return null;
                    }
                    id = existing;
                }
                return new Resolved(id, "player " + target.getName());
            }
            case "government", "gov" -> {
                Account a = accountService.getGovernmentAccountByName(token);
                if (a == null) {
                    fail.accept("Unknown government account for <" + side + ">: " + token);
                    return null;
                }
                return new Resolved(a.getAccountId(), "government " + a.getDisplayName());
            }
            case "business", "firm" -> {
                Account a = accountService.resolveBusinessAccountByToken(token);
                if (a == null) {
                    fail.accept("Unknown business account for <" + side + ">: " + token
                            + " (try the firm name, or use 'account <id>').");
                    return null;
                }
                return new Resolved(a.getAccountId(), "business " + a.getDisplayName());
            }
            case "account", "id" -> {
                int id;
                try {
                    id = Integer.parseInt(token);
                } catch (NumberFormatException e) {
                    fail.accept("Account id for <" + side + "> must be a number: " + token);
                    return null;
                }
                Account a = accountService.getAccountById(id);
                if (a == null) {
                    fail.accept("No account with id " + id + " for <" + side + ">.");
                    return null;
                }
                return new Resolved(a.getAccountId(), "account #" + id + " (" + a.getDisplayName() + ")");
            }
            default -> {
                fail.accept("<" + side + "Type> must be one of: player, government, business, account "
                        + "(got '" + type + "').");
                return null;
            }
        }
    }
}
