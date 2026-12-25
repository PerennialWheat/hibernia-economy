# Realty Web Explorer (NeoForge companion)

Port of Realty 2.7.1's `realty-web-dist`: the read-only `realty-rest` API plus the React
`realty-explorer` front end in one jar. It is a separate process, matching upstream's deployment
model, and talks to the NeoForge Realty mod's `QueryService` for live WorldGuard geometry, player
names and account names.

## Build

Requires JDK 21 and network access for Gradle/npm. Node 22.18.0 is provisioned by the Gradle Node
plugin for the front end.

```bash
cd realty-neoforge/realty-web
./gradlew build          # Windows: .\gradlew.bat build
# output: build/libs/realty-web-dist-2.7.1-neoforge-all.jar
```

`./gradlew build` builds the explorer (`npm run build`) and bundles its `dist/` under `/web` in the
jar. Run frontend tests with `./gradlew :explorer:check`.

The Java sources are the upstream `realty-rest` and `realty-web-dist` entry point, compiled on
Java 21 against the platform-neutral backend classes in `../src/main/java`. `MariaDatabase`
reuses the mod's JDBC URL defaults (`connectionTimeZone=LOCAL`,
`connectionCollation=utf8mb4_unicode_ci` unless already specified).

## Configure the game server

Set a non-empty secret in `config/realty/query-service.yml` and reload:

```yaml
shared-secret: "change-me"
bind-host: "127.0.0.1"
port: 8123
```

Then run `/realty module reload query-service` (or restart the server). Leaving the secret empty
keeps `QueryService` disabled, and the web API returns null geometry/names.

## Run

```bash
REALTY_DB_URL='mariadb://127.0.0.1:3306/treasury?connectionTimeZone=LOCAL' \
REALTY_DB_USERNAME=treasury \
REALTY_DB_PASSWORD=... \
REALTY_REST_HOST=127.0.0.1 \
REALTY_REST_PORT=8080 \
REALTY_REST_MODULE_URL=http://127.0.0.1:8123 \
REALTY_REST_MODULE_SECRET=change-me \
java -jar realty-web-dist-2.7.1-neoforge-all.jar
```

Then open `http://127.0.0.1:8080/`. Place an optional `config.json` beside the jar to set
`visibleWorlds`, `currency`, `logoUrl`, `map.baseUrl`/`map.ids` and `apiBaseUrl` (same schema as
upstream Realty). The explorer reads `/v1` same-origin by default.

The service checks that the database schema is exactly V25, refuses to start on a mismatch, and
never migrates or writes. Run `/realty schematic capture <region>` in game to populate the 3D
preview; the explorer fetches it from `/v1/region/schematic`.

## Endpoints

The full upstream `/v1` surface is served: health, worlds, regions, region, region search,
region members, region history, region schematic, regions-at, world geometry, resource-pack,
tags, stats, leaderboard, players (summary/regions/lookup), activity, auctions, OpenAPI/docs.
