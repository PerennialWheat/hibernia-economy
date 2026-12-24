package io.paradaux.business.threading;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import io.paradaux.hibernia.framework.i18n.Message;
import io.paradaux.hibernia.framework.models.HiberniaPlayer;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.level.ServerPlayer;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

/** Render locales/placeholders and resolve recipients on the server thread. */
@Singleton
public class BusinessMessages {
    private final Message message;
    private final MainThreadAccess mainThread;

    @Inject
    public BusinessMessages(Message message, MainThreadAccess mainThread) {
        this.message = message;
        this.mainThread = mainThread;
    }

    public void send(CommandSourceStack to, String key, Object... values) {
        Object[] snapshot = values.clone();
        mainThread.execute(() -> message.send(to, key, snapshot));
    }

    public void send(ServerPlayer to, String key, Object... values) {
        Object[] snapshot = values.clone();
        mainThread.execute(() -> message.send(to, key, snapshot));
    }

    public void send(HiberniaPlayer to, String key, Object... values) {
        send(to.getUniqueId(), key, values);
    }

    public void send(UUID to, String key, Object... values) {
        Object[] snapshot = values.clone();
        mainThread.execute(() -> message.send(to, key, snapshot));
    }

    public void send(Collection<ServerPlayer> to, String key, Object... values) {
        List<UUID> recipients = to.stream().map(ServerPlayer::getUUID).toList();
        Object[] snapshot = values.clone();
        mainThread.execute(() -> {
            for (UUID recipient : recipients) {
                message.send(recipient, key, snapshot);
            }
        });
    }

    public void broadcast(String key, Object... values) {
        Object[] snapshot = values.clone();
        mainThread.execute(() -> message.broadcast(key, snapshot));
    }

    /** Bundle reload is disk I/O and stays on the caller's worker thread. */
    public void reload() {
        message.reload();
    }
}
