package io.paradaux.treasury.api.ingest;

import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

/** Server integrations register at startup and unregister on shutdown. First matching provider wins. */
public final class IngestProviders {
    private static final CopyOnWriteArrayList<IngestApi> PROVIDERS = new CopyOnWriteArrayList<>();

    private IngestProviders() {}

    public static void register(IngestApi provider) {
        PROVIDERS.addIfAbsent(Objects.requireNonNull(provider));
    }

    public static void unregister(IngestApi provider) {
        PROVIDERS.remove(provider);
    }

    public static Optional<IngestApi> find(String source) {
        for (IngestApi provider : PROVIDERS) {
            if (provider.supportedSources().contains(source)) return Optional.of(provider);
        }
        return Optional.empty();
    }
}
