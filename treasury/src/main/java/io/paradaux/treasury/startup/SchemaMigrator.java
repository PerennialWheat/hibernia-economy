package io.paradaux.treasury.startup;

import io.paradaux.treasury.internal.model.config.DatabaseConfiguration;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.configuration.FluentConfiguration;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/** The same immutable SQL and history table used by the administrative Flyway tasks. */
public final class SchemaMigrator {
    private SchemaMigrator() {}

    public static FluentConfiguration configure(DatabaseConfiguration database) {
        String user = database.getMigrationUsername();
        String password = database.getMigrationPassword();
        if (user.isBlank() != password.isBlank()) {
            throw new IllegalArgumentException("Configure both database.migrations.username and password, or neither");
        }
        if (user.isBlank()) {
            user = database.getUsername();
            password = database.getPassword();
        }
        String url = "jdbc:mariadb://" + database.getHost() + ":" + Integer.parseInt(database.getPort()) + "/"
                + database.getDatabase() + "?connectTimeout=10000&sslMode=disable";

        // NeoForge's transforming class loader exposes mod resources over the
        // "union:" protocol, which Flyway 13's ClassPathScanner cannot scan. Extract
        // the bundled migrations to a temp directory and point Flyway at it instead.
        Path migrations = extractBundledMigrations();

        return Flyway.configure(SchemaMigrator.class.getClassLoader())
                .dataSource(url, user, password)
                .schemas(database.getDatabase())
                .locations("filesystem:" + migrations.toAbsolutePath().toString().replace('\\', '/'))
                .table("flyway_schema_history")
                .validateOnMigrate(true)
                // Also reject a database newer than this release (Flyway normally ignores future migrations).
                .ignoreMigrationPatterns(new String[0])
                .baselineOnMigrate(false)
                .outOfOrder(false)
                .cleanDisabled(true);
    }

    private static Path extractBundledMigrations() {
        try (InputStream indexStream = SchemaMigrator.class.getResourceAsStream("/db/migration/index.txt")) {
            if (indexStream == null) {
                throw new IllegalStateException("Bundled migration index /db/migration/index.txt is missing");
            }
            List<String> names = new ArrayList<>();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(indexStream, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    String name = line.trim();
                    if (!name.isEmpty()) {
                        names.add(name);
                    }
                }
            }
            Path dir = Files.createTempDirectory("treasury-migrations-");
            dir.toFile().deleteOnExit();
            for (String name : names) {
                if (name.contains("/") || name.contains("\\") || !name.endsWith(".sql")) {
                    throw new IllegalStateException("Invalid bundled migration name: " + name);
                }
                try (InputStream in = SchemaMigrator.class.getResourceAsStream("/db/migration/" + name)) {
                    if (in == null) {
                        throw new IllegalStateException("Bundled migration not found: db/migration/" + name);
                    }
                    Files.copy(in, dir.resolve(name), StandardCopyOption.REPLACE_EXISTING);
                }
            }
            return dir;
        } catch (IOException e) {
            throw new IllegalStateException("Could not extract bundled Flyway migrations", e);
        }
    }
}
