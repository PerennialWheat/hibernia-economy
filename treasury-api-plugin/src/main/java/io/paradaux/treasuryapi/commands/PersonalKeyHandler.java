package io.paradaux.treasuryapi.commands;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import io.paradaux.hibernia.framework.i18n.Message;
import io.paradaux.treasury.api.FeatureFlagApi;
import io.paradaux.treasury.api.TreasuryApi;
import io.paradaux.treasury.model.economy.Account;
import io.paradaux.treasuryapi.model.economy.ApiKey;
import io.paradaux.treasuryapi.model.economy.KeyType;
import io.paradaux.treasuryapi.services.ApiKeyService;
import java.util.List;
import net.minecraft.server.level.ServerPlayer;

@Singleton
public class PersonalKeyHandler {

    private final ApiKeyService apiKeyService;
    private final TreasuryApi treasuryApi;
    private final Message message;
    private final FeatureFlagApi flags;

    @Inject
    public PersonalKeyHandler(
            ApiKeyService apiKeyService, TreasuryApi treasuryApi, Message message, FeatureFlagApi flags) {
        this.apiKeyService = apiKeyService;
        this.treasuryApi = treasuryApi;
        this.message = message;
        this.flags = flags;
    }

    public void doIssue(ServerPlayer sender) {
        Account personal = treasuryApi.resolveOrCreatePersonal(sender.getUUID());
        ApiKey key = apiKeyService.issuePersonalKey(personal.getAccountId(), sender.getUUID());
        message.send(
                sender,
                "treasuryapi.personal.issue.success",
                "keyId",
                String.valueOf(key.getKeyId()),
                "accountId",
                String.valueOf(key.getAccountId()),
                "token",
                key.getToken());
        ApiKeyView.noticeIfLogged(flags, message, sender);
    }

    public void doList(ServerPlayer sender) {
        List<ApiKey> keys = apiKeyService.listKeys(sender.getUUID(), KeyType.PERSONAL);
        if (keys.isEmpty()) {
            message.send(sender, "treasuryapi.personal.list.empty");
            return;
        }
        message.send(sender, "treasuryapi.personal.list.header", "count", String.valueOf(keys.size()));
        for (ApiKey key : keys) {
            message.send(
                    sender,
                    "treasuryapi.personal.list.entry",
                    "keyId",
                    String.valueOf(key.getKeyId()),
                    "accountId",
                    String.valueOf(key.getAccountId()),
                    "status",
                    ApiKeyView.status(key, message),
                    "expiry",
                    ApiKeyView.expiry(key, message));
        }
    }

    public void doReissue(ServerPlayer sender, int keyId) {
        ApiKey key = apiKeyService.getKey(keyId);
        if (key == null || key.getKeyType() != KeyType.PERSONAL) {
            message.send(sender, "treasuryapi.personal.reissue.not-found");
            return;
        }
        if (!key.getOwnerUuid().equals(sender.getUUID())) {
            message.send(sender, "treasuryapi.personal.reissue.no-access");
            return;
        }
        // Revocation is terminal (ADT-110); the service rejects reissue of a
        // revoked key. Pre-check so the owner gets a clear message rather than an
        // error from the thrown exception.
        if (key.isRevoked()) {
            message.send(sender, "treasuryapi.personal.reissue.revoked");
            return;
        }
        // The service re-checks ownership as the authoritative boundary (pa/0005);
        // these handler branches are the fast path for a clear, key-specific message.
        ApiKey updated = apiKeyService.reissueKey(keyId, sender.getUUID());
        message.send(
                sender,
                "treasuryapi.personal.reissue.success",
                "keyId",
                String.valueOf(updated.getKeyId()),
                "token",
                updated.getToken());
        ApiKeyView.noticeIfLogged(flags, message, sender);
    }

    public void doRevoke(ServerPlayer sender, int keyId) {
        ApiKey key = apiKeyService.getKey(keyId);
        if (key == null || key.getKeyType() != KeyType.PERSONAL) {
            message.send(sender, "treasuryapi.personal.revoke.not-found");
            return;
        }
        if (!key.getOwnerUuid().equals(sender.getUUID())) {
            message.send(sender, "treasuryapi.personal.revoke.no-access");
            return;
        }
        apiKeyService.revokeKey(keyId, sender.getUUID());
        message.send(sender, "treasuryapi.personal.revoke.success", "keyId", String.valueOf(keyId));
    }
}
