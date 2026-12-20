package io.paradaux.treasury.api.ingest;

import java.util.Set;

/**
 * Implemented by integrations that ingest player + balance data from a legacy
 * economy backend into Treasury. NeoForge port: the provider registry is
 * platform-specific, so the ingest call carries no Bukkit sender.
 */
public interface IngestApi {

    /**
     * Names of the legacy backends this implementation can read, lower-case
     * with no whitespace (e.g. {@code "essentialsx"}, {@code "democracytreasury"}).
     */
    Set<String> supportedSources();

    /**
     * Run an ingest. Blocking — implementations may take seconds or minutes for a
     * large dataset, so callers invoke this off the main server thread.
     *
     * @param source the value the operator typed; will be in {@link #supportedSources()}
     * @return summary of the run; never {@code null}
     * @throws RuntimeException if the run could not start. Per-row failures
     *         should be counted in {@link IngestReport#playersFailed()}.
     */
    IngestReport ingest(String source);
}
